package com.xneon.forgix.core.engine

import com.xneon.forgix.core.model.CapabilityItem
import com.xneon.forgix.core.model.CapabilityState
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
            shortDescription = "Unpack/repack boot & recovery images, ramdisk CPIO, kernel & AVB inspect.",
            purpose = "Inspect, unpack, edit CPIO ramdisks (GZIP/LZ4/XZ/ZSTD/Raw), inspect Linux kernel & AVB/vbmeta headers, and repack Android boot (v0–v4) & vendor_boot (v3–v4) images with alignment & boundary verification.",
            availability = ModuleAvailability.AVAILABLE,
            targetPhase = "v1.1 Expanded",
            supportsDirectInspect = true,
            supportedExtensions = listOf("img", "cpio"),
            capabilities = listOf(
                CapabilityItem("Boot & Vendor Boot Parsing", "Validate ANDROID! (v0–v4), VNDRBOOT (v3–v4), v4 ramdisk tables, and bootconfig.", true, "Available", CapabilityState.AVAILABLE),
                CapabilityItem("Ramdisk CPIO Unpack & Repack", "Detect GZIP/LZ4 Legacy/Framed/XZ/ZSTD/BZIP2/Raw, preserve modes/symlinks/070702 CRC, unpack & rebuild CPIO with TRAILER!!! verification.", true, "Available", CapabilityState.AVAILABLE),
                CapabilityItem("Kernel & AVB 2.0 Inspection", "Identify ARM64/ARM32 Linux kernel headers, release strings, appended DTB, AVBf footers & AVB0 vbmeta descriptors.", true, "Inspect Only", CapabilityState.INSPECT_ONLY, "Modifying signed boot/vbmeta images invalidates original signatures; re-signing requires user keys outside FORGIX."),
                CapabilityItem("Verified Component & Folder Repack", "Replace kernel/ramdisk/DTB/bootconfig or repack from directory with post-write header & boundary checks.", true, "Available", CapabilityState.AVAILABLE)
            )
        ),
        EngineeringModuleDescriptor(
            id = ModuleId.IMAGEFORGE,
            name = "ImageForge",
            shortDescription = "EXT2/3/4 unpack/repack, sparse ↔ raw, DAT.BR & FS inspection.",
            purpose = "Includes General Image Unpacker & Repacker (EXT2/3/4 unpack/repack preserving modes & SELinux contexts with boot.img guard), sparse ↔ raw conversion, Brotli decompression, transfer-list IMG reconstruction, and EROFS/F2FS/SquashFS header inspection.",
            availability = ModuleAvailability.AVAILABLE,
            targetPhase = "v1.1 Expanded",
            supportsDirectInspect = true,
            supportedExtensions = listOf("img", "bin", "raw", "br", "dat"),
            capabilities = listOf(
                CapabilityItem("General IMG Unpack & Repack (EXT2/3/4)", "Auto-detect raw or sparse EXT2/3/4 images, unpack files with POSIX/SELinux manifest, and verify rebuilt EXT4 images.", true, "Available", CapabilityState.AVAILABLE),
                CapabilityItem("EROFS / F2FS / SquashFS Inspection", "Validate superblocks, block sizes, and format headers safely.", true, "Inspect Only", CapabilityState.INSPECT_ONLY, "Read-only inspection only; EROFS, F2FS, and SquashFS extraction/writing are not implemented."),
                CapabilityItem("Sparse ↔ Raw Streaming Conversion", "Inspect RAW/FILL/DONT_CARE/CRC32 chunks and stream-convert sparse ↔ raw with SHA-256.", true, "Available", CapabilityState.AVAILABLE),
                CapabilityItem("DAT.BR & Transfer-List Reconstruction", "Decompress *.new.dat.br and reconstruct v1–v4 full-OTA partition IMGs.", true, "Partial", CapabilityState.PARTIAL, "Supports full-OTA new/zero/erase; incremental move/bsdiff/imgdiff transfer commands require base partition blocks.")
            )
        ),
        EngineeringModuleDescriptor(
            id = ModuleId.PAYLOADFORGE,
            name = "PayloadForge",
            shortDescription = "OTA payload.bin decode, extraction (full + SOURCE_COPY) & manifest diff.",
            purpose = "Decode Android A/B OTA payload.bin (CrAU) manifests, compare two payload manifests, export reports, and extract full-OTA or SOURCE_COPY partitions with manifest SHA-256 verification.",
            availability = ModuleAvailability.AVAILABLE,
            targetPhase = "v1.1 Expanded",
            supportsDirectInspect = true,
            supportedExtensions = listOf("bin"),
            capabilities = listOf(
                CapabilityItem("CrAU Manifest, Diff & Report Export", "Inspect format/group/hash/op breakdowns, compare two payload.bin files, and export Markdown reports.", true, "Available", CapabilityState.AVAILABLE),
                CapabilityItem("Partition Extraction", "Extract REPLACE/BZ/XZ/ZSTD/ZERO/DISCARD ops directly, plus SOURCE_COPY when supplied a matching base .img.", true, "Partial", CapabilityState.PARTIAL, "Binary delta ops (BSDIFF, BROTLI_BSDIFF, PUFFDIFF, ZUCCHINI) require native binary diff engines and are honestly blocked.")
            )
        ),
        EngineeringModuleDescriptor(
            id = ModuleId.PARTITIONFORGE,
            name = "PartitionForge",
            shortDescription = "Dynamic super.img inspect, logical extract & verified super repack.",
            purpose = "Inspect Android super.img LibLP v10.x geometry, slots, groups, and extents; extract logical partitions; and replace partition images to reconstruct aligned raw or sparse super.img with self-verification.",
            availability = ModuleAvailability.AVAILABLE,
            targetPhase = "v1.1 Expanded",
            supportsDirectInspect = true,
            supportedExtensions = listOf("img"),
            capabilities = listOf(
                CapabilityItem("LibLP Metadata & Group Quota Analysis", "Validate LpMetadataGeometry, LpMetadataHeader v10.x, group budgets, and extents.", true, "Available", CapabilityState.AVAILABLE),
                CapabilityItem("Logical Partition Extraction", "Stream-extract system, vendor, product, system_ext, odm, and linear/zero extents with SHA-256.", true, "Available", CapabilityState.AVAILABLE),
                CapabilityItem("Super.img Replacement & Rebuild", "Replace logical partition .img files respecting group max_size and alignment, write raw or sparse super.img, and verify LibLP checksums.", true, "Available", CapabilityState.AVAILABLE, "Operates strictly on image files offline; never writes to physical device partitions.")
            )
        ),
        EngineeringModuleDescriptor(
            id = ModuleId.FIRMWAREFORGE,
            name = "FirmwareForge",
            shortDescription = "DTB tree/edit/rebuild/diff, DTBO extract, ELF/MBN inspect & hex view.",
            purpose = "Parse & edit DTB device tree properties with canonical v17 rebuild/verify, compare DTBs, extract DTBO entries, and inspect ELF32/ELF64 segments/symbols, Qualcomm MBN headers, and raw hex slices.",
            availability = ModuleAvailability.AVAILABLE,
            targetPhase = "v1.1 Expanded",
            supportsDirectInspect = true,
            supportedExtensions = listOf("dtb", "dtbo", "elf", "mbn", "bin", "so"),
            capabilities = listOf(
                CapabilityItem("DTB Structural Parser, Diff & Property Editor", "Inspect FDT nodes/props, compare two DTBs, modify properties safely, and serialize/re-verify canonical v17 DTB.", true, "Available", CapabilityState.AVAILABLE, "Direct binary DTB editing supported; full DTS text compiler is not bundled."),
                CapabilityItem("DTBO Table & DTB Entry Extraction", "Validate DTBO header/entries and extract individual embedded .dtb slices.", true, "Available", CapabilityState.AVAILABLE),
                CapabilityItem("ELF32/64, MBN & Streaming Hex Viewer", "Decode class, machine, sections, symbols, MBN segments, and bounded 1 KiB hex slices.", true, "Inspect Only", CapabilityState.INSPECT_ONLY, "ELF and MBN patching/disassembly are not supported.")
            )
        ),
        EngineeringModuleDescriptor(
            id = ModuleId.ARCHIVEFORGE,
            name = "ArchiveForge",
            shortDescription = "Browse/extract all formats, encrypted detect & ZIP/TAR.* creation.",
            purpose = "Stream-inspect & extract ZIP, TAR, TAR.GZ/XZ/BZ2/ZST, GZIP, XZ, BZIP2, Brotli, ZSTD, LZ4, and 7Z with Zip-Slip, encryption, and bomb guards; create verified ZIP, TAR, TAR.GZ, TAR.XZ, TAR.BZ2, and TAR.ZST archives.",
            availability = ModuleAvailability.AVAILABLE,
            targetPhase = "v1.1 Expanded",
            supportsDirectInspect = true,
            supportedExtensions = listOf("zip", "apk", "tar", "gz", "tgz", "xz", "txz", "br", "7z", "zst", "lz4", "bz2"),
            capabilities = listOf(
                CapabilityItem("Streaming Browser & Text Preview", "List entries, compression ratios, encrypted-entry flags, and nested archive hints.", true, "Available", CapabilityState.AVAILABLE, "Detects password-protected ZIP/7Z entries honestly; password decryption is not supported."),
                CapabilityItem("Safe Selective & Full Extraction", "Extract entries with Zip-Slip normalization, symlink skipping, and configurable bomb limits.", true, "Available", CapabilityState.AVAILABLE),
                CapabilityItem("Archive Creation (ZIP & TAR Families)", "Create verified ZIP, TAR, TAR.GZ, TAR.XZ, TAR.BZ2, and TAR.ZST archives with SHA-256.", true, "Partial", CapabilityState.PARTIAL, "7Z creation is not implemented in this release.")
            )
        ),
        EngineeringModuleDescriptor(
            id = ModuleId.DROIDDOCTOR,
            name = "DroidDoctor",
            shortDescription = "Deep ROM ZIP & folder diagnostics, duplicate/symlink/AVB checks.",
            purpose = "Diagnose ROM ZIP packages and extracted SAF ROM directories for Zip-Slip, duplicate paths, symlinks, build.prop metadata, payload/boot headers, AVB vbmeta presence, and export Markdown reports.",
            availability = ModuleAvailability.AVAILABLE,
            targetPhase = "v1.1 Expanded",
            supportsDirectInspect = true,
            supportedExtensions = listOf("zip"),
            capabilities = listOf(
                CapabilityItem("ROM ZIP & Folder Structural Audit", "Check Zip-Slip, duplicates, long paths, ZIP symlinks, build.prop, boot/payload headers, AVB presence, and SHA-256.", true, "Available", CapabilityState.AVAILABLE, "Static diagnostics never claim or guarantee flashing safety."),
                CapabilityItem("Exportable Diagnostic Reports", "Structured findings with Location, Evidence, and Suggested Investigation in Markdown.", true, "Available", CapabilityState.AVAILABLE)
            )
        ),
        EngineeringModuleDescriptor(
            id = ModuleId.DROIDTERMINAL,
            name = "DroidTerminal",
            shortDescription = "Controlled workspace developer shell (boot/dtb/elf/prop/grep/cmp).",
            purpose = "Safe local workspace command interpreter with real file inspection utilities (help, man, ls, pwd, stat, inspect, boot, dtb, elf, prop, cat, head, grep, cmp, hash, hex, strings, unzip-list, df, uname, history).",
            availability = ModuleAvailability.AVAILABLE,
            targetPhase = "v1.1 Expanded",
            supportsDirectInspect = false,
            supportedExtensions = listOf("sh"),
            capabilities = listOf(
                CapabilityItem("Controlled Local Engineering Shell", "Workspace-scoped inspection, search (grep), prop parsing, binary compare (cmp), and header tools.", true, "Available", CapabilityState.AVAILABLE),
                CapabilityItem("Privilege Isolation", "Explicitly blocks su, sudo, dd, fastboot, flash, rm, chmod, and elevated operations.", true, "Available", CapabilityState.AVAILABLE)
            )
        ),
        EngineeringModuleDescriptor(
            id = ModuleId.ROMWORKSPACE,
            name = "ROMWorkspace",
            shortDescription = "ROM projects, ROM Modifier, Porting Compatibility & Vendor Configs.",
            purpose = "Organize ROM projects over SAF, modify recovery/raw ROM ZIPs & build.prop non-destructively with verified rebuilds, and run Source vs Target Porting Compatibility analysis across build.prop, fstab, SELinux, VINTF, kernel & hardware.",
            availability = ModuleAvailability.AVAILABLE,
            targetPhase = "v1.1 Expanded",
            supportsDirectInspect = false,
            supportedExtensions = emptyList(),
            capabilities = listOf(
                CapabilityItem("Project Workspaces & SAF File Manager", "Create/rename workspaces, browse, multi-select, copy/move, rename, delete, import, export JSON.", true, "Available", CapabilityState.AVAILABLE),
                CapabilityItem("ROM Modification Studio", "Inspect ROM layout, edit build.prop safely, replace/add ZIP entries, and rebuild verified recovery ROM ZIPs.", true, "Partial", CapabilityState.PARTIAL, "Direct ZIP rebuild applies to recovery/raw ROM ZIPs; A/B payload.bin ZIPs require partition extraction."),
                CapabilityItem("ROM Porting & Vendor Config Analyzer", "Compare SoC, ABI, Android/VNDK, kernel, boot header, super layout, DTB/DTBO, fstab/encryption, SELinux, VINTF HALs & .ko modules.", true, "Available", CapabilityState.AVAILABLE, "Static comparison never guarantees a bootable port or fabricates missing vendor blobs.")
            )
        )
    )

    val supportedFormats: List<SupportedFormatReference> = listOf(
        SupportedFormatReference("Android Boot & Vendor Boot (v0–v4)", listOf("img", "cpio"), FormatCategory.BOOT_IMAGE, ModuleId.BOOTFORGE, "Inspect, unpack/edit/repack CPIO ramdisk, kernel/AVB inspect & aligned boot repack", "AVB private-key re-signing external"),
        SupportedFormatReference("EXT2 / EXT3 / EXT4 Image", listOf("img", "raw"), FormatCategory.PARTITION_IMAGE, ModuleId.IMAGEFORGE, "Inspect, unpack (direct + indirect blocks, POSIX/SELinux manifest) & repack EXT4", "Complete"),
        SupportedFormatReference("Android Sparse Image", listOf("img", "bin"), FormatCategory.PARTITION_IMAGE, ModuleId.IMAGEFORGE, "Sparse ↔ raw conversion & wrapped EXT4/super peek", "Complete"),
        SupportedFormatReference("EROFS / F2FS / SquashFS Image", listOf("img"), FormatCategory.PARTITION_IMAGE, ModuleId.IMAGEFORGE, "Superblock & magic inspection only", "Read-only (Inspect Only)"),
        SupportedFormatReference("OTA Payload (CrAU)", listOf("bin"), FormatCategory.OTA_PAYLOAD, ModuleId.PAYLOADFORGE, "Manifest decode/diff & full-OTA + SOURCE_COPY (with base IMG) extract", "Binary deltas (BSDIFF/PUFFDIFF) unsupported"),
        SupportedFormatReference("Dynamic Partition (super.img)", listOf("img"), FormatCategory.PARTITION_IMAGE, ModuleId.PARTITIONFORGE, "LibLP inspect, logical extract & verified raw/sparse super.img repack", "Offline image files only"),
        SupportedFormatReference("Device Tree (DTB / DTBO)", listOf("dtb", "dtbo"), FormatCategory.FIRMWARE, ModuleId.FIRMWAREFORGE, "Parse, DTB property edit & verified v17 rebuild, diff & DTBO entry extract", "DTS text compiler excluded"),
        SupportedFormatReference("ELF / Qualcomm MBN", listOf("elf", "mbn", "so"), FormatCategory.FIRMWARE, ModuleId.FIRMWAREFORGE, "ELF32/64 headers/sections/symbols & MBN validation", "Read-only (Inspect Only)"),
        SupportedFormatReference("ZIP / APK", listOf("zip", "apk"), FormatCategory.ARCHIVE, ModuleId.ARCHIVEFORGE, "Browse, encrypted detect, preview, extract, create & ROM ZIP rebuild", "Encrypted extraction unsupported"),
        SupportedFormatReference("TAR / TAR.GZ / TAR.XZ / TAR.BZ2 / TAR.ZST", listOf("tar", "tgz", "txz", "tbz2", "zst"), FormatCategory.ARCHIVE, ModuleId.ARCHIVEFORGE, "Browse, preview, extract & multi-file archive creation", "Complete"),
        SupportedFormatReference("Single Streams (GZ/XZ/BZ2/BR/ZST/LZ4) & 7Z", listOf("gz", "xz", "bz2", "br", "zst", "lz4", "7z"), FormatCategory.ARCHIVE, ModuleId.ARCHIVEFORGE, "Inspect & safe extract (plus encrypted 7Z detection)", "7Z creation & encrypted 7Z extract unsupported"),
        SupportedFormatReference("DAT.BR + transfer.list (v1–v4)", listOf("br", "dat", "list"), FormatCategory.PARTITION_IMAGE, ModuleId.IMAGEFORGE, "Brotli decompress & full-OTA partition IMG reconstruction", "Incremental patches require base blocks"),
        SupportedFormatReference("Vendor/Porting Configs (.prop/fstab/.rc/VINTF/SELinux)", listOf("prop", "rc", "xml", "mk"), FormatCategory.TEXT_CONFIG, ModuleId.ROMWORKSPACE, "Parse & Source vs Target ROM Porting Compatibility Analyzer", "Static analysis only (no boot guarantee)"),
        SupportedFormatReference("Pictures (PNG / JPEG / WebP / GIF / BMP)", listOf("png", "jpg", "jpeg", "webp", "gif", "bmp"), FormatCategory.IMAGE_MEDIA, ModuleId.IMAGEFORGE, "Header resolution detect & downsampled picture preview", "Raster image editing excluded"),
        SupportedFormatReference("ROM Packages & Logs", listOf("zip", "log", "txt"), FormatCategory.TEXT_CONFIG, ModuleId.DROIDDOCTOR, "Deep ROM ZIP/folder diagnostics, duplicate/symlink/AVB checks & Markdown export", "Complete")
    )

    fun byId(id: ModuleId): EngineeringModuleDescriptor =
        modules.first { it.id == id }
}
