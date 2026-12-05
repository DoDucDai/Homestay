# Test the real .NET connection-string builder without opening a SQL connection.
$ErrorActionPreference = 'Stop'
& {
    $tokens=$null; $errors=$null
    $ast = [Management.Automation.Language.Parser]::ParseFile((Join-Path $PSScriptRoot 'setup.ps1'), [ref]$tokens, [ref]$errors)
    foreach ($name in @('New-AdminConnectionString','Wait-LocalSqlReady')) {
        $definition = $ast.Find({param($node)
            $node -is [Management.Automation.Language.FunctionDefinitionAst] -and $node.Name -eq $name
        }, $true)
        if (-not $definition) { throw ('Missing function: ' + $name) }
        . ([scriptblock]::Create($definition.Extent.Text))
    }
    # Reproduce the regression against the actual provider, not a mock builder.
    $legacy = New-Object Data.SqlClient.SqlConnectionStringBuilder
    $reproduced = $false
    try { $legacy.DataSource = 'lpc:.\HOMESTAYLOCAL' }
    catch { if ($_.Exception.Message -notmatch 'DataSource') { throw }; $reproduced=$true }
    if ($reproduced) { Write-Output 'PASS reproduced legacy DataSource assignment failure' }
    foreach ($database in @('master','HomestayLocal','name;with=punctuation')) {
        $connectionString = New-AdminConnectionString $database
        $actual = New-Object Data.SqlClient.SqlConnectionStringBuilder($connectionString)
        if ($actual.get_DataSource() -ne 'lpc:.\HOMESTAYLOCAL' -or
            $actual.get_InitialCatalog() -cne $database -or
            -not $actual.get_IntegratedSecurity() -or -not $actual.get_Encrypt() -or
            -not $actual.get_TrustServerCertificate() -or $actual.get_ConnectTimeout() -ne 5) {
            throw 'Connection-string properties did not round trip'
        }
    }
    Write-Output 'PASS real SQL connection-string builder, authentication, TLS and quoting'
    $script:ConnectionAttempts = 0
    function Open-AdminDatabase { $script:ConnectionAttempts++; throw 'Fixture configuration error' }
    $failed = $false
    try { Wait-LocalSqlReady }
    catch { if ($_.Exception.Message -ne 'Fixture configuration error') { throw }; $failed=$true }
    if (-not $failed -or $script:ConnectionAttempts -ne 1) { throw 'Configuration error was hidden by SQL retries' }
    Write-Output 'PASS configuration errors are reported immediately instead of disguised as SQL downtime'
}
