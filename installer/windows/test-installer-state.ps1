$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'common.ps1')
$fixture = Join-Path ([IO.Path]::GetTempPath()) ('homestay-state-test-' + [guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $fixture | Out-Null
try {
    foreach ($status in @('installing','reboot_required','failed','cancelled','ready')) {
        Set-InstallerStatus $fixture $status 'fixture stage' 'fixture detail'
        $state = Get-Content (Join-Path $fixture 'install-status.json') -Raw | ConvertFrom-Json
        if ($state.status -ne $status -or $state.version -ne '2.0.1' -or $state.installProcessId -ne $PID) { throw 'Incorrect persisted installer state' }
        if (Test-Path (Join-Path $fixture 'install-status.json.pending')) { throw 'Incomplete state write' }
    }
    Write-Output 'PASS persisted installation, reboot, error, cancellation and completion states'

    # Exercise actual diagnostic script with the live health response contracts.
    @{WebPort=8080} | ConvertTo-Json | Set-Content (Join-Path $fixture 'settings.json')
    function Get-Service { param($Name, $ErrorAction); return [pscustomobject]@{Status='Running'} }
    function Invoke-RestMethod {
        param($Uri, $TimeoutSec)
        if ($Uri -match '/readiness$') { return [pscustomobject]@{success=$true;status='ready'} }
        return [pscustomobject]@{success=$true;configured=$false}
    }
    $output = & (Join-Path $PSScriptRoot 'diagnose.ps1') -InstallRoot $fixture | Out-String
    if ($output -notmatch 'Web \+ database\s+Ready' -or $output -notmatch 'Mochi\s+Ready') { throw 'Diagnostic rejected healthy web/Mochi contracts' }
    function Invoke-RestMethod { param($Uri, $TimeoutSec); throw 'Fixture offline' }
    $output = & (Join-Path $PSScriptRoot 'diagnose.ps1') -InstallRoot $fixture | Out-String
    if (($output | Select-String -Pattern 'Unavailable' -AllMatches).Matches.Count -ne 2) { throw 'Diagnostic did not report unavailable services' }
    Write-Output 'PASS diagnostic health contracts for ready and unavailable services'
} finally { Remove-Item -LiteralPath $fixture -Recurse -Force }
