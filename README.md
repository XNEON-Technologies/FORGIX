# XNEON FORGIX

**Engineer Without Limits.**

XNEON FORGIX is a native Android Engineering Toolkit built with Kotlin, Jetpack Compose, and Material 3 by **XNEON Technologies** (**Developed By Shivansh Ranjan Tripathi**).

- **Application ID**: `com.xneon.forgix`
- **Version**: `1.0.3` (Single Unified APK)
- **Minimum Android**: Android 10 (API 29)
- **Target Architecture**: ARM64 (`arm64-v8a`)
- **License**: [GNU General Public License v3.0](LICENSE)
- **Official Website**: [https://xneon.store](https://xneon.store)
- **Repository**: [https://github.com/XNEON-Technologies/FORGIX](https://github.com/XNEON-Technologies/FORGIX)
- **Build Policy**: **GitHub Actions cloud runners ONLY** — no local Android compilation.

---

## Complete Feature Matrix (v1.0.3)

All 9 core modules are implemented inside one unified APK (`com.xneon.forgix`) and marked `AVAILABLE` in [ModuleRegistry.kt](core/engine/src/main/kotlin/com/xneon/forgix/core/engine/ModuleRegistry.kt), plus a dedicated **General Image Unpacker & Repacker** integrated directly with BootForge and the SAF File Manager:

| Module / Tool | Status | Implemented Capabilities |
| --- | --- | --- |
| **General Image Unpacker & Repacker** | `AVAILABLE` | Intelligent `.img` inspector & EXT2/3/4 unpacker/repacker (raw & sparse EXT4, `forgix_fs_metadata.json` preserving POSIX modes, UID/GID, symlinks, and `security.selinux` xattrs, self-verified repack), downsampled picture preview/dimensions (`PNG`, `JPEG`, `WEBP`, `GIF`, `BMP`), read-only `EROFS`/`F2FS`/`SquashFS` inspection, and **strict `boot.img` guard + 1-tap handoff to BootForge** (plus PayloadForge/PartitionForge/FirmwareForge/ArchiveForge routing). |
| **BootForge** | `AVAILABLE` | `boot.img` / `init_boot.img` / `recovery.img` (`v0–v4`) & `vendor_boot.img` (`v3–v4`) inspection, component unpack with `boot_metadata.json` & SHA-256, component replacement, and folder/component page-aligned repack. Blocks non-boot images and routes cleanly. |
| **ImageForge** | `AVAILABLE` | Android Sparse chunk table inspection (`RAW`, `FILL`, `DONT_CARE`, `CRC32`), streaming sparse↔raw conversion, Brotli `.new.dat.br` decompression, `transfer.list` (`v1–v4`) raw partition IMG reconstruction, and shortcut to General Image Unpacker. |
| **PayloadForge** | `AVAILABLE` | CrAU OTA `payload.bin` protobuf manifest decoder, partition/op listing, selective & full extraction (`REPLACE`, `REPLACE_BZ`, `REPLACE_XZ`, `REPLACE_ZSTD`, `ZERO`, `DISCARD`) with SHA-256 verification. Delta ops honestly reported as unsupported. |
| **PartitionForge** | `AVAILABLE` | Read-only `super.img` `LpMetadataGeometry` + `LpMetadataHeader` v10.x parsing (groups, partitions, extents) and streaming logical partition extraction (`LINEAR` / `ZERO` extents). |
| **FirmwareForge** | `AVAILABLE` | Bounds-validated DTB (header, memreserve, nodes, properties, strings), DTBO table & entry validation, ELF32/ELF64 (PH, SH, `.shstrtab`, `.symtab`/`.dynsym`), MBN (ELF-wrapped & legacy v3–v7), and paginated hex viewer. |
| **ArchiveForge** | `AVAILABLE` | Streaming browse, preview, selective & full extraction for `ZIP`, `TAR`, `TAR.GZ`, `TAR.XZ`, `TAR.BZ2`, `TAR.ZST`, `GZIP`, `XZ`, `BZIP2`, `Brotli`, `ZSTD`, `LZ4` (framed), and `7Z`. Multi-file ZIP creation (levels 0–9) with SHA-256. Zip-Slip, symlink & archive-bomb protection. |
| **DroidDoctor** | `AVAILABLE` | Streaming ROM ZIP diagnostics, layout detection, Zip-Slip path checks, `META-INF/com/android/metadata`, `boot.img` header check, SHA-256, `ERROR`/`WARNING`/`INFO`/`UNSUPPORTED` report export (Markdown). Never claims static checks guarantee flashing safety. |
| **DroidTerminal** | `AVAILABLE` | Controlled non-root, workspace-aware developer shell (`help`, `ls`, `pwd`, `stat`, `inspect`, `hash`, `hex`, `strings`, `unzip-list`, `df`, `uname`, `echo`, `history`, `about`, `clear`). Explicitly blocks privileged/destructive commands (`su`, `sudo`, `dd`, `fastboot`, `flash`, `rm`, etc.). |
| **ROMWorkspace** | `AVAILABLE` | Create, rename, edit notes, unlink, import files, browse via integrated SAF File Manager, and export workspace JSON metadata. |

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
