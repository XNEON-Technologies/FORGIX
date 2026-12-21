# Changelog

All notable changes to XNEON FORGIX are documented here.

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
