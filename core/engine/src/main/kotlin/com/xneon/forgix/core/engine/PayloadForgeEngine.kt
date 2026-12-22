package com.xneon.forgix.core.engine

import com.xneon.forgix.core.model.PayloadExtent
import com.xneon.forgix.core.model.PayloadExtractResult
import com.xneon.forgix.core.model.PayloadManifestReport
import com.xneon.forgix.core.model.PayloadOpType
import com.xneon.forgix.core.model.PayloadOperationInfo
import com.xneon.forgix.core.model.PayloadPartitionInfo
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream
import org.apache.commons.compress.compressors.zstandard.ZstdCompressorInputStream
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.Locale

/**
 * Pure-Kotlin Android OTA payload.bin (CrAU) manifest protobuf decoder and partition extractor.
 * Supports full-OTA operations: REPLACE, REPLACE_BZ, REPLACE_XZ, REPLACE_ZSTD, ZERO, DISCARD.
 * Honestly flags delta operations (SOURCE_COPY, BSDIFF, BROTLI_BSDIFF, PUFFDIFF, ZUCCHINI, etc.).
 */
object PayloadForgeEngine {

    private const val MAX_MANIFEST_BYTES = 32 * 1024 * 1024 // 32 MiB safety cap

    fun inspectPayload(file: File): PayloadManifestReport {
        val len = file.length()
        if (len < 24L) return invalid("File too small (< 24 bytes) for CrAU payload header.")

        RandomAccessFile(file, "r").use { raf ->
            val hdr = ByteArray(24)
            raf.readFully(hdr)
            if (!ByteReader.matchesAscii(hdr, 0, "CrAU")) {
                return invalid("Invalid magic (expected \"CrAU\").")
            }
            val version = ByteReader.u64Be(hdr, 4)
            val manifestSize = ByteReader.u64Be(hdr, 12)
            val sigSize = if (version >= 2L) ByteReader.u32Be(hdr, 20) else 0L
            val headerEnd = if (version >= 2L) 24L else 20L

            if (manifestSize <= 0L || manifestSize > MAX_MANIFEST_BYTES) {
                return invalid("Manifest size ($manifestSize B) exceeds safety limit ($MAX_MANIFEST_BYTES B).")
            }
            val dataOffset = headerEnd + manifestSize + sigSize
            if (headerEnd + manifestSize > len) {
                return invalid("Declared manifest extends beyond file size ($len B).")
            }

            val manifestBytes = ByteArray(manifestSize.toInt())
            raf.seek(headerEnd)
            raf.readFully(manifestBytes)

            val parsed = parseDeltaArchiveManifest(manifestBytes)
            val warnings = parsed.warnings.toMutableList()
            if (dataOffset > len) warnings += "Data section offset ($dataOffset) exceeds file size ($len)."

            return PayloadManifestReport(
                valid = true,
                fileFormatVersion = version,
                manifestSize = manifestSize,
                metadataSignatureSize = sigSize,
                dataSectionOffset = dataOffset,
                blockSize = parsed.blockSize,
                minorVersion = parsed.minorVersion,
                maxTimestamp = parsed.maxTimestamp,
                dynamicGroups = parsed.dynamicGroups,
                partitions = parsed.partitions,
                warnings = warnings
            )
        }
    }

