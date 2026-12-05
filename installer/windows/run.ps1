param([ValidateSet('Start','Stop')][string]$Action = 'Start', [switch]$NoPrompt, [switch]$NoBrowser)
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'common.ps1')

function Get-ManagedProcess($Record) {
    $process = Get-Process -Id $Record.Id -ErrorAction SilentlyContinue
    if ($process -and $process.Path -eq $Record.Path -and
        $process.StartTime.ToUniversalTime().Ticks -eq [long]$Record.StartTicks) { return $process }
    return $null
}

function Stop-ManagedProcesses([string]$File) {
    if (-not (Test-Path -LiteralPath $File)) { return }
    $records = @(Get-Content -LiteralPath $File -Raw | ConvertFrom-Json)
    foreach ($record in $records) {
        $process = Get-ManagedProcess $record
        if ($process) { Stop-Process -Id $process.Id -Force; [void]$process.WaitForExit(5000) }
    }
    Remove-Item -LiteralPath $File -Force
}

function Start-LocalWeb {
    $state = Get-Content -LiteralPath (Join-Path $PSScriptRoot 'settings.json') -Raw | ConvertFrom-Json
    $recordsFile = Join-Path $PSScriptRoot 'processes.json'
    if ($Action -eq 'Stop') {
        Stop-ManagedProcesses $recordsFile
        Write-Host 'Da dung web. Database va du lieu van duoc giu lai.'
        return
    }
    foreach ($required in @('runtime\java\bin\java.exe','runtime\python\python.exe','app\homestay.jar')) {
        if (-not (Test-Path -LiteralPath (Join-Path $PSScriptRoot $required))) {
            throw ('Bo cai chua hoan tat, thieu ' + $required + '. Hay chay lai file setup moi de tiep tuc.')
        }
    }
    $url = 'http://localhost:' + $state.WebPort
    if (Test-Path -LiteralPath $recordsFile) {
        $records = @(Get-Content -LiteralPath $recordsFile -Raw | ConvertFrom-Json)
        $running = @($records | ForEach-Object { Get-ManagedProcess $_ })
        if ($running.Count -eq 2) {
            try {
                $check = Invoke-RestMethod -Uri ($url + '/api/health/readiness') -TimeoutSec 5
                if ($check.success -eq $true -and $check.status -eq 'ready') {
                    $mochi = Invoke-RestMethod -Uri 'http://127.0.0.1:8091/health' -TimeoutSec 4
                    if ($mochi.success -ne $true) { throw 'Mochi chua san sang' }
                    if (-not $NoBrowser) { Start-Process ($url + '/pages/landing.html') }
                    return
                }
            } catch { }
        }
        Stop-ManagedProcesses $recordsFile
    }
    foreach ($port in @([int]$state.WebPort,8091)) {
        $probe = New-Object Net.Sockets.TcpListener([Net.IPAddress]::Loopback,$port)
        try { $probe.Start() } catch { throw ('Cong ' + $port + ' dang duoc chuong trinh khac su dung. Du lieu khong bi thay doi.') }
        finally { $probe.Stop() }
    }
    $environment = @{
        DB_HOST='127.0.0.1'; DB_PORT=[string]$state.DbPort; DB_NAME='HomestayLocal'; DB_USER='homestay_local_app';
        DB_PASSWORD=(Unprotect-LocalSecret $state.DbPassword); DB_ENCRYPT='true'; DB_TRUST_SERVER_CERTIFICATE='true';
        SERVER_PORT=[string]$state.WebPort; SERVER_ADDRESS='127.0.0.1'; SPRING_PROFILES_ACTIVE='dev'; COOKIE_SECURE='false';
        HOMESTAY_DATABASE_MIGRATE_ON_STARTUP='false'; HOMESTAY_GUEST_BOOKING_ENABLED='true';
        HOMESTAY_PAYMENT_SIMULATOR_ENABLED='true'; HOMESTAY_PAYMENT_SIMULATOR_SECRET=(Unprotect-LocalSecret $state.SimulatorSecret);
        AUTH_TOKEN_SECRET=(Unprotect-LocalSecret $state.AuthSecret); EMAIL_VERIFICATION_ENABLED='false'; MAIL_PROVIDER='disabled';
        APP_PUBLIC_URL=$url; HOMESTAY_BACKEND_URL=$url; AI_RAG_DB_PATH=(Join-Path $PSScriptRoot 'data\assistant.sqlite3');
        PYTHONUTF8='1'; PYTHONDONTWRITEBYTECODE='1'
    }
    foreach ($name in $environment.Keys) { [Environment]::SetEnvironmentVariable($name, $environment[$name], 'Process') }
    foreach ($name in @('MAIL_API_KEY','MAIL_FROM','OPENROUTER_API_KEY','PORT','JAVA_TOOL_OPTIONS','_JAVA_OPTIONS','JDK_JAVA_OPTIONS')) {
        [Environment]::SetEnvironmentVariable($name, $null, 'Process')
    }
    $python = Join-Path $PSScriptRoot 'runtime\python\python.exe'
    $java = Join-Path $PSScriptRoot 'runtime\java\bin\java.exe'
    [void](Invoke-InstallerProcess -FilePath $python -Arguments @((Join-Path $PSScriptRoot 'seed-knowledge.py')) -LogPath (Join-Path $PSScriptRoot 'logs\knowledge-import.log'))
    $children = @()
    try {
        foreach ($launch in @(
            @{Exe=$python; Args=('"' + (Join-Path $PSScriptRoot 'app\ai-rag\app\server.py') + '"'); Log='mochi'},
            @{Exe=$java; Args=('-Xms64m -Xmx512m -jar "' + (Join-Path $PSScriptRoot 'app\homestay.jar') + '"'); Log='web'}
        )) {
            $child = Start-Process -FilePath $launch.Exe -ArgumentList $launch.Args -WorkingDirectory (Join-Path $PSScriptRoot 'app') -WindowStyle Hidden -PassThru `
                -RedirectStandardOutput (Join-Path $PSScriptRoot ('logs\' + $launch.Log + '.out.log')) `
                -RedirectStandardError (Join-Path $PSScriptRoot ('logs\' + $launch.Log + '.err.log'))
            $child.Refresh()
            $children += [pscustomobject]@{Id=$child.Id; Path=$launch.Exe; StartTicks=$child.StartTime.ToUniversalTime().Ticks}
            ConvertTo-Json -InputObject @($children) | Set-Content -LiteralPath $recordsFile -Encoding UTF8
        }
        $deadline = [DateTime]::UtcNow.AddMinutes(3)
        while ([DateTime]::UtcNow -lt $deadline) {
            if (@($children | ForEach-Object { Get-ManagedProcess $_ }).Count -ne 2) { throw 'Dich vu dung khi khoi dong. Xem thu muc logs.' }
            try {
                $check = Invoke-RestMethod -Uri ($url + '/api/health/readiness') -TimeoutSec 4
                $mochi = Invoke-RestMethod -Uri 'http://127.0.0.1:8091/health' -TimeoutSec 4
                if ($check.success -eq $true -and $check.status -eq 'ready' -and $mochi.success -eq $true) {
                    Write-Host ('Web da san sang: ' + $url)
                    if (-not $NoBrowser) { Start-Process ($url + '/pages/landing.html') }
                    return
                }
            } catch { }
            Start-Sleep -Seconds 2
        }
        throw 'Web chua san sang sau 3 phut. Xem logs trong thu muc cai dat.'
    } catch { Stop-ManagedProcesses $recordsFile; throw }
    finally {
        foreach ($name in @('DB_PASSWORD','AUTH_TOKEN_SECRET','HOMESTAY_PAYMENT_SIMULATOR_SECRET')) {
            [Environment]::SetEnvironmentVariable($name, $null, 'Process')
        }
    }
}

try { Start-LocalWeb } catch {
    Write-Host $_.Exception.Message -ForegroundColor Red
    if ($Action -eq 'Start' -and -not $NoPrompt) { [void](Read-Host 'Nhan Enter de dong') }
    exit 1
}
