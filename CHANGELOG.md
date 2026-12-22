# Changelog

All notable changes to XNEON FORGIX are documented here.

## [1.2.0] — Complete Performance, Memory & Architecture Optimization

### Performance & Memory
- **ImageForge Raw ↔ Sparse (`ImageForgeEngine`)**: Eliminated per-block `ByteArray.copyOf()` and boxed `.all { it == 0 }` allocations in `rawToSparse` using an unboxed 4-byte pattern classifier, single reusable contiguous raw staging buffer (up to 4 MiB), reused 12-byte chunk header buffer, and 128 KiB buffered streaming. Added cached FILL buffer and `ByteReader.toHexLower` lookup formatting in `sparseToRaw`.
- **CPIO & LZ4 Legacy (`CpioRamdiskEngine`)**: Replaced the per-block 10 MiB `ByteArray` ring allocation in `decodeLz4RawBlock` with an adaptive reusable ring buffer inside `Lz4LegacyInputStream`, eliminated per-block `ByteArrayOutputStream` resizing in `Lz4LegacyOutputStream`, replaced per-entry temporary file creation in `070702` CRC packing with a single reusable 512 KiB in-memory scratch buffer (with single overflow temp file for larger files), and replaced `String.format` 14-arg CPIO header formatting with a direct nibble writer.
- **PayloadForge, PartitionForge, BootForge, EXT & Hashing**:
  - Buffered `PayloadForgeEngine` compressed streams (`BufferedInputStream`), hoisted I/O buffers outside the op loop, and added multi-block `SOURCE_COPY` batching.
  - Fixed a potential large tail zero-pad heap allocation (`ByteArray(pad.toInt())`) in `PartitionForgeEngine.repackSuper` by streaming zeroes in 64 KiB chunks and hoisting `LP_TARGET_TYPE_ZERO` buffers.
  - Cached indirect block pointer tables in `ExtImageEngine` (`ExtInodeInputStream`) and increased `Sha256Hasher` / `BootForgeEngine` / `DatBrEngine` / `SafFileRepository` buffers to 128 KiB with lock-free lookup hex encoding.

### UI, Startup & Threading
- Removed synchronous `runBlocking` preference reads from `MainActivity.onCreate()` in favor of async IO loading gated cleanly by Android `SplashScreen`.
- Moved `Window.OnFrameMetricsAvailableListener` callbacks off `Looper.getMainLooper()` onto a dedicated background `HandlerThread` cleaned up in `onDestroy()`.
- Deferred `TempCleanupWorker` WorkManager initialization off `Application.onCreate()` main thread using `ExistingWorkPolicy.KEEP`.
- Moved initial `collectStorageSnapshot()` directory scans onto `Dispatchers.IO`, scoped `tasks`/`recentFiles`/`workspaces` Flow collection out of `ForgixAppRoot` into individual destination screens (eliminating root `NavHost` recomposition storms during active background jobs), and added explicit `key` + `contentType` slots on `HomeDashboardScreen`.

### Verified
- Added `OptimizationBenchmarkTest` and `OptimizationStressAndStabilityTest` verifying before/after CI throughput, heap deltas, multi-block >4 MiB LZ4 round-trips, chunked `super.img` tail zero-padding, malformed input guards, and cooperative cancellation.

## [1.1.0] — Strict Complete Engineering Expansion

### Added
- **BootForge Expansion (`CpioRamdiskEngine`, `KernelAndAvbInspector`, `BootForgeEngine`)**:
  - Full SVR4 CPIO (`070701` newc / `070702` crc) ramdisk browser, unpacker (`forgix_cpio_metadata.json` preserving POSIX modes, UID/GID, mtime, symlinks), and repacker with pure-Kotlin LZ4 Legacy (`0x184C2102`), LZ4 Framed, GZIP, XZ, BZIP2, ZSTD, and Raw CPIO codecs plus post-write `"TRAILER!!!"` verification.
  - Linux kernel image inspector (ARM64 `Image`/`Image.gz`/`Image.lz4` `text_offset`, size, flags, `Linux version` banner, ARM32 `zImage`, appended DTB).
  - AVB 2.0 footer (`AVBf`) & `AVB0` vbmeta header/descriptor parser (`PROPERTY`, `HASH`, `HASHTREE`, `CHAIN_PARTITION`) with honest signature-invalidation warnings.
  - `vendor_boot v4` `vendor_ramdisk_table` fragment & `bootconfig` inspector + post-repack boot image header/alignment verifier.
