# NOTE BACKEND: Build sạch bằng Maven, gom JAR, tài liệu, cấu hình mẫu, SQL và script khởi động vào target/release; tạo checksum và file ZIP để phát hành.
# Đường dẫn được tính từ vị trí script; MavenRepository cho phép dùng bộ thư viện đã tải trong workspace.
param([string]$MavenRepository = '')
$ErrorActionPreference = 'Stop'
$backendRoot = Split-Path $PSScriptRoot -Parent
if (!$MavenRepository) { $MavenRepository = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '../../../.maven-cache')) }
Push-Location $backendRoot
try {
    & .\mvnw.cmd "-Dmaven.repo.local=$MavenRepository" -q clean package
    if ($LASTEXITCODE -ne 0) { throw 'Release build failed.' }
    $releaseDirectory = Join-Path $backendRoot 'target/release'
    New-Item -ItemType Directory -Force -Path $releaseDirectory | Out-Null
    Copy-Item -LiteralPath (Join-Path $backendRoot 'target/homestay-backend-1.0.0.jar') -Destination (Join-Path $releaseDirectory 'homestay.jar')
    Copy-Item -LiteralPath (Join-Path $backendRoot '../README.md') -Destination $releaseDirectory
    Copy-Item -LiteralPath (Join-Path $backendRoot '../.env.example') -Destination $releaseDirectory
    Copy-Item -LiteralPath (Join-Path $PSScriptRoot 'start-release.ps1') -Destination $releaseDirectory
    # Only ship SQL sources. Local backups and private manifests must stay on the developer machine.
    $databaseRoot = Join-Path $backendRoot '../database'
    $databaseRelease = Join-Path $releaseDirectory 'database'
    foreach ($folder in @('.', 'maintenance', 'migrations', 'reports')) {
        $destination = Join-Path $databaseRelease $folder
        New-Item -ItemType Directory -Force -Path $destination | Out-Null
        Get-ChildItem -LiteralPath (Join-Path $databaseRoot $folder) -File -Filter '*.sql' |
            Copy-Item -Destination $destination
    }
    $checksum = (Get-FileHash -Algorithm SHA256 -LiteralPath (Join-Path $releaseDirectory 'homestay.jar')).Hash.ToLowerInvariant()
    [IO.File]::WriteAllText((Join-Path $releaseDirectory 'homestay.jar.sha256'), "$checksum  homestay.jar`n")
    Compress-Archive -Path (Join-Path $releaseDirectory '*') -DestinationPath (Join-Path $backendRoot 'target/homestay-release.zip') -Force
    Write-Output "Release ready: $releaseDirectory"
} finally { Pop-Location }
