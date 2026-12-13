ORDS Navigator for DBeaver - Windows Installer (v0.9.0 Beta)
===============================================================

Project: https://github.com/mki98/ords-dbeaver-plugin
License: Apache-2.0 (see LICENSE in the repository)

This package installs, upgrades, or uninstalls ORDS Navigator and Oracle Wallet
Importer in DBeaver Community (tested on 26.2.5.2) using DBeaver's built-in
Eclipse p2 director.

Quick Start (Interactive)
-------------------------
1. If you downloaded the ZIP from GitHub, right-click the ZIP -> Properties ->
   Unblock before extracting (or run Unblock-File in PowerShell).
2. Close DBeaver if it is currently running.
3. Extract ALL files from this ZIP archive into a folder (keep
   Install-OrdsPlugins.cmd, Install-OrdsPlugins.ps1, and update-site\ together).
4. Double-click Install-OrdsPlugins.cmd.
5. Pick your DBeaver installation from the detected list (or choose B to browse
   or P to enter a custom folder path).
6. Choose Install, Upgrade / Reinstall, or Uninstall.
   - Write-protected folders (such as C:\Program Files\DBeaver) automatically
     prompt for Windows Administrator approval (UAC).
   - User-owned folders (such as %LOCALAPPDATA%\DBeaver) do not trigger UAC.
7. Launch DBeaver once installation completes.

Command-Line / Automation Usage (PowerShell 5.1+)
-------------------------------------------------
Install or upgrade non-interactively using the bundled offline update site:

  powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\Install-OrdsPlugins.ps1 -DBeaverHome "C:\Program Files\DBeaver" -Action Upgrade -Quiet

Install from a self-hosted HTTP/HTTPS p2 update server:

  powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\Install-OrdsPlugins.ps1 -DBeaverHome "C:\Program Files\DBeaver" -Action Upgrade -RepositoryUrl "https://updates.example.com/ords-dbeaver/" -Quiet

Uninstall cleanly:

  powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\Install-OrdsPlugins.ps1 -DBeaverHome "C:\Program Files\DBeaver" -Action Uninstall -Quiet

Note: In -Quiet mode, if the target DBeaver folder is write-protected, run the
command from an elevated (Administrator) PowerShell prompt.

Troubleshooting
---------------
- If DBeaver still displays old menu items after an upgrade, start DBeaver once
  with the -clean flag:
    "<DBeaverHome>\dbeaver.exe" -clean
- Verify installed plugins inside DBeaver via Help > Installation Information
  (Plug-ins tab) for io.github.mki98.dbeaver.ords.navigator and
  io.github.mki98.dbeaver.wallet.importer (version 0.9.0.20261213).
