# Security Policy

## Security Architecture

XNEON FORGIX enforces defense-in-depth for Android ROM and firmware workflows:

- **No root privileges**: Operates strictly in standard Android app sandboxing.
- **Scoped storage only**: Uses Android Storage Access Framework (`MANAGE_EXTERNAL_STORAGE` is not declared).
- **Offline-first networking**: `INTERNET` is declared solely for explicit user-triggered GitHub Releases update checks.
- **Archive safety (`ArchiveEngine`)**: Rejects Zip-Slip traversal (`../`, leading `/`, `\`, Windows drives, NUL bytes), skips symlinks/special devices, and enforces configurable extraction limits (`maxTotalExtractedBytes`, `maxSingleEntryBytes`, `maxEntryCount`, compression ratio warning).
- **Safe file handling**: `Preserve Original Files` is enabled by default; copy/extract operations generate non-colliding filenames instead of silently overwriting user files; partial outputs are cleaned on failure or cancellation.
- **Non-root terminal (`DroidTerminalEngine`)**: Explicitly blocks privileged/destructive commands (`su`, `sudo`, `dd`, `fastboot`, `flash`, `rm`, `mkfs`, `reboot`, `setprop`, `chmod`, `chown`).
- **Honest diagnostics (`DroidDoctorEngine`)**: Static checks never claim a ROM is safe to flash or verify hardware/bootloader/AVB trust chains.
- **Release signing**: Signing credentials are never hardcoded in source control; `.github/workflows/release.yml` reads encrypted GitHub Secrets only when configured.

## Reporting a Vulnerability

Please report security issues privately via:
https://github.com/XNEON-Technologies/FORGIX/security/advisories
