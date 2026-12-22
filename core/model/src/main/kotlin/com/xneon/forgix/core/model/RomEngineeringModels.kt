package com.xneon.forgix.core.model

data class BootComponentSlice(
    val id: String,
    val fileName: String,
    val offsetBytes: Long,
    val sizeBytes: Long,
    val description: String
)

data class BootImagePlan(
    val valid: Boolean,
    val variant: String,
    val magic: String,
    val headerVersion: Int,
    val pageSize: Long,
    val headerSize: Long,
    val osVersionRaw: Long,
    val boardName: String,
    val cmdline: String,
    val components: List<BootComponentSlice>,
    val supportsRepack: Boolean,
    val warnings: List<String>
)

data class BootUnpackResult(
    val variant: String,
    val headerVersion: Int,
    val extractedComponents: List<Pair<String, Long>>,
    val metadataJson: String,
    val sha256ByComponent: Map<String, String>
)

data class BootRepackResult(
    val outputName: String,
    val outputSizeBytes: Long,
    val headerVersion: Int,
    val sha256: String,
    val warnings: List<String>
)

data class BootDirComponentStatus(
    val id: String,
    val fileName: String,
    val sizeBytes: Long,
    val expectedSizeBytes: Long,
    val expectedSha256: String?,
    val present: Boolean,
    val modified: Boolean,
    val description: String
)

data class BootDirectoryPlan(
    val valid: Boolean,
    val variant: String,
    val magic: String,
    val headerVersion: Int,
    val pageSize: Long,
    val headerSize: Long,
    val boardName: String,
    val cmdline: String,
    val headerSourceLabel: String,
    val originalFileName: String,
    val components: List<BootDirComponentStatus>,
    val missingRequiredComponents: List<String>,
    val warnings: List<String>
)

enum class SparseChunkType(val code: Int, val label: String) {
    RAW(0xCAC1, "RAW"),
    FILL(0xCAC2, "FILL"),
    DONT_CARE(0xCAC3, "DONT_CARE"),
    CRC32(0xCAC4, "CRC32"),
    UNKNOWN(0, "UNKNOWN");

    companion object {
        fun fromCode(code: Int): SparseChunkType = entries.firstOrNull { it.code == code } ?: UNKNOWN
    }
}

data class SparseChunkInfo(
    val index: Int,
    val type: SparseChunkType,
    val chunkBlocks: Long,
    val totalChunkBytes: Long,
    val dataBytes: Long,
    val outputOffsetBytes: Long,
    val withinBounds: Boolean
)

data class SparseImageReport(
    val valid: Boolean,
    val majorVersion: Int,
    val minorVersion: Int,
    val fileHeaderSize: Int,
    val chunkHeaderSize: Int,
    val blockSize: Long,
    val totalBlocks: Long,
    val totalChunks: Long,
    val imageChecksum: Long,
    val estimatedRawSizeBytes: Long,
    val chunks: List<SparseChunkInfo>,
    val truncatedChunkList: Boolean,
    val warnings: List<String>
)

data class SparseConversionResult(
    val direction: String,
    val outputSizeBytes: Long,
    val blocksProcessed: Long,
    val chunksProcessed: Long,
    val sha256: String,
    val warnings: List<String>
)

data class PayloadExtent(
    val startBlock: Long,
    val numBlocks: Long
)

enum class PayloadOpType(val code: Int, val label: String, val supportedForExtract: Boolean) {
    REPLACE(0, "REPLACE", true),
    REPLACE_BZ(1, "REPLACE_BZ", true),
    MOVE(2, "MOVE", false),
    BSDIFF(3, "BSDIFF", false),
    SOURCE_COPY(4, "SOURCE_COPY", false),
    SOURCE_BSDIFF(5, "SOURCE_BSDIFF", false),
    REPLACE_XZ(8, "REPLACE_XZ", true),
    ZERO(6, "ZERO", true),
    DISCARD(7, "DISCARD", true),
    BROTLI_BSDIFF(10, "BROTLI_BSDIFF", false),
    PUFFDIFF(9, "PUFFDIFF", false),
    ZUCCHINI(11, "ZUCCHINI", false),
    LZ4DIFF_BSDIFF(12, "LZ4DIFF_BSDIFF", false),
    LZ4DIFF_PUFFDIFF(13, "LZ4DIFF_PUFFDIFF", false),
    REPLACE_ZSTD(14, "REPLACE_ZSTD", true),
    UNKNOWN(-1, "UNKNOWN", false);

    companion object {
        fun fromCode(code: Int): PayloadOpType = entries.firstOrNull { it.code == code } ?: UNKNOWN
    }
}

data class PayloadOperationInfo(
    val type: PayloadOpType,
    val dataOffset: Long,
    val dataLength: Long,
    val dstExtents: List<PayloadExtent>
)

data class PayloadPartitionInfo(
    val name: String,
    val sizeBytes: Long,
    val expectedSha256Hex: String?,
    val operations: List<PayloadOperationInfo>,
    val fullySupportedForExtract: Boolean,
    val unsupportedOpsSummary: String?
)

