package com.xneon.forgix.core.model

enum class ArchiveFormat(
    val displayName: String,
    val isMultiEntry: Boolean,
    val requiresSeekableFile: Boolean,
    val supportsExtraction: Boolean,
    val supportsCreation: Boolean
) {
    ZIP("ZIP Archive", true, false, true, true),
    TAR("TAR Archive", true, false, true, false),
    TAR_GZ("TAR.GZ Archive", true, false, true, false),
    TAR_XZ("TAR.XZ Archive", true, false, true, false),
    TAR_BZ2("TAR.BZ2 Archive", true, false, true, false),
    TAR_ZST("TAR.ZST Archive", true, false, true, false),
    GZIP("GZIP Stream", false, false, true, false),
    XZ("XZ Stream", false, false, true, false),
    BZIP2("BZIP2 Stream", false, false, true, false),
    BROTLI("Brotli Stream", false, false, true, false),
    ZSTD("Zstandard Stream", false, false, true, false),
    LZ4_FRAMED("LZ4 Framed Stream", false, false, true, false),
    SEVEN_Z("7-Zip Archive", true, true, true, false),
    UNSUPPORTED("Unsupported Archive", false, false, false, false)
}

data class ArchiveSecurityPolicy(
    val maxTotalExtractedBytes: Long = 2L * 1024L * 1024L * 1024L, // 2 GiB default safety ceiling
    val maxSingleEntryBytes: Long = 1024L * 1024L * 1024L,        // 1 GiB
    val maxEntryCount: Int = 50_000,
    val maxCompressionRatio: Double = 100.0,
    val minBytesForRatioCheck: Long = 1024L * 1024L               // 1 MiB
)

data class ArchiveEntryInfo(
    val path: String,
    val isDirectory: Boolean,
    val uncompressedSize: Long,
    val compressedSize: Long,
    val lastModifiedMillis: Long,
    val compressionMethod: String?,
    val isSuspicious: Boolean = false,
    val warning: String? = null,
    val isSymlinkOrSpecial: Boolean = false,
    val isNestedArchiveCandidate: Boolean = false
) {
    val name: String
        get() = path.trimEnd('/').substringAfterLast('/')

    val compressionRatioPercent: Int?
        get() = if (uncompressedSize > 0L && compressedSize >= 0L) {
            val saved = 1.0 - (compressedSize.toDouble() / uncompressedSize.toDouble())
            (saved * 100.0).toInt().coerceIn(0, 100)
        } else {
            null
        }
}

data class ArchiveMetadata(
    val fileName: String,
    val format: ArchiveFormat,
    val fileSizeBytes: Long,
    val entryCount: Int,
    val totalUncompressedBytes: Long,
    val totalCompressedBytes: Long,
    val suspiciousEntryCount: Int,
    val unsupportedEntryCount: Int,
    val warnings: List<String>,
    val entries: List<ArchiveEntryInfo>,
    val truncatedListing: Boolean = false
)

data class ArchiveExtractionResult(
    val format: ArchiveFormat,
    val extractedFiles: Int,
    val createdDirectories: Int,
    val skippedEntries: Int,
    val rejectedEntries: Int,
    val totalBytesWritten: Long,
    val warnings: List<String>
)

data class ArchiveCreationItem(
    val entryName: String,
    val sizeBytes: Long,
    val isDirectory: Boolean = false
)

data class ArchiveCreationResult(
    val outputName: String,
    val entriesWritten: Int,
    val totalInputBytes: Long,
    val outputSizeBytes: Long,
    val sha256: String
)
