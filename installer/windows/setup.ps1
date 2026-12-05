param([switch]$Resume, [string]$OriginalSid = '')
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'common.ps1')

function Install-Runtimes([string]$Root, [string]$Cache) {
    $java = Join-Path $Root 'runtime\java\bin\java.exe'
    if (-not (Test-Path -LiteralPath $java)) {
        Write-Host '[2/6] Tai Java 25 tu Eclipse Adoptium...'
        $headers = @{'User-Agent'='Homestay-Local-Setup'; 'Accept'='application/vnd.github+json'}
        $release = Invoke-RestMethod -Uri 'https://api.github.com/repos/adoptium/temurin25-binaries/releases/latest' -Headers $headers
        $asset = @($release.assets | Where-Object { $_.name -match '^OpenJDK25U-jre_x64_windows_hotspot_.*\.zip$' })
        if ($asset.Count -ne 1) { throw 'Khong xac dinh duoc ban Java 25 x64.' }
        $checksumAsset = @($release.assets | Where-Object { $_.name -eq ($asset[0].name + '.sha256.txt') })
        if ($checksumAsset.Count -ne 1) { throw 'Thieu checksum Java.' }
        $checksum = (Invoke-WebRequest -UseBasicParsing -Uri $checksumAsset[0].browser_download_url).Content
        if ($checksum -is [byte[]]) { $checksum = [Text.Encoding]::UTF8.GetString($checksum) }
        $checksum = ($checksum.Trim() -split '\s+')[0]
        if ($checksum -notmatch '^[a-fA-F0-9]{64}$') { throw 'Checksum Java khong hop le.' }
        $archive = Join-Path $Cache 'java25.zip'
        # A changing latest release must not reuse a different cached archive.
        if ((Test-Path $archive) -and (Get-FileHash $archive -Algorithm SHA256).Hash -ne $checksum) { Remove-Item $archive }
        Get-VerifiedDownload $asset[0].browser_download_url $archive $checksum
        $expanded = Join-Path $Cache 'java-expanded'
        if (Test-Path $expanded) { Remove-Item $expanded -Recurse -Force }
        Expand-Archive -LiteralPath $archive -DestinationPath $expanded
        $javaHomes = @(Get-ChildItem -LiteralPath $expanded -Directory | Where-Object { Test-Path (Join-Path $_.FullName 'bin\java.exe') })
        if ($javaHomes.Count -ne 1) { throw 'Goi Java khong hop le.' }
        $javaRoot = Join-Path $Root 'runtime\java'
        if (Test-Path $javaRoot) { Remove-Item $javaRoot -Recurse -Force }
        Move-Item -LiteralPath $javaHomes[0].FullName -Destination $javaRoot
    }
    $python = Join-Path $Root 'runtime\python\python.exe'
    if (-not (Test-Path -LiteralPath $python)) {
        Write-Host '[2/6] Tai Python portable tu python.org...'
        $archive = Join-Path $Cache 'python-3.13.11.zip'
        Get-VerifiedDownload 'https://www.python.org/ftp/python/3.13.11/python-3.13.11-embed-amd64.zip' $archive
        $expanded = Join-Path $Cache 'python-expanded'
        if (Test-Path $expanded) { Remove-Item $expanded -Recurse -Force }
        Expand-Archive -LiteralPath $archive -DestinationPath $expanded
        $signature = Get-AuthenticodeSignature -LiteralPath (Join-Path $expanded 'python.exe')
        if ($signature.Status -ne 'Valid' -or $signature.SignerCertificate.Subject -notmatch 'Python Software Foundation') {
            Remove-Item -LiteralPath $archive -Force
            throw 'Chu ky Python portable khong hop le.'
        }
        $pythonRoot = Join-Path $Root 'runtime\python'
        if (Test-Path $pythonRoot) { Remove-Item $pythonRoot -Recurse -Force }
        Move-Item -LiteralPath $expanded -Destination $pythonRoot
    }
    & $java -version
    if ($LASTEXITCODE -ne 0) { throw 'Java khong khoi dong duoc.' }
    & $python -c 'import sqlite3,ssl; print("Python portable ready")'
    if ($LASTEXITCODE -ne 0) { throw 'Python portable khong khoi dong duoc.' }
}