- **PartitionForge Dynamic `super.img` Repacker (`PartitionForgeEngine.repackSuper`)**:
  - Replace logical partitions inside `super.img` respecting LibLP group `maximumSize` budgets and alignment, recalculate SHA-256 geometry/header/table checksums, output raw or sparse `super.img`, and self-verify with `inspectSuper`.
- **PayloadForge (`SOURCE_COPY`, Manifest Diff & Reports)**:
  - Extract `SOURCE_COPY` blocks using a user-supplied base partition image, compare two `payload.bin` manifests (`comparePayloads`), and export Markdown manifest/diff reports.
- **FirmwareForge Expansion (`FirmwareDtbEditor`)**:
  - Canonical FDT v17 binary-tree parser, property editor (`setStringProperty`, `setU32Property`, `removeProperty`), self-verifying DTB serializer, DTB comparator, and DTBO entry `.dtb` extraction.
- **ArchiveForge Expansion**:
  - Multi-format creation (`ZIP`, `TAR`, `TAR.GZ`, `TAR.XZ`, `TAR.BZ2`, `TAR.ZST`) plus honest encrypted/password-protected ZIP and 7Z detection.
- **ROM Modification Studio & ROM Porting Compatibility Analyzer (`RomEngineeringEngine`, `VendorConfigEngine`, `RomPortingEngine`, `RomEngineeringScreen`)**:
  - ROM ZIP inspection (`payload.bin`, `super.img`, `*.new.dat.br`, recovery ZIP, `build.prop`, `updater-script`, `metadata`), safe `build.prop` editing, non-destructive verified ROM ZIP rebuilding.
  - Multi-dimensional Source vs Target Porting Compatibility Analyzer (codename, SoC, ABI, Android/SDK/VNDK, kernel, boot header, partitions, DTB/DTBO, fstab encryption, init/ueventd/SELinux, VINTF HALs, `.ko` modules, subsystems) with explicit non-guarantee disclaimer and Markdown report export.
- **DroidDoctor, DroidTerminal & Task UX**:
  - DroidDoctor directory diagnostics, duplicate ZIP path / symlink / long path / `build.prop` / AVB checks, structured Location/Evidence/Suggestion findings.
  - DroidTerminal `man`, `boot`, `dtb`, `elf`, `prop`, `cat`, `head`, `grep`, and `cmp` commands; Task ETA display; low-storage preflight helper; honest operation-level `CapabilityState` (`Available`, `Inspect Only`, `Partial`, `Planned`).

### Verified
- Added `FullEngineeringExpansionTest` covering CPIO multi-compression round-trip, Kernel/AVB/v4-table parsing, `super.img` repack + group-quota guard, DTB edit/rebuild/diff, `SOURCE_COPY` payload extract + diff, TAR.* creation, ROM ZIP rebuild, Porting Analyzer, DroidDoctor, and DroidTerminal.

## [1.0.3] — Complete Engineering Capabilities, General Image Unpacker, Bug-Fix Hardening & Fluid Motion

### Added
- **General Image Unpacker & Repacker (`GeneralImageScreen` + `GeneralImageEngine` + `ExtImageEngine`)**:
  - Streaming inspection, extraction (`forgix_fs_metadata.json` preserving POSIX modes, UID/GID, symlinks, and `security.selinux` xattrs), File Manager editing/browsing, and verified EXT4/sparse-EXT4 repacking.
  - **Strict Android Boot Image Guard & Cross-Module Routing**: Automatically detects `boot.img`, `vendor_boot.img`, `init_boot.img`, and `recovery.img` via header validation, blocks wrong processing with an immediate warning, and provides 1-tap handoff to BootForge while preserving the selected file. Automatically routes `payload.bin`, `super.img`, DTB/DTBO/ELF/MBN, and archives to their dedicated tools.
  - Downsampled picture preview and dimension/header inspection for PNG, JPEG, WEBP, GIF, and BMP images, plus honest read-only structural inspection for EROFS, F2FS, and SquashFS.
- **GitHub Bug Reporting (`ForgixBugReportBuilder` + `ForgixBugReportDialog`)**:
  - Accessible from Settings, Settings → About, About FORGIX, and Help Center.
  - Structured issue composer (title, description, steps to reproduce, expected/actual behaviour, FORGIX version, Android version, device info) with opt-in sanitized diagnostic logs (`ForgixDiagnosticsLog`) opening `https://github.com/XNEON-Technologies/FORGIX/issues/new` after user review.
