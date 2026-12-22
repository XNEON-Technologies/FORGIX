package com.xneon.forgix.core.engine

import com.xneon.forgix.core.model.DetectionConfidence
import com.xneon.forgix.core.model.FormatCategory
import com.xneon.forgix.core.model.FormatDetectionResult
import com.xneon.forgix.core.model.HeaderField
import com.xneon.forgix.core.model.ModuleId
import java.io.InputStream
import java.util.Locale

/**
 * Streaming magic-byte and structural header detector.
 * Reads at most [HEADER_SAMPLE_BYTES] from any input stream so huge ROM images are never loaded into RAM.
 */
object FormatDetector {

    const val HEADER_SAMPLE_BYTES = 8192

    fun detect(stream: InputStream, fileName: String, fileSizeBytes: Long? = null): FormatDetectionResult {
        val sample = readUpTo(stream, HEADER_SAMPLE_BYTES)
        return detectFromSample(sample, fileName, fileSizeBytes)
    }

    fun detectFromSample(header: ByteArray, fileName: String, fileSizeBytes: Long? = null): FormatDetectionResult {
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.US)
        if (header.isEmpty()) {
            return FormatDetectionResult(
                formatId = "empty",
                displayName = "Empty File (0 bytes)",
                category = FormatCategory.UNKNOWN,
                confidence = DetectionConfidence.FALLBACK,
                summary = "The file contains no readable bytes.",
                suggestedModule = null,
                magicHex = null,
                notes = "Empty files have no header signature to inspect."
            )
        }

        // 1. Android Boot Image ("ANDROID!")
        if (ByteReader.matchesAscii(header, 0, "ANDROID!") && header.size >= 48) {
            return parseAndroidBootImage(header, fileName, fileSizeBytes)
        }

        // 2. Android Vendor Boot Image ("VNDRBOOT")
        if (ByteReader.matchesAscii(header, 0, "VNDRBOOT") && header.size >= 28) {
            return parseVendorBootImage(header, fileSizeBytes)
        }

        // 3. Android Sparse Image (0xED26FF3A LE -> 3A FF 26 ED)
        if (ByteReader.matchesBytes(header, 0, 0x3A, 0xFF, 0x26, 0xED) && header.size >= 28) {
            return parseSparseImage(header, fileSizeBytes)
        }

        // 4. Android OTA Payload ("CrAU")
        if (ByteReader.matchesAscii(header, 0, "CrAU") && header.size >= 20) {
            return parseOtaPayload(header, fileSizeBytes)
        }

        // 5. Android Dynamic Partition Super Metadata (LpMetadataGeometry at offset 4096 or 0)
        if (ByteReader.matchesBytes(header, 4096, 0x67, 0x44, 0x6C, 0x61) && header.size >= 4148) {
            return parseLpGeometry(header, 4096, fileSizeBytes)
        }
        if (ByteReader.matchesBytes(header, 0, 0x67, 0x44, 0x6C, 0x61) && header.size >= 52) {
            return parseLpGeometry(header, 0, fileSizeBytes)
        }

        // 6. Flattened Device Tree (DTB: 0xD00DFEED BE)
        if (ByteReader.matchesBytes(header, 0, 0xD0, 0x0D, 0xFE, 0xED) && header.size >= 28) {
            return parseDtb(header, fileSizeBytes)
        }

        // 7. Android DTBO Table (0xD7B7AB1E BE)
        if (ByteReader.matchesBytes(header, 0, 0xD7, 0xB7, 0xAB, 0x1E) && header.size >= 32) {
            return parseDtbo(header, fileSizeBytes)
        }

        // 8. ELF Executable / Shared Object / MBN v6+ wrapper (7F 45 4C 46)
        if (ByteReader.matchesBytes(header, 0, 0x7F, 0x45, 0x4C, 0x46) && header.size >= 20) {
            return parseElf(header, ext, fileSizeBytes)
        }

        // 9. ZIP / APK / OTA ROM ZIP
        if (ByteReader.matchesBytes(header, 0, 0x50, 0x4B, 0x03, 0x04) ||
            ByteReader.matchesBytes(header, 0, 0x50, 0x4B, 0x05, 0x06) ||
            ByteReader.matchesBytes(header, 0, 0x50, 0x4B, 0x07, 0x08)
        ) {
            val isApk = ext == "apk"
            val label = when {
                isApk -> "Android Package (APK / ZIP)"
                ext == "jar" -> "Java Archive (JAR / ZIP)"
                else -> "ZIP Archive"
            }
            val fields = buildList {
                add(HeaderField("Container", "ZIP"))
                if (header.size >= 6 && ByteReader.matchesBytes(header, 0, 0x50, 0x4B, 0x03, 0x04)) {
                    add(HeaderField("Min Version", "${ByteReader.u16Le(header, 4) / 10}.${ByteReader.u16Le(header, 4) % 10}"))
                }
                fileSizeBytes?.let { add(HeaderField("File Size", Formatters.formatBytes(it))) }
            }
            return FormatDetectionResult(
                formatId = if (isApk) "apk" else "zip",
                displayName = label,
                category = FormatCategory.ARCHIVE,
                confidence = DetectionConfidence.HEADER_MATCH,
                summary = "ZIP container signature verified. Browse, preview, extract, and create ZIPs in ArchiveForge, or run ROM diagnostics in DroidDoctor.",
                suggestedModule = ModuleId.ARCHIVEFORGE,
                magicHex = ByteReader.toHex(header, 0, 4),
                headerFields = fields
            )
        }

