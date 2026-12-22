package com.xneon.forgix.core.engine

import com.xneon.forgix.core.model.LpExtentInfo
import com.xneon.forgix.core.model.LpExtractionResult
import com.xneon.forgix.core.model.LpGroupInfo
import com.xneon.forgix.core.model.LpPartitionInfo
import com.xneon.forgix.core.model.SuperImageReport
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.io.RandomAccessFile
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.util.Locale

/**
 * Android Dynamic Partition (super.img) liblp metadata parser and logical partition extractor.
 * Supports LpMetadataGeometry + LpMetadataHeader v10.x (linear & zero extents).
 * Read-only on user image files — never accesses physical device partitions.
 */
object PartitionForgeEngine {

    private const val LP_METADATA_GEOMETRY_MAGIC = 0x616C4467L
    private const val LP_METADATA_HEADER_MAGIC = 0x414C5030L
    private const val SECTOR_SIZE = 512L
    private const val LP_TARGET_TYPE_LINEAR = 0
    private const val LP_TARGET_TYPE_ZERO = 1

    fun inspectSuper(superFile: File): SuperImageReport {
        val len = superFile.length()
        if (len < 4148L) return invalid("File too small for super.img LpMetadataGeometry.")

        RandomAccessFile(superFile, "r").use { raf ->
            val geoOffset = when {
                readMagicLe(raf, 4096L) == LP_METADATA_GEOMETRY_MAGIC -> 4096L
                readMagicLe(raf, 0L) == LP_METADATA_GEOMETRY_MAGIC -> 0L
                else -> return invalid("LpMetadataGeometry magic (0x616C4467) not found at offset 0x0 or 0x1000. Note: sparse super.img must be converted to raw first.")
            }
            val geo = ByteArray(52)
            raf.seek(geoOffset)
            raf.readFully(geo)
            val maxMetadataSize = ByteReader.u32Le(geo, 40)
            val slotCount = ByteReader.u32Le(geo, 44)
            val logicalBlockSize = ByteReader.u32Le(geo, 48)
            val warnings = mutableListOf<String>()

            // Metadata slot 0 follows geometry backup area (typically 4096 reserved + 4096*2 geometry = 12288)
            val candidateHeaderOffsets = if (geoOffset == 4096L) listOf(12288L, 8192L, 4096L + maxMetadataSize) else listOf(4096L, 8192L)
            val hdrOffset = candidateHeaderOffsets.firstOrNull { off ->
                off + 128L <= len && readMagicLe(raf, off) == LP_METADATA_HEADER_MAGIC
            } ?: return SuperImageReport(
                valid = false, geometryOffset = geoOffset, metadataMaxSize = maxMetadataSize,
                metadataSlotCount = slotCount, logicalBlockSize = logicalBlockSize,
                majorVersion = 0, minorVersion = 0, groups = emptyList(), partitions = emptyList(),
                warnings = listOf("Geometry verified, but LpMetadataHeader magic (0x414C5030) was not found at expected slot 0 offsets.")
            )

            val hdr = ByteArray(256)
            val hdrReadLen = minOf(256L, len - hdrOffset).toInt()
            raf.seek(hdrOffset)
            raf.readFully(hdr, 0, hdrReadLen)

            val major = ByteReader.u16Le(hdr, 4)
            val minor = ByteReader.u16Le(hdr, 6)
            val headerSize = ByteReader.u32Le(hdr, 8)
            val tablesSize = ByteReader.u32Le(hdr, 44)
            if (headerSize < 128L || headerSize > 64L * 1024L) {
                return invalid("LP metadata headerSize ($headerSize B) is out of safe bounds (128 B – 64 KiB).")
            }
            if (tablesSize > 16L * 1024L * 1024L) {
                return invalid("LP metadata tablesSize ($tablesSize B) exceeds 16 MiB safety limit.")
            }
            if (major != 10) {
                warnings += "Unexpected LP metadata major version $major (expected 10)."
            }

            // Table descriptors start at offset 80:
            // partitions (80), extents (92), groups (104), block_devices (116)
            val partDesc = readTableDescriptor(hdr, 80)
            val extDesc = readTableDescriptor(hdr, 92)
            val grpDesc = readTableDescriptor(hdr, 104)

            val tablesOffset = hdrOffset + headerSize
            if (tablesOffset + tablesSize > len) {
                return invalid("LP metadata tables extend beyond super.img length.")
            }
            val tables = ByteArray(tablesSize.toInt())
            raf.seek(tablesOffset)
            raf.readFully(tables)

            val groups = mutableListOf<LpGroupInfo>()
            if (grpDesc.entrySize >= 48 && grpDesc.offset + grpDesc.count * grpDesc.entrySize <= tables.size) {
                for (i in 0 until grpDesc.count) {
                    val o = grpDesc.offset + i * grpDesc.entrySize
                    groups += LpGroupInfo(
                        name = ByteReader.asciiZ(tables, o, 36),
                        flags = ByteReader.u32Le(tables, o + 36),
                        maximumSize = ByteReader.u64Le(tables, o + 40)
                    )
                }
            }

            val extents = mutableListOf<LpExtentInfo>()
            if (extDesc.entrySize >= 24 && extDesc.offset + extDesc.count * extDesc.entrySize <= tables.size) {
                for (i in 0 until extDesc.count) {
                    val o = extDesc.offset + i * extDesc.entrySize
                    extents += LpExtentInfo(
                        numSectors = ByteReader.u64Le(tables, o),
                        targetType = ByteReader.u32Le(tables, o + 8).toInt(),
                        targetData = ByteReader.u64Le(tables, o + 12),
                        targetSource = ByteReader.u32Le(tables, o + 20)
                    )
                }
            }

            val partitions = mutableListOf<LpPartitionInfo>()
            if (partDesc.entrySize >= 52 && partDesc.offset + partDesc.count * partDesc.entrySize <= tables.size) {
                for (i in 0 until partDesc.count) {
                    val o = partDesc.offset + i * partDesc.entrySize
                    val name = ByteReader.asciiZ(tables, o, 36)
                    val attrs = ByteReader.u32Le(tables, o + 36)
                    val firstExt = ByteReader.u32Le(tables, o + 40).toInt()
                    val numExt = ByteReader.u32Le(tables, o + 44).toInt()
                    val grpIdx = ByteReader.u32Le(tables, o + 48).toInt()
                    val partExtents = if (firstExt >= 0 && firstExt + numExt <= extents.size) {
                        extents.subList(firstExt, firstExt + numExt)
                    } else {
                        warnings += "Partition $name references out-of-range extents."
                        emptyList()
                    }
                    val totalSectors = partExtents.sumOf { it.numSectors }
                    partitions += LpPartitionInfo(
                        name = name,
                        groupIndex = grpIdx,
                        groupName = groups.getOrNull(grpIdx)?.name ?: "group_$grpIdx",
                        attributes = attrs,
                        firstExtentIndex = firstExt,
                        numExtents = numExt,
                        totalSectors = totalSectors,
                        sizeBytes = totalSectors * SECTOR_SIZE,
                        extents = partExtents
                    )
                }
            }

            return SuperImageReport(
                valid = true,
                geometryOffset = geoOffset,
                metadataMaxSize = maxMetadataSize,
                metadataSlotCount = slotCount,
                logicalBlockSize = logicalBlockSize,
                majorVersion = major,
                minorVersion = minor,
                groups = groups,
                partitions = partitions,
                warnings = warnings
            )
        }
    }

