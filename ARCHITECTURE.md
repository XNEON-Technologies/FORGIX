# Architecture Overview

XNEON FORGIX follows a modular Gradle architecture designed for memory safety, offline-first operation, strict separation of UI and processing logic, and cloud-only CI builds.

## Module Graph

```text
:app
 ├── :core:designsystem  (Material 3 theme engine, tokens, logo, shared UI components)
 ├── :core:data          (Room DB, DataStore prefs, SAF repository, TaskManager, WorkManager, update check)
 ├── :core:engine        (Pure Kotlin/JVM streaming parsers, hex reader, SHA-256, ModuleRegistry)
 └── :core:model         (Pure Kotlin/JVM domain models and enums)
```

## Key Design Decisions

1. **Streaming-first I/O (`:core:engine`)**
   - `FormatDetector` reads at most 8 KiB (`HEADER_SAMPLE_BYTES`) from any `InputStream` to identify formats and parse headers.
   - `BinaryPreviewReader` reads bounded 1 KiB hex slices and 16 KiB text previews so large ROM images never exhaust RAM.
   - `Sha256Hasher` streams in 64 KiB chunks with cooperative coroutine cancellation and exact byte progress callbacks.

2. **Honest Module Registry**
   - `ModuleRegistry` is the single source of truth for all 9 modules, availability badges (`AVAILABLE`, `INSPECT_ONLY`, `PLANNED`), implemented vs roadmap capabilities, and the supported format matrix.

3. **Scoped Storage First (`:core:data`)**
   - All browsing and file operations use Android Storage Access Framework (`DocumentFile` / `DocumentsContract`).
   - `MANAGE_EXTERNAL_STORAGE` is not declared.
   - File copies generate non-colliding filenames (`name (1).ext`) rather than silently overwriting existing files, and verify output byte counts when enabled.

4. **Reactive Persistence & Task Execution**
   - **DataStore Preferences** persists all Settings (Appearance, General, Processing, Notifications, Onboarding state, last workspace).
   - **Room (`xneon_forgix.db`)** persists `tasks`, `recent_files`, and `workspaces`.
   - **`ForgixTaskManager`** manages a FIFO queue respecting `maxConcurrentTasks` (1–4), tracks running jobs for real cancellation, reports exact `bytesProcessed / totalBytes` progress (or `null` when unknown), marks interrupted jobs cancelled on restart, and posts optional notifications only when permitted.
   - **`TempCleanupWorker`** uses WorkManager to clean private temp cache files on startup when `autoTempCleanup` is enabled.

5. **Native C++ / NDK Roadmap**
   - Phase 1 intentionally ships zero native C++ code so unit tests run directly on the JVM and GitHub Actions CI avoids downloading the NDK unnecessarily.
   - Phase 2/3 high-throughput codecs and binary tooling (e.g., Brotli/XZ, `liblp`, boot image repacking) will be introduced behind `:core:engine` interfaces via CMake/JNI targeting `arm64-v8a`.
