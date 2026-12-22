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
    val dstExtents: List<PayloadExtent>,
    val srcExtents: List<PayloadExtent> = emptyList()
)

data class PayloadPartitionInfo(
    val name: String,
    val sizeBytes: Long,
    val expectedSha256Hex: String?,
    val operations: List<PayloadOperationInfo>,
    val fullySupportedForExtract: Boolean,
    val unsupportedOpsSummary: String?,
    val oldSizeBytes: Long? = null,
    val oldSha256Hex: String? = null,
    val supportsWithSourceCopy: Boolean = false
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

enum class RamdiskCompression(val label: String) {
    RAW_CPIO("Uncompressed CPIO"),
    GZIP("GZIP (.gz)"),
    LZ4_LEGACY("LZ4 Legacy (0x184C2102)"),
    LZ4_FRAMED("LZ4 Framed"),
    XZ("XZ"),
    BZIP2("BZIP2"),
    ZSTD("Zstandard"),
    UNKNOWN("Unknown / Compressed")
}

data class CpioEntryInfo(
    val path: String,
    val modeHex: String,
    val modeOctal: String,
    val uid: Long,
    val gid: Long,
    val fileSize: Long,
    val mtime: Long,
    val isDirectory: Boolean,
    val isSymlink: Boolean,
    val symlinkTarget: String? = null,
    val inodeNum: Long = 0L
)

data class CpioInspectionReport(
    val valid: Boolean,
    val compression: RamdiskCompression,
    val cpioVariant: String,
    val trailerValid: Boolean,
    val entryCount: Int,
    val directoryCount: Int,
    val regularFileCount: Int,
    val symlinkCount: Int,
    val totalPayloadBytes: Long,
    val entries: List<CpioEntryInfo>,
    val truncatedListing: Boolean = false,
    val warnings: List<String> = emptyList()
)

data class CpioRepackResult(
    val compression: RamdiskCompression,
    val cpioVariant: String,
    val entriesWritten: Int,
    val outputSizeBytes: Long,
    val verifiedTrailer: Boolean,
    val sha256: String,
    val warnings: List<String> = emptyList()
)

data class KernelImageReport(
    val detectedFormat: String,
    val compression: RamdiskCompression,
    val architectureHint: String,
    val kernelReleaseString: String?,
    val compilerBanner: String?,
    val textOffsetHex: String?,
    val declaredImageSizeBytes: Long?,
    val appendedDtbOffset: Long?,
    val warnings: List<String> = emptyList()
)

data class AvbDescriptorInfo(
    val tag: String,
    val summary: String
)

data class AvbReport(
    val hasAvbFooter: Boolean,
    val hasVbmetaHeader: Boolean,
    val footerVersion: String? = null,
    val originalImageSize: Long? = null,
    val vbmetaVersion: String? = null,
    val algorithmName: String? = null,
    val rollbackIndex: Long? = null,
    val flags: Long? = null,
    val releaseString: String? = null,
    val descriptors: List<AvbDescriptorInfo> = emptyList(),
    val modificationNote: String,
    val warnings: List<String> = emptyList()
)

data class VendorRamdiskFragmentInfo(
    val index: Int,
    val name: String,
    val typeLabel: String,
    val offsetBytes: Long,
    val sizeBytes: Long,
    val boardIdsHex: String
)

data class BootMetadataDiff(
    val field: String,
    val originalValue: String,
    val modifiedValue: String,
    val changed: Boolean
)

data class VintfHalDeclaration(
    val name: String,
    val versions: List<String>,
    val transport: String
)

data class FstabEntryInfo(
    val device: String,
    val mountPoint: String,
    val fsType: String,
    val flags: String
)

data class RomDeviceProfile(
    val label: String,
    val sourceKind: String,
    val model: String? = null,
    val deviceCodename: String? = null,
    val brand: String? = null,
    val socPlatform: String? = null,
    val hardware: String? = null,
    val abiList: List<String> = emptyList(),
    val androidVersion: String? = null,
    val sdkLevel: Int? = null,
    val vndkVersion: String? = null,
    val fingerprint: String? = null,
    val isDynamicPartitions: Boolean? = null,
    val isAbDevice: Boolean? = null,
    val kernelVersion: String? = null,
    val bootHeaderVariant: String? = null,
    val bootPageSize: Long? = null,
    val detectedPartitions: List<String> = emptyList(),
    val dynamicGroups: List<String> = emptyList(),
    val dtbCompatibleStrings: List<String> = emptyList(),
    val dtboEntryCount: Int? = null,
    val fstabEntries: List<FstabEntryInfo> = emptyList(),
    val encryptionFlags: List<String> = emptyList(),
    val initScriptImports: List<String> = emptyList(),
    val ueventdRuleCount: Int = 0,
    val selinuxFileContextsCount: Int = 0,
    val selinuxPropContextsCount: Int = 0,
    val selinuxServiceContextsCount: Int = 0,
    val vintfHals: List<VintfHalDeclaration> = emptyList(),
    val kernelModules: List<String> = emptyList(),
    val firmwareFiles: List<String> = emptyList(),
    val overlayPackages: List<String> = emptyList(),
    val subsystemHints: Map<String, String> = emptyMap(),
    val boardConfigHints: Map<String, String> = emptyMap(),
    val buildProperties: Map<String, String> = emptyMap()
)

data class RomInspectionReport(
    val fileName: String,
    val totalSizeBytes: Long,
    val installerType: String,
    val editableWorkflowNote: String,
    val supportsDirectZipRebuild: Boolean,
    val partitionsDetected: List<String>,
    val bootImageVariant: String?,
    val hasPayloadBin: Boolean,
    val hasSuperImg: Boolean,
    val hasDatBr: Boolean,
    val hasUpdaterScript: Boolean,
    val updaterScriptPreview: String?,
    val otaMetadata: Map<String, String>,
    val profile: RomDeviceProfile,
    val warnings: List<String>
)

data class RomRebuildResult(
    val outputName: String,
    val outputSizeBytes: Long,
    val entriesWritten: Int,
    val replacedCount: Int,
    val addedCount: Int,
    val removedCount: Int,
    val verifiedOk: Boolean,
    val sha256: String,
    val warnings: List<String>
)

enum class PortingFindingStatus(val label: String) {
    COMPATIBLE("Compatible"),
    POTENTIAL_CONFLICT("Potential Conflict"),
    MISSING_DEPENDENCY("Missing Dependency"),
    UNSUPPORTED_COMPONENT("Unsupported"),
    MANUAL_INVESTIGATION("Manual Investigation")
}

data class PortingComparisonFinding(
    val category: String,
    val status: PortingFindingStatus,
    val sourceValue: String,
    val targetValue: String,
    val summary: String,
    val actionRequired: String
)

data class PortingAnalysisReport(
    val sourceLabel: String,
    val targetLabel: String,
    val overallRisk: String,
    val disclaimer: String,
    val compatibleCount: Int,
    val conflictCount: Int,
    val missingCount: Int,
    val manualCount: Int,
    val findings: List<PortingComparisonFinding>
)
