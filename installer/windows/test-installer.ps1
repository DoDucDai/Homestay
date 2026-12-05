# Runs on PowerShell 7/Linux or Windows PowerShell 5.1 without installing software.
param([string]$PackageDirectory = '', [string]$PythonExecutable = '')
$ErrorActionPreference = 'Stop'
$readOnlyNames = @('HOME','Host','PID','PSHOME','ShellId','PSVersionTable','ExecutionContext')
foreach ($name in @('common.ps1','setup.ps1','run.ps1','diagnose.ps1','repair-runtime-home.ps1')) {
    $tokens=$null; $errors=$null
    $ast = [Management.Automation.Language.Parser]::ParseFile((Join-Path $PSScriptRoot $name), [ref]$tokens, [ref]$errors)
    if ($errors.Count) { throw ($name + ': ' + ($errors.Message -join '; ')) }
    foreach ($node in $ast.FindAll({param($item)
        $item -is [Management.Automation.Language.AssignmentStatementAst] -or
        $item -is [Management.Automation.Language.ForEachStatementAst] -or
        $item -is [Management.Automation.Language.ParameterAst]
    }, $true)) {
        $variable = $null
        if ($node -is [Management.Automation.Language.AssignmentStatementAst]) { $variable = $node.Left }
        elseif ($node -is [Management.Automation.Language.ForEachStatementAst]) { $variable = $node.Variable }
        else { $variable = $node.Name }
        if ($variable -is [Management.Automation.Language.VariableExpressionAst]) {
            $variableName = ($variable.VariablePath.UserPath -split ':')[-1]
            if ($readOnlyNames -contains $variableName) {
                throw ($name + ' overwrites a reserved PowerShell variable: ' + $variableName)
            }
        }
    }
}
& (Join-Path $PSScriptRoot 'test-runtime-install.ps1')
& (Join-Path $PSScriptRoot 'test-sql-connection.ps1')
& (Join-Path $PSScriptRoot 'test-database-ownership.ps1')
if ($PythonExecutable) { & (Join-Path $PSScriptRoot 'test-python-probe.ps1') -PythonExecutable $PythonExecutable }
. (Join-Path $PSScriptRoot 'common.ps1')
& (Join-Path $PSScriptRoot 'test-installer-state.ps1')
$secret = New-LocalSecret
if ($secret -notmatch '^Hs@[0-9a-f]{48}$') { throw 'Secret generation failed' }
$hash = ConvertTo-AccountHash 'Homestay-Diagnostic@123'
if ($hash -notmatch '^\{pbkdf2-v58\}[0-9a-f]{96}$') { throw 'Password format failed' }
Write-Output ('ACCOUNT_HASH=' + $hash)
if ($PackageDirectory) { Assert-Package $PackageDirectory }
Write-Output 'PASS PowerShell syntax, random secret generation, PBKDF2 hash and payload checksums'
