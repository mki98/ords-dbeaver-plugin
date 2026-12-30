# ORDS Navigator for DBeaver

Browse, edit, run and test Oracle REST Data Services (ORDS) modules, templates and handlers directly in DBeaver Community, plus a one-click Oracle Wallet ZIP importer.

[![Release](https://img.shields.io/github/v/release/mki98/ords-dbeaver-plugin?include_prereleases&label=release)](https://github.com/mki98/ords-dbeaver-plugin/releases) [![License: Apache-2.0](https://img.shields.io/badge/license-Apache--2.0-blue.svg)](LICENSE) [![DBeaver](https://img.shields.io/badge/DBeaver-26.2%2B-blue)](https://dbeaver.io/) [![Java](https://img.shields.io/badge/Java-21-orange)](https://adoptium.net/) [![Platform](https://img.shields.io/badge/platform-Windows-lightgrey)](#requirements)

> [!NOTE]
> `0.9.x` is a public beta. Core features are tested against DBeaver Community 26.2.5.2 and ORDS 25.3.1 on Windows; please report any issues you encounter via [GitHub Issues](https://github.com/mki98/ords-dbeaver-plugin/issues).

## Features

### ORDS Navigator (`io.github.mki98.dbeaver.ords.navigator`)
- **REST Resources Tree**: Adds a **REST Resources** folder (`Modules > Templates > Handlers`) under connected Oracle schemas using `USER_ORDS_SCHEMAS`, `USER_ORDS_MODULES`, `USER_ORDS_TEMPLATES`, and `USER_ORDS_HANDLERS`.
- **Schema State Detection**: Clearly distinguishes REST-enabled schemas, empty schemas, disabled schemas, and non-owner schemas.
- **Full CRUD & Rename**: Context-menu actions to create, edit, rename, and delete Modules, Templates, and Handlers via the `ORDS` PL/SQL package (`ORDS.DEFINE_MODULE`, `ORDS.DEFINE_TEMPLATE`, `ORDS.DEFINE_HANDLER`, `ORDS.RENAME_MODULE`), preserving child resources and offering conflict reload on concurrent changes.
- **4-Tab Handler Editor**: Dedicated **SQL**, **Parameters**, **Properties**, and **Test Endpoint** tabs.
- **Embedded SQL Worksheet**: Run single statements (`Ctrl+Enter`) or scripts (`Alt+X`) on an isolated Oracle JDBC session, with `:bind` variable prompting pre-filled from Handler Parameters, Result Grid, `OUT` parameters, `DBMS_OUTPUT`, and manual-commit-by-default toolbar controls (`Commit`, `Rollback`, `Auto-Commit`).
- **Live SQL/PL/SQL Validation**: Validates handler source via `DBMS_SQL.PARSE` and `DBMS_SQL.DESCRIBE_COLUMNS3` with inline error markers.
- **Live Endpoint Testing**: Send HTTP requests (`GET`, `POST`, `PUT`, `DELETE`, etc.) to your configured ORDS base URL with Auth presets (`Bearer` / `Basic`), custom HTTP headers, automatic discovery of input parameters from Handler Parameters, URI template `:path` placeholders, and handler SQL `:bind`/JSON paths, JSON request body prefilling, and confirmation prompts for non-read methods.

### Oracle Wallet Importer (`io.github.mki98.dbeaver.wallet.importer`)
- **One-Click Wallet Import**: **Oracle Wallet > Import Wallet ZIP...** wizard to select a wallet ZIP and TNS alias, optionally provide database credentials, and save an `oracle:oracle_thin` DBeaver connection.
- **Isolated Per-Connection Wallets**: Extracts each wallet into its own private directory under the user's home and sets per-connection TNS/wallet properties without requiring a global `TNS_ADMIN` environment variable.

## Requirements

| Component | Requirement | Notes |
| :--- | :--- | :--- |
| **DBeaver Community** | 26.2.5.2 (tested) | Eclipse p2 plugin; other 26.2.x builds should be compatible |
| **Oracle Database & ORDS** | Oracle DB with ORDS installed | Tested against ORDS 25.3.1 on Oracle XE 21c |
| **Database Account** | REST-enabled schema owner | Must connect as the schema owner (`SESSION_USER`) to browse/edit |
| **Operating System** | Windows x64 (tested) | Windows installer is Windows-only; the update-site ZIP is plain Java and should work on macOS/Linux (untested) |
| **Java** | Java 21+ | Only required when building from source (DBeaver bundles its own JRE) |

## Installation

### Option A - Windows Installer (Recommended)

1. Download `ords-dbeaver-plugin-0.9.0-windows-installer.zip` (and optionally `.sha256`) from the [Releases page](https://github.com/mki98/ords-dbeaver-plugin/releases/latest).
2. *(Optional)* Verify the SHA-256 checksum in PowerShell and compare it with the `.sha256` file:
   ```powershell
   (Get-FileHash .\ords-dbeaver-plugin-0.9.0-windows-installer.zip -Algorithm SHA256).Hash
   ```
3. Before extracting, right-click the ZIP -> **Properties** -> check **Unblock** -> **OK** (or run `Unblock-File .\ords-dbeaver-plugin-0.9.0-windows-installer.zip` in PowerShell) so Windows does not block the installer scripts.
4. Extract all files into a folder (keep `Install-OrdsPlugins.cmd`, `Install-OrdsPlugins.ps1`, and `update-site\` together).
5. Close DBeaver Community if it is running.
6. Double-click `Install-OrdsPlugins.cmd`.
7. Pick your DBeaver installation (for example `%LOCALAPPDATA%\DBeaver` or `C:\Program Files\DBeaver`) or browse to a custom folder, then choose **Install**.
   - Write-protected folders (such as `C:\Program Files\DBeaver`) automatically prompt for Windows UAC elevation.
8. Start DBeaver once installation completes.

### Option B - Install from DBeaver (Any OS)

1. Download `ords-dbeaver-plugin-0.9.0-update-site.zip` from the [Releases page](https://github.com/mki98/ords-dbeaver-plugin/releases/latest).
2. In DBeaver Community, open **Help > Install New Software**.
3. Click **Add... > Archive...** and select `ords-dbeaver-plugin-0.9.0-update-site.zip`.
4. Check the **Oracle REST Data Services and Wallets** category, click **Next**, and accept the Apache-2.0 license.
5. When prompted about **unsigned content**, review the `io.github.mki98.dbeaver.*` bundle IDs and accept the trust prompt (beta builds are not code-signed).
6. Restart DBeaver when prompted.

### Verify Installation

Open **Help > Installation Information** -> **Plug-ins** tab and confirm both plugins appear at version `0.9.0.20261213`:
- `io.github.mki98.dbeaver.ords.navigator`
- `io.github.mki98.dbeaver.wallet.importer`

### Upgrade & Uninstall

- **Using the Windows Installer**: Run `Install-OrdsPlugins.cmd` and choose **Upgrade / Reinstall** or **Uninstall**.
- **Using DBeaver**: Open **Help > Installation Information > Installed Software**, select **ORDS Navigator and Oracle Wallet Importer (Beta)**, and click **Uninstall...** (or use **Help > Install New Software** with a newer update-site ZIP to upgrade).

<details>
<summary>Non-interactive PowerShell CLI &amp; self-hosted p2 update server</summary>

Run `Install-OrdsPlugins.ps1` from Windows PowerShell 5.1+ for scripted rollouts (use an elevated prompt when targeting a write-protected folder such as `C:\Program Files\DBeaver`):

```powershell
# Install from the bundled offline update-site\
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\Install-OrdsPlugins.ps1 `
  -DBeaverHome "C:\Program Files\DBeaver" -Action Install -Quiet

# Upgrade an existing installation
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\Install-OrdsPlugins.ps1 `
  -DBeaverHome "C:\Program Files\DBeaver" -Action Upgrade -Quiet

# Install or upgrade from a self-hosted HTTPS p2 update server
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\Install-OrdsPlugins.ps1 `
  -DBeaverHome "C:\Program Files\DBeaver" -Action Upgrade `
  -RepositoryUrl "https://updates.example.com/ords-dbeaver/" -Quiet

# Cleanly uninstall both plugins
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\Install-OrdsPlugins.ps1 `
  -DBeaverHome "C:\Program Files\DBeaver" -Action Uninstall -Quiet
```

</details>

## Quick Start

1. **Browse & Edit ORDS**: Connect to an Oracle schema as the schema owner (`SESSION_USER`), expand the schema in **Database Navigator**, and open **REST Resources**. Right-click nodes to create, edit, rename, or delete modules, templates, and handlers.
2. **Develop & Test Handlers**: Double-click any handler to open the 4-tab editor (**SQL**, **Parameters**, **Properties**, **Test Endpoint**). Run statements or PL/SQL blocks in the **SQL** tab, save changes with `Ctrl+S` (writes via `ORDS.DEFINE_HANDLER`), and test live HTTP responses in **Test Endpoint**.
3. **Import an Oracle Wallet**: Open **Oracle Wallet > Import Wallet ZIP...** from the DBeaver menu, choose your wallet ZIP and TNS alias, optionally enter credentials, and create an isolated Oracle connection.

## How It Works & Permissions

- **DBeaver Oracle Connection**: Reuses your existing DBeaver Oracle connection; it reads `USER_ORDS_*` dictionary views and writes via the `ORDS` PL/SQL package as the connected schema owner.
- **Isolated Worksheet Session**: The handler **SQL** worksheet runs on a separate JDBC session from `ORDS.DEFINE_HANDLER` saves and defaults to **Manual Commit** so test queries do not unexpectedly commit or roll back metadata edits.
- **Endpoint Tester**: **Test Endpoint** only sends HTTP requests to the ORDS base URL you configure for that connection and prompts for confirmation before sending non-`GET`/`HEAD` requests.
- **Per-Connection Wallets**: Imported wallets are extracted under `%USERPROFILE%\.dbeaver-wallet-importer\` (or `$HOME/.dbeaver-wallet-importer/`) and bound via per-connection `oracle.net.tns_admin` and `oracle.net.wallet_location` properties without touching a global `TNS_ADMIN`.

## Troubleshooting

- **Old menu items or stale UI after upgrading**: Launch DBeaver once with the `-clean` flag: `"<DBeaverHome>\dbeaver.exe" -clean`.
- **REST Resources folder is empty or shows a status message**: Ensure you are connected as the schema owner (`SESSION_USER`) and that ORDS is enabled for that schema (`ORDS.ENABLE_SCHEMA`).
- **Windows blocks `Install-OrdsPlugins.cmd` or `.ps1`**: Right-click the downloaded ZIP -> **Properties** -> **Unblock** before extracting, or run `Unblock-File` on the extracted scripts.
- **Wallet connection fails**: Verify the selected TNS alias in the wallet ZIP, confirm credentials if the wallet does not include an auto-login external password store (`cwallet.sso`), and check that Oracle PKI libraries (`oraclepki.jar`, `osdt_core.jar`, `osdt_cert.jar`) are available to DBeaver's Oracle Thin driver.
- **Logs**: DBeaver writes workspace and plugin diagnostics to `workspace6\.metadata\dbeaver-debug.log` (and `.log`) inside your DBeaver workspace directory.

## Known Limitations

- **Beta status**: Tested primarily on Windows x64 with DBeaver Community 26.2.5.2 and Oracle XE 21c / ORDS 25.3.1.
- **Unsigned artifacts**: Release JARs and update-site archives are not code-signed; DBeaver's p2 installer will ask you to trust the unsigned bundles during manual installation.
- **Schema-owner scope**: Browsing and editing use `USER_ORDS_*` views and `ORDS.*` APIs, so cross-schema ORDS administration (`DBA_ORDS_*`) is not supported.

## Building from Source

Requires **Java 21+** and a local **DBeaver Community 26.2.5.2** installation:

```powershell
.\build.ps1 -DBeaverHome "C:\Program Files\DBeaver"
```

See [CONTRIBUTING.md](CONTRIBUTING.md) for the full build, test, and development workflow.

## Contributing & Community

- [Contributing Guide](CONTRIBUTING.md)
- [Security Policy](SECURITY.md)
- [Changelog](CHANGELOG.md)
- [License (Apache-2.0)](LICENSE)

---

**Disclaimer**: This project is an independent open-source plugin and is not affiliated with, endorsed by, or sponsored by Oracle Corporation or DBeaver Corp. Oracle, Java, and ORDS are trademarks of Oracle and/or its affiliates.
