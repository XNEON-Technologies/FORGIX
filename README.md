# XNEON FORGIX

**Engineer Without Limits.**

XNEON FORGIX is a native Android Engineering Toolkit built with Kotlin, Jetpack Compose, and Material 3 by **XNEON Technologies** (Developed By **Shivansh Ranjan Tripathi**).

- **Application ID**: `com.xneon.forgix`
- **Minimum Android**: Android 10 (API 29)
- **Target Architecture**: ARM64 (`arm64-v8a`)
- **License**: [GNU General Public License v3.0](LICENSE)
- **Website**: [https://xneon.store](https://xneon.store)
- **Repository**: [https://github.com/XNEON-Technologies/FORGIX](https://github.com/XNEON-Technologies/FORGIX)
- **Build Policy**: **GitHub Actions cloud runners only** (no local Android compilation required).

---

## Current Status — Phase 1 (Foundation & Inspection)

Only genuinely implemented and tested capabilities are listed as available.

### Implemented in Phase 1
- **Application Foundation & Identity**: Multi-module Gradle project (`:app`, `:core:model`, `:core:engine`, `:core:designsystem`, `:core:data`), custom geometric vector logo, adaptive & monochrome launcher icons, splash screen, and 3-page onboarding.
- **Material 3 Theme Engine**: Dark engineering default with XNEON Orange accent, Light/Dark/System modes, 5 accent palettes (XNEON Orange, Blue, Purple, Green, Red), Android 12+ Dynamic Color toggle, Compact/Comfortable interface density, animations toggle, and live appearance preview.
- **Navigation & Global Search**: 5-tab bottom navigation (`Home`, `Tools`, `Workspace`, `Activity`, `Settings`) with back stack state preservation and global search across modules, recent files, workspaces, settings, and supported formats.
- **Home Dashboard**: Header with search/activity badge/settings, welcome card, 6 functional quick actions, all 9 engineering module cards with honest status badges, recent activity, and real Android API system information.
- **Integrated SAF File Manager**: Browse user-selected Storage Access Framework folders, sort (name/size/date, asc/desc), filter/search, create folders, rename, non-destructive streaming copy/move with size verification, delete with confirmation, multi-select mode, and properties inspection. Strictly honors scoped storage (no `MANAGE_EXTERNAL_STORAGE`).
- **Streaming File Inspector & Hex Viewer**: Reads bounded samples (up to 8 KiB) for magic-byte identification, 1 KiB paginated hex/ASCII viewer with offset jump, 16 KiB UTF-8 text preview, and background streaming SHA-256 checksum tasks.
- **ROMWorkspace (Foundation)**: Create, open, annotate, and unlink persistent SAF project workspaces with Room storage and storage usage stats.
- **Unified Task Manager (`Activity`)**: Room-backed task history enforcing configured concurrency limits, byte-accurate progress (never faked), cooperative cancellation, and optional notifications.
- **Complete Settings (A–G)** persisted in Jetpack DataStore + **About FORGIX** screen with exact credits, GPLv3 license details, open-source acknowledgements, and explicit manual GitHub Releases update check.
- **GitHub Actions CI**: `.github/workflows/android-build.yml` runs unit tests, Android Lint, debug APK assembly, checksum verification, and artifact uploads.

---

## Supported Format Inspection (Phase 1)

| Format | Module | Phase 1 Status | Planned |
| --- | --- | --- | --- |
| Android Boot Image (`ANDROID!`, v0–v4) | BootForge | Magic & header field inspection | Component extract & repack (Phase 3) |
| Vendor Boot Image (`VNDRBOOT`, v3–v4) | BootForge | Magic & header field inspection | Component extract & repack (Phase 3) |
| Android Sparse Image (`0xED26FF3A`) | ImageForge | Header & estimated raw size | Sparse ↔ raw conversion (Phase 3) |
| OTA Payload (`CrAU`) | PayloadForge | Header & signature offsets | Manifest decode & extract (Phase 3) |
| Dynamic Partition (`super.img` `LpMetadataGeometry`) | PartitionForge | Geometry header at `0x0` / `0x1000` | Logical partition table & extract (Phase 3) |
| DTB (`0xD00DFEED`) / DTBO (`0xD7B7AB1E`) | FirmwareForge | Header inspection | Tree/entry parsing (Phase 2) |
| ELF / ELF-wrapped `.mbn` | FirmwareForge | Class, endianness, arch, type | MBN hash segments & symbols (Phase 2) |
| ZIP, APK, GZIP, XZ, 7Z, TAR, ZSTD, LZ4, BZIP2 | ArchiveForge | Magic-byte detection | Browse, extract, create (Phase 2) |
| Brotli (`.br`) | ArchiveForge | Extension hint only (no fixed magic) | Decompression (Phase 2) |
| Logs / Props / Text / JSON / XML / Scripts | DroidDoctor | UTF-8 text & hex preview | Diagnostics (Phase 4) |

Planned modules not yet implemented (`DroidDoctor`, `DroidTerminal`, archive extraction/creation, boot/image/payload/partition extraction & repacking) are explicitly marked **Inspect Only** or **Planned** in the app with no simulated functionality.

---

## Building (Remote GitHub Actions Only)

XNEON FORGIX is configured to build exclusively on GitHub-hosted runners:

1. Push to `main` or `dev/**`, open a pull request to `main`, or manually trigger **Android CI Build** (`workflow_dispatch`) under the repository **Actions** tab.
2. Download the built debug APK from the `XNEON-FORGIX-debug-apk` workflow artifact.
3. Optional: Run **Manual Release Build Check** to verify unsigned release R8/ProGuard shrinking.

---

## Known Limitations (Phase 1)

- No boot/ramdisk/payload/super extraction or repacking yet (scheduled for Phase 3).
- No archive browsing/extraction/creation yet (scheduled for Phase 2).
- No native C++/NDK/JNI layer (`libforgix_native`) yet; pure Kotlin streaming parsers are used in Phase 1 to keep CI fast and unit-testable.
- Only English UI strings are provided in Phase 1.
- No automatic partition flashing, root operations, or bootloader modifications.

---

## License

Licensed under the **GNU General Public License v3.0 (GPL-3.0)**. See [LICENSE](LICENSE).