- **UI Frame Timing & Smooth Motion (`ForgixMotionSpecs`, `ForgixFrameDiagnostics`)**:
  - Responsive 180 ms anchor theme color interpolation, GPU-composited `graphicsLayer` press feedback, `AnimatedContent` state swaps, and real `Window.OnFrameMetricsAvailableListener` diagnostics (60/90/120 Hz frame pacing & jank counter) in Help Center while respecting reduced-motion settings.

### Fixed
- Eliminated `DisposableEffect` temporary-file deletion races during background task execution across BootForge, PayloadForge, PartitionForge, and ArchiveForge.
- Added `ReplaceFileCorruptionHandler` fallback in DataStore preferences and startup `runCatching` resilience in `MainActivity`.
- Added strict allocation caps on `PartitionForgeEngine` (`headerSize` and `tablesSize <= 16 MiB`) and bounds checks on `v3`/`v4` boot cmdline parsing to prevent crafted-header OOMs.
- Replaced stale Phase-1 `"planned"` copy across `FormatDetector`, `FormatsReferenceScreen`, `OnboardingScreen`, `README.md`, and `ARCHITECTURE.md`.

### Verified
- Added `GeneralImageAndExtTest` covering EXT4 Original → Unpack → Modify → Sparse Repack → Verify round-trip, boot.img guard & routing, picture media, malformed/truncated/crafted OOM inputs, and GitHub bug report sanitization.

## [1.0.2] — Global Immediate Unpack/Repack UX & Folder Repacking

### Added / Improved
- **Shared module UX components** (`ForgixModuleTopBar`, `ForgixModuleActionPanel`, `ForgixModuleAction`): Every engineering module now exposes its primary supported operations immediately on open — no prerequisite file selection required to reveal Unpack, Repack, Convert, Extract, Pack, Inspect, or Diagnose actions.
- **BootForge folder-based repacking**:
  - Clicking **Unpack** opens the Android file picker directly, validates the image header, and proceeds to the output folder picker. Now also saves the exact aligned header template (`boot_header.bin`) alongside extracted components and `boot_metadata.txt`.
  - Clicking **Repack** opens the Android folder picker directly, validates `boot_header.bin` (or falls back to a valid original `.img` in the folder) and required components, flags `OK` / `MODIFIED` / `MISSING` status, checks AVB warnings, and repacks to a non-colliding output image.
  - Added `BootForgeEngine.inspectUnpackedDirectory`, `BootForgeEngine.repackFromDirectory`, `BootForgeEngine.extractAlignedHeaderBytes`, and `BootForgeEngine.parseMetadataText` sharing a single aligned streaming repacker.
- **ImageForge immediate actions**: `Sparse → Raw`, `Raw → Sparse`, and `Inspect Image` are immediately accessible on tab 0; `Reconstruct IMG`, `Decompress .br`, `Pick DAT/BR`, and `Pick transfer.list` are immediately accessible on tab 1 with upfront `.br` / sparse validation.
- **PayloadForge & PartitionForge**: Expose **Unpack** and **Inspect** immediately; `PartitionForge` now explicitly detects sparse `super.img` files and guides users to convert via `ImageForge` first. Honestly notes read-only/extract-only status (no fake repack buttons).
- **FirmwareForge**: Exposes **Inspect** and **Hex Viewer** immediately with honest read-only note.
- **ArchiveForge folder packing**: Exposes **Unpack**, **Pack Folder** (SAF recursive folder-to-ZIP preserving relative paths via `SafFileRepository.collectFilesRecursively` with 5,000-file / 2 GiB safety caps), **Browse Archive**, and **Pack Files** immediately.
- **DroidDoctor, DroidTerminal & ROMWorkspace**: Unified top bars and immediate action panels; `DroidDoctor` shows `Diagnose ROM ZIP` immediately (plus `Export Report` once scanned); `DroidTerminal` adds quick workspace navigation and `Link Workspace` chip; `ROMWorkspace` upgrades project cards with clear `Import`, `Edit`, `Export JSON`, and `Remove` actions.
- **Dynamic release notes**: `.github/workflows/release.yml` now pulls the matching version section directly from `CHANGELOG.md` and omits uploading `.idsig` sidecars to releases.
- **Unit tests**: Added `BootDirRepackTest` covering `boot.img` v3 unpack-with-header + directory repack, missing header/component validation, and `vendor_boot.img` v4 directory repack round-trip.

