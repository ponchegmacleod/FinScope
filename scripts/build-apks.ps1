[CmdletBinding()]
param([switch]$Offline, [switch]$ReleaseOnly, [switch]$DebugOnly)
$ErrorActionPreference = 'Stop'
Set-StrictMode -Version 3.0
if ($ReleaseOnly -and $DebugOnly) { throw 'Select only one build type.' }
$project = Split-Path -Parent $PSScriptRoot
Set-Location -LiteralPath $project
$local = Join-Path $env:LOCALAPPDATA 'FinScopeBuild'
if (!$env:JAVA_HOME -and (Test-Path -LiteralPath (Join-Path $local 'jdk\bin\java.exe'))) {
    $env:JAVA_HOME = Join-Path $local 'jdk'
}
if (!$env:JAVA_HOME) {
    $java = Get-Command java.exe -ErrorAction SilentlyContinue
    if ($java) { $env:JAVA_HOME = Split-Path -Parent (Split-Path -Parent $java.Source) }
}
if (!$env:JAVA_HOME) { throw 'JDK 21 required. Set JAVA_HOME.' }
if (Test-Path -LiteralPath 'local.properties') {
    $sdkSetting = Get-Content -LiteralPath 'local.properties' -Encoding UTF8 | Where-Object { $_ -match '^sdk\.dir=' } | Select-Object -First 1
    if ($sdkSetting) {
        $sdk = $sdkSetting.Substring(8).Replace('\:',':').Replace('\\','\')
        if (!(Test-Path -LiteralPath $sdk)) { throw 'Fix sdk.dir in local.properties.' }
        $env:ANDROID_HOME = $sdk
    }
}
if (!$env:ANDROID_HOME) { $env:ANDROID_HOME = $env:ANDROID_SDK_ROOT }
if (!$env:ANDROID_HOME) { $env:ANDROID_HOME = Join-Path $local 'sdk' }
$env:ANDROID_SDK_ROOT = $env:ANDROID_HOME
$bt = Join-Path $env:ANDROID_HOME 'build-tools\37.0.0'
$required = @(
    'gradlew.bat', 'gradle\wrapper\gradle-wrapper.jar', 'app\src\main\assets\demo.packed',
    "$env:JAVA_HOME\bin\javac.exe", "$env:JAVA_HOME\bin\keytool.exe", "$env:JAVA_HOME\release",
    "$env:ANDROID_HOME\platforms\android-37.2\android.jar", "$bt\apksigner.bat", "$bt\aapt.exe", "$bt\zipalign.exe"
)
foreach ($file in $required) {
    if (!(Test-Path -LiteralPath $file -PathType Leaf)) { throw "Required file missing: $file. See BUILD.md." }
}
if (!(Select-String -LiteralPath "$env:JAVA_HOME\release" -Pattern '^JAVA_VERSION="21[."]' -Quiet)) {
    throw 'Set JAVA_HOME to JDK 21.'
}
$env:Path = "$env:JAVA_HOME\bin;$env:Path"
$env:GRADLE_OPTS = "$env:GRADLE_OPTS -Dfile.encoding=UTF-8"
$flags = @('--console=plain','--no-configuration-cache','--max-workers=3')
if ($Offline) { $flags += '--offline' }
function Invoke-FinScopeGradle([string[]]$Tasks) {
    & .\gradlew.bat @flags @Tasks
    if ($LASTEXITCODE -ne 0) { throw ("Gradle failed: " + ($Tasks -join ' ')) }
}
Write-Host 'Checking the engine, imports, forecasts and LAB generator...'
Invoke-FinScopeGradle @(':core:test',':labkit:test')
$variants = @()
if (!$DebugOnly) { $variants += 'release' }
if (!$ReleaseOnly) { $variants += 'debug' }
$originalKey = $env:FINSCOPE_KEYSTORE
$originalPass = $env:FINSCOPE_PASSWORD
try {
    if (!$DebugOnly) {
        . (Join-Path $PSScriptRoot 'signing.ps1')
        Initialize-FinScopeSigning
    }
    foreach ($variant in $variants) {
        $mode = if ($variant -eq 'release') { 'Release' } else { 'Debug' }
        foreach ($type in @('Production','Lab')) {
            Write-Host "Building $type $mode..."
            Invoke-FinScopeGradle @(":app:assemble$type$mode")
        }
    }
} finally {
    $env:FINSCOPE_KEYSTORE = $originalKey
    $env:FINSCOPE_PASSWORD = $originalPass
}
$copies = @()
foreach ($variant in $variants) {
    $debug = $variant -eq 'debug'
    $suffix = if ($debug) { '-debug' } else { '' }
    $output = if ($debug) { 'dist\debug' } else { 'dist' }
    foreach ($type in @('production','lab')) {
        $pkg = 'dev.finscope'
        $name = 'FinScope'
        $label = 'FinScope'
        if ($type -eq 'lab') { $pkg += '.lab'; $name += '-Lab'; $label += ' LAB' }
        if ($debug) { $pkg += '.debug' }
        $apk = "app\build\outputs\apk\$type\$variant\app-$type-$variant.apk"
        $destination = Join-Path $output "$name$suffix.apk"
        if (!(Test-Path -LiteralPath $apk)) { throw "Missing signed file: $apk" }
        & "$bt\apksigner.bat" verify --verbose --print-certs $apk
        if ($LASTEXITCODE -ne 0) { throw "Invalid signature: $apk" }
        & "$bt\zipalign.exe" -c -P 16 4 $apk
        if ($LASTEXITCODE -ne 0) { throw "Unexpected APK alignment: $apk" }
        $badging = & "$bt\aapt.exe" dump badging $apk
        if ($LASTEXITCODE -ne 0 -or !($badging -like "package: name='$pkg' *") -or !($badging -eq "application-label:'$label'")) {
            throw "Unexpected package or application label: $apk"
        }
        if (!$debug -and ($badging -contains 'application-debuggable')) { throw 'Release APK is debuggable.' }
        $copies += [pscustomobject]@{ File=$apk; Dir=$output; Path=$destination; Package=$pkg }
    }
}
foreach ($entry in $copies) {
    $null = New-Item -ItemType Directory -Path $entry.Dir -Force
    Copy-Item -LiteralPath $entry.File -Destination $entry.Path -Force
    Write-Host "$($entry.Package) -> $($entry.Path)"
}
$digests = foreach ($entry in $copies) {
    $hash = (Get-FileHash -LiteralPath $entry.Path -Algorithm SHA256).Hash.ToLowerInvariant()
    $hash+'  '+$entry.Path.Substring(5).Replace('\','/')
}
$checksum = if ($ReleaseOnly) { 'release.sha256' } elseif ($DebugOnly) { 'debug.sha256' } else { 'SHA256SUMS.txt' }
$digests | Set-Content -LiteralPath (Join-Path 'dist' $checksum) -Encoding Ascii
if (!$ReleaseOnly -and !$DebugOnly) {
    $digests | Where-Object { $_ -notmatch '  debug/' } | Set-Content -LiteralPath 'dist\release.sha256' -Encoding Ascii
    $digests | Where-Object { $_ -match '  debug/' } | Set-Content -LiteralPath 'dist\debug.sha256' -Encoding Ascii
}
Write-Host 'All requested APKs verified.'