        // 10. GZIP (1F 8B)
        if (ByteReader.matchesBytes(header, 0, 0x1F, 0x8B) && header.size >= 10) {
            val method = ByteReader.u8(header, 2)
            val methodLabel = if (method == 8) "DEFLATE" else "Method $method"
            return FormatDetectionResult(
                formatId = "gzip",
                displayName = "GZIP Compressed Stream",
                category = FormatCategory.ARCHIVE,
                confidence = DetectionConfidence.HEADER_MATCH,
                summary = "GZIP stream detected ($methodLabel). Streaming decompression and TAR.GZ browsing are available in ArchiveForge.",
                suggestedModule = ModuleId.ARCHIVEFORGE,
                magicHex = ByteReader.toHex(header, 0, 2),
                headerFields = buildList {
                    add(HeaderField("Compression", methodLabel))
                    add(HeaderField("Flags", String.format(Locale.US, "0x%02X", ByteReader.u8(header, 3))))
                    fileSizeBytes?.let { add(HeaderField("File Size", Formatters.formatBytes(it))) }
                }
            )
        }

        // 11. XZ (FD 37 7A 58 5A 00)
        if (ByteReader.matchesBytes(header, 0, 0xFD, 0x37, 0x7A, 0x58, 0x5A, 0x00)) {
            return FormatDetectionResult(
                formatId = "xz",
                displayName = "XZ Compressed Archive",
                category = FormatCategory.ARCHIVE,
                confidence = DetectionConfidence.HEADER_MATCH,
                summary = "XZ container magic matched. Streaming decompression and TAR.XZ extraction are available in ArchiveForge.",
                suggestedModule = ModuleId.ARCHIVEFORGE,
                magicHex = ByteReader.toHex(header, 0, 6),
                headerFields = fileSizeBytes?.let { listOf(HeaderField("File Size", Formatters.formatBytes(it))) }.orEmpty()
            )
        }

        // 12. 7-Zip (37 7A BC AF 27 1C)
        if (ByteReader.matchesBytes(header, 0, 0x37, 0x7A, 0xBC, 0xAF, 0x27, 0x1C) && header.size >= 8) {
            val major = ByteReader.u8(header, 6)
            val minor = ByteReader.u8(header, 7)
            return FormatDetectionResult(
                formatId = "7z",
                displayName = "7-Zip Archive (v$major.$minor)",
                category = FormatCategory.ARCHIVE,
                confidence = DetectionConfidence.HEADER_MATCH,
                summary = "7z archive signature verified. Entry browsing, preview, and extraction are available in ArchiveForge.",
                suggestedModule = ModuleId.ARCHIVEFORGE,
                magicHex = ByteReader.toHex(header, 0, 6),
                headerFields = buildList {
                    add(HeaderField("Format Version", "$major.$minor"))
                    fileSizeBytes?.let { add(HeaderField("File Size", Formatters.formatBytes(it))) }
                }
            )
        }

        // 13. POSIX TAR ("ustar" at offset 257)
        if (ByteReader.matchesAscii(header, 257, "ustar")) {
            return FormatDetectionResult(
                formatId = "tar",
                displayName = "TAR Archive (POSIX ustar)",
                category = FormatCategory.ARCHIVE,
                confidence = DetectionConfidence.HEADER_MATCH,
                summary = "POSIX ustar header detected at offset 0x101. Browsing, text preview, and extraction are available in ArchiveForge.",
                suggestedModule = ModuleId.ARCHIVEFORGE,
                magicHex = ByteReader.toHex(header, 257, 5),
                headerFields = fileSizeBytes?.let { listOf(HeaderField("File Size", Formatters.formatBytes(it))) }.orEmpty()
            )
        }

        // 14. Zstandard (28 B5 2F FD)
        if (ByteReader.matchesBytes(header, 0, 0x28, 0xB5, 0x2F, 0xFD)) {
            return FormatDetectionResult(
                formatId = "zstd",
                displayName = "Zstandard (zstd) Stream",
                category = FormatCategory.ARCHIVE,
                confidence = DetectionConfidence.HEADER_MATCH,
                summary = "Zstandard frame header detected.",
                suggestedModule = ModuleId.ARCHIVEFORGE,
                magicHex = ByteReader.toHex(header, 0, 4),
                headerFields = fileSizeBytes?.let { listOf(HeaderField("File Size", Formatters.formatBytes(it))) }.orEmpty()
            )
        }

        // 15. LZ4 Frame (04 22 4D 18)
        if (ByteReader.matchesBytes(header, 0, 0x04, 0x22, 0x4D, 0x18)) {
            return FormatDetectionResult(
                formatId = "lz4",
                displayName = "LZ4 Frame Stream",
                category = FormatCategory.ARCHIVE,
                confidence = DetectionConfidence.HEADER_MATCH,
                summary = "LZ4 frame magic matched (commonly used in Android ramdisks and kernel images).",
                suggestedModule = ModuleId.ARCHIVEFORGE,
                magicHex = ByteReader.toHex(header, 0, 4),
                headerFields = fileSizeBytes?.let { listOf(HeaderField("File Size", Formatters.formatBytes(it))) }.orEmpty()
            )
        }

        // 16. BZIP2 ("BZh")
        if (ByteReader.matchesAscii(header, 0, "BZh")) {
            return FormatDetectionResult(
                formatId = "bzip2",
                displayName = "BZIP2 Compressed Stream",
                category = FormatCategory.ARCHIVE,
                confidence = DetectionConfidence.HEADER_MATCH,
                summary = "BZIP2 header matched.",
                suggestedModule = ModuleId.ARCHIVEFORGE,
                magicHex = ByteReader.toHex(header, 0, 3),
                headerFields = fileSizeBytes?.let { listOf(HeaderField("File Size", Formatters.formatBytes(it))) }.orEmpty()
            )
        }

