param([switch]$Resume, [string]$OriginalSid = '')
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'common.ps1')
$script:SetupRoot = $null
$script:SetupStage = 'preflight'
$script:TranscriptOpen = $false
$script:SetupMutex = $null
$script:MutexHeld = $false

function Set-SetupStage([string]$Name) {
    $script:SetupStage = $Name
    Set-InstallerStatus $script:SetupRoot 'installing' $Name
    Write-Host ('--- ' + $Name + ' ---') -ForegroundColor Cyan
}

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
    $javaProbe = Invoke-InstallerProcess -FilePath $java -Arguments @('-version') -LogPath (Join-Path $Root 'logs\java-probe.log')
    if (($javaProbe.Output + $javaProbe.ErrorOutput) -notmatch 'version "25(?:[.\"]|$)') { throw 'Java runtime phai la phien ban 25.' }
    $pythonProbe = Invoke-InstallerProcess -FilePath $python -Arguments @((Join-Path $PSScriptRoot 'runtime-probe.py')) -LogPath (Join-Path $Root 'logs\python-probe.log')
    $pythonState = $pythonProbe.Output | ConvertFrom-Json
    if ($pythonState.status -ne 'ready') { throw 'Python portable chua san sang.' }
    Write-Host ('Java 25 va Python ' + $pythonState.python + ' da san sang.')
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
        [void](Invoke-InstallerProcess -FilePath $media -Arguments @('/Q',('/x:' + $extracted)) -TimeoutSeconds 0 -LogPath (Join-Path $Cache '..\logs\sql-extract.log'))
    }
    $setup = Join-Path $extracted 'setup.exe'
    $signature = Get-AuthenticodeSignature -LiteralPath $setup
    if ($signature.Status -ne 'Valid' -or $signature.SignerCertificate.Subject -notmatch 'Microsoft Corporation') { throw 'Chu ky SQL setup khong hop le.' }
    $account = [Security.Principal.WindowsIdentity]::GetCurrent().Name
    $arguments = @('/Q','/ACTION=Install','/FEATURES=SQLENGINE','/INSTANCENAME=HOMESTAYLOCAL','/INSTANCEID=HOMESTAYLOCAL',
        ('/SQLSYSADMINACCOUNTS=' + $account),'/SQLSVCSTARTUPTYPE=Automatic','/TCPENABLED=0','/NPENABLED=0',
        '/IACCEPTSQLSERVERLICENSETERMS','/UPDATEENABLED=False','/USEMICROSOFTUPDATE=False','/ENU')
    $p = Invoke-InstallerProcess -FilePath $setup -Arguments $arguments -AllowedExitCodes @(0,3010) -TimeoutSeconds 0 -LogPath (Join-Path $Cache '..\logs\sql-setup.log')
    $instance = (Get-ItemProperty 'HKLM:\SOFTWARE\Microsoft\Microsoft SQL Server\Instance Names\SQL').HOMESTAYLOCAL
    New-ItemProperty ('HKLM:\SOFTWARE\Microsoft\Microsoft SQL Server\' + $instance) -Name HomestayInstallerId -Value $State.InstallId -PropertyType String -Force | Out-Null
    if ($p.ExitCode -eq 3010) { return 3010 }
}

function New-AdminConnectionString([string]$Database = 'master') {
    $builder = New-Object Data.SqlClient.SqlConnectionStringBuilder
    # PowerShell adapts this IDictionary: use SQL keywords, not CLR property names.
    $builder['Data Source'] = 'lpc:.\HOMESTAYLOCAL'
    $builder['Initial Catalog'] = $Database
    $builder['Integrated Security'] = $true
    $builder['Encrypt'] = $true
    $builder['TrustServerCertificate'] = $true
    $builder['Connect Timeout'] = 5
    return $builder.get_ConnectionString()
}

function Open-AdminDatabase([string]$Database = 'master') {
    $connection = New-Object Data.SqlClient.SqlConnection((New-AdminConnectionString $Database))
    try { $connection.Open() } catch { $connection.Dispose(); throw }
    return $connection
}

