param(
    [string]$CacheRoot = (Join-Path $env:LOCALAPPDATA 'HomestaySetupCache'),
    [switch]$RepairOnly
)
$ErrorActionPreference = 'Stop'
$originalSha256 = 'e012f8d8c5ab33fef31bc960f44eff1d1a429be186ec8bbbc57b8eba84caedac'
$previousSha256 = '6415110e27e5d3528a7c7b0b2c9f4f1719e25e75529df689d0afdff8d98ea310'
$fixedSha256 = 'c3861a180d2abe86fc5d2b5980ecaf36f6090fc02fd8caadda7fe6e12b699a2d'

if (-not $RepairOnly) {
    $principal = New-Object Security.Principal.WindowsPrincipal([Security.Principal.WindowsIdentity]::GetCurrent())
    if (-not $principal.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
        throw 'Mo PowerShell bang Run as administrator roi chay lai file sua.'
    }
}
if (-not (Test-Path -LiteralPath $CacheRoot)) { throw 'Khong tim thay cache Homestay. Hay chay bo cai moi.' }
$candidates = @(Get-ChildItem -LiteralPath $CacheRoot -Filter setup.ps1 -File -Recurse |
    Sort-Object LastWriteTime -Descending)
$selectedSetup = $null
foreach ($candidate in $candidates) {
    $checksum = (Get-FileHash -LiteralPath $candidate.FullName -Algorithm SHA256).Hash
    if ($checksum -in @($originalSha256, $previousSha256, $fixedSha256)) { $selectedSetup = $candidate; break }
}
if (-not $selectedSetup) { throw 'Khong tim thay dung phien ban can sua. Khong thay doi file nao.' }
$manifestPath = Join-Path $selectedSetup.DirectoryName 'manifest.json'
$manifest = Get-Content -LiteralPath $manifestPath -Raw -Encoding UTF8 | ConvertFrom-Json
$entries = @($manifest.files | Where-Object { $_.path -eq 'setup.ps1' })
if ($entries.Count -ne 1 -or $entries[0].sha256 -notin @($originalSha256, $previousSha256, $fixedSha256)) {
    throw 'Manifest khong khop ban cai da biet. Khong thay doi file nao.'
}

$encoding = New-Object Text.UTF8Encoding($true)
$temporaryScript = $selectedSetup.FullName + '.repairing'
$temporaryManifest = $manifestPath + '.repairing'
try {
    $source = [IO.File]::ReadAllText($selectedSetup.FullName)
    $updatedSource = $source.Replace('$home', '$javaHomes')
    $oldPythonProbe = '& $python -c ''import sqlite3,ssl; print("Python portable ready")'''
    $fixedPythonProbe = '& $python -c ''import sqlite3,ssl'''
    $updatedSource = $updatedSource.Replace($oldPythonProbe, $fixedPythonProbe)
    [IO.File]::WriteAllText($temporaryScript, $updatedSource, $encoding)
    if ((Get-FileHash -LiteralPath $temporaryScript -Algorithm SHA256).Hash -ne $fixedSha256) {
        throw 'Noi dung sua khong khop checksum du kien. Khong ghi de bo cai.'
    }
    $backup = $selectedSetup.FullName + '.before-home-fix'
    if (-not (Test-Path -LiteralPath $backup)) { Copy-Item -LiteralPath $selectedSetup.FullName -Destination $backup }
    $entries[0].sha256 = $fixedSha256
    [IO.File]::WriteAllText($temporaryManifest, ($manifest | ConvertTo-Json -Depth 12), $encoding)
    Move-Item -LiteralPath $temporaryScript -Destination $selectedSetup.FullName -Force
    Move-Item -LiteralPath $temporaryManifest -Destination $manifestPath -Force
} finally {
    foreach ($temporary in @($temporaryScript,$temporaryManifest)) {
        if (Test-Path -LiteralPath $temporary) { Remove-Item -LiteralPath $temporary -Force }
    }
}
Write-Host 'Da sua bien HOME va lenh kiem tra Python, cap nhat checksum. Du lieu va tai khoan duoc giu nguyen.'
if (-not $RepairOnly) {
    Write-Host 'Dang tiep tuc cai Java, Python va SQL Server...'
    & powershell.exe -NoProfile -ExecutionPolicy Bypass -File $selectedSetup.FullName
    exit $LASTEXITCODE
}
