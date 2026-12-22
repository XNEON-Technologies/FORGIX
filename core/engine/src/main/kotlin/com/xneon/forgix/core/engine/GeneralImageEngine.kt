package com.xneon.forgix.core.engine

import com.xneon.forgix.core.model.FormatCategory
import com.xneon.forgix.core.model.GeneralImageInspection
import com.xneon.forgix.core.model.GeneralImageKind
import com.xneon.forgix.core.model.HeaderField
import com.xneon.forgix.core.model.ModuleId
import com.xneon.forgix.core.model.SparseChunkType
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile
import java.util.Locale

/**
 * Intelligent dispatcher for the General Image Unpacker & Repacker.
 * Strictly identifies Android Boot Images (and other specialized containers) BEFORE attempting any
 * extraction/repack, preventing wrong-parser corruption and routing directly to the right module.
 */
object GeneralImageEngine {

    const val BOOT_WARNING_MESSAGE =
        "Android Boot Image detected. Do not process this file using General Image Unpacker. Open BootForge for supported boot image operations."

    fun inspectFile(file: File, fileName: String = file.name): GeneralImageInspection {
        val len = file.length()
        val sample = file.inputStream().use { readSample(it, FormatDetector.HEADER_SAMPLE_BYTES) }
        val det = FormatDetector.detectFromSample(sample, fileName, len)

        // 1. CRITICAL: Android Boot / Vendor Boot detection -> BootForge ONLY
        if (det.category == FormatCategory.BOOT_IMAGE ||
            det.formatId.startsWith("android_boot") ||
            det.formatId.startsWith("vendor_boot")
        ) {
            val bootPlan = BootForgeEngine.analyzeFile(file, fileName)
            val versionNote = if (bootPlan.valid) {
                "Detected ${bootPlan.variant} (header v${bootPlan.headerVersion}, page size ${bootPlan.pageSize} B)."
            } else {
                det.displayName
            }
            return GeneralImageInspection(
                fileName = fileName,
                fileSizeBytes = len,
                kind = GeneralImageKind.BOOT_IMAGE,
                formatTitle = bootPlan.variant.takeIf { bootPlan.valid } ?: det.displayName,
                warningBanner = BOOT_WARNING_MESSAGE,
                recommendedModule = ModuleId.BOOTFORGE,
                readOnlyFsDetails = det.headerFields,
                notes = listOf(versionNote, "Your selected file is preserved and can be opened directly in BootForge.")
            )
        }

        // 2. Specialized non-filesystem containers -> clean intelligent routing
        if (det.formatId == "ota_payload") {
            return GeneralImageInspection(
                fileName = fileName,
                fileSizeBytes = len,
                kind = GeneralImageKind.OTA_PAYLOAD,
                formatTitle = det.displayName,
                warningBanner = "Android OTA Payload (CrAU) detected. Open PayloadForge to decode the protobuf manifest and extract partitions.",
                recommendedModule = ModuleId.PAYLOADFORGE,
                readOnlyFsDetails = det.headerFields
            )
        }

        if (det.formatId == "lp_super") {
            return GeneralImageInspection(
                fileName = fileName,
                fileSizeBytes = len,
                kind = GeneralImageKind.SUPER_PARTITION,
                formatTitle = det.displayName,
                warningBanner = "Dynamic Partition image (super.img) detected. Open PartitionForge to inspect and extract logical partitions.",
                recommendedModule = ModuleId.PARTITIONFORGE,
                readOnlyFsDetails = det.headerFields
            )
        }

        if (det.category == FormatCategory.FIRMWARE) {
            return GeneralImageInspection(
                fileName = fileName,
                fileSizeBytes = len,
                kind = GeneralImageKind.FIRMWARE,
                formatTitle = det.displayName,
                warningBanner = "Firmware binary (${det.displayName}) detected. Open FirmwareForge for structural inspection or Hex Viewer.",
                recommendedModule = ModuleId.FIRMWAREFORGE,
                readOnlyFsDetails = det.headerFields
            )
        }

        if (det.category == FormatCategory.ARCHIVE) {
            return GeneralImageInspection(
                fileName = fileName,
                fileSizeBytes = len,
                kind = GeneralImageKind.ARCHIVE,
                formatTitle = det.displayName,
                warningBanner = "Archive container (${det.displayName}) detected. Open ArchiveForge to browse, extract, or repack.",
                recommendedModule = ModuleId.ARCHIVEFORGE,
                readOnlyFsDetails = det.headerFields
            )
        }

        if (det.category == FormatCategory.IMAGE_MEDIA) {
            return GeneralImageInspection(
                fileName = fileName,
                fileSizeBytes = len,
                kind = GeneralImageKind.PICTURE_MEDIA,
                formatTitle = det.displayName,
                warningBanner = null,
                recommendedModule = null,
                readOnlyFsDetails = det.headerFields,
                notes = listOf("Standard picture file — preview and resolution metadata displayed instead of firmware parsing.")
            )
        }

        // 3. Raw EXT2/3/4 filesystem image -> Unpack & Repack supported!
        if (det.formatId == "ext_filesystem") {
            val extReport = ExtImageEngine.inspectExt(file)
            return GeneralImageInspection(
                fileName = fileName,
                fileSizeBytes = len,
                kind = GeneralImageKind.EXT_FILESYSTEM,
                formatTitle = "${extReport.filesystemVariant} Filesystem Image",
                warningBanner = if (extReport.valid) null else extReport.warnings.joinToString(" "),
                recommendedModule = ModuleId.IMAGEFORGE,
                extReport = extReport
            )
        }

        // 4. Android Sparse Image -> Peek initial sparse virtual bytes without full extraction!
        if (det.formatId == "android_sparse") {
            val sparseRep = file.inputStream().use { ImageForgeEngine.inspectSparse(it, len) }
            val peekBytes = peekSparseHeadBytes(file, 8192)
            val innerDet = FormatDetector.detectFromSample(peekBytes, fileName, sparseRep.estimatedRawSizeBytes)
            return when (innerDet.formatId) {
                "ext_filesystem" -> GeneralImageInspection(
                    fileName = fileName,
                    fileSizeBytes = len,
                    kind = GeneralImageKind.SPARSE_EXT_FILESYSTEM,
                    formatTitle = "Sparse-Wrapped ${innerDet.displayName}",
                    warningBanner = null,
                    recommendedModule = ModuleId.IMAGEFORGE,
                    sparseReport = sparseRep,
                    readOnlyFsDetails = sparseRep.chunks.let {
                        det.headerFields + innerDet.headerFields
                    },
                    notes = listOf(
                        "Inner EXT filesystem detected inside Android Sparse v${sparseRep.majorVersion}.${sparseRep.minorVersion} container.",
                        "Unpack will transparently unsparse and extract files + metadata; repack can optionally re-wrap as sparse."
                    )
                )
                "lp_super" -> GeneralImageInspection(
                    fileName = fileName,
                    fileSizeBytes = len,
                    kind = GeneralImageKind.SPARSE_SUPER,
                    formatTitle = "Sparse Dynamic Partition (super.img)",
                    warningBanner = "Sparse super.img detected. Convert Sparse → Raw IMG in ImageForge first, then open the raw image in PartitionForge.",
                    recommendedModule = ModuleId.IMAGEFORGE,
                    sparseReport = sparseRep,
                    readOnlyFsDetails = det.headerFields + innerDet.headerFields
                )
                else -> GeneralImageInspection(
                    fileName = fileName,
                    fileSizeBytes = len,
                    kind = GeneralImageKind.SPARSE_RAW_OTHER,
                    formatTitle = "Android Sparse Image (${innerDet.displayName})",
                    warningBanner = "Sparse image wraps ${innerDet.displayName} (not an unpackable EXT filesystem). Convert Sparse ↔ Raw in ImageForge.",
                    recommendedModule = ModuleId.IMAGEFORGE,
                    sparseReport = sparseRep,
                    readOnlyFsDetails = det.headerFields + listOf(
                        HeaderField("Inner Format", innerDet.displayName)
                    )
                )
            }
        }

        // 5. Read-only / unsupported filesystems (EROFS, F2FS, SquashFS)
        if (det.formatId in setOf("erofs", "f2fs", "squashfs")) {
            return GeneralImageInspection(
                fileName = fileName,
                fileSizeBytes = len,
                kind = GeneralImageKind.READ_ONLY_FS,
                formatTitle = det.displayName,
                warningBanner = "${det.displayName} detected. Inspection is supported, but extraction and repacking for this filesystem are not currently implemented.",
                recommendedModule = null,
                readOnlyFsDetails = det.headerFields,
                notes = listOfNotNull(det.notes)
            )
        }

        // 6. Unknown / Unsupported
        return GeneralImageInspection(
            fileName = fileName,
            fileSizeBytes = len,
            kind = GeneralImageKind.UNSUPPORTED,
            formatTitle = det.displayName,
            warningBanner = "Unsupported image format for General Image Unpacker. Inspect raw bytes in Hex Viewer instead.",
            recommendedModule = null,
            readOnlyFsDetails = det.headerFields,
            notes = listOfNotNull(det.notes)
        )
    }

