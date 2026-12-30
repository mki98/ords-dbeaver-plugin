Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

$repoRoot = Split-Path -Path (Split-Path -Path $PSScriptRoot -Parent) -Parent
$installerScript = Join-Path $repoRoot 'installer\Install-OrdsPlugins.ps1'
$installerCmd = Join-Path $repoRoot 'installer\Install-OrdsPlugins.cmd'
$installerReadme = Join-Path $repoRoot 'installer\README-INSTALL.txt'
$buildScript = Join-Path $repoRoot 'build.ps1'

$script:Passed = 0
$script:Failed = 0

function Assert-True {
    param(
        [bool]$Condition,
        [string]$Message
    )
    if ($Condition) {
        $script:Passed++
        Write-Host ("  [PASS] " + $Message) -ForegroundColor Green
    } else {
        $script:Failed++
        Write-Host ("  [FAIL] " + $Message) -ForegroundColor Red
    }
}

function Assert-Equal {
    param(
        $Expected,
        $Actual,
        [string]$Message
    )
    if ($Expected -eq $Actual) {
        $script:Passed++
        Write-Host ("  [PASS] " + $Message) -ForegroundColor Green
    } else {
        $script:Failed++
        Write-Host ("  [FAIL] {0} (expected '{1}', got '{2}')" -f $Message, $Expected, $Actual) -ForegroundColor Red
    }
}

function Assert-Throws {
    param(
        [scriptblock]$Block,
        [string]$ExpectedPattern,
        [string]$Message
    )
    $threw = $false
    $errMsg = ''
    try {
        & $Block | Out-Null
    } catch {
        $threw = $true
        $errMsg = $_.Exception.Message
    }
    if ($threw -and ($errMsg -match $ExpectedPattern)) {
        $script:Passed++
        Write-Host ("  [PASS] " + $Message) -ForegroundColor Green
    } elseif ($threw) {
        $script:Failed++
        Write-Host ("  [FAIL] {0} (threw unexpected message: '{1}')" -f $Message, $errMsg) -ForegroundColor Red
    } else {
        $script:Failed++
        Write-Host ("  [FAIL] {0} (did not throw)" -f $Message) -ForegroundColor Red
    }
}

function New-MockDBeaverHome {
    param(
        [Parameter(Mandatory = $true)][string]$RootPath,
        [string]$ProfileName = 'DefaultProfile',
        [string]$Version = '26.2.5.2'
    )

    New-Item -ItemType Directory -Force `
        (Join-Path $RootPath 'plugins'),
        (Join-Path $RootPath 'configuration\org.eclipse.equinox.simpleconfigurator'),
        (Join-Path $RootPath 'configuration\org.eclipse.core.runtime\.manager'),
        (Join-Path $RootPath 'configuration\org.eclipse.osgi'),
        (Join-Path $RootPath ("p2\org.eclipse.equinox.p2.engine\profileRegistry\" + $ProfileName + '.profile')) | Out-Null

    [System.IO.File]::WriteAllText((Join-Path $RootPath 'dbeaver.exe'), 'mock-exe')
    [System.IO.File]::WriteAllText((Join-Path $RootPath '.eclipseproduct'), "name=DBeaver`nversion=$Version`n")
    [System.IO.File]::WriteAllText((Join-Path $RootPath 'plugins\org.jkiss.dbeaver.core_26.2.5.202611241503.jar'), 'mock-jar')
    [System.IO.File]::WriteAllText((Join-Path $RootPath 'configuration\config.ini'), "eclipse.p2.profile=$ProfileName`n")
    [System.IO.File]::WriteAllText((Join-Path $RootPath 'configuration\org.eclipse.equinox.simpleconfigurator\bundles.info'), "#encoding=UTF-8`n#version=1`n")
}

Write-Host 'Running PowerShell Installer Unit & Lint Tests...' -ForegroundColor Cyan

# 1. Syntax & PowerShell 5.1 compatibility checks
Assert-True (Test-Path -LiteralPath $installerScript -PathType Leaf) 'Install-OrdsPlugins.ps1 exists'
Assert-True (Test-Path -LiteralPath $installerCmd -PathType Leaf) 'Install-OrdsPlugins.cmd exists'
Assert-True (Test-Path -LiteralPath $installerReadme -PathType Leaf) 'README-INSTALL.txt exists'