## [1.0.1] — Smoothness & Frame-Pacing Performance Release

### Fixed / Improved
- **R8-optimized installable release APK** (`XNEON-FORGIX-v1.0.1-r8-debugsigned.apk`, ~4.5 MiB, non-debuggable) attached alongside the raw unsigned R8 APK so users no longer experience the 3–5× slower unoptimized debug interpreter build (66 MiB).
- **Eliminated full-tree recomposition storms**: Removed 25 root `animateColorAsState` slots in `ForgixTheme`; memoized `colorScheme`, `semanticColors`, `spacing`, and `typography`.
- **Compose Stability Configuration**: Added `compose_compiler_config.conf` marking pure immutable `:core:model` domain types as stable in both `:core:designsystem` and `:app` to enable recomposition skipping.
- **Zero-jank cards & emblem**: Upgraded `ForgixCard` to native hardware RenderThread `Surface(onClick)` ripple with memoized `BorderStroke` (removed per-card `animateColorAsState`, `collectIsPressedAsState`, and `graphicsLayer`); removed per-pill `animateColorAsState` in `ForgixStatusPill`; cached `ForgixLogo` paths using `drawWithCache`.
- **Flat recycled Tools list**: Replaced `AnimatedContent` + non-lazy `Column` + staggered `LaunchedEffect` timers in `ToolsScreen` with flat `LazyColumn` items using stable keys and `contentType`.
- **Dashboard & Activity smoothness**: Added `key` / `contentType` across `HomeDashboardScreen` lazy items, removed delayed entrance animations, replaced infinite pulsing placeholder loops with static lightweight skeleton bars, tightened transitions to `120 ms` tab fade / `190 ms` push-pop slide+fade, and throttled Room task-progress writes to 200 ms intervals in `ForgixTaskManager`.
- Fixed explicit `--prerelease` / `--prerelease=false` handling in `.github/workflows/release.yml`.

## [1.0.0-rc2] — Unified Motion System & Categorized Tools Hub

### Added / Improved
- Reaffirmed **single-app unified architecture**: one APK (`com.xneon.forgix`), one launcher icon, all 9 engineering modules opened strictly as internal screens.
- Added [ForgixMotion.kt](core/designsystem/src/main/kotlin/com/xneon/forgix/core/designsystem/ForgixMotion.kt) with unified motion tokens (`ForgixMotionSpecs`), subtle spring press feedback (`forgixPressScale`), staggered entrance (`ForgixAnimatedEntrance`), real-value animated counters (`ForgixAnimatedCounter`), smooth progress bar (`ForgixAnimatedProgressBar`), and lightweight loading placeholders (`ForgixPlaceholderBar`). All animations strictly honor the reduced-motion preference in Settings.
- Smoothly animated `ColorScheme` and `ForgixSemanticColors` transitions in `ForgixTheme` on Light/Dark and accent color changes.
- Upgraded `ForgixCard` (press scale + ripple + animated borders/size), `ForgixStatusPill` (animated color transitions), `ForgixLoadingState` (lightweight pulsing placeholder cards), and `ForgixConfirmDialog` (smooth scale+fade entry).
- Redesigned **Tools** screen into the 7 unified categories: `BOOT & RECOVERY`, `PARTITION & IMAGE`, `OTA & ROM`, `FIRMWARE`, `ARCHIVE`, `DIAGNOSTICS`, and `DEVELOPER UTILITIES`, with animated category filtering (`AnimatedContent`).
- Upgraded `NavHost` with directional fade+slide push/pop transitions and lighter crossfade for bottom-tab switches; added animated filled/outlined bottom navigation icons with subtle spring scale.
- Optimized `ForgixAppRoot` (`bottomNavRouteSet` hoisted, `activeTaskCount` memoized, single `navigateToModule` helper) and `HomeDashboardScreen` (memoized `modulePairs` & `quickActions`, stable `LazyColumn` keys, real animated counters).
- Enhanced `ActivityScreen` with `animateItem()`, `animateSize = true`, smooth progress bar, and animated running section visibility.
- Added unit tests in `ToolsCategoryTest` verifying all 9 modules map cleanly across categories.

