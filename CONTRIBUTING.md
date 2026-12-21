# Contributing to XNEON FORGIX

Thank you for contributing to XNEON FORGIX!

## Guidelines

1. **Honesty over hype**: Do not claim format support or display interactive buttons for features that are not yet genuinely implemented and tested.
2. **Memory safety**: Never read full ROM images or large archives into memory. Always stream with bounded buffers and support coroutine cancellation.
3. **Scoped storage**: Use Android Storage Access Framework (SAF). Do not add `MANAGE_EXTERNAL_STORAGE` or assume root access.
4. **Preserve originals**: Never silently overwrite or delete user files.
5. **Cloud CI validation**: All builds, unit tests, and Android Lint checks run via GitHub Actions (`.github/workflows/android-build.yml`). Push a branch and open a pull request to verify your changes.
6. **Code organization**:
   - Domain models go in `:core:model` (pure JVM, no Android imports).
   - Binary parsers and shared engine logic go in `:core:engine` (pure JVM + unit tests).
   - Theme tokens and reusable components go in `:core:designsystem`.
   - Storage, Room, DataStore, and background task orchestration go in `:core:data`.
   - Navigation and Compose screens live in `:app`.

## Licensing

By contributing, you agree that your contributions will be licensed under the **GNU General Public License v3.0 (GPL-3.0)**.
