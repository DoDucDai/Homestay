# Exercise the same ProcessStartInfo command-line serialization used on Windows 5.1.
param([Parameter(Mandatory=$true)][string]$PythonExecutable)
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'common.ps1')
$fixture = Join-Path ([IO.Path]::GetTempPath()) ('Homestay test spaces ' + [guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $fixture | Out-Null
try {
    $probe = Join-Path $fixture 'runtime probe.py'
    Copy-Item (Join-Path $PSScriptRoot 'runtime-probe.py') $probe
    $result = Invoke-InstallerProcess -FilePath $PythonExecutable -Arguments @($probe) -LogPath (Join-Path $fixture 'probe.log')
    $state = $result.Output | ConvertFrom-Json
    if ($state.status -ne 'ready' -or -not $state.sqlite -or -not $state.ssl) { throw 'Runtime probe failed' }
    Write-Output 'PASS Python runtime, SQLite and TLS with a script path containing spaces'

    $argumentsProbe = Join-Path $fixture 'argument probe.py'
    [IO.File]::WriteAllText($argumentsProbe, 'import json, sys; print(json.dumps(sys.argv[1:], ensure_ascii=True))')
    $expected = @('', 'plain', 'two words', 'embedded"quote', 'C:\path with space\', 'Tiếng Việt', '\\"', 'last\')
    $result = Invoke-InstallerProcess -FilePath $PythonExecutable -Arguments (@($argumentsProbe) + $expected)
    $actual = @($result.Output | ConvertFrom-Json)
    if ($actual.Count -ne $expected.Count) { throw 'Argument count changed' }
    for ($i=0; $i -lt $expected.Count; $i++) {
        if ($actual[$i] -cne $expected[$i]) { throw ('Argument changed at position ' + $i) }
    }
    Write-Output 'PASS native arguments: empty, spaces, quotes, Unicode and trailing backslashes'

    $failureProbe = Join-Path $fixture 'failure.py'
    [IO.File]::WriteAllText($failureProbe, 'import sys; print("diagnostic error", file=sys.stderr); sys.exit(7)')
    $failureLog = Join-Path $fixture 'failure.log'
    $failed = $false
    try { [void](Invoke-InstallerProcess -FilePath $PythonExecutable -Arguments @($failureProbe) -LogPath $failureLog) }
    catch { if ($_.Exception.Message -notmatch '7') { throw }; $failed=$true }
    if (-not $failed -or (Get-Content $failureLog -Raw) -notmatch 'diagnostic error') { throw 'Failure was not reported and logged' }
    $allowed = Invoke-InstallerProcess -FilePath $PythonExecutable -Arguments @($failureProbe) -AllowedExitCodes @(7)
    if ($allowed.ExitCode -ne 7) { throw 'Allowed exit code was not preserved' }

    $timeoutProbe = Join-Path $fixture 'timeout.py'
    [IO.File]::WriteAllText($timeoutProbe, 'import time; time.sleep(10)')
    $timedOut = $false
    try { [void](Invoke-InstallerProcess -FilePath $PythonExecutable -Arguments @($timeoutProbe) -TimeoutSeconds 1) }
    catch { if ($_.Exception.Message -notmatch 'Qua thoi gian') { throw }; $timedOut=$true }
    if (-not $timedOut) { throw 'Timeout did not stop the process' }
    Write-Output 'PASS native failures, allowed return codes and timeout handling'
} finally { Remove-Item -LiteralPath $fixture -Recurse -Force }