    suspend fun extractLogicalPartition(
        superFile: File,
        partitionName: String,
        output: OutputStream,
        onProgress: suspend (bytesWritten: Long, totalExpectedBytes: Long) -> Unit = { _, _ -> }
    ): LpExtractionResult {
        val report = inspectSuper(superFile)
        if (!report.valid) throw IOException(report.warnings.joinToString(" "))
        val part = report.partitions.firstOrNull { it.name == partitionName }
            ?: throw IOException("Logical partition \"$partitionName\" not found in super.img.")

        val digest = MessageDigest.getInstance("SHA-256")
        val dos = DigestOutputStream(output, digest)
        val buf = ByteArray(64 * 1024)
        val zeroBuf = ByteArray(64 * 1024)
        var written = 0L
        val warnings = mutableListOf<String>()
        val superLen = superFile.length()

        RandomAccessFile(superFile, "r").use { raf ->
            for (ext in part.extents) {
                currentCoroutineContext().ensureActive()
                val extBytes = ext.numSectors * SECTOR_SIZE
                when (ext.targetType) {
                    LP_TARGET_TYPE_LINEAR -> {
                        val startByte = ext.targetData * SECTOR_SIZE
                        if (startByte < 0L || startByte + extBytes > superLen) {
                            throw IOException("Extent for $partitionName extends past super.img EOF.")
                        }
                        raf.seek(startByte)
                        var rem = extBytes
                        while (rem > 0L) {
                            currentCoroutineContext().ensureActive()
                            val n = raf.read(buf, 0, minOf(buf.size.toLong(), rem).toInt())
                            if (n <= 0) throw IOException("Unexpected EOF while reading logical partition $partitionName.")
                            dos.write(buf, 0, n)
                            rem -= n
                            written += n
                            if (written % (512 * 1024L) < n) {
                                onProgress(written, part.sizeBytes.coerceAtLeast(1L))
                            }
                        }
                    }
                    LP_TARGET_TYPE_ZERO -> {
                        var rem = extBytes
                        while (rem > 0L) {
                            currentCoroutineContext().ensureActive()
                            val n = minOf(rem, zeroBuf.size.toLong()).toInt()
                            dos.write(zeroBuf, 0, n)
                            rem -= n
                            written += n
                        }
                    }
                    else -> {
                        warnings += "Unsupported LP extent target type ${ext.targetType}; zero-filled."
                        var rem = extBytes
                        while (rem > 0L) {
                            val n = minOf(rem, zeroBuf.size.toLong()).toInt()
                            dos.write(zeroBuf, 0, n)
                            rem -= n
                            written += n
                        }
                    }
                }
            }
        }
        dos.flush()
        onProgress(written, part.sizeBytes.coerceAtLeast(1L))
        val sha = digest.digest().joinToString("") { String.format(Locale.US, "%02x", it.toInt() and 0xFF) }
        return LpExtractionResult(part.name, written, sha, warnings)
    }

