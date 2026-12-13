# Changelog

All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [0.9.0] - 2026-12-13

First public beta release.

### Added
- **ORDS Database Navigator (`io.github.mki98.dbeaver.ords.navigator`)**:
  - **REST Resources** folder under connected Oracle schemas (`Modules > Templates > Handlers`) backed by `USER_ORDS_SCHEMAS`, `USER_ORDS_MODULES`, `USER_ORDS_TEMPLATES`, and `USER_ORDS_HANDLERS`.
  - Distinct status handling for REST-enabled schemas, empty schemas, disabled schemas, and non-owner schemas.
  - Context-menu actions to create, edit, rename, and delete ORDS modules, templates, and handlers via the `ORDS` PL/SQL package, preserving child resources and offering conflict reload on concurrent edits.
- **Handler Editor, SQL Worksheet & Live Endpoint Testing**:
  - Four-tab handler editor (**SQL**, **Parameters**, **Properties**, and **Test Endpoint**).
  - Embedded SQL worksheet executing single statements (`Ctrl+Enter`) or scripts (`Alt+X`) on an isolated JDBC session with `:bind` prompting, Result Grid, `OUT` parameters, `DBMS_OUTPUT`, and manual-commit-by-default toolbar controls.
  - Live SQL/PL/SQL syntax and semantic validation via `DBMS_SQL.PARSE` and `DBMS_SQL.DESCRIBE_COLUMNS3` with inline error markers.
  - Live **Test Endpoint** tab for sending HTTP requests against a configured ORDS base URL with `:path` parameter inputs and confirmation prompts for non-read methods.
- **Oracle Wallet ZIP Importer (`io.github.mki98.dbeaver.wallet.importer`)**:
  - **Oracle Wallet > Import Wallet ZIP...** wizard to extract a wallet ZIP into a per-connection directory under the user's home, select a TNS alias, and create an isolated `oracle:oracle_thin` DBeaver connection without a global `TNS_ADMIN`.
- **Distribution & Installer**:
  - Automated Windows Eclipse p2 installer (`Install-OrdsPlugins.cmd` / `Install-OrdsPlugins.ps1`) supporting interactive and `-Quiet` install, upgrade, uninstall, and custom `-RepositoryUrl`.
  - Standalone Eclipse p2 update-site archive (`Help > Install New Software`) with SHA-256 checksums.

### Changed
- Renamed plugin, feature, and Java package identifiers from `org.example.dbeaver.*` to `io.github.mki98.dbeaver.*`.
