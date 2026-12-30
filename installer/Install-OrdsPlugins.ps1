<#
.SYNOPSIS
    Automated p2 installer, upgrader, and uninstaller for ORDS Navigator and Oracle Wallet Importer in DBeaver Community.

.DESCRIPTION
    Uses DBeaver's bundled Eclipse p2 director (org.eclipse.equinox.p2.director) to install,
    upgrade, or uninstall io.github.mki98.dbeaver.ords.feature.group cleanly into a target DBeaver
    Community installation.

.PARAMETER DBeaverHome
    Path to the target DBeaver installation folder (containing dbeaver.exe). If omitted, an
    interactive picker discovers common DBeaver installations and allows browsing/entering a path.

.PARAMETER Action
    Operation to perform: Install, Upgrade, or Uninstall.

.PARAMETER RepositoryUrl
    Optional p2 repository URL or local directory path. Defaults to the bundled update-site/
    directory next to this script (converted to a file:/ URI).

.PARAMETER Quiet
    Run non-interactively without prompts or pauses. Fails cleanly on blocked conditions
    (such as a running DBeaver process or missing elevation).

.PARAMETER PauseOnExit
    Wait for Enter before exiting when run interactively in a standalone console window.

.PARAMETER LoadHelpersOnly
    Dot-source/import helper functions without running the installer workflow (used by tests).