    suspend fun extractPartition(
        payloadFile: File,
        partitionName: String,
        outputFile: File,
        sourcePartitionFile: File? = null,
        onProgress: suspend (bytesWritten: Long, totalExpectedBytes: Long) -> Unit = { _, _ -> }
    ): PayloadExtractResult {
        val report = inspectPayload(payloadFile)
        if (!report.valid) throw IOException(report.warnings.joinToString(" "))
        val part = report.partitions.firstOrNull { it.name == partitionName }
            ?: throw IOException("Partition \"$partitionName\" not found in payload manifest.")
        val blockSize = report.blockSize.coerceAtLeast(4096L)
        val warnings = mutableListOf<String>()
        var skippedUnsupported = 0

        if (!part.fullySupportedForExtract) {
            val hasOnlySourceCopyGap = part.operations.any { !it.type.supportedForExtract } &&
                part.operations.all { it.type.supportedForExtract || it.type == PayloadOpType.SOURCE_COPY }
            if (hasOnlySourceCopyGap && sourcePartitionFile != null) {
                warnings += "Reconstructing ${part.name} using supplied base partition (${sourcePartitionFile.name}) for SOURCE_COPY blocks."
            } else {
                warnings += "Partition contains incremental op(s): ${part.unsupportedOpsSummary}. Resulting image will be incomplete without matching base partition / native delta decoders."
            }
        }

        val outParent = outputFile.parentFile
        outParent?.mkdirs()

        var maxEndWritten = 0L
        val zeroBuf = ByteArray(64 * 1024)
        val copyBuf = ByteArray(maxOf(64 * 1024, blockSize.toInt()))

        val srcBaseRaf = sourcePartitionFile?.let { RandomAccessFile(it, "r") }
        try {
            RandomAccessFile(payloadFile, "r").use { srcRaf ->
                RandomAccessFile(outputFile, "rw").use { dstRaf ->
                    dstRaf.setLength(0L)
                    if (part.sizeBytes > 0L) dstRaf.setLength(part.sizeBytes)

                    for (op in part.operations) {
                        currentCoroutineContext().ensureActive()
                        if (op.type == PayloadOpType.SOURCE_COPY) {
                            if (srcBaseRaf == null) {
                                skippedUnsupported++
                                continue
                            }
                            val srcQueue = ArrayDeque<Pair<Long, Long>>()
                            op.srcExtents.forEach { srcQueue.addLast(it.startBlock to it.numBlocks) }
                            var curSrcBlk = -1L
                            var curSrcRem = 0L
                            val maxBatchBlocks = maxOf(1L, (copyBuf.size.toLong() / blockSize))
                            for (dstExt in op.dstExtents) {
                                currentCoroutineContext().ensureActive()
                                dstRaf.seek(dstExt.startBlock * blockSize)
                                var dstRem = dstExt.numBlocks
                                while (dstRem > 0L) {
                                    if (curSrcRem <= 0L) {
                                        if (srcQueue.isEmpty()) throw IOException("SOURCE_COPY source extents exhausted before destination.")
                                        val next = srcQueue.removeFirst()
                                        curSrcBlk = next.first
                                        curSrcRem = next.second
                                    }
                                    val batchBlocks = minOf(dstRem, curSrcRem, maxBatchBlocks)
                                    val batchBytes = (batchBlocks * blockSize).toInt()
                                    val srcByteOff = curSrcBlk * blockSize
                                    if (srcByteOff + batchBytes > srcBaseRaf.length()) {
                                        throw IOException("SOURCE_COPY offset $srcByteOff exceeds supplied source partition size.")
                                    }
                                    srcBaseRaf.seek(srcByteOff)
                                    srcBaseRaf.readFully(copyBuf, 0, batchBytes)
                                    dstRaf.write(copyBuf, 0, batchBytes)
                                    curSrcBlk += batchBlocks
                                    curSrcRem -= batchBlocks
                                    dstRem -= batchBlocks
                                }
                                maxEndWritten = maxOf(maxEndWritten, (dstExt.startBlock + dstExt.numBlocks) * blockSize)
                                onProgress(maxEndWritten, part.sizeBytes.coerceAtLeast(1L))
                            }
                            continue
                        }
                        if (!op.type.supportedForExtract) {
                            skippedUnsupported++
                            continue
                        }

                        when (op.type) {
                        PayloadOpType.ZERO, PayloadOpType.DISCARD -> {
                            for (ext in op.dstExtents) {
                                currentCoroutineContext().ensureActive()
                                val offset = ext.startBlock * blockSize
                                var rem = ext.numBlocks * blockSize
                                dstRaf.seek(offset)
                                while (rem > 0L) {
                                    val n = minOf(rem, zeroBuf.size.toLong()).toInt()
                                    dstRaf.write(zeroBuf, 0, n)
                                    rem -= n
                                }
                                maxEndWritten = maxOf(maxEndWritten, offset + ext.numBlocks * blockSize)
                            }
                        }

                        PayloadOpType.REPLACE,
                        PayloadOpType.REPLACE_BZ,
                        PayloadOpType.REPLACE_XZ,
                        PayloadOpType.REPLACE_ZSTD -> {
                            val absOffset = report.dataSectionOffset + op.dataOffset
                            if (absOffset < 0L || absOffset + op.dataLength > payloadFile.length()) {
                                throw IOException("Operation data extends beyond payload.bin bounds.")
                            }
                            val slice = java.io.BufferedInputStream(RafBoundedStream(srcRaf, absOffset, op.dataLength), 64 * 1024)
                            val decoded: InputStream = when (op.type) {
                                PayloadOpType.REPLACE -> slice
                                PayloadOpType.REPLACE_BZ -> BZip2CompressorInputStream(slice)
                                PayloadOpType.REPLACE_XZ -> XZCompressorInputStream(slice)
                                PayloadOpType.REPLACE_ZSTD -> ZstdCompressorInputStream(slice)
                                else -> slice
                            }
                            decoded.use { stream ->
                                for (ext in op.dstExtents) {
                                    currentCoroutineContext().ensureActive()
                                    val extStart = ext.startBlock * blockSize
                                    var extRem = ext.numBlocks * blockSize
                                    dstRaf.seek(extStart)
                                    while (extRem > 0L) {
                                        currentCoroutineContext().ensureActive()
                                        val want = minOf(extRem, copyBuf.size.toLong()).toInt()
                                        val n = stream.read(copyBuf, 0, want)
                                        if (n <= 0) break
                                        dstRaf.write(copyBuf, 0, n)
                                        extRem -= n
                                    }
                                    val writtenHere = extStart + (ext.numBlocks * blockSize - extRem)
                                    maxEndWritten = maxOf(maxEndWritten, writtenHere)
                                    onProgress(maxEndWritten, part.sizeBytes.coerceAtLeast(1L))
                                }
                            }
                        }

                        else -> skippedUnsupported++
                    }
                }
            }
        }
        } finally {
            srcBaseRaf?.close()
        }

        val finalSize = if (part.sizeBytes > 0L) part.sizeBytes else maxEndWritten
        val digest = MessageDigest.getInstance("SHA-256")
        outputFile.inputStream().buffered(128 * 1024).use { input ->
            val buf = ByteArray(128 * 1024)
            while (true) {
                currentCoroutineContext().ensureActive()
                val n = input.read(buf)
                if (n <= 0) break
                digest.update(buf, 0, n)
            }
        }
        val actualSha = ByteReader.toHexLower(digest.digest())
        val expected = part.expectedSha256Hex?.lowercase(Locale.US)
        val matched = expected?.let { it == actualSha }
        if (matched == false) {
            warnings += "SHA-256 mismatch against manifest (expected ${expected.take(12)}…, got ${actualSha.take(12)}…)."
        }

        return PayloadExtractResult(
            partitionName = part.name,
            bytesWritten = finalSize,
            actualSha256 = actualSha,
            expectedSha256 = expected,
            hashMatched = matched,
            skippedUnsupportedOps = skippedUnsupported,
            warnings = warnings
        )
    }

