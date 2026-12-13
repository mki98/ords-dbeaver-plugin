# Security Policy

## Supported Versions

| Version | Supported |
| :--- | :--- |
| `0.9.x` (Beta) | Yes |
| `< 0.9.0` | No |

## Reporting a Vulnerability

Please **do not** report security vulnerabilities through public GitHub issues.

Instead, report them privately using GitHub Security Advisories:
https://github.com/mki98/ords-dbeaver-plugin/security/advisories/new

Include as much detail as possible (affected version, reproduction steps, and potential impact) so the issue can be investigated and patched before disclosure.

## Credential & Wallet Handling

- **Local wallet storage**: When importing an Oracle Wallet ZIP, the importer extracts each wallet into an isolated per-connection directory under `%USERPROFILE%\.dbeaver-wallet-importer\` (or `$HOME/.dbeaver-wallet-importer/`). It does not set a process-wide `TNS_ADMIN` variable.
- **No external telemetry**: Neither plugin sends database credentials, wallet files, SQL source, or query results to any third-party service. Connections are opened only to the Oracle databases you configure, and **Test Endpoint** sends HTTP requests only to the ORDS base URL you explicitly specify.
