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
            shortDescription = "Unpack & repack boot, vendor_boot, init_boot & recovery images.",
            purpose = "Inspect, unpack components, replace payloads, and repack Android boot images (v0–v4) and vendor_boot images (v3–v4) preserving header metadata and page alignment.",
            availability = ModuleAvailability.AVAILABLE,
            targetPhase = "Phase 3 Complete",
            supportsDirectInspect = true,
            supportedExtensions = listOf("img"),
            capabilities = listOf(
                CapabilityItem("Boot & Vendor Boot Parsing", "Validate ANDROID! (v0–v4) and VNDRBOOT (v3–v4) headers and component layouts.", true, "Phase 3"),
                CapabilityItem("Component Extraction", "Extract kernel, ramdisk, second, recovery_dtbo, dtb, vendor_ramdisk, and bootconfig with SHA-256 digests.", true, "Phase 3"),
                CapabilityItem("Replace & Aligned Repack", "Replace selected components and repack while preserving page alignment and original metadata.", true, "Phase 3")
            )
        ),
        EngineeringModuleDescriptor(
            id = ModuleId.IMAGEFORGE,
            name = "ImageForge",
            shortDescription = "Sparse ↔ raw conversion & DAT.BR transfer-list reconstruction.",
            purpose = "Inspect Android sparse chunk tables, stream-convert sparse↔raw images, decompress Brotli streams, and reconstruct raw partition images from *.new.dat.br + *.transfer.list.",
            availability = ModuleAvailability.AVAILABLE,
            targetPhase = "Phase 3 Complete",
            supportsDirectInspect = true,
            supportedExtensions = listOf("img", "bin", "raw", "br", "dat"),
            capabilities = listOf(
                CapabilityItem("Sparse Inspection & Conversion", "Inspect RAW/FILL/DONT_CARE/CRC32 chunks and stream-convert sparse ↔ raw with SHA-256.", true, "Phase 3"),
                CapabilityItem("Brotli Decompression (.dat.br)", "Decompress *.new.dat.br cleanly without confusing raw decompression for reconstructed IMG.", true, "Phase 3"),
                CapabilityItem("Transfer-List IMG Reconstruction", "Parse transfer.list (v1–v4) and reconstruct raw partition images for full-OTA new/zero/erase commands.", true, "Phase 3")
            )
        ),
        EngineeringModuleDescriptor(
            id = ModuleId.PAYLOADFORGE,
            name = "PayloadForge",
            shortDescription = "OTA payload.bin manifest decode & selective partition extraction.",
            purpose = "Decode Android A/B OTA payload.bin (CrAU) protobuf manifests, list partitions & operation types, and extract full-OTA partitions with SHA-256 verification.",
            availability = ModuleAvailability.AVAILABLE,
            targetPhase = "Phase 3 Complete",
            supportsDirectInspect = true,
            supportedExtensions = listOf("bin"),
            capabilities = listOf(
                CapabilityItem("CrAU & Protobuf Manifest", "Inspect format version, block size, dynamic groups, partition sizes, hashes, and operation breakdowns.", true, "Phase 3"),
                CapabilityItem("Selective Partition Extraction", "Extract supported full-OTA ops (REPLACE, REPLACE_BZ, REPLACE_XZ, REPLACE_ZSTD, ZERO, DISCARD) with SHA-256 verify.", true, "Phase 3"),
                CapabilityItem("Honest Delta Reporting", "Flags unsupported incremental delta ops (SOURCE_COPY, BSDIFF, BROTLI_BSDIFF, PUFFDIFF, etc.) clearly.", true, "Phase 3")
            )
        ),
        EngineeringModuleDescriptor(
            id = ModuleId.PARTITIONFORGE,
            name = "PartitionForge",
            shortDescription = "Dynamic partition super.img liblp inspector & extractor.",
            purpose = "Inspect Android super.img LP geometry, v10.x metadata header, partition groups, extents, and extract logical partitions safely read-only.",
            availability = ModuleAvailability.AVAILABLE,
            targetPhase = "Phase 3 Complete",
            supportsDirectInspect = true,
            supportedExtensions = listOf("img"),
            capabilities = listOf(
                CapabilityItem("LP Metadata Inspection", "Validate LpMetadataGeometry & LpMetadataHeader v10.x, groups, partitions, and extents.", true, "Phase 3"),
                CapabilityItem("Logical Partition Extraction", "Stream-extract system, vendor, product, system_ext, odm, and linear/zero extents with SHA-256.", true, "Phase 3")
            )
        ),
        EngineeringModuleDescriptor(
            id = ModuleId.FIRMWAREFORGE,
            name = "FirmwareForge",
            shortDescription = "Deep DTB, DTBO, ELF/MBN parsing, symbols & streaming hex viewer.",
            purpose = "Validate and inspect Flattened Device Trees, Android DTBO tables, ELF32/ELF64 segments/sections/symbols, Qualcomm MBN headers, and raw hex slices.",
            availability = ModuleAvailability.AVAILABLE,
            targetPhase = "Phase 2 Complete",
            supportsDirectInspect = true,
            supportedExtensions = listOf("dtb", "dtbo", "elf", "mbn", "bin", "so"),
            capabilities = listOf(
                CapabilityItem("DTB Structural Parser", "Validate FDT header, memory reserve map, node tree, properties, and string table offsets.", true, "Phase 2"),
                CapabilityItem("DTBO Table Parser", "Inspect DTBO header and validate every entry offset, size, ID, rev, and embedded FDT magic.", true, "Phase 2"),
                CapabilityItem("ELF32/64 & Symbols", "Decode class, endianness, machine, entry point, program headers, section headers, and .symtab/.dynsym symbols.", true, "Phase 2"),
                CapabilityItem("MBN Variant Inspector", "Detect ELF-wrapped MBN hash segments and legacy standalone MBN v3–v7 headers with bounds validation.", true, "Phase 2"),
                CapabilityItem("Streaming Hex Viewer", "Browse bounded 1 KiB hex/ASCII windows at arbitrary offsets without exhausting RAM.", true, "Phase 1")
            )
        ),
        EngineeringModuleDescriptor(
            id = ModuleId.ARCHIVEFORGE,
            name = "ArchiveForge",
            shortDescription = "Browse, preview, extract archives & create ZIPs safely.",
            purpose = "Stream-inspect and extract ZIP, TAR, TAR.GZ/XZ/BZ2/ZST, GZIP, XZ, BZIP2, Brotli, ZSTD, LZ4, and 7Z archives with Zip-Slip and archive-bomb protection, and create ZIP archives.",
            availability = ModuleAvailability.AVAILABLE,
            targetPhase = "Phase 2 Complete",
            supportsDirectInspect = true,
            supportedExtensions = listOf("zip", "apk", "tar", "gz", "tgz", "xz", "txz", "br", "7z", "zst", "lz4", "bz2"),
            capabilities = listOf(
                CapabilityItem("Streaming Archive Browser", "List entries, sizes, ratios, compression methods, and security warnings for multi-entry and stream formats.", true, "Phase 2"),
                CapabilityItem("Selective & Full Extraction", "Extract selected entries or full archives to SAF directories with progress, cancellation, and no silent overwrites.", true, "Phase 2"),
                CapabilityItem("ZIP Archive Creation", "Create ZIP archives from multiple selected files with configurable compression level (0–9) and SHA-256 verification.", true, "Phase 2"),
                CapabilityItem("Security Guards", "Blocks path traversal (Zip-Slip), skips symlinks/special entries, and enforces size/entry/ratio bomb limits.", true, "Phase 2"),
                CapabilityItem("Text Entry Preview", "Preview text/config files directly inside archives without extracting to disk.", true, "Phase 2")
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
        SupportedFormatReference("Device Tree Blob (DTB)", listOf("dtb"), FormatCategory.FIRMWARE, ModuleId.FIRMWAREFORGE, "Header, nodes, props & bounds check", "DTB diffing"),
        SupportedFormatReference("Android DTBO Table", listOf("dtbo", "img"), FormatCategory.FIRMWARE, ModuleId.FIRMWAREFORGE, "Table header & entry validation", "Entry extraction"),
        SupportedFormatReference("ELF / MBN-wrapped ELF", listOf("elf", "mbn", "so"), FormatCategory.FIRMWARE, ModuleId.FIRMWAREFORGE, "Headers, sections, symbols & MBN segments", "Disassembly (deferred)"),
        SupportedFormatReference("ZIP / APK", listOf("zip", "apk"), FormatCategory.ARCHIVE, ModuleId.ARCHIVEFORGE, "Browse, preview, extract & create ZIP", "Complete"),
        SupportedFormatReference("TAR / TAR.GZ / XZ / BZ2 / ZST / GZIP / LZ4 / 7Z", listOf("tar", "gz", "tgz", "xz", "txz", "bz2", "zst", "lz4", "7z"), FormatCategory.ARCHIVE, ModuleId.ARCHIVEFORGE, "Browse, preview & extract", "Non-ZIP archive creation"),
        SupportedFormatReference("Brotli (raw stream)", listOf("br"), FormatCategory.ARCHIVE, ModuleId.ARCHIVEFORGE, "Extension detect & streaming decompress", "DAT.BR reconstruction (Phase 3)"),
        SupportedFormatReference("Logs / Properties / Scripts", listOf("log", "txt", "prop", "json", "xml", "sh", "rc"), FormatCategory.TEXT_CONFIG, ModuleId.DROIDDOCTOR, "UTF-8 text & hex preview", "Diagnostics (Phase 4)")
    )

    fun byId(id: ModuleId): EngineeringModuleDescriptor =
        modules.first { it.id == id }
}