        // 17. Brotli (no fixed magic bytes — strictly report as extension hint!)
        if (ext == "br" || fileName.lowercase(Locale.US).endsWith(".new.dat.br")) {
            return FormatDetectionResult(
                formatId = "brotli_hint",
                displayName = "Possible Brotli Stream (.br)",
                category = FormatCategory.ARCHIVE,
                confidence = DetectionConfidence.EXTENSION_ONLY,
                summary = "Raw Brotli streams have no fixed magic bytes, so this identification is based on file extension only.",
                suggestedModule = if (fileName.lowercase(Locale.US).endsWith(".new.dat.br")) ModuleId.IMAGEFORGE else ModuleId.ARCHIVEFORGE,
                magicHex = ByteReader.toHex(header, 0, minOf(8, header.size)),
                notes = "Decompress raw .br in ArchiveForge or reconstruct *.new.dat.br + *.transfer.list in ImageForge."
            )
        }

        // 17b. Picture / Media formats (PNG, JPEG, WEBP, GIF, BMP)
        detectPictureFormat(header, fileSizeBytes)?.let { return it }

        // 17c. Filesystem Images (EXT2/3/4, EROFS, F2FS, SquashFS, CPIO)
        detectFilesystemFormat(header, fileSizeBytes)?.let { return it }

        // 18. Text / Log / Config detection
        if (looksLikeUtf8Text(header)) {
            val label = when (ext) {
                "prop" -> "Android Properties File"
                "log", "txt" -> "Plain Text / Log File"
                "json" -> "JSON Document"
                "xml" -> "XML Document"
                "sh" -> "Shell Script"
                "md" -> "Markdown Document"
                "rc" -> "Android Init RC Script"
                else -> "UTF-8 Text File"
            }
            return FormatDetectionResult(
                formatId = "text",
                displayName = label,
                category = FormatCategory.TEXT_CONFIG,
                confidence = DetectionConfidence.HEURISTIC,
                summary = "Sample bytes appear to be printable UTF-8 text. Preview is available in Text and Hex tabs.",
                suggestedModule = null,
                magicHex = ByteReader.toHex(header, 0, minOf(8, header.size)),
                headerFields = fileSizeBytes?.let { listOf(HeaderField("File Size", Formatters.formatBytes(it))) }.orEmpty(),
                isTextReadable = true
            )
        }

