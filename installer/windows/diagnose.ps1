# Read-only local checks. Never print settings.json, credentials or environment variables.
param([string]$InstallRoot = $PSScriptRoot)
$ErrorActionPreference = 'Stop'
$rows = @()
foreach ($component in @(
    @{Name='Java';File='runtime\java\bin\java.exe'},
    @{Name='Python';File='runtime\python\python.exe'},
    @{Name='Application';File='app\homestay.jar'}
)) {
    $rows += [pscustomobject]@{Component=$component.Name; Status=$(if (Test-Path (Join-Path $InstallRoot $component.File)) {'Present'} else {'Missing'})}
}
$service = Get-Service -Name 'MSSQL$HOMESTAYLOCAL' -ErrorAction SilentlyContinue
$rows += [pscustomobject]@{Component='SQL Server';Status=$(if ($service) {[string]$service.Status} else {'Missing'})}
$settings = Join-Path $InstallRoot 'settings.json'
if (Test-Path -LiteralPath $settings) {
    $state = Get-Content -LiteralPath $settings -Raw | ConvertFrom-Json
    foreach ($target in @(
        @{Name='Web + database';Url=('http://localhost:' + $state.WebPort + '/api/health/readiness')},
        @{Name='Mochi';Url='http://127.0.0.1:8091/health'}
    )) {
        try {
            $result = Invoke-RestMethod -Uri $target.Url -TimeoutSec 5
            $available = $result.success -eq $true
            if ($target.Name -eq 'Web + database') { $available = $available -and $result.status -eq 'ready' }
            $status = if ($available) {'Ready'} else {'Not ready'}
        } catch { $status = 'Unavailable' }
        $rows += [pscustomobject]@{Component=$target.Name; Status=$status}
    }
}
$rows | Format-Table -AutoSize
$statusFile = Join-Path $InstallRoot 'install-status.json'
if (Test-Path -LiteralPath $statusFile) {
    $installation = Get-Content -LiteralPath $statusFile -Raw | ConvertFrom-Json
    Write-Host ('Setup ' + $installation.version + ': ' + $installation.status + ' / ' + $installation.stage)
}
Write-Host ('Log folder: ' + (Join-Path $InstallRoot 'logs'))