function Wait-LocalSqlReady {
    $deadline = [DateTime]::UtcNow.AddSeconds(90)
    $lastSqlError = ''
    do {
        try { $connection = Open-AdminDatabase; $connection.Dispose(); return }
        catch [Data.SqlClient.SqlException] { $lastSqlError = $_.Exception.Message; Start-Sleep -Seconds 2 }
    } while ([DateTime]::UtcNow -lt $deadline)
    throw ('SQL Server chua nhan ket noi local sau 90 giay. ' + $lastSqlError)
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
        [void](Invoke-LocalSql $connection ("IF SUSER_ID(N'homestay_local_app') IS NULL CREATE LOGIN [homestay_local_app] WITH PASSWORD=N'" + $literal + "',CHECK_POLICY=ON; IF USER_ID(N'homestay_local_app') IS NULL CREATE USER [homestay_local_app] FOR LOGIN [homestay_local_app]; IF IS_ROLEMEMBER(N'db_owner',N'homestay_local_app')<>1 ALTER ROLE db_owner ADD MEMBER [homestay_local_app];"))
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
        [void](Invoke-InstallerProcess -FilePath $java -Arguments @('-Dloader.path=installer-tools.jar','-Dloader.main=com.homestay.installer.LocalPricingSetup','-cp','homestay.jar','org.springframework.boot.loader.launch.PropertiesLauncher') -WorkingDirectory (Join-Path $Root 'app') -LogPath (Join-Path $Root 'logs\database-pricing.log'))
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
    $root = Join-Path $env:LOCALAPPDATA 'HomestayLocal'
    Set-PrivateDirectory $root
    $script:SetupRoot = $root
    $script:SetupMutex = New-Object Threading.Mutex($false, ('Local\HomestayLocal.Setup.' + $sid))
    try { $script:MutexHeld = $script:SetupMutex.WaitOne(0) }
    catch [Threading.AbandonedMutexException] { $script:MutexHeld = $true }
    if (-not $script:MutexHeld) { throw 'Da co mot bo cai Homestay dang chay. Hay cho cua so do hoan tat.' }
    foreach ($name in @('cache','logs','runtime','data','app')) { New-Item -ItemType Directory -Force -Path (Join-Path $root $name) | Out-Null }
    Start-Transcript -LiteralPath (Join-Path $root 'logs\setup.log') -Append -Force | Out-Null
    $script:TranscriptOpen = $true
    Set-SetupStage 'Kiem tra may va goi cai'
    $os = Get-CimInstance Win32_OperatingSystem
    if ([int]$os.BuildNumber -lt 19045 -or $os.ProductType -ne 1) { throw 'Can Windows 10 22H2 hoac Windows 11 x64.' }
    $memory = (Get-CimInstance Win32_ComputerSystem).TotalPhysicalMemory
    if ($memory -lt 7.5GB) { throw 'Can may co RAM tu 8 GB.' }
    $driveName = [IO.Path]::GetPathRoot($env:LOCALAPPDATA).Substring(0,1)
    $requiredSpace = if (Get-Service -Name 'MSSQL$HOMESTAYLOCAL' -ErrorAction SilentlyContinue) { 1GB } else { 8GB }
    if ((Get-PSDrive -Name $driveName).Free -lt $requiredSpace) { throw 'Khong du dung luong trong. Lan cai moi can 8 GB, cap nhat can 1 GB.' }
    Assert-Package $PSScriptRoot
    Add-Type -AssemblyName System.Data
    $statePath = Join-Path $root 'settings.json'
    Add-Type -AssemblyName System.Windows.Forms
    if (-not (Test-Path -LiteralPath $statePath)) {
        $text = "Cai Homestay Local, Java 25, Python portable va SQL Server 2022 Express. Can Internet va it nhat 8 GB dung luong trong de cai. Dieu khoan SQL: https://aka.ms/useterms ; Java: https://adoptium.net/temurin/legal/ ; Python: https://docs.python.org/3/license.html . Ban dong y cai cac thanh phan nay va dieu khoan tuong ung?"
        if ([Windows.Forms.MessageBox]::Show($text,'Homestay Setup','YesNo','Question') -ne 'Yes') { Set-InstallerStatus $root 'cancelled' 'Nguoi dung huy cai dat'; return }
        $state = [pscustomobject]@{Schema=1; InstallId=[guid]::NewGuid().ToString(); DbPort=(Get-FreeLocalPort 14333);
            WebPort=(Get-FreeLocalPort 8080); DbPassword=(Protect-LocalSecret (New-LocalSecret));
            AdminPassword=(Protect-LocalSecret (New-LocalSecret)); GuestPassword=(Protect-LocalSecret (New-LocalSecret));
            AuthSecret=(Protect-LocalSecret (New-LocalSecret)); SimulatorSecret=(Protect-LocalSecret (New-LocalSecret))}
        $state | ConvertTo-Json | Set-Content -LiteralPath $statePath -Encoding UTF8
    } else { $state = Get-Content -LiteralPath $statePath -Raw | ConvertFrom-Json }
    if ($state.Schema -ne 1) { throw 'Cau hinh cu khong duoc ho tro. Du lieu duoc giu nguyen.' }
    [void](Unprotect-LocalSecret $state.DbPassword)
    if ([int]$state.WebPort -eq 8091) {
        $state.WebPort = Get-FreeLocalPort 8080
        $state | ConvertTo-Json | Set-Content -LiteralPath $statePath -Encoding UTF8
    }
    Set-SetupStage '1/6 - Chuan bi ung dung'
    if (Test-Path (Join-Path $root 'run.ps1')) {
        [void](Invoke-InstallerProcess -FilePath (Join-Path $PSHOME 'powershell.exe') -Arguments @('-NoProfile','-ExecutionPolicy','Bypass','-File',(Join-Path $root 'run.ps1'),'-Action','Stop') -LogPath (Join-Path $root 'logs\stop-before-setup.log'))
    }
    Copy-Item -LiteralPath (Join-Path $PSScriptRoot 'app') -Destination $root -Recurse -Force
    foreach ($name in @('common.ps1','run.ps1','seed-knowledge.py','runtime-probe.py','diagnose.ps1','HUONG-DAN.txt')) {
        Copy-Item -LiteralPath (Join-Path $PSScriptRoot $name) -Destination $root -Force
    }
    Set-SetupStage '2/6 - Chuan bi va kiem tra Java, Python'
    Install-Runtimes $root (Join-Path $root 'cache')
    Set-SetupStage '3/6 - Cai SQL Server Express'
    $code = Install-SqlServer (Join-Path $root 'cache') $state
    if ($code -eq 3010) {
        $resumeCommand = 'powershell.exe -NoProfile -ExecutionPolicy Bypass -File "' + $PSCommandPath + '" -Resume'
        New-ItemProperty 'HKCU:\Software\Microsoft\Windows\CurrentVersion\RunOnce' -Name HomestayLocalSetup -Value $resumeCommand -PropertyType String -Force | Out-Null
        Set-InstallerStatus $root 'reboot_required' $script:SetupStage 'Khoi dong lai Windows de tiep tuc.'
        [void][Windows.Forms.MessageBox]::Show('SQL Server can khoi dong lai Windows. Sau khi ban khoi dong lai, setup se tiep tuc va co the hoi quyen Administrator.','Homestay Setup')
        return
    }
    Set-SetupStage '4/6 - Tao va kiem tra database local'
    Start-Service -Name 'MSSQL$HOMESTAYLOCAL'
    Wait-LocalSqlReady
    Initialize-LocalDatabase $state $root
    Enable-LocalSqlTcp $state
    Wait-LocalSqlReady
    Seed-LocalDemo $state $root
    Set-SetupStage '5/6 - Tao shortcut va thong tin dang nhap'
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
    $shortcut = $shell.CreateShortcut((Join-Path ([Environment]::GetFolderPath('Desktop')) 'Homestay - Kiem tra.lnk'))
    $shortcut.TargetPath = Join-Path $PSHOME 'powershell.exe'
    $shortcut.Arguments = '-NoProfile -NoExit -ExecutionPolicy Bypass -File "' + (Join-Path $root 'diagnose.ps1') + '"'
    $shortcut.WorkingDirectory = $root
    $shortcut.Save()
    Set-SetupStage '6/6 - Kiem tra web, Mochi va ket noi database'
    [void](Invoke-InstallerProcess -FilePath (Join-Path $PSHOME 'powershell.exe') -Arguments @('-NoProfile','-ExecutionPolicy','Bypass','-File',(Join-Path $root 'run.ps1'),'-Action','Start','-NoPrompt','-NoBrowser') -TimeoutSeconds 240 -LogPath (Join-Path $root 'logs\startup-check.log'))
    Set-InstallerStatus $root 'ready' 'Hoan tat' ('http://localhost:' + $state.WebPort)
    Write-Host 'CAI DAT HOAN TAT - Java, Python, SQL Server va web da san sang.' -ForegroundColor Green
    try { Start-Process ('http://localhost:' + $state.WebPort + '/pages/landing.html') }
    catch { Write-Warning 'Hay mo web bang dia chi trong DANG-NHAP.txt.' }
    try { Start-Process notepad.exe -ArgumentList ('"' + (Join-Path $root 'DANG-NHAP.txt') + '"') }
    catch { Write-Warning ('Thong tin dang nhap: ' + (Join-Path $root 'DANG-NHAP.txt')) }
}

