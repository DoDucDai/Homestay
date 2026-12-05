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

function Get-FreeLocalPort([int]$Start) {
    for ($port = $Start; $port -lt ($Start + 100); $port++) {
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
            Invoke-WebRequest -Uri $Url -UseBasicParsing -OutFile $partial -TimeoutSec 1800
            Move-Item -LiteralPath $partial -Destination $Destination -Force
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