function Install-SqlServer([string]$Cache, $State) {
    $service = Get-Service -Name 'MSSQL$HOMESTAYLOCAL' -ErrorAction SilentlyContinue
    if ($service) {
        $instance = (Get-ItemProperty 'HKLM:\SOFTWARE\Microsoft\Microsoft SQL Server\Instance Names\SQL').HOMESTAYLOCAL
        $properties = Get-ItemProperty ('HKLM:\SOFTWARE\Microsoft\Microsoft SQL Server\' + $instance)
        $owner = $properties.PSObject.Properties['HomestayInstallerId']
        if (-not $owner -or $owner.Value -ne $State.InstallId) {
            throw 'Instance HOMESTAYLOCAL da ton tai va khong thuoc bo cai nay. Khong thay doi cau hinh SQL hien co.'
        }
        return
    }
    Write-Host '[3/6] Tai va cai SQL Server 2022 Express, co the mat 10-20 phut...'
    $media = Join-Path $Cache 'SQLEXPR_x64_ENU.exe'
    Get-VerifiedDownload 'https://download.microsoft.com/download/3/8/d/38de7036-2433-4207-8eae-06e247e17b25/SQLEXPR_x64_ENU.exe' $media '' 'Microsoft Corporation'
    $extracted = Join-Path $Cache 'sql2022-media'
    if (-not (Test-Path (Join-Path $extracted 'setup.exe'))) {
        $p = Start-Process -FilePath $media -ArgumentList ('/Q /x:"' + $extracted + '"') -PassThru -Wait
        if ($p.ExitCode -ne 0) { throw ('Khong giai nen duoc SQL Server, ma ' + $p.ExitCode) }
    }
    $setup = Join-Path $extracted 'setup.exe'
    $signature = Get-AuthenticodeSignature -LiteralPath $setup
    if ($signature.Status -ne 'Valid' -or $signature.SignerCertificate.Subject -notmatch 'Microsoft Corporation') { throw 'Chu ky SQL setup khong hop le.' }
    $account = [Security.Principal.WindowsIdentity]::GetCurrent().Name
    $arguments = '/Q /ACTION=Install /FEATURES=SQLENGINE /INSTANCENAME=HOMESTAYLOCAL /INSTANCEID=HOMESTAYLOCAL ' +
        '/SQLSYSADMINACCOUNTS="' + $account + '" /SQLSVCSTARTUPTYPE=Automatic /TCPENABLED=0 /NPENABLED=0 ' +
        '/IACCEPTSQLSERVERLICENSETERMS /UPDATEENABLED=False /USEMICROSOFTUPDATE=False /ENU'
    $p = Start-Process -FilePath $setup -ArgumentList $arguments -PassThru -Wait
    if ($p.ExitCode -notin @(0,3010)) { throw ('SQL Server cai dat that bai, ma ' + $p.ExitCode + '. Xem C:\Program Files\Microsoft SQL Server\160\Setup Bootstrap\Log\Summary.txt') }
    $instance = (Get-ItemProperty 'HKLM:\SOFTWARE\Microsoft\Microsoft SQL Server\Instance Names\SQL').HOMESTAYLOCAL
    New-ItemProperty ('HKLM:\SOFTWARE\Microsoft\Microsoft SQL Server\' + $instance) -Name HomestayInstallerId -Value $State.InstallId -PropertyType String -Force | Out-Null
    if ($p.ExitCode -eq 3010) { return 3010 }
}

function Open-AdminDatabase([string]$Database = 'master') {
    $builder = New-Object Data.SqlClient.SqlConnectionStringBuilder
    $builder.DataSource = 'lpc:.\HOMESTAYLOCAL'
    $builder.InitialCatalog = $Database
    $builder.IntegratedSecurity = $true
    $builder.Encrypt = $true
    $builder.TrustServerCertificate = $true
    $builder.ConnectTimeout = 10
    $connection = New-Object Data.SqlClient.SqlConnection($builder.ConnectionString)
    $connection.Open()
    return $connection
}

function Initialize-LocalDatabase($State, [string]$Root) {
    Write-Host '[4/6] Tao database local rieng va du lieu mau...'
    $master = Open-AdminDatabase
    try {
        $exists = Invoke-LocalSql $master "SELECT DB_ID(N'HomestayLocal')"
        if ($exists -is [DBNull] -or $null -eq $exists) {
            [void](Invoke-LocalSql $master 'CREATE DATABASE [HomestayLocal]')
            [void](Invoke-LocalSql $master "EXEC [HomestayLocal].sys.sp_addextendedproperty @name=N'HomestayInstallerId',@value=@id" @{'@id'=$State.InstallId})
        }
    } finally { $master.Dispose() }
    $connection = Open-AdminDatabase 'HomestayLocal'
    try {
        $owner = Invoke-LocalSql $connection "SELECT CONVERT(nvarchar(80),value) FROM sys.extended_properties WHERE class=0 AND name=N'HomestayInstallerId'"
        if ([string]$owner -ne $State.InstallId) { throw 'Database HomestayLocal da ton tai va khong thuoc bo cai nay. Da dung de bao ve du lieu.' }
        $ready = Invoke-LocalSql $connection "SELECT OBJECT_ID(N'dbo.HomestayInstallerState',N'U')"
        if ($ready -is [DBNull] -or $null -eq $ready) {
            $schema = Get-Content -LiteralPath (Join-Path $Root 'app\database\schema.sql') -Raw -Encoding UTF8
            $offset = $schema.IndexOf('CREATE TABLE Users', [StringComparison]::Ordinal)
            if ($offset -lt 0) { throw 'Khong tim duoc schema duoc phe duyet.' }
            [void](Invoke-LocalSql $connection 'SET XACT_ABORT ON; BEGIN TRANSACTION;')
            try {
                foreach ($batch in [regex]::Split($schema.Substring($offset), '(?im)^\s*GO\s*$')) {
                    if ($batch.Trim()) { [void](Invoke-LocalSql $connection $batch) }
                }
                foreach ($name in @('008_account_registration.sql','025_operations_read_indexes.sql','026_customer_birth_dates.sql')) {
                    $sql = Get-Content -LiteralPath (Join-Path $Root ('app\database\migrations\' + $name)) -Raw -Encoding UTF8
                    foreach ($batch in [regex]::Split($sql, '(?im)^\s*GO\s*$')) {
                        if ($batch.Trim()) { [void](Invoke-LocalSql $connection $batch) }
                    }
                }
                [void](Invoke-LocalSql $connection "CREATE TABLE dbo.HomestayInstallerState(id int PRIMARY KEY, seeded bit NOT NULL); INSERT dbo.HomestayInstallerState VALUES(1,0); COMMIT TRANSACTION;")
            } catch {
                [void](Invoke-LocalSql $connection 'IF @@TRANCOUNT>0 ROLLBACK TRANSACTION;')
                throw
            }
        }
        # Only this instance is changed; no SA password is enabled or reset.
        $loginPassword = Unprotect-LocalSecret $State.DbPassword
        $literal = $loginPassword.Replace("'", "''")
        [void](Invoke-LocalSql $connection ("IF SUSER_ID(N'homestay_local_app') IS NULL CREATE LOGIN [homestay_local_app] WITH PASSWORD=N'" + $literal + "',CHECK_POLICY=ON; IF USER_ID(N'homestay_local_app') IS NULL CREATE USER [homestay_local_app] FOR LOGIN [homestay_local_app]; ALTER ROLE db_owner ADD MEMBER [homestay_local_app];"))
    } finally { $connection.Dispose() }
}

function Enable-LocalSqlTcp($State) {
    $instance = (Get-ItemProperty 'HKLM:\SOFTWARE\Microsoft\Microsoft SQL Server\Instance Names\SQL').HOMESTAYLOCAL
    if (-not $instance) { throw 'Khong tim duoc instance SQL cua Homestay.' }
    $base = 'HKLM:\SOFTWARE\Microsoft\Microsoft SQL Server\' + $instance + '\MSSQLServer'
    Set-ItemProperty -Path $base -Name LoginMode -Value 2
    $tcp = $base + '\SuperSocketNetLib\Tcp'
    Set-ItemProperty -Path $tcp -Name Enabled -Value 1
    Set-ItemProperty -Path $tcp -Name ListenOnAllIPs -Value 0
    $found = $false
    foreach ($ip in Get-ChildItem -LiteralPath $tcp | Where-Object { $_.PSChildName -match '^IP\d+$' }) {
        $details = Get-ItemProperty -LiteralPath $ip.PSPath
        $local = $details.IpAddress -eq '127.0.0.1'
        Set-ItemProperty -LiteralPath $ip.PSPath -Name Enabled -Value ([int]$local)
        Set-ItemProperty -LiteralPath $ip.PSPath -Name TcpDynamicPorts -Value ''
        Set-ItemProperty -LiteralPath $ip.PSPath -Name TcpPort -Value ([string]$State.DbPort)
        if ($local) { $found = $true }
    }
    if (-not $found) { throw 'Khong tim duoc SQL loopback. Da dung, khong mo database ra mang LAN.' }
    Restart-Service -Name 'MSSQL$HOMESTAYLOCAL' -Force
    $service = Get-Service -Name 'MSSQL$HOMESTAYLOCAL'
    $service.WaitForStatus('Running', [TimeSpan]::FromSeconds(90))
}

function Seed-LocalDemo($State, [string]$Root) {
    # Java uses the existing price migration; DB_NAME can only be this installation's database.
    $env:DB_HOST='127.0.0.1'; $env:DB_PORT=[string]$State.DbPort; $env:DB_NAME='HomestayLocal'
    $env:DB_USER='homestay_local_app'; $env:DB_PASSWORD=Unprotect-LocalSecret $State.DbPassword
    $env:DB_ENCRYPT='true'; $env:DB_TRUST_SERVER_CERTIFICATE='true'
    $env:HOMESTAY_INSTALL_ID=$State.InstallId
    $java = Join-Path $Root 'runtime\java\bin\java.exe'
    Push-Location (Join-Path $Root 'app')
    try {
        & $java '-Dloader.path=installer-tools.jar' '-Dloader.main=com.homestay.installer.LocalPricingSetup' -cp 'homestay.jar' 'org.springframework.boot.loader.launch.PropertiesLauncher'
        if ($LASTEXITCODE -ne 0) { throw 'Khong tao duoc bieu gia phong.' }
    } finally { Pop-Location; Remove-Item Env:\DB_PASSWORD -ErrorAction SilentlyContinue }
    $connection = Open-AdminDatabase 'HomestayLocal'
    try {
        if ((Invoke-LocalSql $connection 'SELECT seeded FROM dbo.HomestayInstallerState WHERE id=1') -eq $true) { return }
        $parameters = @{'@admin'= (ConvertTo-AccountHash (Unprotect-LocalSecret $State.AdminPassword));
            '@guest'= (ConvertTo-AccountHash (Unprotect-LocalSecret $State.GuestPassword))}
        $sql = Get-Content -LiteralPath (Join-Path $Root 'app\seed-local.sql') -Raw -Encoding UTF8
        [void](Invoke-LocalSql $connection $sql $parameters)
    } finally { $connection.Dispose() }
}

function Main {
    if (-not [Environment]::Is64BitOperatingSystem -or $env:PROCESSOR_ARCHITECTURE -eq 'ARM64' -or $env:PROCESSOR_ARCHITEW6432 -eq 'ARM64') { throw 'Bo cai nay can Windows x64 Intel/AMD.' }
    if (-not [Environment]::Is64BitProcess) { throw 'Hay chay bang PowerShell 64-bit.' }
    $sid = [Security.Principal.WindowsIdentity]::GetCurrent().User.Value
    if ($OriginalSid -and $OriginalSid -ne $sid) { throw 'Hay cai bang tai khoan Windows hien tai co quyen Administrator.' }
    $principal = New-Object Security.Principal.WindowsPrincipal([Security.Principal.WindowsIdentity]::GetCurrent())
    if (-not $principal.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
        $arguments = '-NoProfile -ExecutionPolicy Bypass -File "' + $PSCommandPath + '" -OriginalSid "' + $sid + '"'
        if ($Resume) { $arguments += ' -Resume' }
        $p = Start-Process powershell.exe -Verb RunAs -ArgumentList $arguments -Wait -PassThru
        exit $p.ExitCode
    }
    $os = Get-CimInstance Win32_OperatingSystem
    if ([int]$os.BuildNumber -lt 19045 -or $os.ProductType -ne 1) { throw 'Can Windows 10 22H2 hoac Windows 11 x64.' }
    $memory = (Get-CimInstance Win32_ComputerSystem).TotalPhysicalMemory
    if ($memory -lt 7.5GB) { throw 'Can may co RAM tu 8 GB.' }
    $driveName = [IO.Path]::GetPathRoot($env:LOCALAPPDATA).Substring(0,1)
    $requiredSpace = if (Get-Service -Name 'MSSQL$HOMESTAYLOCAL' -ErrorAction SilentlyContinue) { 1GB } else { 8GB }
    if ((Get-PSDrive -Name $driveName).Free -lt $requiredSpace) { throw 'Khong du dung luong trong. Lan cai moi can 8 GB, cap nhat can 1 GB.' }
    Assert-Package $PSScriptRoot
    $root = Join-Path $env:LOCALAPPDATA 'HomestayLocal'
    Set-PrivateDirectory $root
    foreach ($name in @('cache','logs','runtime','data','app')) { New-Item -ItemType Directory -Force -Path (Join-Path $root $name) | Out-Null }
    $statePath = Join-Path $root 'settings.json'
    Add-Type -AssemblyName System.Windows.Forms
    if (-not (Test-Path -LiteralPath $statePath)) {
        $text = "Cai Homestay Local, Java 25, Python portable va SQL Server 2022 Express. Can Internet va it nhat 8 GB dung luong trong de cai. Dieu khoan SQL: https://aka.ms/useterms ; Java: https://adoptium.net/temurin/legal/ ; Python: https://docs.python.org/3/license.html . Ban dong y cai cac thanh phan nay va dieu khoan tuong ung?"
        if ([Windows.Forms.MessageBox]::Show($text,'Homestay Setup','YesNo','Question') -ne 'Yes') { return }
        $state = [pscustomobject]@{Schema=1; InstallId=[guid]::NewGuid().ToString(); DbPort=(Get-FreeLocalPort 14333);
            WebPort=(Get-FreeLocalPort 8080); DbPassword=(Protect-LocalSecret (New-LocalSecret));
            AdminPassword=(Protect-LocalSecret (New-LocalSecret)); GuestPassword=(Protect-LocalSecret (New-LocalSecret));
            AuthSecret=(Protect-LocalSecret (New-LocalSecret)); SimulatorSecret=(Protect-LocalSecret (New-LocalSecret))}
        $state | ConvertTo-Json | Set-Content -LiteralPath $statePath -Encoding UTF8
    } else { $state = Get-Content -LiteralPath $statePath -Raw | ConvertFrom-Json }
    Write-Host '[1/6] Chuan bi goi ung dung...'
    if (Test-Path (Join-Path $root 'run.ps1')) { & (Join-Path $root 'run.ps1') -Action Stop }
    Copy-Item -LiteralPath (Join-Path $PSScriptRoot 'app') -Destination $root -Recurse -Force
    foreach ($name in @('common.ps1','run.ps1','seed-knowledge.py','HUONG-DAN.txt')) {
        Copy-Item -LiteralPath (Join-Path $PSScriptRoot $name) -Destination $root -Force
    }
    Install-Runtimes $root (Join-Path $root 'cache')
    $code = Install-SqlServer (Join-Path $root 'cache') $state
    if ($code -eq 3010) {
        $resumeCommand = 'powershell.exe -NoProfile -ExecutionPolicy Bypass -File "' + $PSCommandPath + '" -Resume'
        New-ItemProperty 'HKCU:\Software\Microsoft\Windows\CurrentVersion\RunOnce' -Name HomestayLocalSetup -Value $resumeCommand -PropertyType String -Force | Out-Null
        [void][Windows.Forms.MessageBox]::Show('SQL Server can khoi dong lai Windows. Sau khi ban khoi dong lai, setup se tiep tuc va co the hoi quyen Administrator.','Homestay Setup')
        return
    }
    Start-Service -Name 'MSSQL$HOMESTAYLOCAL'
    Initialize-LocalDatabase $state $root
    Enable-LocalSqlTcp $state
    Seed-LocalDemo $state $root
    Write-Host '[5/6] Tao bieu tuong Desktop va thong tin dang nhap...'
    $credentials = "Homestay Local`r`nURL: http://localhost:$($state.WebPort)/pages/landing.html`r`nAdmin: admin`r`nMat khau: $(Unprotect-LocalSecret $state.AdminPassword)`r`nKhach: khach`r`nMat khau: $(Unprotect-LocalSecret $state.GuestPassword)`r`nDatabase: HomestayLocal (chi tren may nay)`r`nThanh toan gia lap; email va mo hinh AI online can key rieng."
    $credentials | Set-Content -LiteralPath (Join-Path $root 'DANG-NHAP.txt') -Encoding UTF8
    $shell = New-Object -ComObject WScript.Shell
    foreach ($action in @('Start','Stop')) {
        $title = if ($action -eq 'Start') { 'Homestay - Mo web' } else { 'Homestay - Dung web' }
        $shortcut = $shell.CreateShortcut((Join-Path ([Environment]::GetFolderPath('Desktop')) ($title + '.lnk')))
        $shortcut.TargetPath = Join-Path $PSHOME 'powershell.exe'
        $shortcut.Arguments = '-NoProfile -ExecutionPolicy Bypass -File "' + (Join-Path $root 'run.ps1') + '" -Action ' + $action
        $shortcut.WorkingDirectory = $root
        $shortcut.Save()
    }
    $shortcut = $shell.CreateShortcut((Join-Path ([Environment]::GetFolderPath('Desktop')) 'Homestay - Tai khoan.lnk'))
    $shortcut.TargetPath = Join-Path $root 'DANG-NHAP.txt'; $shortcut.Save()
    Write-Host '[6/6] Khoi dong va kiem tra web + database...'
    & (Join-Path $root 'run.ps1') -Action Start
    Start-Process notepad.exe -ArgumentList ('"' + (Join-Path $root 'DANG-NHAP.txt') + '"')
}

try { Main } catch {
    Write-Host ('Cai dat chua hoan tat: ' + $_.Exception.Message) -ForegroundColor Red
    Write-Host 'Du lieu da tao duoc giu nguyen. Chay lai bo cai de tiep tuc.'
    exit 1
}