    // Minimal fuzz-safe protobuf wire decoder for AOSP DeltaArchiveManifest.
    private data class ParsedManifest(
        val blockSize: Long,
        val minorVersion: Long,
        val maxTimestamp: Long,
        val dynamicGroups: List<String>,
        val partitions: List<PayloadPartitionInfo>,
        val warnings: List<String>
    )

    private fun parseDeltaArchiveManifest(data: ByteArray): ParsedManifest {
        val reader = ProtoReader(data)
        var blockSize = 4096L
        var minorVersion = 0L
        var maxTimestamp = 0L
        val groups = mutableListOf<String>()
        val partitions = mutableListOf<PayloadPartitionInfo>()
        val warnings = mutableListOf<String>()

        while (!reader.isDone()) {
            val tag = reader.readVarint()
            val fieldNum = (tag ushr 3).toInt()
            val wireType = (tag and 7L).toInt()
            when (fieldNum) {
                3 -> blockSize = reader.readVarint()
                12 -> minorVersion = reader.readVarint()
                13 -> partitions += parsePartitionUpdate(reader.readBytes())
                14 -> maxTimestamp = reader.readVarint()
                15 -> groups += parseDynamicGroups(reader.readBytes())
                else -> reader.skip(wireType)
            }
        }
        return ParsedManifest(blockSize, minorVersion, maxTimestamp, groups, partitions, warnings)
    }

    private fun parseDynamicGroups(data: ByteArray): List<String> {
        val r = ProtoReader(data)
        val names = mutableListOf<String>()
        while (!r.isDone()) {
            val tag = r.readVarint()
            val field = (tag ushr 3).toInt()
            val wire = (tag and 7L).toInt()
            if (field == 1 && wire == 2) {
                val gr = ProtoReader(r.readBytes())
                while (!gr.isDone()) {
                    val gt = gr.readVarint()
                    val gf = (gt ushr 3).toInt()
                    val gw = (gt and 7L).toInt()
                    if (gf == 1 && gw == 2) names += gr.readString() else gr.skip(gw)
                }
            } else {
                r.skip(wire)
            }
        }
        return names
    }

