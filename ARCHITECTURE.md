# Architecture Overview

XNEON FORGIX (`v1.0.0-rc1`) uses a clean 5-module Gradle architecture separating domain models, pure-JVM streaming engines, Material 3 design tokens, Android storage/task infrastructure, and Compose UI.

## Module Dependency Graph

```text
:app (Compose screens, Navigation, DI container, MainActivity)
 ├── :core:designsystem  (Material 3 theme engine, tokens, geometric emblem, reusable cards/states)
 ├── :core:data          (Room DB, DataStore prefs, SAF repository, TaskManager, WorkManager, UpdateChecker)
 ├── :core:engine        (Pure Kotlin/JVM streaming engines + unit test suite)
 └── :core:model         (Pure Kotlin/JVM domain models & enums)
```

## Engineering Subsystems (`:core:engine`)

| Engine | Responsibility |
| --- | --- |
| `FormatDetector` | Bounded 8 KiB magic-byte & structural header detection |
| `BinaryPreviewReader` | Paginated 1 KiB hex/ASCII slices and 16 KiB UTF-8 previews |
| `Sha256Hasher` | Streaming 64 KiB SHA-256 digest with cooperative cancellation |
| `ArchiveEngine` | Commons Compress + XZ + Brotli + `zstd-jni` streaming browser/extractor/ZIP creator with Zip-Slip & bomb guards |
| `FirmwareParsers` | Bounds-validated DTB, DTBO, ELF32/64, and MBN (ELF-wrapped & legacy) parsers |
| `BootForgeEngine` | `boot`/`init_boot`/`recovery` (`v0–v4`) & `vendor_boot` (`v3–v4`) unpack, replace & aligned repack |
| `ImageForgeEngine` | Sparse chunk parser, streaming sparse→raw & two-pass raw→sparse encoder (4 MiB coalescing cap) |
| `PayloadForgeEngine` | Fuzz-safe pure-Kotlin protobuf decoder for `DeltaArchiveManifest` + full-OTA partition extractor |
| `DatBrEngine` | Brotli streaming decompression + `transfer.list` v1–v4 parser & raw partition IMG reconstruction |
| `PartitionForgeEngine` | Read-only `super.img` `LpMetadataGeometry` + `LpMetadataHeader` v10.x parser & logical partition extractor |
| `DroidDoctorEngine` | Streaming ROM ZIP layout, Zip-Slip, metadata, boot header, SHA-256 & Markdown diagnostic report generator |
| `DroidTerminalEngine` | Controlled non-root, workspace-aware command interpreter with explicit privilege-command blocking |
| `ModuleRegistry` | Single source of truth for module metadata, availability status & format matrix |

## Native Dependencies

- **Pure Java/Kotlin** is used everywhere except Zstandard (`com.github.luben:zstd-jni:1.5.6-6@aar` on Android ARM64 / JAR in JVM tests), avoiding unnecessary custom NDK/C++ compilation overhead in CI while maintaining ARM64 performance where needed.
