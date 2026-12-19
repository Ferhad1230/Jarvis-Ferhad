$ErrorActionPreference = 'Stop'
$project = Split-Path -Parent $PSScriptRoot
$destination = Join-Path $project 'local-apk'
$cli = (Get-Command gh -ErrorAction SilentlyContinue).Source
if (-not $cli) { $cli = 'C:\Program Files\GitHub CLI\gh.exe' }
if (-not (Test-Path -LiteralPath $cli)) { throw 'GitHub CLI tapılmadı.' }
New-Item -ItemType Directory -Path $destination -Force | Out-Null
$log = Join-Path $destination 'sync.log'
try {
    $json = & $cli run list --repo Ferhad1230/Jarvis-Ferhad --workflow android.yml --branch main --event push --status success --limit 1 --json databaseId,headSha
    if ($LASTEXITCODE -ne 0) { throw 'GitHub CLI build siyahısını oxuya bilmədi.' }
    $runs = @($json | ConvertFrom-Json)
    if ($runs.Count -eq 0) { return }
    $run = $runs[0]
    $marker = Join-Path $destination 'run-id.txt'
    $apk = Join-Path $destination 'JARVIS-latest.apk'
    if (-not (Test-Path -LiteralPath $marker)) {
        Set-Content -LiteralPath $marker -Value $run.databaseId
        Add-Content -LiteralPath $log -Value ("{0:u} Başlanğıc build: {1}" -f (Get-Date), $run.databaseId)
        return
    }
    if ((Get-Content -LiteralPath $marker -Raw).Trim() -eq [string]$run.databaseId) { return }
    $tempRoot = [System.IO.Path]::GetTempPath()
    $stage = Join-Path $tempRoot ('jarvis-apk-' + [guid]::NewGuid().ToString('N'))
    New-Item -ItemType Directory -Path $stage | Out-Null
    try {
        & $cli run download ([string]$run.databaseId) --repo Ferhad1230/Jarvis-Ferhad --name jarvis-apk --dir $stage
        if ($LASTEXITCODE -ne 0) { throw 'APK artefaktı endirilmədi.' }
        $file = Get-ChildItem -LiteralPath $stage -Recurse -Filter '*.apk' -File | Select-Object -First 1
        if (-not $file) { throw 'Artefaktda APK tapılmadı.' }
        $tag = 'v1.0.0-build.' + [string]$run.databaseId
        $releaseApk = Join-Path $stage ("JARVIS-" + $tag + '.apk')
        Copy-Item -LiteralPath $file.FullName -Destination $releaseApk
        & $cli release view $tag --repo Ferhad1230/Jarvis-Ferhad *> $null
        if ($LASTEXITCODE -ne 0) {
            & $cli release create $tag $releaseApk --repo Ferhad1230/Jarvis-Ferhad --target ([string]$run.headSha) --title ("JARVIS " + $tag) --notes "Android APK. Debug build."
            if ($LASTEXITCODE -ne 0) { throw 'GitHub Release yaradıla bilmədi.' }
        }
        Copy-Item -LiteralPath $file.FullName -Destination $apk -Force
        Set-Content -LiteralPath $marker -Value $run.databaseId
        Add-Content -LiteralPath $log -Value ("{0:u} APK yeniləndi. Run {1}" -f (Get-Date), $run.databaseId)
    } finally {
        $resolved = [System.IO.Path]::GetFullPath($stage)
        if ($resolved.StartsWith([System.IO.Path]::GetFullPath($tempRoot), [StringComparison]::OrdinalIgnoreCase) -and
            (Split-Path -Leaf $resolved) -like 'jarvis-apk-*') {
            Remove-Item -LiteralPath $resolved -Recurse -Force
        }
    }
} catch {
    Add-Content -LiteralPath $log -Value ("{0:u} {1}" -f (Get-Date), $_.Exception.Message)
    exit 1
}