    data class SuperRepackResult(
        val outputName: String,
        val outputSizeBytes: Long,
        val sparseWrapped: Boolean,
        val partitionsPacked: Int,
        val sha256: String,
        val verifiedOk: Boolean,
        val warnings: List<String>
    )

    /**
     * Reconstructs a modified super.img preserving LibLP geometry, groups, and unmodified logical partitions,
     * replacing any partitions listed in [replacements] while enforcing group maximum_size limits and
     * 4096-byte / logical block alignment, then runs full inspectSuper + SHA-256 verification.
     */
    suspend fun repackSuper(
        originalSuperFile: File,
        replacements: Map<String, File>,
        outputFile: File,
        sparseOutput: Boolean = false,
        tempDir: File,
        onProgress: suspend (bytesWritten: Long, totalExpectedBytes: Long) -> Unit = { _, _ -> }
    ): SuperRepackResult {
        val origReport = inspectSuper(originalSuperFile)
        if (!origReport.valid) {
            throw IOException("Cannot repack invalid super.img: ${origReport.warnings.joinToString(" ")}")
        }
        val unknownTargets = replacements.keys - origReport.partitions.map { it.name }.toSet()
        if (unknownTargets.isNotEmpty()) {
            throw IOException("Unknown target partition(s) not present in super.img: ${unknownTargets.joinToString(", ")}")
        }

        // Read original block_device(s) or synthesize from super length
        var devSize = originalSuperFile.length()
        var alignmentBytes = 1048576L
        var alignmentOffset = 0L
        var devName = "super"
        RandomAccessFile(originalSuperFile, "r").use { raf ->
            val candidateHdrOffsets = if (origReport.geometryOffset == 4096L) listOf(12288L, 8192L) else listOf(4096L, 8192L)
            val hdrOff = candidateHdrOffsets.firstOrNull { off ->
                off + 128L <= raf.length() && readMagicLe(raf, off) == LP_METADATA_HEADER_MAGIC
            }
            if (hdrOff != null) {
                val hBuf = ByteArray(256)
                raf.seek(hdrOff)
                raf.readFully(hBuf)
                val hSz = ByteReader.u32Le(hBuf, 8)
                val tSz = ByteReader.u32Le(hBuf, 44)
                val bdDesc = readTableDescriptor(hBuf, 116)
                if (bdDesc.count > 0 && bdDesc.entrySize >= 64 && hdrOff + hSz + bdDesc.offset + 64L <= raf.length() && tSz <= 16L * 1024L * 1024L) {
                    val bd = ByteArray(64)
                    raf.seek(hdrOff + hSz + bdDesc.offset)
                    raf.readFully(bd)
                    val a = ByteReader.u32Le(bd, 8)
                    val ao = ByteReader.u32Le(bd, 12)
                    val sz = ByteReader.u64Le(bd, 16)
                    val nm = ByteReader.asciiZ(bd, 24, 36)
                    if (a > 0L) alignmentBytes = a
                    alignmentOffset = ao
                    if (sz > 0L) devSize = sz
                    if (nm.isNotBlank()) devName = nm
                }
            }
        }

        val logBlockSize = origReport.logicalBlockSize.coerceAtLeast(4096L)
        val alignSectors = maxOf(logBlockSize, alignmentBytes) / SECTOR_SIZE
        val metaMax = origReport.metadataMaxSize.coerceAtLeast(65536L)
        val slotCount = origReport.metadataSlotCount.coerceIn(1L, 4L)
        val metaAreaStart = if (origReport.geometryOffset == 4096L) 4096L else 0L
        val metaReservedBytes = metaAreaStart + 8192L + (metaMax * slotCount)
        val firstDataSector = alignUp((metaReservedBytes + SECTOR_SIZE - 1L) / SECTOR_SIZE, alignSectors.coerceAtLeast(8L))

        // Validate group quotas and prepare linear layout
        val groupUsage = mutableMapOf<Int, Long>()
        for (p in origReport.partitions) {
            val repFile = replacements[p.name]
            val pBytes = if (repFile != null) alignUp(repFile.length(), SECTOR_SIZE) else p.sizeBytes
            if (pBytes < 0L) throw IOException("Negative size for ${p.name}.")
            groupUsage[p.groupIndex] = (groupUsage[p.groupIndex] ?: 0L) + pBytes
        }
        origReport.groups.forEachIndexed { idx, grp ->
            val used = groupUsage[idx] ?: 0L
            if (grp.maximumSize > 0L && used > grp.maximumSize) {
                throw IOException(
                    "Group \"${grp.name}\" overflow: ${Formatters.formatBytes(used)} exceeds group maximum ${Formatters.formatBytes(grp.maximumSize)}."
                )
            }
        }

        var cursorSector = firstDataSector
        val newPartitions = mutableListOf<LpPartitionInfo>()
        val newExtents = mutableListOf<LpExtentInfo>()
        for (p in origReport.partitions) {
            val repFile = replacements[p.name]
            val pBytes = if (repFile != null) alignUp(repFile.length(), SECTOR_SIZE) else p.sizeBytes
            val sectors = (pBytes / SECTOR_SIZE).coerceAtLeast(0L)
            val firstExtIdx = newExtents.size
            val numExt = if (sectors > 0L) 1 else 0
            if (sectors > 0L) {
                cursorSector = alignUp(cursorSector, maxOf(8L, logBlockSize / SECTOR_SIZE))
                newExtents += LpExtentInfo(
                    numSectors = sectors,
                    targetType = LP_TARGET_TYPE_LINEAR,
                    targetData = cursorSector,
                    targetSource = 0L
                )
                cursorSector += sectors
            }
            newPartitions += p.copy(
                firstExtentIndex = firstExtIdx,
                numExtents = numExt,
                totalSectors = sectors,
                sizeBytes = sectors * SECTOR_SIZE,
                extents = if (numExt == 1) listOf(newExtents.last()) else emptyList()
            )
        }

        val requiredTotalBytes = alignUp(cursorSector * SECTOR_SIZE, logBlockSize)
        val finalRawBytes = maxOf(devSize, requiredTotalBytes)
        if (devSize > 0L && requiredTotalBytes > devSize) {
            // Grow super partition size in block_device record cleanly and warn user
        }
        val warnings = mutableListOf<String>()
        if (devSize in 1L until requiredTotalBytes) {
            warnings += "Expanded super size from ${Formatters.formatBytes(devSize)} to ${Formatters.formatBytes(finalRawBytes)} to fit modified partition payloads."
        }

        val rawTarget = if (sparseOutput) {
            File.createTempFile("super_raw_repack_", ".img", tempDir)
        } else {
            outputFile.parentFile?.mkdirs()
            outputFile
        }

        try {
            val totalWriteBytes = newPartitions.sumOf { it.sizeBytes }.coerceAtLeast(1L)
            var writtenProgress = 0L
            val buf = ByteArray(64 * 1024)

            RandomAccessFile(originalSuperFile, "r").use { origRaf ->
                RandomAccessFile(rawTarget, "rw").use { dstRaf ->
                    dstRaf.setLength(finalRawBytes)

                    // 1. Copy / write every partition payload at its new aligned extent sector
                    for ((idx, origPart) in origReport.partitions.withIndex()) {
                        val newPart = newPartitions[idx]
                        if (newPart.extents.isEmpty()) continue
                        val targetByteOffset = newPart.extents.first().targetData * SECTOR_SIZE
                        dstRaf.seek(targetByteOffset)

                        val repFile = replacements[origPart.name]
                        if (repFile != null) {
                            repFile.inputStream().buffered(128 * 1024).use { inp ->
                                var left = repFile.length()
                                while (left > 0L) {
                                    currentCoroutineContext().ensureActive()
                                    val r = inp.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                                    if (r <= 0) break
                                    dstRaf.write(buf, 0, r)
                                    left -= r
                                    writtenProgress += r
                                    if (writtenProgress % (512 * 1024L) < r) {
                                        onProgress(writtenProgress, totalWriteBytes)
                                    }
                                }
                            }
                            var padRem = newPart.sizeBytes - repFile.length()
                            if (padRem > 0L) {
                                val zeros = ByteArray(minOf(padRem, 64L * 1024L).toInt())
                                while (padRem > 0L) {
                                    currentCoroutineContext().ensureActive()
                                    val c = minOf(padRem, zeros.size.toLong()).toInt()
                                    dstRaf.write(zeros, 0, c)
                                    padRem -= c
                                }
                            }
                        } else {
                            // Stream unmodified partition from original super.img extents
                            var zeroBuf: ByteArray? = null
                            for (ext in origPart.extents) {
                                currentCoroutineContext().ensureActive()
                                val extBytes = ext.numSectors * SECTOR_SIZE
                                when (ext.targetType) {
                                    LP_TARGET_TYPE_LINEAR -> {
                                        origRaf.seek(ext.targetData * SECTOR_SIZE)
                                        var rem = extBytes
                                        while (rem > 0L) {
                                            currentCoroutineContext().ensureActive()
                                            val r = origRaf.read(buf, 0, minOf(buf.size.toLong(), rem).toInt())
                                            if (r <= 0) break
                                            dstRaf.write(buf, 0, r)
                                            rem -= r
                                            writtenProgress += r
                                            if (writtenProgress % (512 * 1024L) < r) {
                                                onProgress(writtenProgress, totalWriteBytes)
                                            }
                                        }
                                    }
                                    LP_TARGET_TYPE_ZERO -> {
                                        val zeros = zeroBuf ?: ByteArray(64 * 1024).also { zeroBuf = it }
                                        var rem = extBytes
                                        while (rem > 0L) {
                                            val c = minOf(rem, zeros.size.toLong()).toInt()
                                            dstRaf.write(zeros, 0, c)
                                            rem -= c
                                            writtenProgress += c
                                        }
                                    }
                                    else -> {
                                        warnings += "Non-linear extent type ${ext.targetType} in ${origPart.name} zero-filled."
                                        val zeros = zeroBuf ?: ByteArray(64 * 1024).also { zeroBuf = it }
                                        var rem = extBytes
                                        while (rem > 0L) {
                                            val c = minOf(rem, zeros.size.toLong()).toInt()
                                            dstRaf.write(zeros, 0, c)
                                            rem -= c
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // 2. Serialize LibLP Tables (partitions 52B, extents 24B, groups 48B, block_devices 64B)
                    val partTableOff = 0
                    val extTableOff = newPartitions.size * 52
                    val grpTableOff = extTableOff + newExtents.size * 24
                    val bdTableOff = grpTableOff + origReport.groups.size * 48
                    val tablesSize = bdTableOff + 64
                    val tables = ByteArray(tablesSize)
                    val tBb = java.nio.ByteBuffer.wrap(tables).order(java.nio.ByteOrder.LITTLE_ENDIAN)

                    newPartitions.forEachIndexed { idx, p ->
                        val o = partTableOff + idx * 52
                        val nb = p.name.toByteArray(Charsets.UTF_8)
                        System.arraycopy(nb, 0, tables, o, minOf(35, nb.size))
                        tBb.putInt(o + 36, p.attributes.toInt())
                        tBb.putInt(o + 40, p.firstExtentIndex)
                        tBb.putInt(o + 44, p.numExtents)
                        tBb.putInt(o + 48, p.groupIndex)
                    }
                    newExtents.forEachIndexed { idx, e ->
                        val o = extTableOff + idx * 24
                        tBb.putLong(o + 0, e.numSectors)
                        tBb.putInt(o + 8, e.targetType)
                        tBb.putLong(o + 12, e.targetData)
                        tBb.putInt(o + 20, e.targetSource.toInt())
                    }
                    origReport.groups.forEachIndexed { idx, g ->
                        val o = grpTableOff + idx * 48
                        val gb = g.name.toByteArray(Charsets.UTF_8)
                        System.arraycopy(gb, 0, tables, o, minOf(35, gb.size))
                        tBb.putInt(o + 36, g.flags.toInt())
                        tBb.putLong(o + 40, g.maximumSize)
                    }
                    tBb.putLong(bdTableOff + 0, firstDataSector)
                    tBb.putInt(bdTableOff + 8, alignmentBytes.toInt())
                    tBb.putInt(bdTableOff + 12, alignmentOffset.toInt())
                    tBb.putLong(bdTableOff + 16, finalRawBytes)
                    val db = devName.toByteArray(Charsets.UTF_8)
                    System.arraycopy(db, 0, tables, bdTableOff + 24, minOf(35, db.size))

                    // 3. Serialize LpMetadataHeader (256 B) with SHA-256 checksums
                    val hdrBytes = ByteArray(256)
                    val hBb = java.nio.ByteBuffer.wrap(hdrBytes).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                    hBb.putInt(0, LP_METADATA_HEADER_MAGIC.toInt())
                    hBb.putShort(4, 10)
                    hBb.putShort(6, 0)
                    hBb.putInt(8, 256)
                    hBb.putInt(44, tablesSize)
                    val tablesSha = MessageDigest.getInstance("SHA-256").digest(tables)
                    System.arraycopy(tablesSha, 0, hdrBytes, 48, 32)
                    // Descriptors: partitions(80), extents(92), groups(104), block_devices(116)
                    hBb.putInt(80, partTableOff); hBb.putInt(84, newPartitions.size); hBb.putInt(88, 52)
                    hBb.putInt(92, extTableOff); hBb.putInt(96, newExtents.size); hBb.putInt(100, 24)
                    hBb.putInt(104, grpTableOff); hBb.putInt(108, origReport.groups.size); hBb.putInt(112, 48)
                    hBb.putInt(116, bdTableOff); hBb.putInt(120, 1); hBb.putInt(124, 64)
                    val hdrSha = MessageDigest.getInstance("SHA-256").digest(hdrBytes)
                    System.arraycopy(hdrSha, 0, hdrBytes, 12, 32)

                    // 4. Serialize LpMetadataGeometry (52 B) + backup
                    val geoBytes = ByteArray(52)
                    val gBb = java.nio.ByteBuffer.wrap(geoBytes).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                    gBb.putInt(0, LP_METADATA_GEOMETRY_MAGIC.toInt())
                    gBb.putInt(4, 52)
                    gBb.putInt(40, metaMax.toInt())
                    gBb.putInt(44, slotCount.toInt())
                    gBb.putInt(48, logBlockSize.toInt())
                    val geoSha = MessageDigest.getInstance("SHA-256").digest(geoBytes)
                    System.arraycopy(geoSha, 0, geoBytes, 8, 32)

                    dstRaf.seek(metaAreaStart)
                    dstRaf.write(geoBytes)
                    dstRaf.seek(metaAreaStart + 4096L)
                    dstRaf.write(geoBytes)

                    // Write all metadata slots
                    val slotsStart = metaAreaStart + 8192L
                    for (s in 0 until slotCount.toInt()) {
                        val sOff = slotsStart + s.toLong() * metaMax
                        dstRaf.seek(sOff)
                        dstRaf.write(hdrBytes)
                        dstRaf.write(tables)
                    }
                }
            }

            // Self-verify reconstructed raw super.img BEFORE optional sparse wrapping!
            val verify = inspectSuper(rawTarget)
            val verifyOk = verify.valid && verify.partitions.size == newPartitions.size
            if (!verifyOk) {
                throw IOException("Super.img self-verification failed after rebuild: ${verify.warnings.joinToString(" ")}")
            }

            val finalSha: String
            val outSize: Long
            if (sparseOutput) {
                outputFile.parentFile?.mkdirs()
                val sr = outputFile.outputStream().use { out ->
                    ImageForgeEngine.rawToSparse(rawTarget, out, tempDir, logBlockSize.toInt())
                }
                finalSha = sr.sha256
                outSize = outputFile.length()
            } else {
                finalSha = outputFile.inputStream().use { Sha256Hasher.compute(it) }
                outSize = outputFile.length()
            }
            onProgress(totalWriteBytes, totalWriteBytes)
            return SuperRepackResult(
                outputName = outputFile.name,
                outputSizeBytes = outSize,
                sparseWrapped = sparseOutput,
                partitionsPacked = newPartitions.size,
                sha256 = finalSha,
                verifiedOk = verifyOk,
                warnings = warnings + verify.warnings
            )
        } finally {
            if (sparseOutput && rawTarget.exists()) rawTarget.delete()
        }
    }

    private fun alignUp(value: Long, alignment: Long): Long {
        if (alignment <= 0L) return value
        val rem = value % alignment
        return if (rem == 0L) value else value + (alignment - rem)
    }

    private data class TableDesc(val offset: Int, val count: Int, val entrySize: Int)

    private fun readTableDescriptor(hdr: ByteArray, pos: Int): TableDesc = TableDesc(
        offset = ByteReader.u32Le(hdr, pos).toInt(),
        count = ByteReader.u32Le(hdr, pos + 4).toInt(),
        entrySize = ByteReader.u32Le(hdr, pos + 8).toInt()
    )

    private fun readMagicLe(raf: RandomAccessFile, offset: Long): Long {
        raf.seek(offset)
        val b = ByteArray(4)
        raf.readFully(b)
        return ByteReader.u32Le(b, 0)
    }

    private fun invalid(reason: String) = SuperImageReport(
        valid = false, geometryOffset = 0L, metadataMaxSize = 0L, metadataSlotCount = 0L,
        logicalBlockSize = 0L, majorVersion = 0, minorVersion = 0, groups = emptyList(),
        partitions = emptyList(), warnings = listOf(reason)
    )
}
