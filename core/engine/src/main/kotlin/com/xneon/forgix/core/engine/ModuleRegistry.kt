package com.xneon.forgix.core.engine

import com.xneon.forgix.core.model.CapabilityItem
import com.xneon.forgix.core.model.EngineeringModuleDescriptor
import com.xneon.forgix.core.model.FormatCategory
import com.xneon.forgix.core.model.ModuleAvailability
import com.xneon.forgix.core.model.ModuleId
import com.xneon.forgix.core.model.SupportedFormatReference

/**
 * Single source of truth for module metadata and honest Phase 1 implementation status.
 */
object ModuleRegistry {

    val modules: List<EngineeringModuleDescriptor> = listOf(
        EngineeringModuleDescriptor(
            id = ModuleId.BOOTFORGE,
            name = "BootForge",
            shortDescription = "Android boot, vendor_boot, init_boot & recovery header inspection.",
            purpose = "Inspect Android boot image headers (v0–v4) and vendor_boot images safely using streaming reads without modifying original files.",
            availability = ModuleAvailability.INSPECT_ONLY,
            targetPhase = "Phase 1 inspect / Phase 3 unpack & repack",
            supportsDirectInspect = true,
            supportedExtensions = listOf("img"),
            capabilities = listOf(
                CapabilityItem("Boot Header Detection (v0–v4)", "Verify ANDROID! magic and read header version, page size, kernel/ramdisk sizes, OS patch level, board name, and cmdline.", true, "Phase 1"),
                CapabilityItem("Vendor Boot Header Detection", "Verify VNDRBOOT magic and read vendor ramdisk, DTB size, page size, and cmdline.", true, "Phase 1"),
                CapabilityItem("Component Extraction", "Extract kernel, ramdisk, DTB, and recovery DTBO components.", false, "Phase 3"),
                CapabilityItem("Repack & Validation", "Repack modified boot images and verify output integrity.", false, "Phase 3")
            )
        ),
        EngineeringModuleDescriptor(
            id = ModuleId.IMAGEFORGE,
            name = "ImageForge",
            shortDescription = "Android sparse image header analysis and raw image inspection.",
            purpose = "Detect Android sparse images, inspect block/chunk geometry and estimated raw size, and compute SHA-256 digests without loading large images into RAM.",
            availability = ModuleAvailability.INSPECT_ONLY,
            targetPhase = "Phase 1 inspect / Phase 3 convert",
            supportsDirectInspect = true,
            supportedExtensions = listOf("img", "bin", "raw"),
            capabilities = listOf(
                CapabilityItem("Sparse Image Detection", "Verify 0xED26FF3A magic, version, block size, total chunks, checksum, and estimated raw size.", true, "Phase 1"),
                CapabilityItem("Streaming SHA-256 Integrity", "Compute exact SHA-256 digest of partition images with real byte progress and cancellation.", true, "Phase 1"),
                CapabilityItem("Sparse-to-Raw Conversion", "Stream-convert Android sparse images into raw filesystem images.", false, "Phase 3"),
                CapabilityItem("Raw-to-Sparse Conversion", "Convert raw images into Android sparse chunks for transport.", false, "Phase 3")
            )
        ),
        EngineeringModuleDescriptor(
            id = ModuleId.PAYLOADFORGE,
            name = "PayloadForge",
            shortDescription = "OTA payload.bin (CrAU) header detection and metadata inspection.",
            purpose = "Identify Android A/B OTA payload.bin files and verify format version, manifest size, and metadata signature offsets.",
            availability = ModuleAvailability.INSPECT_ONLY,
            targetPhase = "Phase 1 inspect / Phase 3 extract",
            supportsDirectInspect = true,
            supportedExtensions = listOf("bin"),
            capabilities = listOf(
                CapabilityItem("CrAU Header Inspection", "Verify CrAU signature, format version, manifest length, and metadata signature size.", true, "Phase 1"),
                CapabilityItem("Protobuf Partition Listing", "Decode payload manifest protobuf to list partitions, sizes, and hashes.", false, "Phase 3"),
                CapabilityItem("Partition Extraction", "Stream-extract individual partitions with hash verification.", false, "Phase 3")
            )
        ),
        EngineeringModuleDescriptor(
            id = ModuleId.PARTITIONFORGE,
            name = "PartitionForge",
            shortDescription = "Dynamic partition super.img geometry detection and analysis.",
            purpose = "Detect Android LpMetadataGeometry headers in super.img files and inspect metadata slot count, logical block size, and max metadata size.",
            availability = ModuleAvailability.INSPECT_ONLY,
            targetPhase = "Phase 1 inspect / Phase 3 extract",
            supportsDirectInspect = true,
            supportedExtensions = listOf("img"),
            capabilities = listOf(
                CapabilityItem("Super Geometry Detection", "Detect LpMetadataGeometry magic (0x616C4467) at offset 0 or 0x1000 and read core geometry fields.", true, "Phase 1"),
                CapabilityItem("Logical Partition Table", "Parse liblp metadata groups, partitions, and extents.", false, "Phase 3"),
                CapabilityItem("Logical Image Extraction", "Extract individual logical partition images from super.img.", false, "Phase 3")
            )
        ),
        EngineeringModuleDescriptor(
            id = ModuleId.FIRMWAREFORGE,
            name = "FirmwareForge",
            shortDescription = "DTB, DTBO, ELF/MBN header inspection and streaming hex viewer.",
            purpose = "Identify firmware binaries from magic signatures, parse DTB/DTBO/ELF headers, and inspect raw bytes safely via paginated hex slices.",
            availability = ModuleAvailability.INSPECT_ONLY,
            targetPhase = "Phase 1 inspect / Phase 2 deep analysis",
            supportsDirectInspect = true,
            supportedExtensions = listOf("dtb", "dtbo", "elf", "mbn", "bin", "so"),
            capabilities = listOf(
                CapabilityItem("DTB / DTBO Header Inspection", "Parse Flattened Device Tree (0xD00DFEED) and Android DTBO table (0xD7B7AB1E) headers.", true, "Phase 1"),
                CapabilityItem("ELF / MBN-ELF Identification", "Decode ELF class, endianness, object type, and architecture (AArch64, ARM, x86_64, RISC-V).", true, "Phase 1"),
                CapabilityItem("Streaming Hex Viewer", "Browse bounded 1 KiB hex/ASCII windows at arbitrary offsets without exhausting RAM.", true, "Phase 1"),
                CapabilityItem("Deep MBN & DTB Tree Parsing", "Parse Qualcomm MBN hash segments and full FDT node/property trees.", false, "Phase 2")
            )
        ),
        EngineeringModuleDescriptor(
            id = ModuleId.ARCHIVEFORGE,
            name = "ArchiveForge",
            shortDescription = "Archive header detection now; full extraction & creation in Phase 2.",
            purpose = "Detect ZIP, GZIP, XZ, 7Z, TAR, ZSTD, LZ4, and BZIP2 archives reliably today, with streaming browsing and extraction scheduled for Phase 2.",
            availability = ModuleAvailability.PLANNED,
            targetPhase = "Phase 2",
            supportsDirectInspect = true,
            supportedExtensions = listOf("zip", "apk", "tar", "gz", "xz", "br", "7z", "zst", "lz4", "bz2"),
            capabilities = listOf(
                CapabilityItem("Container Signature Detection", "Detect ZIP, GZIP, XZ, 7Z, TAR, ZSTD, LZ4, and BZIP2 headers accurately.", true, "Phase 1"),
                CapabilityItem("Browse Archive Contents", "List entries, compression ratios, and metadata inside supported archives.", false, "Phase 2"),
                CapabilityItem("Selective Extraction & Creation", "Extract selected entries or create ZIP/TAR/GZIP/XZ archives with integrity checks.", false, "Phase 2")
            )
        ),
        EngineeringModuleDescriptor(
            id = ModuleId.DROIDDOCTOR,
            name = "DroidDoctor",
            shortDescription = "ROM ZIP diagnostics, structure validation, and report generation.",
            purpose = "Diagnose ROM packages, missing components, compatibility hints, and log files once ArchiveForge and core parsers are complete.",
            availability = ModuleAvailability.PLANNED,
            targetPhase = "Phase 4",
            supportsDirectInspect = false,
            supportedExtensions = listOf("zip", "log", "txt"),
            capabilities = listOf(
                CapabilityItem("ROM Structure Validation", "Verify expected partitions, payload or image sets inside ROM ZIP packages.", false, "Phase 4"),
                CapabilityItem("Log File Diagnostics", "Highlight fatal errors, tombstones, and build/boot issues in logs.", false, "Phase 4"),
                CapabilityItem("Exportable Diagnostic Reports", "Generate structured markdown/text diagnostic summaries.", false, "Phase 4")
            )
        ),
        EngineeringModuleDescriptor(
            id = ModuleId.DROIDTERMINAL,
            name = "DroidTerminal",
            shortDescription = "Controlled workspace-aware developer terminal (non-root by default).",
            purpose = "Provide a safe local developer command shell scoped to user workspaces without requesting elevated privileges by default.",
            availability = ModuleAvailability.PLANNED,
            targetPhase = "Phase 4",
            supportsDirectInspect = false,
            supportedExtensions = listOf("sh"),
            capabilities = listOf(
                CapabilityItem("Controlled Local Execution", "Run safe non-root utilities inside a scoped workspace environment.", false, "Phase 4"),
                CapabilityItem("History & Output Management", "Persist command history, copy output, and clear terminal buffers.", false, "Phase 4")
            )
        ),
        EngineeringModuleDescriptor(
            id = ModuleId.ROMWORKSPACE,
            name = "ROMWorkspace",
            shortDescription = "Scoped-storage project workspaces, recent files, and storage info.",
            purpose = "Organize ROM and firmware development projects using Android Storage Access Framework folders while respecting scoped storage.",
            availability = ModuleAvailability.AVAILABLE,
            targetPhase = "Phase 1 Foundation",
            supportsDirectInspect = false,
            supportedExtensions = emptyList(),
            capabilities = listOf(
                CapabilityItem("Create & Open SAF Workspaces", "Link persistent user-selected folders as named engineering workspaces.", true, "Phase 1"),
                CapabilityItem("Integrated SAF File Manager", "Browse, sort, search, rename, copy, move, delete with confirmation, multi-select, and preview files.", true, "Phase 1"),
                CapabilityItem("Recent Projects & Notes", "Track workspace descriptions, creation dates, and last opened timestamps.", true, "Phase 1"),
                CapabilityItem("Project Config Export", "Export and import portable workspace configuration manifests.", false, "Phase 4")
            )
        )
    )

