# Runs on PowerShell 7/Linux or Windows PowerShell 5.1 without installing software.
param([string]$PackageDirectory = '')
$ErrorActionPreference = 'Stop'
foreach ($name in @('common.ps1','setup.ps1','run.ps1')) {
    $tokens=$null; $errors=$null
    [void][Management.Automation.Language.Parser]::ParseFile((Join-Path $PSScriptRoot $name), [ref]$tokens, [ref]$errors)
    if ($errors.Count) { throw ($name + ': ' + ($errors.Message -join '; ')) }
}
. (Join-Path $PSScriptRoot 'common.ps1')
$secret = New-LocalSecret
if ($secret -notmatch '^Hs@[0-9a-f]{48}$') { throw 'Secret generation failed' }
$hash = ConvertTo-AccountHash 'Homestay-Diagnostic@123'
if ($hash -notmatch '^\{pbkdf2-v58\}[0-9a-f]{96}$') { throw 'Password format failed' }
Write-Output ('ACCOUNT_HASH=' + $hash)
if ($PackageDirectory) { Assert-Package $PackageDirectory }
Write-Output 'PASS PowerShell syntax, random secret generation, PBKDF2 hash and payload checksums'
