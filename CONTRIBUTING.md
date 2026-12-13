# Contributing to ORDS Navigator for DBeaver

Contributions, bug reports, and pull requests are welcome!

## Prerequisites

- **Windows** (for `build.ps1` and the Windows installer test suite)
- **Java Development Kit (JDK) 21+** (`javac` and `jar` on `PATH`)
- **DBeaver Community 26.2.5.2** (or compatible 26.2.x installation) to compile against its `plugins/` directory

## Repository Layout

| Path | Purpose |
| :--- | :--- |
| `plugin/` | `io.github.mki98.dbeaver.ords.navigator` OSGi bundle (Navigator tree, dialogs, handler editor, worksheet, endpoint tester) |
| `wallet-plugin/` | `io.github.mki98.dbeaver.wallet.importer` OSGi bundle (Oracle Wallet ZIP importer wizard) |
| `feature/` | Eclipse feature (`feature.xml`) and p2 category (`category.xml`) |
| `installer/` | Windows p2 installer (`Install-OrdsPlugins.cmd`, `Install-OrdsPlugins.ps1`, `README-INSTALL.txt`) |
| `tests/` | Java unit/model tests, optional live JDBC tests, and PowerShell installer tests |
| `sql/` | Optional SQL\*Plus demo fixture scripts ([sql/README.md](sql/README.md)) |
| `docs/adr/` | Architecture Decision Records |
| `GLOSSARY.md` | Domain terminology reference |

## Building from Source

Run `build.ps1` and pass `-DBeaverHome` pointing to your DBeaver installation:

```powershell
.\build.ps1 -DBeaverHome "C:\Program Files\DBeaver"
```

The build script:
1. Compiles both OSGi bundles against `$DBeaverHome\plugins\*` using Java 21.
2. Runs the offline Java unit/model tests (`OrdsRowsTest`, `OrdsProviderFactoryTest`, `OrdsModuleInputTest`, `OrdsTemplateInputTest`, `OrdsHandlerInputTest`, `OrdsDisconnectedInstanceTest`, `OrdsConsolidatedSliceTest`, `OrdsWorksheetSqlTest`, `WalletArchiveTest`).
3. Publishes the Eclipse p2 update site to `dist/update-site/`.
4. Packages `dist/ords-dbeaver-plugin-<version>-update-site.zip` and `dist/ords-dbeaver-plugin-<version>-windows-installer.zip` (with `.sha256` files).
5. Runs the PowerShell 5.1 installer test suite (`tests/installer/Install-OrdsPlugins.Tests.ps1`).

## Installing a Development Build

1. Close DBeaver if running, or open **Help > Install New Software** in DBeaver.
2. Click **Add... > Local...** and select `dist/update-site/`.
3. Select **ORDS Navigator and Oracle Wallet Importer (Beta)** under **Oracle REST Data Services and Wallets**, accept the license and unsigned-content trust prompt, and restart DBeaver.

> [!NOTE]
> Eclipse p2 only offers an upgrade when the incoming version is strictly higher than the version currently installed.

## Bumping the Version

Keep the 4-part OSGi version (`X.Y.Z.YYYYMMDD`) synchronized in all three files:
- `feature/feature.xml` (`version="..."` on `<feature>` and both `<plugin>` elements)
- `plugin/META-INF/MANIFEST.MF` (`Bundle-Version: ...`)
- `wallet-plugin/META-INF/MANIFEST.MF` (`Bundle-Version: ...`)

`build.ps1` validates that all three match and derives the 3-part archive version (`X.Y.Z`) automatically.

## Optional Live JDBC Tests & Demo Fixture

The `*Jdbc*Test.java` classes under `tests/io/github/mki98/dbeaver/` are not run by `build.ps1` because they require a live Oracle PDB with ORDS installed and an external-password-store wallet. Each class accepts its JDBC alias URL and wallet/TNS directories as CLI arguments; inspect the `main(String[] args)` method of the test you want to run.

For a quick sample ORDS schema in a local Oracle PDB, see [sql/README.md](sql/README.md).

## Pull Request Guidelines

- Keep pull requests focused and small.
- Run `.\build.ps1 -DBeaverHome "<path>"` and confirm all unit and installer tests pass before opening a PR.
- Update [CHANGELOG.md](CHANGELOG.md) for user-visible changes.
- Review [GLOSSARY.md](GLOSSARY.md) and the Architecture Decision Records in [docs/adr/](docs/adr/) for design context:
  - [ADR 0001: Manage ORDS through DBeaver Oracle connection](docs/adr/0001-manage-ords-through-dbeaver-oracle-connection.md)
  - [ADR 0002: Preserve children on edit](docs/adr/0002-preserve-children-on-edit.md)
  - [ADR 0003: Handler worksheet execution](docs/adr/0003-handler-worksheet-execution.md)
  - [ADR 0004: Automated p2 plugin installer](docs/adr/0004-automated-p2-plugin-installer.md)
