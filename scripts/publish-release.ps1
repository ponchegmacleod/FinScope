[CmdletBinding()]
param([switch]$UseExisting, [string]$Notes = 'FinScope and FinScope LAB for Android')
$ErrorActionPreference = 'Stop'
Set-Location -LiteralPath (Split-Path -Parent $PSScriptRoot)
$repo = 'ponchegmacleod/FinScope'
$head = git rev-parse HEAD
if ($LASTEXITCODE -ne 0 -or !$head) { throw 'Commit the release first.' }
$remote = gh api "repos/$repo/commits/main" --jq .sha
if ($LASTEXITCODE -ne 0 -or $remote -ne $head) { throw 'Push this commit to main first.' }
if (git status --porcelain --untracked-files=normal) { throw 'Commit your changes first.' }
if (!$UseExisting) {
    & .\build-apks.bat -ReleaseOnly
    if ($LASTEXITCODE -ne 0) { throw 'Build failed.' }
}
$files = [ordered]@{}
foreach ($flavor in 'production','lab') {
    $dir = "app/build/outputs/apk/$flavor/release"
    $meta = Get-Content -LiteralPath "$dir/output-metadata.json" -Raw | ConvertFrom-Json
    $apk = $meta.elements[0]
    if ($flavor -eq 'production') {
        $version = $apk.versionName
        $code = [int]$apk.versionCode
        if ($meta.applicationId -ne 'dev.finscope' -or $version -notmatch '^[0-9]{1,6}\.[0-9]{1,6}\.[0-9]{1,6}$' -or $code -le 0) { throw 'Invalid production metadata.' }
        $name = 'FinScope.apk'
    } else {
        if ($meta.applicationId -ne 'dev.finscope.lab' -or $apk.versionName -ne "$version-lab" -or $apk.versionCode -ne $code) { throw 'LAB version does not match.' }
        $name = 'FinScope-Lab.apk'
    }
    $file = Get-Item -LiteralPath "dist/$name"
    $hash = (Get-FileHash -LiteralPath $file.FullName -Algorithm SHA256).Hash.ToLowerInvariant()
    if ($hash -ne (Get-FileHash -LiteralPath "$dir/$($apk.outputFile)" -Algorithm SHA256).Hash) { throw "Stale file: $name" }
    $files[$name] = [ordered]@{size=$file.Length; sha256=$hash}
}
$json = [ordered]@{versionCode=$code; version=$version; files=$files} | ConvertTo-Json -Depth 6
[IO.File]::WriteAllText((Join-Path $PWD.Path 'dist/update.json'), $json, [Text.UTF8Encoding]::new($false))
& gh release create "v$version" --repo $repo --target $head --title "FinScope $version" --latest --notes $Notes dist/FinScope.apk dist/FinScope-Lab.apk dist/update.json dist/release.sha256
if ($LASTEXITCODE -ne 0) { throw 'Release failed.' }
