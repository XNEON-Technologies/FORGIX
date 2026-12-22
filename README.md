# XNEON FORGIX

**Engineer Without Limits.**

XNEON FORGIX is a native Android Engineering Toolkit built with Kotlin, Jetpack Compose, and Material 3 by **XNEON Technologies** (**Developed By Shivansh Ranjan Tripathi**).

- **Application ID**: `com.xneon.forgix`
- **Version**: `1.2.0` (Single Unified APK)
- **Minimum Android**: Android 10 (API 29)
- **Target Architecture**: ARM64 (`arm64-v8a`)
- **License**: [GNU General Public License v3.0](LICENSE)
- **Official Website**: [https://xneon.store](https://xneon.store)
- **Repository**: [https://github.com/XNEON-Technologies/FORGIX](https://github.com/XNEON-Technologies/FORGIX)
- **Build Policy**: **GitHub Actions cloud runners ONLY** — no local Android compilation.

---

## Complete Feature Matrix (v1.2.0)

All 9 core modules live inside one unified APK (`com.xneon.forgix`) with operation-level honest states (`AVAILABLE`, `INSPECT_ONLY`, `PARTIAL`, `PLANNED`) in [ModuleRegistry.kt](core/engine/src/main/kotlin/com/xneon/forgix/core/engine/ModuleRegistry.kt), alongside the integrated **General Image Unpacker & Repacker** and **ROM Modifier & Porting Studio**:

| Module / Tool | Operation Status | Implemented Capabilities & Honest Scope |
| --- | --- | --- |
| **BootForge** | `AVAILABLE` (`INSPECT_ONLY` for AVB) | `boot`/`init_boot`/`recovery` (`v0–v4`) & `vendor_boot` (`v3–v4`, fragment table + `bootconfig`); CPIO (`070701`/`070702`, `GZIP`, `LZ4 Legacy/Framed`, `XZ`, `BZIP2`, `ZSTD`, Raw) browse/unpack/edit/repack; Kernel `Image`/`zImage` inspect; AVB 2.0 `AVBf`/`AVB0` inspection; verified aligned repack. Modifying signed images invalidates AVB signatures. |
| **ImageForge + General Image Unpacker** | `AVAILABLE` / `INSPECT_ONLY` / `PARTIAL` | EXT2/3/4 raw & sparse unpack (`forgix_fs_metadata.json`, POSIX + UID/GID + symlinks + SELinux) & verified EXT4 repack, strict `boot.img` → BootForge guard, Sparse ↔ Raw streaming, `.new.dat.br` + `transfer.list` v1–4 full-OTA IMG reconstruction, picture preview, and read-only `EROFS`/`F2FS`/`SquashFS` header inspection. |
| **PayloadForge** | `PARTIAL` | CrAU `payload.bin` protobuf manifest decode, manifest diff, Markdown report, full-OTA extraction (`REPLACE`, `REPLACE_BZ`, `REPLACE_XZ`, `REPLACE_ZSTD`, `ZERO`, `DISCARD`), and `SOURCE_COPY` (with supplied base `.img`) + SHA-256 verification. Binary deltas (`BSDIFF`/`PUFFDIFF`) reported as unsupported. |
| **PartitionForge** | `AVAILABLE` | `super.img` LibLP v10.x geometry/group/quota inspection, logical partition extraction, and **verified raw/sparse `super.img` replacement & reconstruction** (enforcing group `maximum_size`). Offline images only. |
| **FirmwareForge** | `AVAILABLE` (`INSPECT_ONLY` ELF/MBN) | DTB FDT tree inspection, property editing + canonical v17 rebuild/verify, DTB diff, DTBO entry `.dtb` extraction, plus read-only ELF32/64, Qualcomm MBN, and paginated Hex Viewer. |
| **ArchiveForge** | `AVAILABLE` (`PARTIAL` Creation) | Browse/preview/extract `ZIP`, `TAR`, `TAR.GZ`, `TAR.XZ`, `TAR.BZ2`, `TAR.ZST`, `GZIP`, `XZ`, `BZIP2`, `Brotli`, `ZSTD`, `LZ4`, `7Z`; encrypted ZIP/7Z detection; **create verified `ZIP`, `TAR`, `TAR.GZ`, `TAR.XZ`, `TAR.BZ2`, `TAR.ZST`** (`7Z` creation unsupported). |
| **DroidDoctor** | `AVAILABLE` | Streaming ROM ZIP & SAF folder diagnostics (Zip-Slip, duplicates, long paths, symlinks, `build.prop`, `boot.img`, `payload.bin`, AVB, SHA-256) with Location/Evidence/Suggestion Markdown export. Static checks never guarantee flashing safety. |
| **DroidTerminal** | `AVAILABLE` | Non-root controlled shell (`help`, `man`, `ls`, `pwd`, `stat`, `inspect`, `boot`, `dtb`, `elf`, `prop`, `cat`, `head`, `grep`, `cmp`, `hash`, `hex`, `strings`, `unzip-list`, `df`, `uname`, `history`, `clear`). Explicitly blocks privileged/flash commands. |
| **ROMWorkspace & Porting Studio** | `AVAILABLE` (`PARTIAL` ROM Modifier) | SAF project workspaces + **ROM Modifier** (`build.prop` editor + verified recovery/raw ROM ZIP rebuild) + **Source vs Target Porting Compatibility Analyzer** (`build.prop`, SoC, ABI, SDK/VNDK, kernel, fstab encryption, SELinux, VINTF HALs, `.ko`/firmware blobs) with explicit non-guarantee disclaimer. |

### Core Application Features
- **Material 3 Theme & Motion Engine**: Dark obsidian + XNEON Orange default, Light/Dark/System, 5 accent palettes, Dynamic Color (API 31+), Compact/Comfortable density, reduced-motion toggle, 180 ms anchor-color interpolation, GPU-composited press feedback, and `OnFrameMetricsAvailableListener` 60/90/120 Hz frame diagnostics in Help Center.
- **SAF File Manager**: Browse, sort, filter, create folder, rename, non-destructive streaming copy/move with size check, delete confirmation, multi-select, picture/hex/text preview, and extracted-folder editing.
- **Unified Task Manager (`Activity`)**: Room-backed history, real byte-measured progress, exact duration, concurrency limit (1–4), cooperative cancellation, optional notifications, and thread-safe temp staging.
- **GitHub Issue Reporting**: Accessible from Settings, Settings → About, About FORGIX, and Help Center with editable template, optional sanitized diagnostic logs (`ForgixDiagnosticsLog`), and direct handoff to `https://github.com/XNEON-Technologies/FORGIX/issues/new`.
- **Global Search & In-App Help Center**: Search across modules, formats, recent files, workspaces, and settings; built-in troubleshooting FAQ, permissions guide, and UI frame timing telemetry.
- **Settings (A–G)** persisted via corruption-guarded Jetpack DataStore + **About FORGIX** screen with exact required credits & manual GitHub Releases update check.

---

## Building & Testing (GitHub Actions Only)

All builds, unit tests, Android Lint, and R8 release checks run exclusively on GitHub-hosted Ubuntu runners:

1. **Android CI Build** (`.github/workflows/android-build.yml`) — runs automatically on push/PR to `main` and `dev/**`, uploads `XNEON-FORGIX-debug-apk` and `XNEON-FORGIX-ci-reports`.
2. **Manual Release Build Check** (`.github/workflows/manual-release-check.yml`) — verifies R8/ProGuard minified unsigned release APK.
3. **Release Pipeline** (`.github/workflows/release.yml`) — tag (`v*`) or manual dispatch; supports optional encrypted GitHub Secrets (`ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, `ANDROID_KEY_PASSWORD`) with SHA-256 checksums.

---

## Known Limitations

- Incremental OTA delta operations (`SOURCE_COPY`, `BSDIFF`, `BROTLI_BSDIFF`, `PUFFDIFF`, `ZUCCHINI`) and incremental `transfer.list` patch commands require base partition images from a device and are intentionally reported as unsupported.
- `ArchiveForge` creates **ZIP** archives; creation of TAR/7Z/XZ formats is not included in `1.0.3`.
- EROFS, F2FS, and SquashFS partition images support read-only header inspection only; extraction/repack is implemented for EXT2/EXT3/EXT4 (with EXT4 packing).
- Replacing payloads inside AVB-signed `boot.img` v4 invalidates the original cryptographic boot signature (re-signing is not bundled).
- `super.img` in Android Sparse format must be converted to Raw IMG in ImageForge before opening in PartitionForge.
- Static diagnostics in DroidDoctor do not guarantee flashing safety or device compatibility.
- English UI strings only; physical ARM64 device testing should be performed prior to tagging a public stable release.

---

## License

Licensed under the **GNU General Public License v3.0 (GPL-3.0)**. See [LICENSE](LICENSE).