data class PayloadManifestReport(
    val valid: Boolean,
    val fileFormatVersion: Long,
    val manifestSize: Long,
    val metadataSignatureSize: Long,
    val dataSectionOffset: Long,
    val blockSize: Long,
    val minorVersion: Long,
    val maxTimestamp: Long,
    val dynamicGroups: List<String>,
    val partitions: List<PayloadPartitionInfo>,
    val warnings: List<String>
)

data class PayloadExtractResult(
    val partitionName: String,
    val bytesWritten: Long,
    val actualSha256: String,
    val expectedSha256: String?,
    val hashMatched: Boolean?,
    val skippedUnsupportedOps: Int,
    val warnings: List<String>
)

data class TransferCommand(
    val command: String,
    val ranges: List<Pair<Long, Long>>
)

data class TransferListReport(
    val valid: Boolean,
    val version: Int,
    val totalBlocks: Long,
    val maxEntries: Int,
    val maxBlocks: Long,
    val newBlockCount: Long,
    val zeroBlockCount: Long,
    val eraseBlockCount: Long,
    val commands: List<TransferCommand>,
    val unsupportedCommands: List<String>,
    val warnings: List<String>
)

data class DatBrReconstructionResult(
    val outputSizeBytes: Long,
    val blocksWritten: Long,
    val zeroedBlocks: Long,
    val decompressedDatBytes: Long,
    val sha256: String,
    val warnings: List<String>
)

data class LpGroupInfo(
    val name: String,
    val flags: Long,
    val maximumSize: Long
)

data class LpExtentInfo(
    val numSectors: Long,
    val targetType: Int,
    val targetData: Long,
    val targetSource: Long
)

data class LpPartitionInfo(
    val name: String,
    val groupIndex: Int,
    val groupName: String,
    val attributes: Long,
    val firstExtentIndex: Int,
    val numExtents: Int,
    val totalSectors: Long,
    val sizeBytes: Long,
    val extents: List<LpExtentInfo>
)

data class SuperImageReport(
    val valid: Boolean,
    val geometryOffset: Long,
    val metadataMaxSize: Long,
    val metadataSlotCount: Long,
    val logicalBlockSize: Long,
    val majorVersion: Int,
    val minorVersion: Int,
    val groups: List<LpGroupInfo>,
    val partitions: List<LpPartitionInfo>,
    val warnings: List<String>
)

data class LpExtractionResult(
    val partitionName: String,
    val outputSizeBytes: Long,
    val sha256: String,
    val warnings: List<String>
)

enum class ExtEntryType(val label: String) {
    REGULAR("File"),
    DIRECTORY("Directory"),
    SYMLINK("Symlink"),
    OTHER("Other")
}

data class ExtFsEntryInfo(
    val path: String,
    val type: ExtEntryType,
    val modeOctal: String,
    val uid: Int,
    val gid: Int,
    val sizeBytes: Long,
    val selinuxContext: String? = null,
    val symlinkTarget: String? = null
)

data class ExtImageReport(
    val valid: Boolean,
    val filesystemVariant: String,
    val volumeName: String,
    val uuid: String,
    val blockSize: Int,
    val blocksCount: Long,
    val freeBlocksCount: Long,
    val inodesCount: Long,
    val inodeSize: Int,
    val totalImageBytes: Long,
    val hasExtents: Boolean,
    val has64Bit: Boolean,
    val hasJournal: Boolean,
    val directoryCount: Int,
    val regularFileCount: Int,
    val symlinkCount: Int,
    val entries: List<ExtFsEntryInfo>,
    val truncatedListing: Boolean,
    val supportsUnpack: Boolean,
    val supportsRepack: Boolean,
    val warnings: List<String>
)

data class ExtUnpackResult(
    val filesystemVariant: String,
    val extractedFiles: Int,
    val createdDirectories: Int,
    val symlinksRecorded: Int,
    val totalBytesWritten: Long,
    val metadataJson: String,
    val warnings: List<String>
)

data class ExtRepackResult(
    val outputName: String,
    val outputSizeBytes: Long,
    val sparseWrapped: Boolean,
    val entriesPacked: Int,
    val verifiedOk: Boolean,
    val sha256: String,
    val warnings: List<String>
)

enum class GeneralImageKind {
    BOOT_IMAGE,
    OTA_PAYLOAD,
    SUPER_PARTITION,
    FIRMWARE,
    ARCHIVE,
    PICTURE_MEDIA,
    EXT_FILESYSTEM,
    SPARSE_EXT_FILESYSTEM,
    SPARSE_SUPER,
    SPARSE_RAW_OTHER,
    READ_ONLY_FS,
    UNSUPPORTED
}

data class GeneralImageInspection(
    val fileName: String,
    val fileSizeBytes: Long,
    val kind: GeneralImageKind,
    val formatTitle: String,
    val warningBanner: String?,
    val recommendedModule: ModuleId?,
    val sparseReport: SparseImageReport? = null,
    val extReport: ExtImageReport? = null,
    val readOnlyFsDetails: List<HeaderField> = emptyList(),
    val notes: List<String> = emptyList()
)
