param(
    [Parameter(Mandatory)]
    [string]$DBeaverHome
)

$ErrorActionPreference = 'Stop'
if (-not (Test-Path -LiteralPath (Join-Path $DBeaverHome 'plugins') -PathType Container)) {
    throw "DBeaver plugins directory not found under '$DBeaverHome'. Pass -DBeaverHome pointing to a DBeaver installation."
}

$root = $PSScriptRoot
[xml]$featureXml = Get-Content -LiteralPath (Join-Path $root 'feature/feature.xml') -Encoding UTF8
$version = $featureXml.feature.version
if ([string]::IsNullOrWhiteSpace($version)) { throw 'Could not determine feature version from feature/feature.xml.' }
$versionParts = $version.Split('.')
if ($versionParts.Count -lt 3) { throw "Unexpected feature version format: $version" }
$shortVersion = ($versionParts[0..2] -join '.')

foreach ($manifestPath in @('plugin/META-INF/MANIFEST.MF', 'wallet-plugin/META-INF/MANIFEST.MF')) {
    $manifestFull = Join-Path $root $manifestPath
    $bundleVersionLine = Get-Content -LiteralPath $manifestFull | Where-Object { $_ -match '^Bundle-Version:\s*' } | Select-Object -First 1
    $bundleVersion = if ($bundleVersionLine) { ($bundleVersionLine -replace '^Bundle-Version:\s*', '').Trim() } else { '' }
    if ($bundleVersion -ne $version) {
        throw "Bundle-Version mismatch in $manifestPath ($bundleVersion != $version)."
    }
}

$plugin = Join-Path $root 'plugin'
$classes = Join-Path $root 'build/classes'
$output = Join-Path $root ("dist/io.github.mki98.dbeaver.ords.navigator_$version.jar")
$walletPlugin = Join-Path $root 'wallet-plugin'
$walletClasses = Join-Path $root 'build/wallet-classes'
$walletOutput = Join-Path $root ("dist/io.github.mki98.dbeaver.wallet.importer_$version.jar")
$javac = (Get-Command javac -ErrorAction Stop).Source
$jar = (Get-Command jar -ErrorAction Stop).Source
$sources = @(Get-ChildItem (Join-Path $plugin 'src') -Recurse -Filter '*.java' | ForEach-Object FullName)
if ($sources.Count -eq 0) { throw 'No Java sources found.' }
New-Item -ItemType Directory -Force $classes, (Split-Path $output) | Out-Null
& $javac --release 21 -cp (Join-Path $DBeaverHome 'plugins/*') -d $classes $sources
if ($LASTEXITCODE -ne 0) { throw 'Java compilation failed.' }
& $jar cfm $output (Join-Path $plugin 'META-INF/MANIFEST.MF') -C $classes . -C $plugin plugin.xml
if ($LASTEXITCODE -ne 0) { throw 'JAR packaging failed.' }
$tests = Join-Path $root 'build/tests'
New-Item -ItemType Directory -Force $tests | Out-Null
& $javac --release 21 -cp "$classes;$(Join-Path $DBeaverHome 'plugins/*')" -d $tests `
    (Join-Path $root 'tests/io/github/mki98/dbeaver/ords/OrdsRowsTest.java') `
    (Join-Path $root 'tests/io/github/mki98/dbeaver/ords/OrdsProviderFactoryTest.java') `
    (Join-Path $root 'tests/io/github/mki98/dbeaver/ords/OrdsModuleInputTest.java') `
    (Join-Path $root 'tests/io/github/mki98/dbeaver/ords/OrdsTemplateInputTest.java') `
    (Join-Path $root 'tests/io/github/mki98/dbeaver/ords/OrdsHandlerInputTest.java') `
    (Join-Path $root 'tests/io/github/mki98/dbeaver/ords/OrdsSourceValidatorJdbcTest.java') `
    (Join-Path $root 'tests/io/github/mki98/dbeaver/ords/OrdsDisconnectedInstanceTest.java') `
    (Join-Path $root 'tests/io/github/mki98/dbeaver/ords/OrdsConsolidatedSliceTest.java') `
    (Join-Path $root 'tests/io/github/mki98/dbeaver/ords/OrdsWorksheetSqlTest.java') `
    (Join-Path $root 'tests/io/github/mki98/dbeaver/ords/OrdsEndpointTestPlanTest.java')