    val supportedFormats: List<SupportedFormatReference> = listOf(
        SupportedFormatReference("Android Boot Image (v0–v4)", listOf("img"), FormatCategory.BOOT_IMAGE, ModuleId.BOOTFORGE, "Header detection & metadata", "Component unpack / repack"),
        SupportedFormatReference("Vendor Boot Image (v3–v4)", listOf("img"), FormatCategory.BOOT_IMAGE, ModuleId.BOOTFORGE, "Header detection & metadata", "Component unpack / repack"),
        SupportedFormatReference("Android Sparse Image", listOf("img", "bin"), FormatCategory.PARTITION_IMAGE, ModuleId.IMAGEFORGE, "Header detection & raw size estimate", "Sparse ↔ raw conversion"),
        SupportedFormatReference("OTA Payload (CrAU)", listOf("bin"), FormatCategory.OTA_PAYLOAD, ModuleId.PAYLOADFORGE, "Header & signature offset inspection", "Manifest decode & extraction"),
        SupportedFormatReference("Dynamic Partition (super.img)", listOf("img"), FormatCategory.PARTITION_IMAGE, ModuleId.PARTITIONFORGE, "LpMetadataGeometry detection", "Logical partition table & extraction"),
        SupportedFormatReference("Device Tree Blob (DTB)", listOf("dtb"), FormatCategory.FIRMWARE, ModuleId.FIRMWAREFORGE, "FDT header inspection", "Node & property viewer"),
        SupportedFormatReference("Android DTBO Table", listOf("dtbo", "img"), FormatCategory.FIRMWARE, ModuleId.FIRMWAREFORGE, "DTBO table header inspection", "Entry extraction"),
        SupportedFormatReference("ELF / MBN-wrapped ELF", listOf("elf", "mbn", "so"), FormatCategory.FIRMWARE, ModuleId.FIRMWAREFORGE, "ELF header & architecture decode", "MBN hash segment & symbols"),
        SupportedFormatReference("ZIP / APK", listOf("zip", "apk"), FormatCategory.ARCHIVE, ModuleId.ARCHIVEFORGE, "Magic-byte detection", "Browse, extract, create"),
        SupportedFormatReference("GZIP / XZ / 7Z / TAR / ZSTD / LZ4 / BZIP2", listOf("gz", "xz", "7z", "tar", "zst", "lz4", "bz2"), FormatCategory.ARCHIVE, ModuleId.ARCHIVEFORGE, "Magic-byte detection", "Browse & extract (Phase 2)"),
        SupportedFormatReference("Brotli (raw stream)", listOf("br"), FormatCategory.ARCHIVE, ModuleId.ARCHIVEFORGE, "Extension hint only (no magic)", "Decompression (Phase 2)"),
        SupportedFormatReference("Logs / Properties / Scripts", listOf("log", "txt", "prop", "json", "xml", "sh", "rc"), FormatCategory.TEXT_CONFIG, ModuleId.DROIDDOCTOR, "UTF-8 text & hex preview", "Diagnostics (Phase 4)")
    )

    fun byId(id: ModuleId): EngineeringModuleDescriptor =
        modules.first { it.id == id }
}