    /**
     * Reads up to [maxVirtualBytes] starting at virtual offset 0 from an Android Sparse image
     * without materializing the entire raw partition on disk.
     */
    fun peekSparseHeadBytes(sparseFile: File, maxVirtualBytes: Int = 8192): ByteArray {
        if (sparseFile.length() < 28L) return ByteArray(0)
        RandomAccessFile(sparseFile, "r").use { raf ->
            val hdr = ByteArray(28)
            raf.readFully(hdr)
            if (ByteReader.u32Le(hdr, 0) != 0xED26FF3AL) return ByteArray(0)
            val fileHdrSz = ByteReader.u16Le(hdr, 8)
            val chunkHdrSz = ByteReader.u16Le(hdr, 10)
            val blockSize = ByteReader.u32Le(hdr, 12)
            val totalChunks = ByteReader.u32Le(hdr, 20)
            if (blockSize == 0L || fileHdrSz < 28 || chunkHdrSz < 12) return ByteArray(0)

            var pos = fileHdrSz.toLong()
            val out = ByteArrayOutputStream(maxVirtualBytes)
            val cHdr = ByteArray(12)
            for (i in 0 until minOf(totalChunks, 256L).toInt()) {
                if (out.size() >= maxVirtualBytes || pos + chunkHdrSz > sparseFile.length()) break
                raf.seek(pos)
                raf.readFully(cHdr)
                val type = SparseChunkType.fromCode(ByteReader.u16Le(cHdr, 0))
                val chunkBlocks = ByteReader.u32Le(cHdr, 4)
                val totalSz = ByteReader.u32Le(cHdr, 8)
                val dataBytes = (totalSz - chunkHdrSz.toLong()).coerceAtLeast(0L)
                val outBytes = chunkBlocks * blockSize
                val need = (maxVirtualBytes - out.size()).coerceAtLeast(0)
                val takeOut = minOf(need.toLong(), outBytes).toInt()

                when (type) {
                    SparseChunkType.RAW -> {
                        val toRead = minOf(takeOut.toLong(), dataBytes).toInt()
                        if (toRead > 0 && pos + chunkHdrSz + toRead <= sparseFile.length()) {
                            val buf = ByteArray(toRead)
                            raf.seek(pos + chunkHdrSz)
                            raf.readFully(buf)
                            out.write(buf)
                        }
                    }
                    SparseChunkType.FILL -> {
                        if (dataBytes >= 4L && pos + chunkHdrSz + 4 <= sparseFile.length()) {
                            val pat = ByteArray(4)
                            raf.seek(pos + chunkHdrSz)
                            raf.readFully(pat)
                            for (k in 0 until takeOut) out.write(pat[k and 3].toInt())
                        }
                    }
                    SparseChunkType.DONT_CARE -> {
                        val zeros = ByteArray(takeOut)
                        out.write(zeros)
                    }
                    else -> Unit
                }
                pos += totalSz
            }
            return out.toByteArray()
        }
    }

    private fun readSample(stream: InputStream, size: Int): ByteArray {
        val buf = ByteArray(size)
        var total = 0
        while (total < size) {
            val n = stream.read(buf, total, size - total)
            if (n <= 0) break
            total += n
        }
        return if (total == size) buf else buf.copyOf(total)
    }
}