if ($LASTEXITCODE -ne 0) { throw 'Test compilation failed.' }
& (Get-Command java -ErrorAction Stop).Source -cp "$classes;$tests" io.github.mki98.dbeaver.ords.OrdsRowsTest
if ($LASTEXITCODE -ne 0) { throw 'Hierarchy mapping test failed.' }
& (Get-Command java -ErrorAction Stop).Source -cp "$classes;$tests;$(Join-Path $DBeaverHome 'plugins/*')" io.github.mki98.dbeaver.ords.OrdsProviderFactoryTest
if ($LASTEXITCODE -ne 0) { throw 'Oracle datasource factory test failed.' }
& (Get-Command java -ErrorAction Stop).Source -cp "$classes;$tests" io.github.mki98.dbeaver.ords.OrdsModuleInputTest
if ($LASTEXITCODE -ne 0) { throw 'ORDS module input test failed.' }
& (Get-Command java -ErrorAction Stop).Source -cp "$classes;$tests" io.github.mki98.dbeaver.ords.OrdsTemplateInputTest
if ($LASTEXITCODE -ne 0) { throw 'ORDS template input test failed.' }
& (Get-Command java -ErrorAction Stop).Source -cp "$classes;$tests" io.github.mki98.dbeaver.ords.OrdsHandlerInputTest
if ($LASTEXITCODE -ne 0) { throw 'ORDS handler input test failed.' }
& (Get-Command java -ErrorAction Stop).Source -cp "$classes;$tests;$(Join-Path $DBeaverHome 'plugins/*')" io.github.mki98.dbeaver.ords.OrdsDisconnectedInstanceTest
if ($LASTEXITCODE -ne 0) { throw 'Disconnected ORDS handler test failed.' }
& (Get-Command java -ErrorAction Stop).Source -cp "$classes;$tests" io.github.mki98.dbeaver.ords.OrdsConsolidatedSliceTest
if ($LASTEXITCODE -ne 0) { throw 'Consolidated slice model test failed.' }
& (Get-Command java -ErrorAction Stop).Source -cp "$classes;$tests;$(Join-Path $DBeaverHome 'plugins/*')" io.github.mki98.dbeaver.ords.OrdsWorksheetSqlTest
if ($LASTEXITCODE -ne 0) { throw 'ORDS worksheet SQL test failed.' }
& (Get-Command java -ErrorAction Stop).Source -cp "$classes;$tests;$(Join-Path $DBeaverHome 'plugins/*')" io.github.mki98.dbeaver.ords.OrdsEndpointTestPlanTest
if ($LASTEXITCODE -ne 0) { throw 'ORDS endpoint test plan test failed.' }
Get-Item $output | Select-Object FullName,Length

$walletSources = @(Get-ChildItem (Join-Path $walletPlugin 'src') -Recurse -Filter '*.java' | ForEach-Object FullName)
New-Item -ItemType Directory -Force $walletClasses | Out-Null
& $javac --release 21 -cp (Join-Path $DBeaverHome 'plugins/*') -d $walletClasses $walletSources
if ($LASTEXITCODE -ne 0) { throw 'Wallet importer compilation failed.' }
& $jar cfm $walletOutput (Join-Path $walletPlugin 'META-INF/MANIFEST.MF') -C $walletClasses . -C $walletPlugin plugin.xml
if ($LASTEXITCODE -ne 0) { throw 'Wallet importer packaging failed.' }
& $javac --release 21 -cp $walletClasses -d $tests (Join-Path $root 'tests/io/github/mki98/dbeaver/wallet/WalletArchiveTest.java')
if ($LASTEXITCODE -ne 0) { throw 'Wallet ZIP test compilation failed.' }
& (Get-Command java -ErrorAction Stop).Source -cp "$walletClasses;$tests" io.github.mki98.dbeaver.wallet.WalletArchiveTest
if ($LASTEXITCODE -ne 0) { throw 'Wallet ZIP test failed.' }
Get-Item $walletOutput | Select-Object FullName,Length

$sourceSite = Join-Path $root 'site-source'
$sourcePlugins = Join-Path $sourceSite 'plugins'
$sourceFeatures = Join-Path $sourceSite 'features'
$repository = Join-Path $root 'dist/update-site'
$featureId = "io.github.mki98.dbeaver.ords_$version.jar"
$rootFull = [IO.Path]::GetFullPath($root).TrimEnd([IO.Path]::DirectorySeparatorChar) + [IO.Path]::DirectorySeparatorChar
foreach ($generated in @($sourceSite, $repository)) {
    $full = [IO.Path]::GetFullPath($generated)
    if (-not $full.StartsWith($rootFull, [StringComparison]::OrdinalIgnoreCase)) {
        throw "Generated path escaped project root: $full"
    }
    if (Test-Path -LiteralPath $full) { Remove-Item -LiteralPath $full -Recurse -Force }
}
New-Item -ItemType Directory -Force $sourcePlugins, $sourceFeatures, $repository | Out-Null
Copy-Item -LiteralPath $output -Destination (Join-Path $sourcePlugins (Split-Path $output -Leaf)) -Force
Copy-Item -LiteralPath $walletOutput -Destination (Join-Path $sourcePlugins (Split-Path $walletOutput -Leaf)) -Force
& $jar cf (Join-Path $sourceFeatures $featureId) -C (Join-Path $root 'feature') feature.xml
if ($LASTEXITCODE -ne 0) { throw 'Feature packaging failed.' }

