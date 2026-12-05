# Test the actual database initializer against mock connections; never opens SQL.
$ErrorActionPreference = 'Stop'
& {
    $tokens=$null; $errors=$null
    $ast = [Management.Automation.Language.Parser]::ParseFile((Join-Path $PSScriptRoot 'setup.ps1'), [ref]$tokens, [ref]$errors)
    $definition = $ast.Find({param($node)
        $node -is [Management.Automation.Language.FunctionDefinitionAst] -and $node.Name -eq 'Initialize-LocalDatabase'
    }, $true)
    . ([scriptblock]::Create($definition.Extent.Text))
    $script:SqlCalls = New-Object 'Collections.Generic.List[string]'
    $script:FixtureOwner = 'other-installation'
    function Open-AdminDatabase {
        param($Database)
        $connection = [pscustomobject]@{}
        $connection | Add-Member -MemberType ScriptMethod -Name Dispose -Value {}
        return $connection
    }
    function Unprotect-LocalSecret { param($Value); return 'fixture-only-not-a-real-password' }
    function Invoke-LocalSql {
        param($Connection, $Sql, $Parameters)
        $script:SqlCalls.Add($Sql)
        if ($Sql -match '^SELECT DB_ID') { return 1 }
        if ($Sql -match 'FROM sys.extended_properties') { return $script:FixtureOwner }
        if ($Sql -match '^SELECT OBJECT_ID') { return 1 }
        return $null
    }
    $state = [pscustomobject]@{InstallId='owned-installation';DbPassword='fixture'}
    $refused = $false
    try { Initialize-LocalDatabase $state 'unused' }
    catch { if ($_.Exception.Message -notmatch 'khong thuoc bo cai') { throw }; $refused=$true }
    if (-not $refused -or $script:SqlCalls.Count -ne 2) { throw 'Foreign database was not refused before writes' }
    Write-Output 'PASS existing foreign database rejected before any database write'

    $script:FixtureOwner = $state.InstallId
    $script:SqlCalls.Clear()
    Initialize-LocalDatabase $state 'unused'
    Initialize-LocalDatabase $state 'unused'
    if (@($script:SqlCalls | Where-Object {$_ -match 'CREATE TABLE|CREATE DATABASE|DROP |INSERT '}).Count) { throw 'Existing schema was rewritten on retry' }
    if (-not ($script:SqlCalls | Where-Object {$_ -match 'IS_ROLEMEMBER'})) { throw 'Database role assignment must be retry safe' }
    Write-Output 'PASS owned initialized database reused without resetting schema or seed data'
}