## [1.0.0-rc1] — Phase 6 (QA, Docs & Release Candidate)

### Added
- **QA Edge-Case Test Suite** (`Phase6EdgeCaseTest`): Empty/truncated inputs, unsupported header versions, duplicate ZIP entry collision handling, DroidDoctor Zip-Slip & missing `transfer.list` checks, coroutine cancellation test, and module registry verification.
- **Release Pipeline** (`.github/workflows/release.yml`): Tag/manual workflow with tests, lint, optional encrypted-secret signing (`ANDROID_KEYSTORE_*`), R8 release APK assembly, SHA-256 checksum generation, and artifact upload.
- Updated `README.md`, `ARCHITECTURE.md`, and bumped version to `1.0.0-rc1` (`versionCode 1000`, channel `Release Candidate`).

## [0.5.0-alpha] — Phase 5 (Advanced Dashboard, Task Manager & Help Center)

### Added
- **In-App Help & Documentation Center** (`HelpCenterScreen`): Module directory, permissions & safety overview, format matrix shortcut, and real troubleshooting FAQ for common Android engineering scenarios.
- **Dashboard Live Task Summary**: Real-time counts for Active, Completed, Failed tasks, and linked Projects directly from Room.
- **Activity Processing Duration**: Shows exact measured duration (`ms` / `s` / `m s`) for completed/failed/cancelled tasks.
- Unified `navigateToModule(...)` routing across Home, Tools, Global Search, Format Matrix, Inspector, and Help Center.

## [0.4.0-alpha] — Phase 4 (DroidDoctor, DroidTerminal & Expanded ROMWorkspace)

### Added
- **DroidDoctor** (`AVAILABLE`): Streaming ROM ZIP diagnostics (layout detection, Zip-Slip path checks, `META-INF/com/android/metadata`, `boot.img` header check, whole-package SHA-256), categorized `ERROR`/`WARNING`/`INFO`/`UNSUPPORTED` findings, honest static-only safety disclaimer, and Markdown report export.
- **DroidTerminal** (`AVAILABLE`): Controlled non-root, workspace-aware developer terminal with built-in commands (`help`, `ls`, `pwd`, `stat`, `inspect`, `hash`, `hex`, `strings`, `unzip-list`, `df`, `uname`, `echo`, `history`, `about`, `clear`), explicit blocking of privileged commands (`su`, `sudo`, `dd`, `fastboot`, `flash`, `rm`, `chmod`, etc.), copy & clear output.
- **Expanded ROMWorkspace**: Project rename & description editing, SAF file import into workspace folders via task manager, and workspace metadata JSON export.
- Unit test suite `Phase4EnginesTest` covering DroidDoctor diagnostics + disclaimer and DroidTerminal security blocking + commands.

## [0.3.0-alpha] — Phase 3 (Android ROM Engineering)

### Added
- **BootForge** (`AVAILABLE`): Real boot/init_boot/recovery (`v0–v4`) and `vendor_boot` (`v3–v4`) parsing, component unpacking with SHA-256 metadata, component replacement, and page-aligned repacking.
- **ImageForge** (`AVAILABLE`): Android Sparse chunk table inspection (`RAW`, `FILL`, `DONT_CARE`, `CRC32`), streaming sparse→raw and two-pass streaming raw→sparse conversion (capped 4 MiB RAM coalescing buffer).
- **DAT.BR & Transfer-List Processing** inside ImageForge: Streaming Brotli decompression (explicitly separated from IMG reconstruction) plus `transfer.list` v1–v4 parsing and raw partition IMG reconstruction (`new`/`zero`/`erase`).
- **PayloadForge** (`AVAILABLE`): Pure-Kotlin fuzz-safe protobuf wire decoder for AOSP `DeltaArchiveManifest`, partition/op breakdown, selective & full extraction for `REPLACE`, `REPLACE_BZ`, `REPLACE_XZ`, `REPLACE_ZSTD`, `ZERO`, and `DISCARD` with SHA-256 verification and honest reporting of unsupported delta ops.
- **PartitionForge** (`AVAILABLE`): Read-only `super.img` `LpMetadataGeometry` & `LpMetadataHeader` v10.x parser (groups, partitions, extents) and streaming logical partition extraction (`LINEAR`/`ZERO` extents).
- Unit test suite `RomEnginesTest` covering boot v3 unpack/repack, sparse round-trip, payload CrAU extraction + SHA-256 check, DAT.BR reconstruction, and `super.img` logical partition extraction.

