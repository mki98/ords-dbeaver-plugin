---
status: accepted
---

# Distribute an automated p2 Director plugin installer

Installing both plugins (`io.github.mki98.dbeaver.ords.navigator` and `io.github.mki98.dbeaver.wallet.importer`) into a new DBeaver Community instance through *Help > Install New Software* is too manual for daily rollout. We will ship a self-contained Windows release ZIP containing the standard p2 update site and a double-clickable `Install-OrdsPlugins.cmd` / PowerShell launcher backed by Eclipse's official `org.eclipse.equinox.p2.director` CLI (`io.github.mki98.dbeaver.ords.feature.group`).

The installer auto-detects common DBeaver installations, allows selecting a custom folder, checks for running DBeaver processes, requests Windows UAC elevation only when the target folder is write-protected, supports Install/Upgrade/Uninstall, and verifies that `bundles.info` points to real JARs under `plugins/`. It defaults to the bundled offline update site and accepts an optional `-RepositoryUrl` override so the same installer can later point to a self-hosted HTTPS update server.
