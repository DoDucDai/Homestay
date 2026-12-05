Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

function New-LocalSecret {
    $bytes = New-Object byte[] 24
    $rng = [Security.Cryptography.RandomNumberGenerator]::Create()
    try { $rng.GetBytes($bytes) } finally { $rng.Dispose() }
    return 'Hs@' + ([BitConverter]::ToString($bytes)).Replace('-', '').ToLowerInvariant()
}

function Unprotect-LocalSecret([string]$Value) {
    $credential = New-Object Management.Automation.PSCredential('local', (ConvertTo-SecureString $Value))
    return $credential.GetNetworkCredential().Password
}

function Protect-LocalSecret([string]$Value) {
    return ConvertFrom-SecureString (ConvertTo-SecureString $Value -AsPlainText -Force)
}

function Set-PrivateDirectory([string]$Path) {
    New-Item -ItemType Directory -Force -Path $Path | Out-Null
    $sid = [Security.Principal.WindowsIdentity]::GetCurrent().User
    $acl = New-Object Security.AccessControl.DirectorySecurity
    $acl.SetOwner($sid)
    $acl.SetAccessRuleProtection($true, $false)
    foreach ($identity in @($sid.Value, 'S-1-5-18', 'S-1-5-32-544')) {
        $rule = New-Object Security.AccessControl.FileSystemAccessRule(
            (New-Object Security.Principal.SecurityIdentifier($identity)), 'FullControl',
            'ContainerInherit,ObjectInherit', 'None', 'Allow')
        $acl.AddAccessRule($rule)
    }
    Set-Acl -LiteralPath $Path -AclObject $acl
}

function Get-FreeLocalPort([int]$Start, [int[]]$Exclude = @(8091)) {
    for ($port = $Start; $port -lt ($Start + 100); $port++) {
        if ($port -in $Exclude) { continue }
        $listener = New-Object Net.Sockets.TcpListener([Net.IPAddress]::Loopback, $port)
        try { $listener.Start(); return $port } catch [Net.Sockets.SocketException] { }
        finally { $listener.Stop() }
    }
    throw 'Khong tim duoc cong local con trong.'
}

function Get-VerifiedDownload([string]$Url, [string]$Destination, [string]$Sha256 = '', [string]$Publisher = '') {
    if ($Url -notmatch '^https://') { throw 'Chi tai phan mem qua HTTPS.' }
    if (-not (Test-Path -LiteralPath $Destination)) {
        $partial = $Destination + '.partial'
        try {
            for ($attempt = 1; $attempt -le 3; $attempt++) {
                try {
                    Invoke-WebRequest -Uri $Url -UseBasicParsing -OutFile $partial -TimeoutSec 1800
                    if ((Get-Item -LiteralPath $partial).Length -eq 0) { throw 'Empty download' }
                    Move-Item -LiteralPath $partial -Destination $Destination -Force
                    break
                } catch {
                    if ($attempt -eq 3) { throw }
                    Write-Host ('Tai chua thanh cong, thu lai ' + ($attempt + 1) + '/3...')
                    Start-Sleep -Seconds 2
                }
            }
        } finally { Remove-Item -LiteralPath $partial -ErrorAction SilentlyContinue }
    }
    if ($Sha256 -and (Get-FileHash -LiteralPath $Destination -Algorithm SHA256).Hash -ne $Sha256) {
        Remove-Item -LiteralPath $Destination -Force
        throw 'Checksum tai ve khong dung. Hay chay setup lai.'
    }
    if ($Publisher) {
        $signature = Get-AuthenticodeSignature -LiteralPath $Destination
        if ($signature.Status -ne 'Valid' -or $signature.SignerCertificate.Subject -notmatch $Publisher) {
            Remove-Item -LiteralPath $Destination -Force
            throw 'Chu ky nha phat hanh khong hop le. Da dung cai dat.'
        }
    }
}