foreach ($scriptToLint in @($installerScript, $buildScript, $PSCommandPath)) {
    $tokens = $null
    $parseErrors = $null
    $ast = [System.Management.Automation.Language.Parser]::ParseFile($scriptToLint, [ref]$tokens, [ref]$parseErrors)
    Assert-Equal 0 $parseErrors.Count ("PS5.1 syntax parse passes for " + (Split-Path -Leaf $scriptToLint))

    $ps7Tokens = @($tokens | Where-Object { $_.Kind -in @('AmpersandAmpersand', 'PipePipe', 'QuestionQuestion', 'QuestionQuestionEquals') })
    Assert-Equal 0 $ps7Tokens.Count ("No PS7-only chain/null-coalescing operators in " + (Split-Path -Leaf $scriptToLint))

    $ternaryNodes = @($ast.FindAll({ param($node) $node.GetType().Name -eq 'TernaryExpressionAst' }, $true))
    Assert-Equal 0 $ternaryNodes.Count ("No PS7-only ternary operators in " + (Split-Path -Leaf $scriptToLint))
}

# Load helper functions cleanly without running installer main
. $installerScript -LoadHelpersOnly

$tempRoot = Join-Path $env:TEMP ('ords-installer-tests-' + [System.Guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Force $tempRoot | Out-Null

try {
    # 2. Path detection and validation tests
    $validHome1 = Join-Path $tempRoot 'DBeaver One'
    $validHome2 = Join-Path $tempRoot 'DBeaverTwo'
    $invalidHome = Join-Path $tempRoot 'NotDBeaver'

    New-MockDBeaverHome -RootPath $validHome1 -ProfileName 'DefaultProfile' -Version '26.2.5.2'
    New-MockDBeaverHome -RootPath $validHome2 -ProfileName 'CustomProfile' -Version '26.2.5.2'
    New-Item -ItemType Directory -Force $invalidHome | Out-Null
    [System.IO.File]::WriteAllText((Join-Path $invalidHome 'dbeaver.exe'), 'incomplete')

    Assert-True (Test-DBeaverHome -Path $validHome1) 'Test-DBeaverHome accepts valid mock DBeaver home'
    Assert-True (-not (Test-DBeaverHome -Path $invalidHome)) 'Test-DBeaverHome rejects incomplete directory'
    Assert-True (-not (Test-DBeaverHome -Path '')) 'Test-DBeaverHome rejects empty path'

    $discovered = @(Find-DBeaverInstallations -SkipDefaultLocations -SkipRegistry -ExtraCandidatePaths @(
        $validHome1,
        ($validHome1.ToLowerInvariant() + '\'),
        $invalidHome,
        $validHome2
    ))
    Assert-Equal 2 $discovered.Count 'Find-DBeaverInstallations deduplicates and filters invalid directories'
    Assert-Equal '26.2.5.2' $discovered[0].Version 'Get-DBeaverProductVersion reads .eclipseproduct version'

    Assert-Equal 'C:\Program Files\DBeaver' (Resolve-InstallPathFromRegistryValues -InstallLocation '"C:\Program Files\DBeaver\"') 'Registry parser cleans InstallLocation'
    Assert-Equal 'C:\Apps\DBeaver' (Resolve-InstallPathFromRegistryValues -DisplayIcon '"C:\Apps\DBeaver\dbeaver.exe",0') 'Registry parser extracts parent from DisplayIcon'
    Assert-Equal 'D:\Tools\DBeaver' (Resolve-InstallPathFromRegistryValues -UninstallString '"D:\Tools\DBeaver\Uninstall.exe" /S') 'Registry parser extracts parent from UninstallString'

    # 3. Repository URI formatting tests
    $siteWithSpace = Join-Path $tempRoot 'my update site'
    New-Item -ItemType Directory -Force $siteWithSpace | Out-Null
    [System.IO.File]::WriteAllText((Join-Path $siteWithSpace 'content.jar'), 'mock')
    [System.IO.File]::WriteAllText((Join-Path $siteWithSpace 'artifacts.jar'), 'mock')

    $resolvedSpaceUri = Resolve-RepositoryUri -RepositoryUrl $siteWithSpace
    Assert-True ($resolvedSpaceUri.StartsWith('file:/') -and $resolvedSpaceUri.EndsWith('/')) 'Local repository path converts to file:/.../ URI'
    Assert-True ($resolvedSpaceUri -match 'my%20update%20site/$') 'Local repository URI escapes spaces cleanly'

    $mockInstallerRoot = Join-Path $tempRoot 'bundle-root'
    $bundledSite = Join-Path $mockInstallerRoot 'update-site'
    New-Item -ItemType Directory -Force $bundledSite | Out-Null
    [System.IO.File]::WriteAllText((Join-Path $bundledSite 'content.jar'), 'mock')
    [System.IO.File]::WriteAllText((Join-Path $bundledSite 'artifacts.jar'), 'mock')

    $defaultUri = Resolve-RepositoryUri -RepositoryUrl '' -ScriptRoot $mockInstallerRoot
    Assert-True ($defaultUri -match '/update-site/$') 'Default repository resolves adjacent update-site/'

    $httpsUri = Resolve-RepositoryUri -RepositoryUrl 'https://updates.example.com/ords-dbeaver/'
    Assert-Equal 'https://updates.example.com/ords-dbeaver/' $httpsUri 'HTTPS -RepositoryUrl passes through unchanged'

    Assert-Throws { Resolve-RepositoryUri -RepositoryUrl (Join-Path $tempRoot 'missing-site') } 'not found' 'Missing local repository directory throws'

    # 4. Profile & bundle pool manifest tests
    Assert-Equal 'DefaultProfile' (Get-P2ProfileName -DBeaverHome $validHome1) 'Get-P2ProfileName reads DefaultProfile from config.ini'
    Assert-Equal 'CustomProfile' (Get-P2ProfileName -DBeaverHome $validHome2) 'Get-P2ProfileName reads custom profile name from config.ini'

    $createdManifest = Initialize-BundlePoolArtifactsManifest -DBeaverHome $validHome1
    Assert-True $createdManifest 'Initialize-BundlePoolArtifactsManifest creates artifacts.xml when missing'
    Assert-True (Test-Path -LiteralPath (Join-Path $validHome1 'artifacts.xml') -PathType Leaf) 'artifacts.xml exists after initialization'
    [xml]$artifactsDoc = Get-Content -LiteralPath (Join-Path $validHome1 'artifacts.xml') -Encoding UTF8
    Assert-Equal 'org.eclipse.equinox.p2.artifact.repository.simpleRepository' $artifactsDoc.repository.type 'artifacts.xml has SimpleArtifactRepository type'
    Assert-True (-not (Initialize-BundlePoolArtifactsManifest -DBeaverHome $validHome1)) 'Initialize-BundlePoolArtifactsManifest is idempotent'

    # 5. bundles.info validation tests
    $bundlesInfoPath = Join-Path $validHome1 'configuration\org.eclipse.equinox.simpleconfigurator\bundles.info'
    $navJar = Join-Path $validHome1 'plugins\io.github.mki98.dbeaver.ords.navigator_0.9.0.20261213.jar'
    $walJar = Join-Path $validHome1 'plugins\io.github.mki98.dbeaver.wallet.importer_0.9.0.20261213.jar'

    [System.IO.File]::WriteAllText($navJar, 'jar-bytes')
    [System.IO.File]::WriteAllText($walJar, 'jar-bytes')
    [System.IO.File]::WriteAllText($bundlesInfoPath, @"
#encoding=UTF-8
#version=1
org.jkiss.dbeaver.core,26.2.5.202611241503,plugins/org.jkiss.dbeaver.core_26.2.5.202611241503.jar,4,false
io.github.mki98.dbeaver.ords.navigator,0.9.0.20261213,plugins/io.github.mki98.dbeaver.ords.navigator_0.9.0.20261213.jar,4,false
io.github.mki98.dbeaver.wallet.importer,0.9.0.20261213,plugins/io.github.mki98.dbeaver.wallet.importer_0.9.0.20261213.jar,4,false
"@)

    $okVerify = Test-BundlesInfoInstallation -DBeaverHome $validHome1 -Mode 'Installed'
    Assert-True $okVerify.Success 'bundles.info validator passes when both plugins are under plugins/ and JARs exist'

    # Reject broken OSGi data cache path even if file existed there
    $osgiDataDir = Join-Path $validHome1 'configuration\org.eclipse.osgi\106\data\268537763\plugins'
    New-Item -ItemType Directory -Force $osgiDataDir | Out-Null
    [System.IO.File]::WriteAllText((Join-Path $osgiDataDir 'io.github.mki98.dbeaver.ords.navigator_0.9.0.20261213.jar'), 'jar-bytes')
    [System.IO.File]::WriteAllText($bundlesInfoPath, @"
#encoding=UTF-8
io.github.mki98.dbeaver.ords.navigator,0.9.0.20261213,configuration/org.eclipse.osgi/106/data/268537763/plugins/io.github.mki98.dbeaver.ords.navigator_0.9.0.20261213.jar,4,false
io.github.mki98.dbeaver.wallet.importer,0.9.0.20261213,plugins/io.github.mki98.dbeaver.wallet.importer_0.9.0.20261213.jar,4,false
"@)
    $badPathVerify = Test-BundlesInfoInstallation -DBeaverHome $validHome1 -Mode 'Installed'
    Assert-True (-not $badPathVerify.Success) 'bundles.info validator rejects configuration/org.eclipse.osgi/.../data/... path'

    # Reject missing target JAR
    Remove-Item -LiteralPath $walJar -Force
    [System.IO.File]::WriteAllText($bundlesInfoPath, @"
#encoding=UTF-8
io.github.mki98.dbeaver.ords.navigator,0.9.0.20261213,plugins/io.github.mki98.dbeaver.ords.navigator_0.9.0.20261213.jar,4,false
io.github.mki98.dbeaver.wallet.importer,0.9.0.20261213,plugins/io.github.mki98.dbeaver.wallet.importer_0.9.0.20261213.jar,4,false
"@)
    $missingJarVerify = Test-BundlesInfoInstallation -DBeaverHome $validHome1 -Mode 'Installed'
    Assert-True (-not $missingJarVerify.Success) 'bundles.info validator fails when target JAR is missing on disk'

    # Uninstall verification
    $stillPresent = Test-BundlesInfoInstallation -DBeaverHome $validHome1 -Mode 'Uninstalled'
    Assert-True (-not $stillPresent.Success) 'Uninstall verification fails while ORDS bundles remain in bundles.info'

    [System.IO.File]::WriteAllText($bundlesInfoPath, "org.jkiss.dbeaver.core,26.2.5.202611241503,plugins/org.jkiss.dbeaver.core_26.2.5.202611241503.jar,4,false`n")
    $cleanUninstall = Test-BundlesInfoInstallation -DBeaverHome $validHome1 -Mode 'Uninstalled'
    Assert-True $cleanUninstall.Success 'Uninstall verification passes once ORDS bundles are removed'

    # 6. Cache cleanup, quoting, writability, process check
    $cleared = Clear-OsgiRegistryCache -DBeaverHome $validHome1
    Assert-True $cleared 'Clear-OsgiRegistryCache removes .manager directory'
    Assert-True (-not (Test-Path -LiteralPath (Join-Path $validHome1 'configuration\org.eclipse.core.runtime\.manager'))) '.manager directory removed'
    Assert-True (Test-Path -LiteralPath (Join-Path $validHome1 'configuration\org.eclipse.osgi')) 'configuration/org.eclipse.osgi preserved'

    Assert-Equal '"C:\Program Files\DBeaver"' (Format-WindowsCommandLineArgument -Value 'C:\Program Files\DBeaver') 'Quotes paths with spaces for Windows CLI'
    Assert-True (Test-DBeaverHomeWritable -DBeaverHome $validHome1) 'Test-DBeaverHomeWritable succeeds on writable temp folder'

    $procCheck = Get-RunningDBeaverProcesses -DBeaverHome $validHome1
    Assert-Equal 0 $procCheck.MatchingProcesses.Count 'No running dbeaver.exe processes match temp mock folder'

    # 7. Cached ORDS bundle pool artifact purge tests
    $purgeHome = Join-Path $tempRoot 'DBeaverPurge'
    New-MockDBeaverHome -RootPath $purgeHome -ProfileName 'DefaultProfile' -Version '26.2.5.2'
    $purgeFeaturesDir = Join-Path $purgeHome 'features'
    New-Item -ItemType Directory -Force $purgeFeaturesDir | Out-Null

    $purgeNavJar = Join-Path $purgeHome 'plugins\io.github.mki98.dbeaver.ords.navigator_0.9.0.20261213.jar'
    $purgeWalJar = Join-Path $purgeHome 'plugins\io.github.mki98.dbeaver.wallet.importer_0.9.0.20261213.jar'
    $purgeCoreJar = Join-Path $purgeHome 'plugins\org.jkiss.dbeaver.core_26.2.5.202611241503.jar'
    $purgeFeatureJar = Join-Path $purgeFeaturesDir 'io.github.mki98.dbeaver.ords_0.9.0.20261213.jar'
    $purgeArtifactsXml = Join-Path $purgeHome 'artifacts.xml'

    [System.IO.File]::WriteAllText($purgeNavJar, 'old-nav-jar')
    [System.IO.File]::WriteAllText($purgeWalJar, 'old-wal-jar')
    [System.IO.File]::WriteAllText($purgeFeatureJar, 'old-feature-jar')
    [System.IO.File]::WriteAllText($purgeArtifactsXml, @"
<?xml version='1.0' encoding='UTF-8'?>
<repository name='Bundle pool' type='org.eclipse.equinox.p2.artifact.repository.simpleRepository' version='1'>
  <artifacts size='3'>
    <artifact classifier='osgi.bundle' id='io.github.mki98.dbeaver.ords.navigator' version='0.9.0.20261213'/>
    <artifact classifier='osgi.bundle' id='io.github.mki98.dbeaver.wallet.importer' version='0.9.0.20261213'/>
    <artifact classifier='osgi.bundle' id='org.jkiss.dbeaver.core' version='26.2.5.202611241503'/>
  </artifacts>
</repository>
"@)

    $purgeResult = Remove-CachedOrdsBundlePoolArtifacts -DBeaverHome $purgeHome
    Assert-Equal 3 $purgeResult.RemovedFiles 'Remove-CachedOrdsBundlePoolArtifacts removes 3 cached ORDS JARs'
    Assert-Equal 2 $purgeResult.RemovedArtifactEntries 'Remove-CachedOrdsBundlePoolArtifacts removes 2 ORDS artifact entries from artifacts.xml'
    Assert-True (-not (Test-Path -LiteralPath $purgeNavJar)) 'Cached ORDS navigator plugin JAR is deleted'
    Assert-True (-not (Test-Path -LiteralPath $purgeWalJar)) 'Cached ORDS wallet importer plugin JAR is deleted'
    Assert-True (-not (Test-Path -LiteralPath $purgeFeatureJar)) 'Cached ORDS feature JAR is deleted'
    Assert-True (Test-Path -LiteralPath $purgeCoreJar -PathType Leaf) 'org.jkiss.dbeaver.core JAR is preserved'

    [xml]$purgedDoc = Get-Content -LiteralPath $purgeArtifactsXml -Encoding UTF8
    $remainingArtifacts = @($purgedDoc.repository.artifacts.SelectNodes('artifact'))
    Assert-Equal '1' $purgedDoc.repository.artifacts.GetAttribute('size') 'artifacts.xml size attribute updated to 1'
    Assert-Equal 1 $remainingArtifacts.Count 'artifacts.xml retains 1 artifact node'
    Assert-Equal 'org.jkiss.dbeaver.core' $remainingArtifacts[0].GetAttribute('id') 'artifacts.xml retains only org.jkiss.dbeaver.core'
} finally {
    if (Test-Path -LiteralPath $tempRoot) {
        Remove-Item -LiteralPath $tempRoot -Recurse -Force -ErrorAction SilentlyContinue
    }
}

Write-Host ''
Write-Host ("Installer tests summary: {0} passed, {1} failed." -f $script:Passed, $script:Failed) -ForegroundColor Cyan
if ($script:Failed -gt 0) {
    exit 1
}
exit 0
