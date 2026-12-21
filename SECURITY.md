# Security Policy

## Scope & Security Posture

XNEON FORGIX is designed as a safe, offline-first Android engineering toolkit:

- Runs strictly without root privileges.
- Enforces Android scoped storage via Storage Access Framework (`MANAGE_EXTERNAL_STORAGE` is not requested).
- Declares `INTERNET` solely for explicit user-triggered GitHub Releases update checks.
- Performs no automatic partition flashing, bootloader bypasses, or destructive device modifications.
- Protects user files with non-destructive defaults (`Preserve Original Files` enabled by default) and confirmation dialogs for destructive actions.
- Uses bounded streaming reads for format detection and previews to avoid memory exhaustion on malformed or oversized files.

## Reporting a Vulnerability

If you discover a security vulnerability (for example, a parser bounds issue, path/URI handling bug, or unsafe file operation), please report it privately to XNEON Technologies via the repository security advisory channel at:

https://github.com/XNEON-Technologies/FORGIX/security/advisories

Please do not open public issues with exploit details for unpatched vulnerabilities.