# Windows CRT quoting, shared by all native tools. No PowerShell -c code strings.
function ConvertTo-NativeArgument([AllowEmptyString()][string]$Value) {
    $result = New-Object Text.StringBuilder
    [void]$result.Append('"')
    $slashes = 0
    foreach ($character in $Value.ToCharArray()) {
        if ($character -eq '\') { $slashes++; continue }
        if ($character -eq '"') {
            [void]$result.Append(('\' * ($slashes * 2 + 1)))
            [void]$result.Append('"')
        } else {
            [void]$result.Append(('\' * $slashes))
            [void]$result.Append($character)
        }
        $slashes = 0
    }
    [void]$result.Append(('\' * ($slashes * 2)))
    [void]$result.Append('"')
    return $result.ToString()
}

function Invoke-InstallerProcess {
    param(
        [string]$FilePath, [string[]]$Arguments = @(), [string]$WorkingDirectory = '',
        [string]$LogPath = '', [int]$TimeoutSeconds = 120, [int[]]$AllowedExitCodes = @(0)
    )
    if (-not (Test-Path -LiteralPath $FilePath)) { throw ('Thieu chuong trinh: ' + $FilePath) }
    $info = New-Object Diagnostics.ProcessStartInfo
    $info.FileName = $FilePath
    $info.Arguments = (($Arguments | ForEach-Object { ConvertTo-NativeArgument $_ }) -join ' ')
    $info.UseShellExecute = $false
    $info.CreateNoWindow = $true
    $info.RedirectStandardOutput = $true
    $info.RedirectStandardError = $true
    if ($WorkingDirectory) { $info.WorkingDirectory = $WorkingDirectory }
    $process = New-Object Diagnostics.Process
    $process.StartInfo = $info
    try {
        [void]$process.Start()
        $stdoutTask = $process.StandardOutput.ReadToEndAsync()
        $stderrTask = $process.StandardError.ReadToEndAsync()
        $started = [DateTime]::UtcNow
        $nextNotice = $started.AddSeconds(15)
        while (-not $process.WaitForExit(1000)) {
            if ($TimeoutSeconds -gt 0 -and ([DateTime]::UtcNow - $started).TotalSeconds -gt $TimeoutSeconds) {
                $process.Kill()
                throw ('Qua thoi gian cho: ' + [IO.Path]::GetFileName($FilePath))
            }
            if ([DateTime]::UtcNow -ge $nextNotice) {
                Write-Host ('Dang cho ' + [IO.Path]::GetFileName($FilePath) + ' hoan tat...')
                $nextNotice = [DateTime]::UtcNow.AddSeconds(15)
            }
        }
        $stdout = $stdoutTask.GetAwaiter().GetResult()
        $stderr = $stderrTask.GetAwaiter().GetResult()
        if ($LogPath) { [IO.File]::WriteAllText($LogPath, $stdout + [Environment]::NewLine + $stderr) }
        if ($process.ExitCode -notin $AllowedExitCodes) {
            $detail = if ($LogPath) { ' Xem ' + $LogPath } else { ' ' + $stderr.Trim() }
            throw ([IO.Path]::GetFileName($FilePath) + ' tra ma ' + $process.ExitCode + '.' + $detail)
        }
        return [pscustomobject]@{ExitCode=$process.ExitCode; Output=$stdout.Trim(); ErrorOutput=$stderr.Trim()}
    } finally { $process.Dispose() }
}

function Set-InstallerStatus([string]$Root, [string]$Status, [string]$Stage, [string]$Detail = '') {
    $state = [ordered]@{version='2.0.1'; status=$Status; stage=$Stage; installProcessId=$PID;
        updatedAt=[DateTime]::UtcNow.ToString('o'); detail=$Detail}
    $file = Join-Path $Root 'install-status.json'
    $temporary = $file + '.pending'
    [IO.File]::WriteAllText($temporary, ($state | ConvertTo-Json), (New-Object Text.UTF8Encoding($true)))
    Move-Item -LiteralPath $temporary -Destination $file -Force
}

function Assert-Package([string]$Directory) {
    $manifest = Get-Content -LiteralPath (Join-Path $Directory 'manifest.json') -Raw | ConvertFrom-Json
    foreach ($file in $manifest.files) {
        if ($file.path -match '(^/|^[A-Za-z]:|(^|[/\\])\.\.([/\\]|$))') { throw 'Duong dan goi cai khong hop le.' }
        $path = Join-Path $Directory $file.path
        if (-not (Test-Path -LiteralPath $path) -or
            (Get-FileHash -LiteralPath $path -Algorithm SHA256).Hash -ne $file.sha256) {
            throw ('Goi cai thieu hoac hong file: ' + $file.path)
        }
    }
}

function Invoke-LocalSql($Connection, [string]$Sql, [hashtable]$Parameters = @{}) {
    $command = $Connection.CreateCommand()
    $command.CommandTimeout = 180
    $command.CommandText = $Sql
    foreach ($name in $Parameters.Keys) { [void]$command.Parameters.AddWithValue($name, $Parameters[$name]) }
    try { return $command.ExecuteScalar() } finally { $command.Dispose() }
}

function ConvertTo-AccountHash([string]$Password) {
    $salt = New-Object byte[] 16
    $rng = [Security.Cryptography.RandomNumberGenerator]::Create()
    try { $rng.GetBytes($salt) } finally { $rng.Dispose() }
    $derive = New-Object Security.Cryptography.Rfc2898DeriveBytes(
        [Text.Encoding]::UTF8.GetBytes($Password), $salt, 310000,
        [Security.Cryptography.HashAlgorithmName]::SHA256)
    try { $hash = $derive.GetBytes(32) } finally { $derive.Dispose() }
    return '{pbkdf2-v58}' + ([BitConverter]::ToString($salt + $hash)).Replace('-', '').ToLowerInvariant()
}