try { Main } catch {
    $message = $_.Exception.Message
    Write-Host ('Cai dat chua hoan tat tai buoc ' + $script:SetupStage + ': ' + $message) -ForegroundColor Red
    if ($script:SetupRoot -and $script:MutexHeld) {
        try { Set-InstallerStatus $script:SetupRoot 'failed' $script:SetupStage $message } catch { }
        Write-Host ('Xem log: ' + (Join-Path $script:SetupRoot 'logs\setup.log'))
    }
    Write-Host 'Du lieu va tai khoan duoc giu nguyen. Chay lai bo cai v2 de tiep tuc.'
    try {
        Add-Type -AssemblyName System.Windows.Forms
        [void][Windows.Forms.MessageBox]::Show(('Cai dat chua hoan tat.' + [Environment]::NewLine + $message + [Environment]::NewLine + 'Xem %LOCALAPPDATA%\HomestayLocal\logs\setup.log'), 'Homestay Setup 2.0.1', 'OK', 'Error')
    } catch { }
    exit 1
} finally {
    if ($script:TranscriptOpen) { try { Stop-Transcript | Out-Null } catch { } }
    if ($script:SetupMutex) {
        if ($script:MutexHeld) { $script:SetupMutex.ReleaseMutex() }
        $script:SetupMutex.Dispose()
    }
}