#>
[CmdletBinding()]
param(
    [string]$DBeaverHome = '',
    [ValidateSet('', 'Install', 'Upgrade', 'Uninstall')]
    [string]$Action = '',
    [string]$RepositoryUrl = '',
    [switch]$Quiet,
    [switch]$PauseOnExit,
    [switch]$LoadHelpersOnly
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

$script:FeatureIuId = 'io.github.mki98.dbeaver.ords.feature.group'
$script:RequiredBundleIds = @(
    'io.github.mki98.dbeaver.ords.navigator',
    'io.github.mki98.dbeaver.wallet.importer'
)
$script:DelegatedToUac = $false

function Format-WindowsCommandLineArgument {
    param([Parameter(Mandatory = $true)][string]$Value)

    if ($Value -eq '') {
        return '""'
    }
    if ($Value -notmatch '[\s"]') {
        return $Value
    }
    $escaped = [System.Text.RegularExpressions.Regex]::Replace($Value, '(\\*)"', '$1$1\"')
    $escaped = [System.Text.RegularExpressions.Regex]::Replace($escaped, '(\\+)$', '$1$1')
    return '"' + $escaped + '"'
}

function Convert-PathToFileUri {
    param([Parameter(Mandatory = $true)][string]$Path)

    $fullPath = [System.IO.Path]::GetFullPath($Path)
    if (Test-Path -LiteralPath $fullPath -PathType Container) {
        $fullPath = $fullPath.TrimEnd([System.IO.Path]::DirectorySeparatorChar, [System.IO.Path]::AltDirectorySeparatorChar) + [System.IO.Path]::DirectorySeparatorChar
    }
    return ([System.Uri]::new($fullPath)).AbsoluteUri
}

function Resolve-RepositoryUri {
    param(
        [string]$RepositoryUrl = '',
        [string]$ScriptRoot = $PSScriptRoot
    )

    if (-not [string]::IsNullOrWhiteSpace($RepositoryUrl)) {
        $trimmed = $RepositoryUrl.Trim()
        if ($trimmed -match '^(https?|file):') {
            $parsedUri = $null
            if (-not [System.Uri]::TryCreate($trimmed, [System.UriKind]::Absolute, [ref]$parsedUri)) {
                throw "Invalid repository URI: $trimmed"
            }
            if ($parsedUri.Scheme -eq 'file') {
                $localTarget = $parsedUri.LocalPath
                if (-not (Test-Path -LiteralPath $localTarget -PathType Container)) {
                    throw "Local p2 repository directory not found: $localTarget"
                }
                Assert-ValidLocalP2Repository -Directory $localTarget
            }
            return $parsedUri.AbsoluteUri
        }

        if (-not (Test-Path -LiteralPath $trimmed -PathType Container)) {
            throw "Local p2 repository directory not found: $trimmed"
        }
        Assert-ValidLocalP2Repository -Directory $trimmed
        return (Convert-PathToFileUri -Path $trimmed)
    }

    $candidates = @()
    if (-not [string]::IsNullOrWhiteSpace($ScriptRoot)) {
        $candidates += (Join-Path $ScriptRoot 'update-site')
        $parent = Split-Path -Path $ScriptRoot -Parent
        if (-not [string]::IsNullOrWhiteSpace($parent)) {
            $candidates += (Join-Path $parent 'dist\update-site')
        }
    }

    foreach ($candidate in $candidates) {
        if (Test-Path -LiteralPath $candidate -PathType Container) {
            Assert-ValidLocalP2Repository -Directory $candidate
            return (Convert-PathToFileUri -Path $candidate)
        }
    }

    throw ("Bundled update-site directory not found. Checked: " + ($candidates -join '; '))
}

function Assert-ValidLocalP2Repository {
    param([Parameter(Mandatory = $true)][string]$Directory)

    $hasMetadata = (Test-Path -LiteralPath (Join-Path $Directory 'content.jar') -PathType Leaf) -or
                   (Test-Path -LiteralPath (Join-Path $Directory 'content.xml') -PathType Leaf)
    $hasArtifacts = (Test-Path -LiteralPath (Join-Path $Directory 'artifacts.jar') -PathType Leaf) -or
                    (Test-Path -LiteralPath (Join-Path $Directory 'artifacts.xml') -PathType Leaf)

    if (-not $hasMetadata -or -not $hasArtifacts) {
        throw "Directory '$Directory' is not a valid p2 repository (expected content.jar/xml and artifacts.jar/xml)."
    }
}

function Test-DBeaverHome {
    param([string]$Path)

    if ([string]::IsNullOrWhiteSpace($Path)) {
        return $false
    }
    if (-not (Test-Path -LiteralPath $Path -PathType Container)) {
        return $false
    }
    $exePath = Join-Path $Path 'dbeaver.exe'
    $configIniPath = Join-Path $Path 'configuration\config.ini'
    $pluginsDir = Join-Path $Path 'plugins'

    return (Test-Path -LiteralPath $exePath -PathType Leaf) -and
           (Test-Path -LiteralPath $configIniPath -PathType Leaf) -and
           (Test-Path -LiteralPath $pluginsDir -PathType Container)
}

function Get-DBeaverProductVersion {
    param([Parameter(Mandatory = $true)][string]$DBeaverHome)

    $productFile = Join-Path $DBeaverHome '.eclipseproduct'
    if (Test-Path -LiteralPath $productFile -PathType Leaf) {
        foreach ($line in (Get-Content -LiteralPath $productFile -ErrorAction SilentlyContinue)) {
            if ($line -match '^\s*version\s*=\s*(.+?)\s*$') {
                return $Matches[1]
            }
        }
    }

    $coreJar = Get-ChildItem -LiteralPath (Join-Path $DBeaverHome 'plugins') -Filter 'org.jkiss.dbeaver.core_*.jar' -ErrorAction SilentlyContinue |
               Select-Object -First 1
    if ($null -ne $coreJar -and $coreJar.Name -match '^org\.jkiss\.dbeaver\.core_(.+)\.jar$') {
        return $Matches[1]
    }
    return 'unknown'
}

function Resolve-InstallPathFromRegistryValues {
    param(
        [string]$InstallLocation = '',
        [string]$DisplayIcon = '',
        [string]$UninstallString = ''
    )

    if (-not [string]::IsNullOrWhiteSpace($InstallLocation)) {
        $cleaned = $InstallLocation.Trim().Trim('"').TrimEnd('\')
        if (-not [string]::IsNullOrWhiteSpace($cleaned)) {
            return $cleaned
        }
    }

    foreach ($raw in @($DisplayIcon, $UninstallString)) {
        if ([string]::IsNullOrWhiteSpace($raw)) {
            continue
        }
        $candidate = $raw.Trim()
        if ($candidate.StartsWith('"')) {
            $endQuote = $candidate.IndexOf('"', 1)
            if ($endQuote -gt 1) {
                $candidate = $candidate.Substring(1, $endQuote - 1)
            }
        } else {
            $commaIdx = $candidate.IndexOf(',')
            if ($commaIdx -gt 0) {
                $candidate = $candidate.Substring(0, $commaIdx)
            }
            $exeIdx = $candidate.IndexOf('.exe', [System.StringComparison]::OrdinalIgnoreCase)
            if ($exeIdx -gt 0) {
                $candidate = $candidate.Substring(0, $exeIdx + 4)
            }
        }
        $candidate = $candidate.Trim().Trim('"')
        if ($candidate -match '\.exe$') {
            $parent = Split-Path -Path $candidate -Parent
            if (-not [string]::IsNullOrWhiteSpace($parent)) {
                return $parent
            }
        }
    }

    return ''
}

function Find-DBeaverInstallations {
    param(
        [string[]]$ExtraCandidatePaths = @(),
        [switch]$SkipDefaultLocations,
        [switch]$SkipRegistry
    )

    $candidates = New-Object System.Collections.Generic.List[string]

    if (-not $SkipDefaultLocations) {
        if (-not [string]::IsNullOrWhiteSpace($env:LOCALAPPDATA)) {
            $candidates.Add((Join-Path $env:LOCALAPPDATA 'DBeaver'))
        }
        if (-not [string]::IsNullOrWhiteSpace($env:ProgramFiles)) {
            $candidates.Add((Join-Path $env:ProgramFiles 'DBeaver'))
        }
        $pf86 = ${env:ProgramFiles(x86)}
        if (-not [string]::IsNullOrWhiteSpace($pf86)) {
            $candidates.Add((Join-Path $pf86 'DBeaver'))
        }
        $candidates.Add('C:\Program Files\DBeaver')
        $candidates.Add('D:\DBeaver')
    }

    if (-not $SkipRegistry) {
        $regPaths = @(
            'HKLM:\SOFTWARE\Microsoft\Windows\CurrentVersion\Uninstall\*',
            'HKLM:\SOFTWARE\WOW6432Node\Microsoft\Windows\CurrentVersion\Uninstall\*',
            'HKCU:\SOFTWARE\Microsoft\Windows\CurrentVersion\Uninstall\*'
        )
        foreach ($regPath in $regPaths) {
            $items = Get-ItemProperty -Path $regPath -ErrorAction SilentlyContinue
            foreach ($item in $items) {
                $displayName = $null
                if ($item.PSObject.Properties['DisplayName']) {
                    $displayName = [string]$item.DisplayName
                }
                if ([string]::IsNullOrWhiteSpace($displayName) -or ($displayName -notlike '*DBeaver*')) {
                    continue
                }
                $installLoc = ''
                if ($item.PSObject.Properties['InstallLocation']) {
                    $installLoc = [string]$item.InstallLocation
                }
                $displayIcon = ''
                if ($item.PSObject.Properties['DisplayIcon']) {
                    $displayIcon = [string]$item.DisplayIcon
                }
                $uninstallStr = ''
                if ($item.PSObject.Properties['UninstallString']) {
                    $uninstallStr = [string]$item.UninstallString
                }
                $resolved = Resolve-InstallPathFromRegistryValues -InstallLocation $installLoc -DisplayIcon $displayIcon -UninstallString $uninstallStr
                if (-not [string]::IsNullOrWhiteSpace($resolved)) {
                    $candidates.Add($resolved)
                }
            }
        }
    }

    foreach ($extra in $ExtraCandidatePaths) {
        if (-not [string]::IsNullOrWhiteSpace($extra)) {
            $candidates.Add($extra)
        }
    }

    $seen = New-Object 'System.Collections.Generic.HashSet[string]' ([System.StringComparer]::OrdinalIgnoreCase)
    $results = New-Object System.Collections.Generic.List[object]

    foreach ($candidate in $candidates) {
        if ([string]::IsNullOrWhiteSpace($candidate)) {
            continue
        }
        $fullPath = $null
        try {
            $fullPath = [System.IO.Path]::GetFullPath($candidate.Trim()).TrimEnd('\', '/')
        } catch {
            continue
        }
        if (-not $seen.Add($fullPath)) {
            continue
        }
        if (Test-DBeaverHome -Path $fullPath) {
            $version = Get-DBeaverProductVersion -DBeaverHome $fullPath
            $bundlesCheck = Test-BundlesInfoInstallation -DBeaverHome $fullPath -Mode 'Installed'
            $results.Add([PSCustomObject]@{
                Path          = $fullPath
                Version       = $version
                OrdsInstalled = $bundlesCheck.AnyPresent
            })
        }
    }

    return $results.ToArray()
}

function Get-P2ProfileName {
    param([Parameter(Mandatory = $true)][string]$DBeaverHome)

    $configIni = Join-Path $DBeaverHome 'configuration\config.ini'
    if (Test-Path -LiteralPath $configIni -PathType Leaf) {
        foreach ($line in (Get-Content -LiteralPath $configIni -Encoding UTF8)) {
            if ($line -match '^\s*#') {
                continue
            }
            if ($line -match '^\s*eclipse\.p2\.profile\s*=\s*(.+?)\s*$') {
                $name = $Matches[1].Trim()
                if (-not [string]::IsNullOrWhiteSpace($name)) {
                    return $name
                }
            }
        }
    }

    $registryDir = Join-Path $DBeaverHome 'p2\org.eclipse.equinox.p2.engine\profileRegistry'
    if (Test-Path -LiteralPath $registryDir -PathType Container) {
        $profileDir = Get-ChildItem -LiteralPath $registryDir -Directory -Filter '*.profile' -ErrorAction SilentlyContinue |
                      Select-Object -First 1
        if ($null -ne $profileDir) {
            return ($profileDir.Name -replace '\.profile$', '')
        }
    }

    return 'DefaultProfile'
}

function Initialize-BundlePoolArtifactsManifest {
    param([Parameter(Mandatory = $true)][string]$DBeaverHome)

    # Stock DBeaver Windows installs omit <DBeaverHome>\artifacts.xml, which causes
    # Eclipse's ExtensionLocationArtifactRepositoryFactory to store newly installed JARs
    # under configuration/org.eclipse.osgi/<id>/data/<hash>/plugins/ instead of plugins/.
    # Creating a minimal standard SimpleArtifactRepository descriptor keeps p2 writing
    # directly into <DBeaverHome>\plugins\ and real plugins/...jar paths in bundles.info.
    $artifactsXml = Join-Path $DBeaverHome 'artifacts.xml'
    $artifactsJar = Join-Path $DBeaverHome 'artifacts.jar'
    if ((Test-Path -LiteralPath $artifactsXml -PathType Leaf) -or
        (Test-Path -LiteralPath $artifactsJar -PathType Leaf)) {
        return $false
    }

    $xmlContent = @'
<?xml version='1.0' encoding='UTF-8'?>
<?artifactRepository version='1.1.0'?>
<repository name='Bundle pool' type='org.eclipse.equinox.p2.artifact.repository.simpleRepository' version='1.0.0'>
  <properties size='1'>
    <property name='p2.system' value='true'/>
  </properties>
  <mappings size='3'>
    <rule filter='(&amp; (classifier=osgi.bundle))' output='${repoUrl}/plugins/${id}_${version}.jar'/>
    <rule filter='(&amp; (classifier=binary))' output='${repoUrl}/binary/${id}_${version}'/>
    <rule filter='(&amp; (classifier=org.eclipse.update.feature))' output='${repoUrl}/features/${id}_${version}.jar'/>
  </mappings>
  <artifacts size='0'/>
</repository>
'@
    $utf8NoBom = New-Object System.Text.UTF8Encoding($false)
    [System.IO.File]::WriteAllText($artifactsXml, $xmlContent + [Environment]::NewLine, $utf8NoBom)
    return $true
}

function Remove-CachedOrdsBundlePoolArtifacts {
    param([Parameter(Mandatory = $true)][string]$DBeaverHome)

    $removedCount = 0
    $removedXmlCount = 0

    $pluginsDir = Join-Path $DBeaverHome 'plugins'
    if (Test-Path -LiteralPath $pluginsDir -PathType Container) {
        foreach ($pattern in @('io.github.mki98.dbeaver.ords.navigator_*', 'io.github.mki98.dbeaver.wallet.importer_*')) {
            $pluginMatches = @(Get-ChildItem -LiteralPath $pluginsDir -Filter $pattern -ErrorAction SilentlyContinue)
            foreach ($item in $pluginMatches) {
                Remove-Item -LiteralPath $item.FullName -Recurse -Force
                $removedCount++
            }
        }
    }

    $featuresDir = Join-Path $DBeaverHome 'features'
    if (Test-Path -LiteralPath $featuresDir -PathType Container) {
        $featureMatches = @(Get-ChildItem -LiteralPath $featuresDir -Filter 'io.github.mki98.dbeaver.ords_*' -ErrorAction SilentlyContinue)
        foreach ($item in $featureMatches) {
            Remove-Item -LiteralPath $item.FullName -Recurse -Force
            $removedCount++
        }
    }

    $artifactsXmlPath = Join-Path $DBeaverHome 'artifacts.xml'
    if (Test-Path -LiteralPath $artifactsXmlPath -PathType Leaf) {
        [xml]$doc = Get-Content -LiteralPath $artifactsXmlPath -Encoding UTF8
        if ($null -ne $doc -and
            $null -ne $doc.PSObject.Properties['repository'] -and
            $null -ne $doc.repository -and
            $null -ne $doc.repository.PSObject.Properties['artifacts'] -and
            $null -ne $doc.repository.artifacts) {
            $artifactsNode = $doc.repository.artifacts
            $targetIds = @(
                'io.github.mki98.dbeaver.ords.navigator',
                'io.github.mki98.dbeaver.wallet.importer',
                'io.github.mki98.dbeaver.ords'
            )
            $artifactNodes = @($artifactsNode.SelectNodes('artifact'))
            foreach ($node in $artifactNodes) {
                if ($null -eq $node) { continue }
                $artifactId = $node.GetAttribute('id')
                if ($targetIds -contains $artifactId) {
                    [void]$artifactsNode.RemoveChild($node)
                    $removedXmlCount++
                }
            }
            if ($removedXmlCount -gt 0) {
                $remainingCount = @($artifactsNode.SelectNodes('artifact')).Count
                $artifactsNode.SetAttribute('size', [string]$remainingCount)
                $utf8NoBom = New-Object System.Text.UTF8Encoding($false)
                [System.IO.File]::WriteAllText($artifactsXmlPath, $doc.OuterXml, $utf8NoBom)
            }
        }
    }

    return [PSCustomObject]@{
        RemovedFiles           = $removedCount
        RemovedArtifactEntries = $removedXmlCount
    }
}

function Get-RunningDBeaverProcesses {
    param([Parameter(Mandatory = $true)][string]$DBeaverHome)

    $normalizedHome = [System.IO.Path]::GetFullPath($DBeaverHome).TrimEnd('\', '/') + '\'
    $matches = New-Object System.Collections.Generic.List[object]
    $unknownPathPids = New-Object System.Collections.Generic.List[int]

    $cimProcs = @()
    try {
        $cimProcs = @(Get-CimInstance -ClassName Win32_Process -Filter "Name='dbeaver.exe' OR Name='dbeaverc.exe'" -ErrorAction Stop)
    } catch {
        $cimProcs = @()
    }

    if ($cimProcs.Count -gt 0) {
        foreach ($proc in $cimProcs) {
            $exePath = [string]$proc.ExecutablePath
            if ([string]::IsNullOrWhiteSpace($exePath)) {
                $unknownPathPids.Add([int]$proc.ProcessId)
                continue
            }
            $fullExe = [System.IO.Path]::GetFullPath($exePath)
            if ($fullExe.StartsWith($normalizedHome, [System.StringComparison]::OrdinalIgnoreCase)) {
                $matches.Add([PSCustomObject]@{
                    Id   = [int]$proc.ProcessId
                    Name = [string]$proc.Name
                    Path = $fullExe
                })
            }
        }
    } else {
        $psProcs = @(Get-Process -Name 'dbeaver', 'dbeaverc' -ErrorAction SilentlyContinue)
        foreach ($proc in $psProcs) {
            $exePath = $null
            try {
                $exePath = $proc.MainModule.FileName
            } catch {
                $exePath = $null
            }
            if ([string]::IsNullOrWhiteSpace($exePath)) {
                $unknownPathPids.Add([int]$proc.Id)
                continue
            }
            $fullExe = [System.IO.Path]::GetFullPath($exePath)
            if ($fullExe.StartsWith($normalizedHome, [System.StringComparison]::OrdinalIgnoreCase)) {
                $matches.Add([PSCustomObject]@{
                    Id   = [int]$proc.Id
                    Name = [string]$proc.ProcessName
                    Path = $fullExe
                })
            }
        }
    }

    return [PSCustomObject]@{
        MatchingProcesses = $matches.ToArray()
        UnknownPathPids   = $unknownPathPids.ToArray()
    }
}

function Assert-DBeaverNotRunning {
    param(
        [Parameter(Mandatory = $true)][string]$DBeaverHome,
        [switch]$Quiet
    )

    while ($true) {
        $state = Get-RunningDBeaverProcesses -DBeaverHome $DBeaverHome
        if ($state.MatchingProcesses.Count -eq 0 -and $state.UnknownPathPids.Count -eq 0) {
            return
        }

        if ($state.MatchingProcesses.Count -gt 0) {
            $desc = ($state.MatchingProcesses | ForEach-Object { "PID $($_.Id) ($($_.Path))" }) -join ', '
            if ($Quiet) {
                throw "DBeaver is currently running from '$DBeaverHome': $desc. Close DBeaver before running this installer."
            }
            Write-Host ''
            Write-Host "DBeaver is currently running from '$DBeaverHome':" -ForegroundColor Yellow
            Write-Host "  $desc" -ForegroundColor Yellow
        } else {
            $pids = ($state.UnknownPathPids -join ', ')
            if ($Quiet) {
                throw "A DBeaver process is running whose path could not be inspected (PID(s): $pids). Close DBeaver before running this installer."
            }
            Write-Host ''
            Write-Host "A DBeaver process is running (PID(s): $pids) and its path could not be verified." -ForegroundColor Yellow
        }

        $answer = Read-Host 'Please close DBeaver, then press Enter to re-check (or type Q to abort)'
        if ($answer -match '^\s*[Qq]\s*$') {
            throw 'Aborted by user while DBeaver was running.'
        }
    }
}

function Test-IsAdministrator {
    $identity = [Security.Principal.WindowsIdentity]::GetCurrent()
    $principal = New-Object Security.Principal.WindowsPrincipal($identity)
    return $principal.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)
}

function Test-DirectoryWritable {
    param([Parameter(Mandatory = $true)][string]$Path)

    if (-not (Test-Path -LiteralPath $Path -PathType Container)) {
        return $false
    }
    $probe = Join-Path $Path ('.ords-write-probe-' + [System.Guid]::NewGuid().ToString('N') + '.tmp')
    try {
        $stream = [System.IO.File]::Open($probe, [System.IO.FileMode]::CreateNew, [System.IO.FileAccess]::Write, [System.IO.FileShare]::None)
        $stream.Dispose()
        Remove-Item -LiteralPath $probe -Force -ErrorAction SilentlyContinue
        return $true
    } catch {
        return $false
    }
}

function Test-DBeaverHomeWritable {
    param([Parameter(Mandatory = $true)][string]$DBeaverHome)

    $dirsToCheck = @(
        $DBeaverHome,
        (Join-Path $DBeaverHome 'plugins'),
        (Join-Path $DBeaverHome 'configuration'),
        (Join-Path $DBeaverHome 'configuration\org.eclipse.equinox.simpleconfigurator')
    )
    foreach ($dir in $dirsToCheck) {
        if (-not (Test-Path -LiteralPath $dir -PathType Container)) {
            return $false
        }
        if (-not (Test-DirectoryWritable -Path $dir)) {
            return $false
        }
    }
    return $true
}

function Invoke-ElevatedRelaunch {
    param(
        [Parameter(Mandatory = $true)][string]$ScriptPath,
        [Parameter(Mandatory = $true)][string]$DBeaverHome,
        [Parameter(Mandatory = $true)][string]$Action,
        [string]$RepositoryUrl = ''
    )

    $argList = @(
        '-NoLogo',
        '-NoProfile',
        '-ExecutionPolicy', 'Bypass',
        '-File', (Format-WindowsCommandLineArgument -Value $ScriptPath),
        '-DBeaverHome', (Format-WindowsCommandLineArgument -Value $DBeaverHome),
        '-Action', $Action,
        '-PauseOnExit'
    )
    if (-not [string]::IsNullOrWhiteSpace($RepositoryUrl)) {
        $argList += '-RepositoryUrl'
        $argList += (Format-WindowsCommandLineArgument -Value $RepositoryUrl)
    }

    $proc = Start-Process -FilePath 'powershell.exe' -ArgumentList $argList -Verb RunAs -Wait -PassThru
    return $proc.ExitCode
}

function Resolve-BundleLocationPath {
    param(
        [Parameter(Mandatory = $true)][string]$DBeaverHome,
        [Parameter(Mandatory = $true)][string]$BundleLocation
    )

    $trimmed = $BundleLocation.Trim()
    if ($trimmed -match '^file:') {
        $uri = $null
        if ([System.Uri]::TryCreate($trimmed, [System.UriKind]::Absolute, [ref]$uri)) {
            return [System.IO.Path]::GetFullPath($uri.LocalPath)
        }
    }
    if ([System.IO.Path]::IsPathRooted($trimmed)) {
        return [System.IO.Path]::GetFullPath($trimmed)
    }
    $rel = $trimmed -replace '/', '\'
    return [System.IO.Path]::GetFullPath((Join-Path $DBeaverHome $rel))
}

function Test-BundlesInfoInstallation {
    param(
        [Parameter(Mandatory = $true)][string]$DBeaverHome,
        [string[]]$RequiredBundles = $script:RequiredBundleIds,
        [ValidateSet('Installed', 'Uninstalled')]
        [string]$Mode = 'Installed'
    )

    $bundlesInfoPath = Join-Path $DBeaverHome 'configuration\org.eclipse.equinox.simpleconfigurator\bundles.info'
    $errors = New-Object System.Collections.Generic.List[string]
    $foundEntries = New-Object System.Collections.Generic.List[object]

    if (-not (Test-Path -LiteralPath $bundlesInfoPath -PathType Leaf)) {
        $errors.Add("bundles.info not found: $bundlesInfoPath")
        return [PSCustomObject]@{
            Success    = $false
            AnyPresent = $false
            Bundles    = @()
            Errors     = $errors.ToArray()
        }
    }

    $entriesById = @{}
    foreach ($id in $RequiredBundles) {
        $entriesById[$id] = New-Object System.Collections.Generic.List[object]
    }

    foreach ($rawLine in (Get-Content -LiteralPath $bundlesInfoPath -Encoding UTF8)) {
        $line = $rawLine.Trim()
        if ($line -eq '' -or $line.StartsWith('#')) {
            continue
        }
        $parts = $line.Split(',')
        if ($parts.Length -lt 3) {
            continue
        }
        $symbolicName = $parts[0].Trim()
        if (-not $entriesById.ContainsKey($symbolicName)) {
            continue
        }

        $version = $parts[1].Trim()
        $location = $parts[2].Trim()
        $resolvedPath = Resolve-BundleLocationPath -DBeaverHome $DBeaverHome -BundleLocation $location
        $normalizedLoc = ($location -replace '\\', '/').TrimStart('/')
        $pluginsRoot = [System.IO.Path]::GetFullPath((Join-Path $DBeaverHome 'plugins')).TrimEnd('\', '/') + '\'
        $isUnderPluginsDir = $normalizedLoc.StartsWith('plugins/', [System.StringComparison]::OrdinalIgnoreCase) -and
                             $resolvedPath.StartsWith($pluginsRoot, [System.StringComparison]::OrdinalIgnoreCase)
        $exists = Test-Path -LiteralPath $resolvedPath -PathType Leaf
        $nonEmpty = $false
        if ($exists) {
            $nonEmpty = ((Get-Item -LiteralPath $resolvedPath).Length -gt 0)
        }

        $record = [PSCustomObject]@{
            SymbolicName      = $symbolicName
            Version           = $version
            Location          = $location
            ResolvedPath      = $resolvedPath
            IsUnderPluginsDir = $isUnderPluginsDir
            Exists            = ($exists -and $nonEmpty)
        }
        $entriesById[$symbolicName].Add($record)
        $foundEntries.Add($record)
    }

    $anyPresent = ($foundEntries.Count -gt 0)

    if ($Mode -eq 'Installed') {
        foreach ($id in $RequiredBundles) {
            $list = $entriesById[$id]
            if ($list.Count -eq 0) {
                $errors.Add("Required bundle '$id' is not registered in bundles.info.")
                continue
            }
            if ($list.Count -gt 1) {
                $errors.Add("Required bundle '$id' has duplicate entries ($($list.Count)) in bundles.info.")
            }
            foreach ($entry in $list) {
                if (-not $entry.IsUnderPluginsDir) {
                    $errors.Add("Bundle '$id' in bundles.info points outside plugins/ ('$($entry.Location)').")
                }
                if (-not $entry.Exists) {
                    $errors.Add("Bundle '$id' target JAR does not exist or is empty: $($entry.ResolvedPath)")
                }
            }
        }
    } else {
        foreach ($entry in $foundEntries) {
            $errors.Add("Bundle '$($entry.SymbolicName)' ($($entry.Version)) is still registered in bundles.info after uninstall.")
        }
    }

    return [PSCustomObject]@{
        Success    = ($errors.Count -eq 0)
        AnyPresent = $anyPresent
        Bundles    = $foundEntries.ToArray()
        Errors     = $errors.ToArray()
    }
}

function Clear-OsgiRegistryCache {
    param([Parameter(Mandatory = $true)][string]$DBeaverHome)

    $managerDir = Join-Path $DBeaverHome 'configuration\org.eclipse.core.runtime\.manager'
    if (Test-Path -LiteralPath $managerDir -PathType Container) {
        Remove-Item -LiteralPath $managerDir -Recurse -Force
        return $true
    }
    return $false
}

function Invoke-P2Director {
    param(
        [Parameter(Mandatory = $true)][string]$DBeaverHome,
        [Parameter(Mandatory = $true)][string[]]$DirectorArgs
    )

    $dbeaverExe = Join-Path $DBeaverHome 'dbeaver.exe'
    $allArgs = New-Object System.Collections.Generic.List[string]
    $allArgs.Add('-application')
    $allArgs.Add('org.eclipse.equinox.p2.director')
    $allArgs.Add('-noSplash')
    foreach ($arg in $DirectorArgs) {
        $allArgs.Add($arg)
    }

    $quotedArgs = @($allArgs | ForEach-Object { Format-WindowsCommandLineArgument -Value $_ })
    $outLog = Join-Path $env:TEMP ('ords-p2-out-' + [System.Guid]::NewGuid().ToString('N') + '.log')
    $errLog = Join-Path $env:TEMP ('ords-p2-err-' + [System.Guid]::NewGuid().ToString('N') + '.log')

    try {
        $proc = Start-Process -FilePath $dbeaverExe -ArgumentList $quotedArgs -Wait -PassThru -NoNewWindow `
            -RedirectStandardOutput $outLog -RedirectStandardError $errLog
        $stdOut = ''
        $stdErr = ''
        if (Test-Path -LiteralPath $outLog) {
            $stdOut = Get-Content -LiteralPath $outLog -Raw -ErrorAction SilentlyContinue
        }
        if (Test-Path -LiteralPath $errLog) {
            $stdErr = Get-Content -LiteralPath $errLog -Raw -ErrorAction SilentlyContinue
        }
        return [PSCustomObject]@{
            ExitCode = $proc.ExitCode
            StdOut   = $stdOut
            StdErr   = $stdErr
        }
    } finally {
        Remove-Item -LiteralPath $outLog, $errLog -Force -ErrorAction SilentlyContinue
    }
}

function Get-InstalledOrdsFeatureVersions {
    param(
        [Parameter(Mandatory = $true)][string]$DBeaverHome,
        [Parameter(Mandatory = $true)][string]$ProfileName
    )

    $result = Invoke-P2Director -DBeaverHome $DBeaverHome -DirectorArgs @(
        '-destination', $DBeaverHome,
        '-profile', $ProfileName,
        '-listInstalledRoots'
    )
    if ($result.ExitCode -ne 0) {
        $msg = ($result.StdOut + "`n" + $result.StdErr).Trim()
        throw "Failed to query installed p2 roots (exit $($result.ExitCode)): $msg"
    }

    $versions = New-Object System.Collections.Generic.List[string]
    if (-not [string]::IsNullOrWhiteSpace($result.StdOut)) {
        foreach ($line in ($result.StdOut -split "`r?`n")) {
            $trimmed = $line.Trim()
            if ($trimmed -match ('^' + [regex]::Escape($script:FeatureIuId) + '/(.+)$')) {
                $versions.Add($Matches[1])
            }
        }
    }
    return $versions.ToArray()
}

function Select-FolderBrowserDialog {
    try {
        if ([System.Threading.Thread]::CurrentThread.ApartmentState -ne [System.Threading.ApartmentState]::STA) {
            return $null
        }
        Add-Type -AssemblyName System.Windows.Forms -ErrorAction Stop
        $dialog = New-Object System.Windows.Forms.FolderBrowserDialog
        $dialog.Description = 'Select your DBeaver Community installation folder (containing dbeaver.exe)'
        $dialog.ShowNewFolderButton = $false
        $res = $dialog.ShowDialog()
        if ($res -eq [System.Windows.Forms.DialogResult]::OK) {
            return $dialog.SelectedPath
        }
        return ''
    } catch {
        return $null
    }
}

function Select-DBeaverHomeInteractive {
    $discovered = @(Find-DBeaverInstallations)

    Write-Host ''
    Write-Host '=== ORDS Navigator & Oracle Wallet Importer Installer ===' -ForegroundColor Cyan
    Write-Host ''

    if ($discovered.Count -gt 0) {
        Write-Host 'Detected DBeaver installations:' -ForegroundColor White
        for ($i = 0; $i -lt $discovered.Count; $i++) {
            $item = $discovered[$i]
            $statusTag = if ($item.OrdsInstalled) { ' [ORDS installed]' } else { '' }
            Write-Host ("  [{0}] {1} (DBeaver {2}){3}" -f ($i + 1), $item.Path, $item.Version, $statusTag)
        }
    } else {
        Write-Host 'No DBeaver installations were auto-detected in standard locations.' -ForegroundColor Yellow
    }

    Write-Host '  [B] Browse for DBeaver folder...'
    Write-Host '  [P] Enter a custom DBeaver folder path'
    Write-Host '  [Q] Quit'
    Write-Host ''

    while ($true) {
        $choice = Read-Host 'Select an installation number, B, P, or Q'
        if ($null -eq $choice) {
            throw 'No input received.'
        }
        $trimmed = $choice.Trim()

        if ($trimmed -match '^[Qq]$') {
            return $null
        }

        $num = 0
        if ([int]::TryParse($trimmed, [ref]$num) -and $num -ge 1 -and $num -le $discovered.Count) {
            return $discovered[$num - 1].Path
        }

        if ($trimmed -match '^[Bb]$') {
            $picked = Select-FolderBrowserDialog
            if ($null -eq $picked) {
                Write-Host 'Folder browser dialog is unavailable in this console session. Enter a path manually.' -ForegroundColor Yellow
                $trimmed = 'P'
            } elseif ($picked -eq '') {
                continue
            } elseif (Test-DBeaverHome -Path $picked) {
                return ([System.IO.Path]::GetFullPath($picked).TrimEnd('\', '/'))
            } else {
                Write-Host "Selected folder is not a valid DBeaver installation (missing dbeaver.exe / configuration/config.ini / plugins): $picked" -ForegroundColor Red
                continue
            }
        }

        if ($trimmed -match '^[Pp]$') {
            $custom = Read-Host 'Enter full path to DBeaver folder (e.g. C:\Program Files\DBeaver)'
            if ([string]::IsNullOrWhiteSpace($custom)) {
                continue
            }
            $customClean = $custom.Trim().Trim('"')
            if (Test-DBeaverHome -Path $customClean) {
                return ([System.IO.Path]::GetFullPath($customClean).TrimEnd('\', '/'))
            }
            Write-Host "Not a valid DBeaver installation folder: $customClean" -ForegroundColor Red
            continue
        }

        Write-Host 'Invalid choice. Please enter a listed number, B, P, or Q.' -ForegroundColor Yellow
    }
}

function Select-ActionInteractive {
    param([bool]$AlreadyInstalled)

    Write-Host ''
    if ($AlreadyInstalled) {
        Write-Host 'ORDS Navigator plugins are already present in this DBeaver installation.' -ForegroundColor White
        Write-Host '  [1] Upgrade / Reinstall (default)'
        Write-Host '  [2] Uninstall'
        Write-Host '  [Q] Quit'
        while ($true) {
            $choice = Read-Host 'Choose action [1/2/Q]'
            if ([string]::IsNullOrWhiteSpace($choice) -or $choice.Trim() -eq '1' -or $choice.Trim() -match '^[Uu]$') {
                return 'Upgrade'
            }
            if ($choice.Trim() -eq '2' -or $choice.Trim() -match '^[Rr]$') {
                return 'Uninstall'
            }
            if ($choice.Trim() -match '^[Qq]$') {
                return ''
            }
            Write-Host 'Invalid selection.' -ForegroundColor Yellow
        }
    } else {
        Write-Host 'Choose action:' -ForegroundColor White
        Write-Host '  [1] Install (default)'
        Write-Host '  [2] Uninstall'
        Write-Host '  [Q] Quit'
        while ($true) {
            $choice = Read-Host 'Choose action [1/2/Q]'
            if ([string]::IsNullOrWhiteSpace($choice) -or $choice.Trim() -eq '1' -or $choice.Trim() -match '^[Ii]$') {
                return 'Install'
            }
            if ($choice.Trim() -eq '2' -or $choice.Trim() -match '^[Rr]$') {
                return 'Uninstall'
            }
            if ($choice.Trim() -match '^[Qq]$') {
                return ''
            }
            Write-Host 'Invalid selection.' -ForegroundColor Yellow
        }
    }
}

function Invoke-InstallerMain {
    $resolvedHome = ''
    if ([string]::IsNullOrWhiteSpace($DBeaverHome)) {
        if ($Quiet) {
            throw 'Parameter -DBeaverHome is required when running with -Quiet.'
        }
        $resolvedHome = Select-DBeaverHomeInteractive
        if ([string]::IsNullOrWhiteSpace($resolvedHome)) {
            Write-Host 'Cancelled.'
            return 0
        }
    } else {
        $cleanedHome = $DBeaverHome.Trim().Trim('"')
        if (-not (Test-DBeaverHome -Path $cleanedHome)) {
            throw "Invalid DBeaver installation directory '$cleanedHome' (expected dbeaver.exe, configuration\config.ini, and plugins\)."
        }
        $resolvedHome = [System.IO.Path]::GetFullPath($cleanedHome).TrimEnd('\', '/')
    }

    $preCheck = Test-BundlesInfoInstallation -DBeaverHome $resolvedHome -Mode 'Installed'
    $chosenAction = $Action
    if ([string]::IsNullOrWhiteSpace($chosenAction)) {
        if ($Quiet) {
            $chosenAction = if ($preCheck.AnyPresent) { 'Upgrade' } else { 'Install' }
        } else {
            $chosenAction = Select-ActionInteractive -AlreadyInstalled $preCheck.AnyPresent
            if ([string]::IsNullOrWhiteSpace($chosenAction)) {
                Write-Host 'Cancelled.'
                return 0
            }
        }
    }

    $repoUri = ''
    if ($chosenAction -ne 'Uninstall') {
        $repoUri = Resolve-RepositoryUri -RepositoryUrl $RepositoryUrl -ScriptRoot $PSScriptRoot
    }

    Assert-DBeaverNotRunning -DBeaverHome $resolvedHome -Quiet:$Quiet

    if (-not (Test-DBeaverHomeWritable -DBeaverHome $resolvedHome)) {
        if (Test-IsAdministrator) {
            throw "Target DBeaver folder '$resolvedHome' is not writable even with administrator privileges."
        }
        if ($Quiet) {
            throw "Target DBeaver folder '$resolvedHome' is write-protected. Re-run from an elevated PowerShell prompt (Run as Administrator)."
        }
        Write-Host ''
        Write-Host "Write access to '$resolvedHome' requires Windows administrator elevation (UAC)." -ForegroundColor Yellow
        $selfPath = $PSCommandPath
        if ([string]::IsNullOrWhiteSpace($selfPath)) {
            throw 'Unable to determine script path for UAC relaunch.'
        }
        $uacExitCode = Invoke-ElevatedRelaunch -ScriptPath $selfPath -DBeaverHome $resolvedHome -Action $chosenAction -RepositoryUrl $RepositoryUrl
        $script:DelegatedToUac = $true
        return $uacExitCode
    }

    $profileName = Get-P2ProfileName -DBeaverHome $resolvedHome
    Write-Host ''
    Write-Host "Target DBeaver : $resolvedHome" -ForegroundColor Cyan
    Write-Host "p2 Profile     : $profileName" -ForegroundColor Cyan
    Write-Host "Action         : $chosenAction" -ForegroundColor Cyan
    if (-not [string]::IsNullOrWhiteSpace($repoUri)) {
        Write-Host "Repository     : $repoUri" -ForegroundColor Cyan
    }

    $installedVersions = @(Get-InstalledOrdsFeatureVersions -DBeaverHome $resolvedHome -ProfileName $profileName)
    $isFeatureInstalled = ($installedVersions.Count -gt 0)

    if ($chosenAction -eq 'Install' -and $isFeatureInstalled) {
        if ($Quiet) {
            throw ("Feature '$script:FeatureIuId' ($($installedVersions -join ', ')) is already installed. Use -Action Upgrade or -Action Uninstall.")
        }
        Write-Host ''
        Write-Host "Feature '$script:FeatureIuId' ($($installedVersions -join ', ')) is already installed." -ForegroundColor Yellow
        $upgradeAnswer = Read-Host 'Upgrade / reinstall it now? [Y/n]'
        if ($upgradeAnswer -match '^\s*[Nn]\s*$') {
            Write-Host 'Cancelled.'
            return 0
        }
        $chosenAction = 'Upgrade'
    }

    if (($chosenAction -eq 'Upgrade' -or $chosenAction -eq 'Uninstall') -and $isFeatureInstalled) {
        Write-Host "Uninstalling existing $script:FeatureIuId ($($installedVersions -join ', '))..." -ForegroundColor White
        $uninstallResult = Invoke-P2Director -DBeaverHome $resolvedHome -DirectorArgs @(
            '-uninstallIU', $script:FeatureIuId,
            '-destination', $resolvedHome,
            '-bundlepool', $resolvedHome,
            '-profile', $profileName
        )
        if ($uninstallResult.ExitCode -ne 0) {
            if (-not [string]::IsNullOrWhiteSpace($uninstallResult.StdOut)) { Write-Host $uninstallResult.StdOut }
            if (-not [string]::IsNullOrWhiteSpace($uninstallResult.StdErr)) { Write-Host $uninstallResult.StdErr -ForegroundColor Red }
            throw "p2.director uninstall failed with exit code $($uninstallResult.ExitCode)."
        }
        if (-not [string]::IsNullOrWhiteSpace($uninstallResult.StdOut)) {
            Write-Host ($uninstallResult.StdOut.Trim())
        }
    } elseif ($chosenAction -eq 'Uninstall' -and -not $isFeatureInstalled) {
        Write-Host "Feature '$script:FeatureIuId' is not registered in p2 profile '$profileName'." -ForegroundColor Yellow
    }

    $purgeResult = Remove-CachedOrdsBundlePoolArtifacts -DBeaverHome $resolvedHome
    if ($purgeResult.RemovedFiles -gt 0 -or $purgeResult.RemovedArtifactEntries -gt 0) {
        Write-Host ("Purged cached ORDS bundle pool artifacts ({0} file(s)/folder(s), {1} artifacts.xml entr(y/ies))." -f $purgeResult.RemovedFiles, $purgeResult.RemovedArtifactEntries) -ForegroundColor DarkGray
    }

    if ($chosenAction -eq 'Install' -or $chosenAction -eq 'Upgrade') {
        $createdArtifactsXml = Initialize-BundlePoolArtifactsManifest -DBeaverHome $resolvedHome
        if ($createdArtifactsXml) {
            Write-Host 'Initialized DBeaver bundle pool manifest (artifacts.xml) for direct plugins/ installation.' -ForegroundColor DarkGray
        }

        Write-Host "Installing $script:FeatureIuId via p2.director..." -ForegroundColor White
        $installResult = Invoke-P2Director -DBeaverHome $resolvedHome -DirectorArgs @(
            '-repository', $repoUri,
            '-installIU', $script:FeatureIuId,
            '-destination', $resolvedHome,
            '-bundlepool', $resolvedHome,
            '-profile', $profileName
        )
        if ($installResult.ExitCode -ne 0) {
            if (-not [string]::IsNullOrWhiteSpace($installResult.StdOut)) { Write-Host $installResult.StdOut }
            if (-not [string]::IsNullOrWhiteSpace($installResult.StdErr)) { Write-Host $installResult.StdErr -ForegroundColor Red }
            throw "p2.director install failed with exit code $($installResult.ExitCode)."
        }
        if (-not [string]::IsNullOrWhiteSpace($installResult.StdOut)) {
            Write-Host ($installResult.StdOut.Trim())
        }
    }

    $clearedCache = Clear-OsgiRegistryCache -DBeaverHome $resolvedHome
    if ($clearedCache) {
        Write-Host 'Cleared OSGi extension registry cache (configuration\org.eclipse.core.runtime\.manager).' -ForegroundColor DarkGray
    }

    if ($chosenAction -eq 'Uninstall') {
        $verify = Test-BundlesInfoInstallation -DBeaverHome $resolvedHome -Mode 'Uninstalled'
        if (-not $verify.Success) {
            throw ("Post-uninstall verification failed:`n - " + ($verify.Errors -join "`n - "))
        }
        Write-Host ''
        Write-Host 'Uninstall verified: both ORDS bundles are removed from bundles.info.' -ForegroundColor Green
    } else {
        $verify = Test-BundlesInfoInstallation -DBeaverHome $resolvedHome -Mode 'Installed'
        if (-not $verify.Success) {
            throw ("Post-install verification failed:`n - " + ($verify.Errors -join "`n - "))
        }
        Write-Host ''
        Write-Host 'Post-install verification passed:' -ForegroundColor Green
        foreach ($bundle in $verify.Bundles) {
            Write-Host ("  [OK] {0} {1} -> {2}" -f $bundle.SymbolicName, $bundle.Version, $bundle.Location) -ForegroundColor Green
        }
        Write-Host ''
        Write-Host 'You can now launch DBeaver. If menus ever appear cached, start once with:' -ForegroundColor White
        Write-Host "  `"$resolvedHome\dbeaver.exe`" -clean" -ForegroundColor DarkGray
    }

    return 0
}

if ($MyInvocation.InvocationName -ne '.' -and -not $LoadHelpersOnly) {
    $exitCode = 0
    try {
        $exitCode = Invoke-InstallerMain
    } catch {
        Write-Host ''
        Write-Host ('ERROR: ' + $_.Exception.Message) -ForegroundColor Red
        $exitCode = 1
    }

    if ($PauseOnExit -and -not $Quiet -and -not $script:DelegatedToUac) {
        Write-Host ''
        [void](Read-Host 'Press Enter to close')
    }

    exit $exitCode
}