        // 19. Unknown Binary Fallback
        return FormatDetectionResult(
            formatId = "unknown",
            displayName = "Unrecognized Binary File",
            category = FormatCategory.UNKNOWN,
            confidence = DetectionConfidence.FALLBACK,
            summary = "No supported header signature was matched in the first ${header.size} bytes. You can inspect raw bytes in Hex Viewer or compute SHA-256.",
            suggestedModule = ModuleId.FIRMWAREFORGE,
            magicHex = ByteReader.toHex(header, 0, minOf(8, header.size)),
            headerFields = buildList {
                add(HeaderField("Sample Read", "${header.size} bytes"))
                fileSizeBytes?.let { add(HeaderField("File Size", Formatters.formatBytes(it))) }
            },
            notes = "Unsupported formats are never modified or misinterpreted."
        )
    }

    private fun parseAndroidBootImage(
        header: ByteArray,
        fileName: String,
        fileSizeBytes: Long?
    ): FormatDetectionResult {
        val headerVersion = ByteReader.u32Le(header, 40).toInt()
        val fields = mutableListOf<HeaderField>()
        val lower = fileName.lowercase(Locale.US)
        val roleHint = when {
            "init_boot" in lower -> "init_boot"
            "recovery" in lower -> "recovery"
            else -> "boot"
        }

        fields += HeaderField("Magic", "ANDROID!")
        fields += HeaderField("Header Version", "v$headerVersion")

        if (headerVersion in 0..2) {
            val kernelSize = ByteReader.u32Le(header, 8)
            val ramdiskSize = ByteReader.u32Le(header, 16)
            val secondSize = ByteReader.u32Le(header, 24)
            val pageSize = ByteReader.u32Le(header, 36)
            val osVersionRaw = ByteReader.u32Le(header, 44)
            val boardName = ByteReader.asciiZ(header, 48, 16)
            val cmdline = ByteReader.asciiZ(header, 64, 512)

            fields += HeaderField("Page Size", "$pageSize bytes")
            fields += HeaderField("Kernel Size", Formatters.formatBytes(kernelSize))
            fields += HeaderField("Ramdisk Size", Formatters.formatBytes(ramdiskSize))
            if (secondSize > 0L) fields += HeaderField("Second Stage Size", Formatters.formatBytes(secondSize))
            decodeOsVersion(osVersionRaw)?.let { fields += HeaderField("OS Version / Patch", it) }
            if (boardName.isNotEmpty()) fields += HeaderField("Board Name", boardName)
            if (cmdline.isNotEmpty()) fields += HeaderField("Cmdline", cmdline.take(180))

            if (headerVersion >= 1 && header.size >= 1648) {
                val recoveryDtboSize = ByteReader.u32Le(header, 1632)
                val headerSize = ByteReader.u32Le(header, 1644)
                fields += HeaderField("Header Size", "$headerSize bytes")
                if (recoveryDtboSize > 0L) {
                    fields += HeaderField("Recovery DTBO Size", Formatters.formatBytes(recoveryDtboSize))
                }
            }
            if (headerVersion == 2 && header.size >= 1660) {
                val dtbSize = ByteReader.u32Le(header, 1648)
                fields += HeaderField("DTB Size", Formatters.formatBytes(dtbSize))
            }
        } else if (headerVersion == 3 || headerVersion == 4) {
            val kernelSize = ByteReader.u32Le(header, 8)
            val ramdiskSize = ByteReader.u32Le(header, 12)
            val osVersionRaw = ByteReader.u32Le(header, 16)
            val headerSize = ByteReader.u32Le(header, 20)
            val cmdline = if (header.size >= 48) ByteReader.asciiZ(header, 44, minOf(1536, header.size - 44)) else ""

            fields += HeaderField("Header Size", "$headerSize bytes")
            fields += HeaderField("Kernel Size", Formatters.formatBytes(kernelSize))
            fields += HeaderField("Ramdisk Size", Formatters.formatBytes(ramdiskSize))
            decodeOsVersion(osVersionRaw)?.let { fields += HeaderField("OS Version / Patch", it) }
            if (headerVersion == 4 && header.size >= 1584) {
                val sigSize = ByteReader.u32Le(header, 1580)
                fields += HeaderField("Boot Signature Size", "$sigSize bytes")
            }
            if (cmdline.isNotEmpty()) fields += HeaderField("Cmdline", cmdline.take(180))
        }

        fileSizeBytes?.let { fields += HeaderField("File Size", Formatters.formatBytes(it)) }

        return FormatDetectionResult(
            formatId = "android_boot_v$headerVersion",
            displayName = "Android Boot Image ($roleHint, v$headerVersion)",
            category = FormatCategory.BOOT_IMAGE,
            confidence = DetectionConfidence.HEADER_MATCH,
            summary = "Verified ANDROID! boot header v$headerVersion. Open in BootForge to inspect, unpack components, replace payloads, or repack safely.",
            suggestedModule = ModuleId.BOOTFORGE,
            magicHex = ByteReader.toHex(header, 0, 8),
            headerFields = fields
        )
    }

    private fun parseVendorBootImage(header: ByteArray, fileSizeBytes: Long?): FormatDetectionResult {
        val headerVersion = ByteReader.u32Le(header, 8).toInt()
        val pageSize = ByteReader.u32Le(header, 12)
        val vendorRamdiskSize = ByteReader.u32Le(header, 24)
        val cmdline = if (header.size >= 2076) ByteReader.asciiZ(header, 28, 2048) else ""
        val name = if (header.size >= 2096) ByteReader.asciiZ(header, 2080, 16) else ""
        val headerSize = if (header.size >= 2100) ByteReader.u32Le(header, 2096) else null
        val dtbSize = if (header.size >= 2104) ByteReader.u32Le(header, 2100) else null

        val fields = buildList {
            add(HeaderField("Magic", "VNDRBOOT"))
            add(HeaderField("Header Version", "v$headerVersion"))
            add(HeaderField("Page Size", "$pageSize bytes"))
            add(HeaderField("Vendor Ramdisk Size", Formatters.formatBytes(vendorRamdiskSize)))
            headerSize?.let { add(HeaderField("Header Size", "$it bytes")) }
            dtbSize?.let { add(HeaderField("DTB Size", Formatters.formatBytes(it))) }
            if (name.isNotEmpty()) add(HeaderField("Name", name))
            if (cmdline.isNotEmpty()) add(HeaderField("Cmdline", cmdline.take(180)))
            fileSizeBytes?.let { add(HeaderField("File Size", Formatters.formatBytes(it))) }
        }

        return FormatDetectionResult(
            formatId = "vendor_boot_v$headerVersion",
            displayName = "Android Vendor Boot Image (v$headerVersion)",
            category = FormatCategory.BOOT_IMAGE,
            confidence = DetectionConfidence.HEADER_MATCH,
            summary = "Verified VNDRBOOT header v$headerVersion. Open in BootForge to unpack vendor_ramdisk/DTB/bootconfig and repack.",
            suggestedModule = ModuleId.BOOTFORGE,
            magicHex = ByteReader.toHex(header, 0, 8),
            headerFields = fields
        )
    }

    private fun parseSparseImage(header: ByteArray, fileSizeBytes: Long?): FormatDetectionResult {
        val major = ByteReader.u16Le(header, 4)
        val minor = ByteReader.u16Le(header, 6)
        val fileHdrSz = ByteReader.u16Le(header, 8)
        val chunkHdrSz = ByteReader.u16Le(header, 10)
        val blockSize = ByteReader.u32Le(header, 12)
        val totalBlocks = ByteReader.u32Le(header, 16)
        val totalChunks = ByteReader.u32Le(header, 20)
        val checksum = ByteReader.u32Le(header, 24)
        val unsparsedBytes = blockSize * totalBlocks

        val fields = buildList {
            add(HeaderField("Magic", "0xED26FF3A"))
            add(HeaderField("Sparse Version", "$major.$minor"))
            add(HeaderField("File Header Size", "$fileHdrSz bytes"))
            add(HeaderField("Chunk Header Size", "$chunkHdrSz bytes"))
            add(HeaderField("Block Size", "$blockSize bytes"))
            add(HeaderField("Total Blocks", totalBlocks.toString()))
            add(HeaderField("Total Chunks", totalChunks.toString()))
            add(HeaderField("Estimated Raw Size", Formatters.formatBytes(unsparsedBytes)))
            add(HeaderField("Header Checksum", String.format(Locale.US, "0x%08X", checksum)))
            fileSizeBytes?.let { add(HeaderField("Compressed/Sparse Size", Formatters.formatBytes(it))) }
        }

        return FormatDetectionResult(
            formatId = "android_sparse",
            displayName = "Android Sparse Image (v$major.$minor)",
            category = FormatCategory.PARTITION_IMAGE,
            confidence = DetectionConfidence.HEADER_MATCH,
            summary = "Verified Android sparse header. Convert sparse↔raw in ImageForge or unpack wrapped EXT filesystems in General Image Unpacker.",
            suggestedModule = ModuleId.IMAGEFORGE,
            magicHex = ByteReader.toHex(header, 0, 4),
            headerFields = fields
        )
    }

    private fun parseOtaPayload(header: ByteArray, fileSizeBytes: Long?): FormatDetectionResult {
        val version = ByteReader.u64Be(header, 4)
        val manifestSize = ByteReader.u64Be(header, 12)
        val metadataSigSize = if (version >= 2L && header.size >= 24) ByteReader.u32Be(header, 20) else null

        val fields = buildList {
            add(HeaderField("Magic", "CrAU"))
            add(HeaderField("Payload Format Version", version.toString()))
            add(HeaderField("Manifest Size", Formatters.formatBytes(manifestSize)))
            metadataSigSize?.let { add(HeaderField("Metadata Signature Size", "$it bytes")) }
            fileSizeBytes?.let { add(HeaderField("File Size", Formatters.formatBytes(it))) }
        }

        return FormatDetectionResult(
            formatId = "ota_payload",
            displayName = "Android OTA Payload (CrAU v$version)",
            category = FormatCategory.OTA_PAYLOAD,
            confidence = DetectionConfidence.HEADER_MATCH,
            summary = "Verified CrAU OTA payload header. Decode protobuf manifests and extract partitions in PayloadForge.",
            suggestedModule = ModuleId.PAYLOADFORGE,
            magicHex = ByteReader.toHex(header, 0, 4),
            headerFields = fields
        )
    }

    private fun parseLpGeometry(header: ByteArray, offset: Int, fileSizeBytes: Long?): FormatDetectionResult {
        val structSize = ByteReader.u32Le(header, offset + 4)
        val maxMetadataSize = ByteReader.u32Le(header, offset + 40)
        val slotCount = ByteReader.u32Le(header, offset + 44)
        val logicalBlockSize = ByteReader.u32Le(header, offset + 48)

        val fields = buildList {
            add(HeaderField("Magic", "0x616C4467 (LpMetadataGeometry)"))
            add(HeaderField("Detected Offset", "0x${offset.toString(16).uppercase(Locale.US)}"))
            add(HeaderField("Geometry Struct Size", "$structSize bytes"))
            add(HeaderField("Metadata Max Size", Formatters.formatBytes(maxMetadataSize)))
            add(HeaderField("Metadata Slot Count", slotCount.toString()))
            add(HeaderField("Logical Block Size", "$logicalBlockSize bytes"))
            fileSizeBytes?.let { add(HeaderField("Image Size", Formatters.formatBytes(it))) }
        }

        return FormatDetectionResult(
            formatId = "lp_super",
            displayName = "Dynamic Partition Image (super.img)",
            category = FormatCategory.PARTITION_IMAGE,
            confidence = DetectionConfidence.HEADER_MATCH,
            summary = "Verified Android LpMetadataGeometry header. Inspect logical partition tables and extract partitions in PartitionForge.",
            suggestedModule = ModuleId.PARTITIONFORGE,
            magicHex = ByteReader.toHex(header, offset, 4),
            headerFields = fields
        )
    }

    private fun parseDtb(header: ByteArray, fileSizeBytes: Long?): FormatDetectionResult {
        val totalSize = ByteReader.u32Be(header, 4)
        val offStruct = ByteReader.u32Be(header, 8)
        val offStrings = ByteReader.u32Be(header, 12)
        val version = ByteReader.u32Be(header, 20)
        val lastCompVersion = ByteReader.u32Be(header, 24)

        val fields = buildList {
            add(HeaderField("Magic", "0xD00DFEED"))
            add(HeaderField("Declared Total Size", Formatters.formatBytes(totalSize)))
            add(HeaderField("FDT Version", "$version (compat $lastCompVersion)"))
            add(HeaderField("Struct Offset", "0x${offStruct.toString(16).uppercase(Locale.US)}"))
            add(HeaderField("Strings Offset", "0x${offStrings.toString(16).uppercase(Locale.US)}"))
            fileSizeBytes?.let { add(HeaderField("File Size", Formatters.formatBytes(it))) }
        }

        return FormatDetectionResult(
            formatId = "dtb",
            displayName = "Flattened Device Tree (DTB)",
            category = FormatCategory.FIRMWARE,
            confidence = DetectionConfidence.HEADER_MATCH,
            summary = "Verified FDT header. Inspect node tree, properties, and string table in FirmwareForge.",
            suggestedModule = ModuleId.FIRMWAREFORGE,
            magicHex = ByteReader.toHex(header, 0, 4),
            headerFields = fields
        )
    }

    private fun parseDtbo(header: ByteArray, fileSizeBytes: Long?): FormatDetectionResult {
        val totalSize = ByteReader.u32Be(header, 4)
        val headerSize = ByteReader.u32Be(header, 8)
        val entrySize = ByteReader.u32Be(header, 12)
        val entryCount = ByteReader.u32Be(header, 16)
        val pageSize = ByteReader.u32Be(header, 24)
        val version = ByteReader.u32Be(header, 28)

        val fields = buildList {
            add(HeaderField("Magic", "0xD7B7AB1E"))
            add(HeaderField("Table Version", version.toString()))
            add(HeaderField("Total Size", Formatters.formatBytes(totalSize)))
            add(HeaderField("Header Size", "$headerSize bytes"))
            add(HeaderField("Entry Count", entryCount.toString()))
            add(HeaderField("Entry Size", "$entrySize bytes"))
            add(HeaderField("Page Size", "$pageSize bytes"))
            fileSizeBytes?.let { add(HeaderField("File Size", Formatters.formatBytes(it))) }
        }

        return FormatDetectionResult(
            formatId = "dtbo",
            displayName = "Android DTBO Table ($entryCount entries)",
            category = FormatCategory.FIRMWARE,
            confidence = DetectionConfidence.HEADER_MATCH,
            summary = "Verified Android DTBO table header. Inspect table entries and FDT bounds in FirmwareForge.",
            suggestedModule = ModuleId.FIRMWAREFORGE,
            magicHex = ByteReader.toHex(header, 0, 4),
            headerFields = fields
        )
    }

    private fun parseElf(header: ByteArray, ext: String, fileSizeBytes: Long?): FormatDetectionResult {
        val elfClass = when (ByteReader.u8(header, 4)) {
            1 -> "ELF32"
            2 -> "ELF64"
            else -> "Unknown"
        }
        val isLittleEndian = ByteReader.u8(header, 5) != 2
        val endianLabel = when (ByteReader.u8(header, 5)) {
            1 -> "Little-endian"
            2 -> "Big-endian"
            else -> "Unknown"
        }
        val eType = if (isLittleEndian) ByteReader.u16Le(header, 16) else ByteReader.u16Be(header, 16)
        val eMachine = if (isLittleEndian) ByteReader.u16Le(header, 18) else ByteReader.u16Be(header, 18)
        val typeLabel = when (eType) {
            1 -> "Relocatable (ET_REL)"
            2 -> "Executable (ET_EXEC)"
            3 -> "Shared Object (ET_DYN)"
            4 -> "Core Dump (ET_CORE)"
            else -> "Type 0x${eType.toString(16)}"
        }
        val archLabel = when (eMachine) {
            3 -> "x86"
            40 -> "ARM (32-bit)"
            62 -> "x86_64"
            183 -> "AArch64 (ARM64)"
            243 -> "RISC-V"
            else -> "Machine $eMachine"
        }

        val isMbn = ext == "mbn"
        val fields = buildList {
            add(HeaderField("Class", elfClass))
            add(HeaderField("Byte Order", endianLabel))
            add(HeaderField("Architecture", archLabel))
            add(HeaderField("Object Type", typeLabel))
            fileSizeBytes?.let { add(HeaderField("File Size", Formatters.formatBytes(it))) }
        }

        return FormatDetectionResult(
            formatId = if (isMbn) "elf_mbn" else "elf",
            displayName = if (isMbn) "ELF-wrapped MBN Firmware ($archLabel)" else "$elfClass Binary ($archLabel)",
            category = FormatCategory.FIRMWARE,
            confidence = DetectionConfidence.HEADER_MATCH,
            summary = if (isMbn) {
                "Verified ELF header inside .mbn firmware image. Inspect MBN hash segments and ELF sections in FirmwareForge."
            } else {
                "Verified ELF header ($elfClass, $archLabel). Inspect program/section headers and symbols in FirmwareForge."
            },
            suggestedModule = ModuleId.FIRMWAREFORGE,
            magicHex = ByteReader.toHex(header, 0, 4),
            headerFields = fields
        )
    }

    private fun decodeOsVersion(raw: Long): String? {
        if (raw == 0L) return null
        val osVersion = (raw shr 11) and 0x1FFFFFL
        val major = (osVersion shr 14) and 0x7FL
        val minor = (osVersion shr 7) and 0x7FL
        val patch = osVersion and 0x7FL
        val patchLevel = raw and 0x7FFL
        val year = 2000 + ((patchLevel shr 4) and 0x7FL)
        val month = patchLevel and 0xFL
        return if (month in 1..12) {
            String.format(Locale.US, "%d.%d.%d (Patch %04d-%02d)", major, minor, patch, year, month)
        } else {
            "$major.$minor.$patch"
        }
    }

    private fun looksLikeUtf8Text(data: ByteArray): Boolean {
        val sampleLen = minOf(data.size, 1024)
        var printable = 0
        for (i in 0 until sampleLen) {
            val b = ByteReader.u8(data, i)
            if (b == 0) return false
            if (b in 9..13 || b in 32..126 || b >= 0xC2) {
                printable++
            }
        }
        return sampleLen > 0 && (printable.toFloat() / sampleLen.toFloat()) >= 0.85f
    }

    private fun detectPictureFormat(header: ByteArray, fileSizeBytes: Long?): FormatDetectionResult? {
        // PNG (89 50 4E 47 0D 0A 1A 0A) + IHDR width/height
        if (ByteReader.matchesBytes(header, 0, 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)) {
            val fields = mutableListOf(HeaderField("Container", "PNG (Portable Network Graphics)"))
            if (header.size >= 26 && ByteReader.matchesAscii(header, 12, "IHDR")) {
                val w = ByteReader.u32Be(header, 16)
                val h = ByteReader.u32Be(header, 20)
                val depth = ByteReader.u8(header, 24)
                val colorType = ByteReader.u8(header, 25)
                fields += HeaderField("Resolution", "${w} × ${h} px")
                fields += HeaderField("Bit Depth / Color", "$depth-bit (type $colorType)")
            }
            fileSizeBytes?.let { fields += HeaderField("File Size", Formatters.formatBytes(it)) }
            return FormatDetectionResult(
                formatId = "picture_png",
                displayName = "PNG Picture Image",
                category = FormatCategory.IMAGE_MEDIA,
                confidence = DetectionConfidence.HEADER_MATCH,
                summary = "Standard PNG raster picture verified. View visual preview and resolution metadata directly in FORGIX.",
                suggestedModule = null,
                magicHex = ByteReader.toHex(header, 0, 8),
                headerFields = fields
            )
        }
        // JPEG (FF D8 FF)
        if (ByteReader.matchesBytes(header, 0, 0xFF, 0xD8, 0xFF)) {
            val fields = mutableListOf(HeaderField("Container", "JPEG / JFIF / Exif"))
            parseJpegDimensions(header)?.let { (w, h) ->
                fields += HeaderField("Resolution", "${w} × ${h} px")
            }
            fileSizeBytes?.let { fields += HeaderField("File Size", Formatters.formatBytes(it)) }
            return FormatDetectionResult(
                formatId = "picture_jpeg",
                displayName = "JPEG Picture Image",
                category = FormatCategory.IMAGE_MEDIA,
                confidence = DetectionConfidence.HEADER_MATCH,
                summary = "Standard JPEG raster picture verified. Visual preview and metadata are supported instead of firmware parsing.",
                suggestedModule = null,
                magicHex = ByteReader.toHex(header, 0, 3),
                headerFields = fields
            )
        }
        // WEBP (RIFF....WEBP)
        if (header.size >= 12 && ByteReader.matchesAscii(header, 0, "RIFF") && ByteReader.matchesAscii(header, 8, "WEBP")) {
            val fields = mutableListOf(HeaderField("Container", "WebP (RIFF)"))
            fileSizeBytes?.let { fields += HeaderField("File Size", Formatters.formatBytes(it)) }
            return FormatDetectionResult(
                formatId = "picture_webp",
                displayName = "WebP Picture Image",
                category = FormatCategory.IMAGE_MEDIA,
                confidence = DetectionConfidence.HEADER_MATCH,
                summary = "Standard WebP raster picture verified. Visual preview and metadata are supported.",
                suggestedModule = null,
                magicHex = ByteReader.toHex(header, 0, 12),
                headerFields = fields
            )
        }
        // GIF (GIF87a / GIF89a)
        if (ByteReader.matchesAscii(header, 0, "GIF87a") || ByteReader.matchesAscii(header, 0, "GIF89a")) {
            val fields = mutableListOf(HeaderField("Container", if (header[4] == '9'.code.toByte()) "GIF89a" else "GIF87a"))
            if (header.size >= 10) {
                fields += HeaderField("Resolution", "${ByteReader.u16Le(header, 6)} × ${ByteReader.u16Le(header, 8)} px")
            }
            fileSizeBytes?.let { fields += HeaderField("File Size", Formatters.formatBytes(it)) }
            return FormatDetectionResult(
                formatId = "picture_gif",
                displayName = "GIF Picture Image",
                category = FormatCategory.IMAGE_MEDIA,
                confidence = DetectionConfidence.HEADER_MATCH,
                summary = "Standard GIF image verified. Visual preview and metadata are supported.",
                suggestedModule = null,
                magicHex = ByteReader.toHex(header, 0, 6),
                headerFields = fields
            )
        }
        // BMP (42 4D)
        if (header.size >= 26 && ByteReader.matchesBytes(header, 0, 0x42, 0x4D)) {
            val w = ByteReader.u32Le(header, 18)
            val h = ByteReader.u32Le(header, 22)
            if (w in 1L..65535L && h in 1L..65535L) {
                val fields = buildList {
                    add(HeaderField("Container", "Windows BMP"))
                    add(HeaderField("Resolution", "${w} × ${h} px"))
                    fileSizeBytes?.let { add(HeaderField("File Size", Formatters.formatBytes(it))) }
                }
                return FormatDetectionResult(
                    formatId = "picture_bmp",
                    displayName = "BMP Picture Image",
                    category = FormatCategory.IMAGE_MEDIA,
                    confidence = DetectionConfidence.HEADER_MATCH,
                    summary = "Standard BMP bitmap picture verified. Visual preview and metadata are supported.",
                    suggestedModule = null,
                    magicHex = ByteReader.toHex(header, 0, 2),
                    headerFields = fields
                )
            }
        }
        return null
    }

    private fun detectFilesystemFormat(header: ByteArray, fileSizeBytes: Long?): FormatDetectionResult? {
        // EXT2 / EXT3 / EXT4 superblock at offset 1024 -> magic 0xEF53 at +0x38 (1080)
        if (header.size >= 1160 && ByteReader.u16Le(header, 1080) == 0xEF53) {
            val sb = 1024
            val logBlk = ByteReader.u32Le(header, sb + 0x18).toInt().coerceIn(0, 6)
            val blkSize = 1024 shl logBlk
            val compat = ByteReader.u32Le(header, sb + 0x5C)
            val incompat = ByteReader.u32Le(header, sb + 0x60)
            val hasJournal = (compat and 0x0004L) != 0L
            val hasExtents = (incompat and 0x0040L) != 0L
            val has64Bit = (incompat and 0x0080L) != 0L
            val variant = when {
                hasExtents || has64Bit -> "EXT4 Filesystem Image"
                hasJournal -> "EXT3 Filesystem Image"
                else -> "EXT2 Filesystem Image"
            }
            val label = ByteReader.asciiZ(header, sb + 0x78, 16)
            val blocksCountLo = ByteReader.u32Le(header, sb + 0x04)
            val blocksCountHi = if (has64Bit && header.size >= sb + 0x154) ByteReader.u32Le(header, sb + 0x150) else 0L
            val blocksCount = (blocksCountHi shl 32) or blocksCountLo
            val fields = buildList {
                add(HeaderField("Magic", "0xEF53 @ 0x438"))
                add(HeaderField("Block Size", "$blkSize bytes"))
                add(HeaderField("Total Blocks", blocksCount.toString()))
                if (label.isNotEmpty()) add(HeaderField("Volume Name", label))
                add(HeaderField("Extents / Journal", "${if (hasExtents) "Yes" else "No"} / ${if (hasJournal) "Yes" else "No"}"))
                fileSizeBytes?.let { add(HeaderField("File Size", Formatters.formatBytes(it))) }
            }
            return FormatDetectionResult(
                formatId = "ext_filesystem",
                displayName = variant,
                category = FormatCategory.PARTITION_IMAGE,
                confidence = DetectionConfidence.HEADER_MATCH,
                summary = "Verified $variant superblock. Unpack, inspect metadata/SELinux contexts, and repack in General Image Unpacker / ImageForge.",
                suggestedModule = ModuleId.IMAGEFORGE,
                magicHex = ByteReader.toHex(header, 1080, 2),
                headerFields = fields
            )
        }
        // EROFS superblock at offset 1024 (magic 0xE0F5E1E2 LE)
        if (header.size >= 1088 && ByteReader.u32Le(header, 1024) == 0xE0F5E1E2L) {
            val blkBits = ByteReader.u8(header, 1024 + 12)
            val blkSize = if (blkBits in 9..16) 1 shl blkBits else 4096
            val volName = ByteReader.asciiZ(header, 1024 + 64, 16)
            val fields = buildList {
                add(HeaderField("Magic", "0xE0F5E1E2 (EROFS)"))
                add(HeaderField("Block Size", "$blkSize bytes"))
                if (volName.isNotEmpty()) add(HeaderField("Volume Name", volName))
                fileSizeBytes?.let { add(HeaderField("File Size", Formatters.formatBytes(it))) }
            }
            return FormatDetectionResult(
                formatId = "erofs",
                displayName = "EROFS Filesystem Image",
                category = FormatCategory.PARTITION_IMAGE,
                confidence = DetectionConfidence.HEADER_MATCH,
                summary = "Verified Android EROFS superblock. Inspection supported; extraction/repacking of EROFS compressed layouts is not currently implemented.",
                suggestedModule = ModuleId.IMAGEFORGE,
                magicHex = ByteReader.toHex(header, 1024, 4),
                headerFields = fields,
                notes = "EROFS extraction and repacking are unsupported in v1.0.3."
            )
        }
        // F2FS superblock at offset 1024 (magic 0xF2F52010 LE)
        if (header.size >= 1080 && ByteReader.u32Le(header, 1024) == 0xF2F52010L) {
            val major = ByteReader.u16Le(header, 1024 + 4)
            val minor = ByteReader.u16Le(header, 1024 + 6)
            val fields = buildList {
                add(HeaderField("Magic", "0xF2F52010 (F2FS)"))
                add(HeaderField("Format Version", "$major.$minor"))
                fileSizeBytes?.let { add(HeaderField("File Size", Formatters.formatBytes(it))) }
            }
            return FormatDetectionResult(
                formatId = "f2fs",
                displayName = "F2FS Filesystem Image ($major.$minor)",
                category = FormatCategory.PARTITION_IMAGE,
                confidence = DetectionConfidence.HEADER_MATCH,
                summary = "Verified F2FS superblock. Inspection supported; extraction and repacking of F2FS are not implemented.",
                suggestedModule = ModuleId.IMAGEFORGE,
                magicHex = ByteReader.toHex(header, 1024, 4),
                headerFields = fields,
                notes = "F2FS extraction and repacking are unsupported in v1.0.3."
            )
        }
        // SquashFS ("hsqs" LE or "sqsh" BE)
        if (ByteReader.matchesAscii(header, 0, "hsqs") || ByteReader.matchesAscii(header, 0, "sqsh")) {
            return FormatDetectionResult(
                formatId = "squashfs",
                displayName = "SquashFS Filesystem Image",
                category = FormatCategory.PARTITION_IMAGE,
                confidence = DetectionConfidence.HEADER_MATCH,
                summary = "Verified SquashFS header. Read-only detection supported; SquashFS extraction is not implemented.",
                suggestedModule = ModuleId.IMAGEFORGE,
                magicHex = ByteReader.toHex(header, 0, 4),
                headerFields = fileSizeBytes?.let { listOf(HeaderField("File Size", Formatters.formatBytes(it))) }.orEmpty(),
                notes = "SquashFS extraction and repacking are unsupported in v1.0.3."
            )
        }
        // CPIO newc ("070701" or "070702")
        if (ByteReader.matchesAscii(header, 0, "070701") || ByteReader.matchesAscii(header, 0, "070702")) {
            return FormatDetectionResult(
                formatId = "cpio",
                displayName = "CPIO Archive (SVR4 newc)",
                category = FormatCategory.ARCHIVE,
                confidence = DetectionConfidence.HEADER_MATCH,
                summary = "SVR4 CPIO ramdisk archive signature verified.",
                suggestedModule = ModuleId.BOOTFORGE,
                magicHex = ByteReader.toHex(header, 0, 6),
                headerFields = fileSizeBytes?.let { listOf(HeaderField("File Size", Formatters.formatBytes(it))) }.orEmpty(),
                notes = "If this came from a boot image ramdisk, inspect/repack with BootForge."
            )
        }
        return null
    }

    private fun parseJpegDimensions(data: ByteArray): Pair<Int, Int>? {
        var i = 2
        while (i + 4 < data.size) {
            if (ByteReader.u8(data, i) != 0xFF) break
            while (i < data.size && ByteReader.u8(data, i) == 0xFF) i++
            if (i >= data.size) break
            val marker = ByteReader.u8(data, i++)
            if (marker == 0xD8 || marker == 0xD9 || marker == 0x01 || marker in 0xD0..0xD7) continue
            if (i + 2 > data.size) break
            val segLen = ByteReader.u16Be(data, i)
            if (segLen < 2 || i + segLen > data.size) break
            if (marker in 0xC0..0xC3 && i + 7 < data.size) {
                val h = ByteReader.u16Be(data, i + 3)
                val w = ByteReader.u16Be(data, i + 5)
                if (w > 0 && h > 0) return w to h
            }
            i += segLen
        }
        return null
    }

    private fun readUpTo(stream: InputStream, maxBytes: Int): ByteArray {
        val buffer = ByteArray(maxBytes)
        var total = 0
        while (total < maxBytes) {
            val read = stream.read(buffer, total, maxBytes - total)
            if (read <= 0) break
            total += read
        }
        return if (total == maxBytes) buffer else buffer.copyOf(total)
    }
}