$launcher = Get-ChildItem (Join-Path $DBeaverHome 'plugins') -Filter 'org.eclipse.equinox.launcher_*.jar' | Select-Object -First 1 -ExpandProperty FullName
if (-not $launcher) { throw 'Eclipse Equinox launcher not found.' }
$publisherConfig = Join-Path $root 'build/publisher-config'
$simple = Join-Path $publisherConfig 'org.eclipse.equinox.simpleconfigurator'
New-Item -ItemType Directory -Force $simple | Out-Null
Copy-Item -LiteralPath (Join-Path $DBeaverHome 'configuration/config.ini') -Destination $publisherConfig -Force
Copy-Item -LiteralPath (Join-Path $DBeaverHome 'configuration/org.eclipse.equinox.simpleconfigurator/bundles.info') -Destination $simple -Force
$repositoryUri = ([Uri]::new($repository)).ToString()
& (Get-Command java -ErrorAction Stop).Source -jar $launcher `
    -nosplash -consoleLog -install $DBeaverHome -configuration $publisherConfig `
    -application org.eclipse.equinox.p2.publisher.FeaturesAndBundlesPublisher `
    -source $sourceSite -metadataRepository $repositoryUri -artifactRepository $repositoryUri `
    -compress -publishArtifacts
if ($LASTEXITCODE -ne 0) { throw 'p2 publisher failed.' }
$categoryUri = ([Uri]::new((Join-Path $root 'feature/category.xml'))).ToString()
& (Get-Command java -ErrorAction Stop).Source -jar $launcher `
    -nosplash -consoleLog -install $DBeaverHome -configuration $publisherConfig `
    -application org.eclipse.equinox.p2.publisher.CategoryPublisher `
    -metadataRepository $repositoryUri -categoryDefinition $categoryUri `
    -categoryQualifier io.github.mki98.dbeaver.ords.updatesite
if ($LASTEXITCODE -ne 0) { throw 'p2 category publisher failed.' }
if (-not (Test-Path (Join-Path $repository 'content.jar')) -or
    -not (Test-Path (Join-Path $repository 'artifacts.jar'))) {
    throw 'p2 repository metadata is missing.'
}
Get-ChildItem $repository | Select-Object Name,Length

# Use jar so ZIP entry names use forward slashes for Eclipse's archive repository.
$archive = Join-Path $root ("dist/ords-dbeaver-plugin-$shortVersion-update-site.zip")
if (Test-Path -LiteralPath $archive) { Remove-Item -LiteralPath $archive -Force }
& $jar cMf $archive -C $repository .
if ($LASTEXITCODE -ne 0) { throw 'Update-site archive failed.' }
$digest = Get-FileHash -LiteralPath $archive -Algorithm SHA256
[IO.File]::WriteAllText($archive + '.sha256',
    $digest.Hash.ToLowerInvariant() + '  ' + [IO.Path]::GetFileName($archive) + [Environment]::NewLine)
Get-Item -LiteralPath $archive | Select-Object FullName,Length

$installerDir = Join-Path $root 'installer'
$installerStaging = Join-Path $root 'build/windows-installer'
$installerStagingFull = [IO.Path]::GetFullPath($installerStaging)
if (-not $installerStagingFull.StartsWith($rootFull, [StringComparison]::OrdinalIgnoreCase)) {
    throw "Generated path escaped project root: $installerStagingFull"
}
if (Test-Path -LiteralPath $installerStagingFull) { Remove-Item -LiteralPath $installerStagingFull -Recurse -Force }
New-Item -ItemType Directory -Force $installerStagingFull | Out-Null

foreach ($installerFile in @('Install-OrdsPlugins.cmd', 'Install-OrdsPlugins.ps1', 'README-INSTALL.txt')) {
    $srcFile = Join-Path $installerDir $installerFile
    if (-not (Test-Path -LiteralPath $srcFile -PathType Leaf)) {
        throw "Required installer asset missing: $srcFile"
    }
    Copy-Item -LiteralPath $srcFile -Destination (Join-Path $installerStagingFull $installerFile) -Force
}
Copy-Item -LiteralPath $repository -Destination (Join-Path $installerStagingFull 'update-site') -Recurse -Force

$installerArchive = Join-Path $root ("dist/ords-dbeaver-plugin-$shortVersion-windows-installer.zip")
if (Test-Path -LiteralPath $installerArchive) { Remove-Item -LiteralPath $installerArchive -Force }
& $jar cMf $installerArchive -C $installerStagingFull .
if ($LASTEXITCODE -ne 0) { throw 'Windows installer archive failed.' }
$installerDigest = Get-FileHash -LiteralPath $installerArchive -Algorithm SHA256
[IO.File]::WriteAllText($installerArchive + '.sha256',
    $installerDigest.Hash.ToLowerInvariant() + '  ' + [IO.Path]::GetFileName($installerArchive) + [Environment]::NewLine)
Get-Item -LiteralPath $installerArchive | Select-Object FullName,Length

$installerTests = Join-Path $root 'tests/installer/Install-OrdsPlugins.Tests.ps1'
if (Test-Path -LiteralPath $installerTests -PathType Leaf) {
    & powershell.exe -NoLogo -NoProfile -ExecutionPolicy Bypass -File $installerTests
    if ($LASTEXITCODE -ne 0) { throw 'Installer PowerShell tests failed.' }
}