    private fun parsePartitionUpdate(data: ByteArray): PayloadPartitionInfo {
        val r = ProtoReader(data)
        var name = ""
        var oldSize: Long? = null
        var oldHashHex: String? = null
        var newSize = 0L
        var newHashHex: String? = null
        val ops = mutableListOf<PayloadOperationInfo>()

        while (!r.isDone()) {
            val tag = r.readVarint()
            val field = (tag ushr 3).toInt()
            val wire = (tag and 7L).toInt()
            when (field) {
                1 -> name = r.readString()
                6 -> {
                    val info = parsePartitionInfo(r.readBytes())
                    oldSize = info.first
                    oldHashHex = info.second
                }
                7 -> {
                    val info = parsePartitionInfo(r.readBytes())
                    newSize = info.first
                    newHashHex = info.second
                }
                8 -> ops += parseInstallOperation(r.readBytes())
                else -> r.skip(wire)
            }
        }

        val unsupported = ops.filter { !it.type.supportedForExtract }.map { it.type.label }.distinct()
        val hasSourceCopy = ops.any { it.type == PayloadOpType.SOURCE_COPY }
        return PayloadPartitionInfo(
            name = name.ifBlank { "<unnamed>" },
            sizeBytes = newSize,
            expectedSha256Hex = newHashHex,
            operations = ops,
            fullySupportedForExtract = unsupported.isEmpty(),
            unsupportedOpsSummary = unsupported.takeIf { it.isNotEmpty() }?.joinToString(", "),
            oldSizeBytes = oldSize,
            oldSha256Hex = oldHashHex,
            supportsWithSourceCopy = hasSourceCopy && ops.all { it.type.supportedForExtract || it.type == PayloadOpType.SOURCE_COPY }
        )
    }

    private fun parsePartitionInfo(data: ByteArray): Pair<Long, String?> {
        val r = ProtoReader(data)
        var size = 0L
        var hash: String? = null
        while (!r.isDone()) {
            val tag = r.readVarint()
            val field = (tag ushr 3).toInt()
            val wire = (tag and 7L).toInt()
            when (field) {
                1 -> size = r.readVarint()
                2 -> hash = r.readBytes().joinToString("") { String.format(Locale.US, "%02x", it.toInt() and 0xFF) }
                else -> r.skip(wire)
            }
        }
        return size to hash
    }

    private fun parseInstallOperation(data: ByteArray): PayloadOperationInfo {
        val r = ProtoReader(data)
        var typeCode = -1
        var dataOffset = 0L
        var dataLength = 0L
        val srcExtents = mutableListOf<PayloadExtent>()
        val dstExtents = mutableListOf<PayloadExtent>()
        while (!r.isDone()) {
            val tag = r.readVarint()
            val field = (tag ushr 3).toInt()
            val wire = (tag and 7L).toInt()
            when (field) {
                1 -> typeCode = r.readVarint().toInt()
                2 -> dataOffset = r.readVarint()
                3 -> dataLength = r.readVarint()
                4 -> srcExtents += parseExtent(r.readBytes())
                6 -> dstExtents += parseExtent(r.readBytes())
                else -> r.skip(wire)
            }
        }
        return PayloadOperationInfo(PayloadOpType.fromCode(typeCode), dataOffset, dataLength, dstExtents, srcExtents)
    }

    fun comparePayloads(
        sourceName: String,
        source: PayloadManifestReport,
        targetName: String,
        target: PayloadManifestReport
    ): String = buildString {
        appendLine("# PayloadForge Manifest Comparison")
        appendLine("- **Source**: $sourceName (v${source.fileFormatVersion}, minor=${source.minorVersion}, maxTimestamp=${source.maxTimestamp})")
        appendLine("- **Target**: $targetName (v${target.fileFormatVersion}, minor=${target.minorVersion}, maxTimestamp=${target.maxTimestamp})")
        appendLine()
        val srcByName = source.partitions.associateBy { it.name }
        val dstByName = target.partitions.associateBy { it.name }
        val allNames = (srcByName.keys + dstByName.keys).distinct().sorted()
        for (name in allNames) {
            val a = srcByName[name]
            val b = dstByName[name]
            when {
                a == null && b != null -> appendLine("- **ADDED** `$name` (${Formatters.formatBytes(b.sizeBytes)}, ${b.operations.size} ops)")
                a != null && b == null -> appendLine("- **REMOVED** `$name` (was ${Formatters.formatBytes(a.sizeBytes)})")
                a != null && b != null -> {
                    val delta = b.sizeBytes - a.sizeBytes
                    val deltaSign = if (delta >= 0) "+" else ""
                    val hashChanged = a.expectedSha256Hex != b.expectedSha256Hex
                    val status = if (hashChanged) "CHANGED" else "UNCHANGED"
                    appendLine("- **$status** `$name`: ${Formatters.formatBytes(a.sizeBytes)} -> ${Formatters.formatBytes(b.sizeBytes)} (${deltaSign}${delta} B)")
                }
            }
        }
    }