## [0.2.0-alpha] — Phase 2 (ArchiveForge & FirmwareForge)

### Added
- **ArchiveForge** (`AVAILABLE`): Streaming browse, selective/full extraction, and text preview for `ZIP`, `TAR`, `TAR.GZ`, `TAR.XZ`, `TAR.BZ2`, `TAR.ZST`, `GZIP`, `XZ`, `BZIP2`, `Brotli`, `ZSTD`, `LZ4` (framed), and `7Z`. Includes multi-file ZIP archive creation (compression levels 0–9) with SHA-256 verification.
- Archive security hardening: Zip-Slip/path traversal rejection, absolute/drive-letter blocking, symlink/special entry skipping, and configurable entry/size/compression-ratio bomb guards.
- **FirmwareForge** (`AVAILABLE`): Bounds-validated structural parsers for DTB (header, memory reserve map, node tree, properties, string table), DTBO (table header, per-entry bounds and FDT magic check), ELF32/ELF64 (program headers, section headers, `.shstrtab`, `.symtab`/`.dynsym` symbols), and MBN (ELF-wrapped hash segment + legacy v3–v7 heuristic variants).
- Integrated `ArchiveForgeScreen` and `FirmwareForgeScreen` wired directly from Home, Tools, and File Inspector.
- Dependencies added: Apache Commons Compress `1.27.1`, XZ for Java `1.10`, Brotli decoder `0.1.2`, `zstd-jni` `1.5.6-6`.
- Unit test suites `ArchiveEngineTest` and `FirmwareParsersTest` covering round-trips, Zip-Slip rejection, archive bomb limits, malformed/truncated inputs, and out-of-bounds checks.

## [0.1.0-alpha] — Phase 1 Foundation

### Added
- Multi-module Gradle project foundation (`:app`, `:core:model`, `:core:engine`, `:core:designsystem`, `:core:data`).
- Official XNEON FORGIX branding, custom vector emblem, adaptive/monochrome launcher icons, splash screen, and onboarding flow.
- Material 3 theme engine: Dark default (XNEON Orange), Light/Dark/System modes, 5 accent colors, Android 12+ Dynamic Color toggle, Compact/Comfortable density, animations toggle, and live preview card.
- 5-tab bottom navigation (`Home`, `Tools`, `Workspace`, `Activity`, `Settings`) with back stack state preservation.
- Home Dashboard with quick actions, all 9 module cards, recent activity, and real Android API system information.
- Global Search across modules, settings, recent files, workspaces, and supported formats.
- Streaming magic-byte format detection & header inspection for Android Boot (`v0–v4`), Vendor Boot (`v3–v4`), Android Sparse, OTA Payload (`CrAU`), Dynamic Partition (`super.img` `LpMetadataGeometry`), DTB, DTBO, ELF/MBN-ELF, and archive signatures (ZIP, APK, GZIP, XZ, 7Z, TAR, ZSTD, LZ4, BZIP2; Brotli extension hint only).
- Streaming paginated Hex Viewer (1 KiB slices, offset jump) and UTF-8 Text Preview (16 KiB cap).
- Integrated SAF File Manager with sort, filter, folder creation, rename, non-destructive streaming copy/move with size verification, delete confirmation, multi-select, and properties dialog.
- ROMWorkspace foundation backed by Room and persisted SAF tree permissions.
- Unified `ForgixTaskManager` with Room persistence, concurrency limit enforcement, exact byte progress reporting, cooperative cancellation, and optional notifications.
- Streaming SHA-256 digest task.
- Complete Settings (Appearance, General, Processing, Storage, Notifications, Privacy & Security, About) persisted in Jetpack DataStore, plus explicit manual GitHub Releases update checker.
- About FORGIX screen and Open-Source Acknowledgements screen.
- WorkManager `TempCleanupWorker` for optional automatic temp cleanup.
- JVM unit tests across `:core:model`, `:core:engine`, and `:core:data`.
- GitHub Actions workflows for automated CI testing, Android Lint, debug APK build/artifact upload, and manual unsigned release R8 check.
- Project documentation: `README.md`, `ARCHITECTURE.md`, `CONTRIBUTING.md`, `CHANGELOG.md`, `SECURITY.md`.