    fun formatManifestReport(fileName: String, report: PayloadManifestReport): String = buildString {
        appendLine("# PayloadForge Manifest Report — $fileName")
        appendLine("- Format Version: v${report.fileFormatVersion}, Minor: ${report.minorVersion}, Block Size: ${report.blockSize} B")
        appendLine("- Dynamic Groups: ${report.dynamicGroups.joinToString(", ").ifBlank { "none" }}")
        appendLine("- Partitions: ${report.partitions.size}")
        appendLine()
        report.partitions.forEach { p ->
            val opsSummary = p.operations.groupingBy { it.type.label }.eachCount().entries.joinToString(", ") { "${it.key}x${it.value}" }
            appendLine("- `${p.name}`: ${Formatters.formatBytes(p.sizeBytes)} | sha256=${p.expectedSha256Hex?.take(16) ?: "n/a"} | ops=[$opsSummary]")
        }
    }

    private fun parseExtent(data: ByteArray): PayloadExtent {
        val r = ProtoReader(data)
        var start = 0L
        var num = 0L
        while (!r.isDone()) {
            val tag = r.readVarint()
            val field = (tag ushr 3).toInt()
            val wire = (tag and 7L).toInt()
            when (field) {
                1 -> start = r.readVarint()
                2 -> num = r.readVarint()
                else -> r.skip(wire)
            }
        }
        return PayloadExtent(start, num)
    }

    private class ProtoReader(private val data: ByteArray) {
        private var pos = 0

        fun isDone(): Boolean = pos >= data.size

        fun readVarint(): Long {
            var shift = 0
            var result = 0L
            while (shift < 64) {
                if (pos >= data.size) throw IOException("Truncated protobuf varint.")
                val b = data[pos++].toInt() and 0xFF
                result = result or ((b and 0x7F).toLong() shl shift)
                if ((b and 0x80) == 0) return result
                shift += 7
            }
            throw IOException("Malformed protobuf varint (> 64 bits).")
        }

        fun readBytes(): ByteArray {
            val len = readVarint().toInt()
            if (len < 0 || pos + len > data.size) throw IOException("Truncated protobuf length-delimited field.")
            val slice = data.copyOfRange(pos, pos + len)
            pos += len
            return slice
        }

        fun readString(): String = readBytes().toString(Charsets.UTF_8)

        fun skip(wireType: Int) {
            when (wireType) {
                0 -> readVarint()
                1 -> {
                    if (pos + 8 > data.size) throw IOException("Truncated 64-bit protobuf field.")
                    pos += 8
                }
                2 -> {
                    val len = readVarint().toInt()
                    if (len < 0 || pos + len > data.size) throw IOException("Truncated protobuf bytes skip.")
                    pos += len
                }
                5 -> {
                    if (pos + 4 > data.size) throw IOException("Truncated 32-bit protobuf field.")
                    pos += 4
                }
                else -> throw IOException("Unsupported protobuf wire type: $wireType")
            }
        }
    }

    private class RafBoundedStream(
        private val raf: RandomAccessFile,
        startOffset: Long,
        private var remaining: Long
    ) : InputStream() {
        init {
            raf.seek(startOffset)
        }

        override fun read(): Int {
            if (remaining <= 0L) return -1
            val b = raf.read()
            if (b != -1) remaining--
            return b
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (remaining <= 0L) return -1
            val want = minOf(len.toLong(), remaining).toInt()
            val n = raf.read(b, off, want)
            if (n > 0) remaining -= n
            return n
        }
    }

    private fun invalid(reason: String) = PayloadManifestReport(
        valid = false, fileFormatVersion = 0L, manifestSize = 0L, metadataSignatureSize = 0L,
        dataSectionOffset = 0L, blockSize = 4096L, minorVersion = 0L, maxTimestamp = 0L,
        dynamicGroups = emptyList(), partitions = emptyList(), warnings = listOf(reason)
    )
}
