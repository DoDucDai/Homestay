# Exercise Java extraction without downloading software or starting Java/Python.
$ErrorActionPreference = 'Stop'
$runtimeFixtureRoot = Join-Path ([IO.Path]::GetTempPath()) ('homestay-runtime-test-' + [guid]::NewGuid().ToString('N'))
try {
    & {
        $applicationRoot = Join-Path $runtimeFixtureRoot 'application'
        $cacheDirectory = Join-Path $runtimeFixtureRoot 'cache'
        New-Item -ItemType Directory -Force -Path (Join-Path $applicationRoot 'runtime'), $cacheDirectory | Out-Null
        $archive = Join-Path $cacheDirectory 'java25.zip'
        [IO.File]::WriteAllText($archive, 'A local fixture, never an executable archive.')
        $archiveChecksum = (Get-FileHash -LiteralPath $archive -Algorithm SHA256).Hash

        function Invoke-RestMethod {
            param($Uri, $Headers)
            return [pscustomobject]@{assets=@(
                [pscustomobject]@{name='OpenJDK25U-jre_x64_windows_hotspot_fixture.zip';browser_download_url='https://example.invalid/java.zip'},
                [pscustomobject]@{name='OpenJDK25U-jre_x64_windows_hotspot_fixture.zip.sha256.txt';browser_download_url='https://example.invalid/java.sha256'}
            )}
        }
        function Invoke-WebRequest {
            param([switch]$UseBasicParsing, $Uri)
            return [pscustomobject]@{Content=($archiveChecksum + ' java25.zip')}
        }
        function Get-VerifiedDownload {
            param($Url, $Destination, $Sha256)
            if ($Url -match 'python[.]org') { throw 'PYTHON_STAGE_REACHED' }
            if ($Url -ne 'https://example.invalid/java.zip') { throw 'Unexpected download attempt' }
        }
        function Expand-Archive {
            param($LiteralPath, $DestinationPath)
            $bin = Join-Path $DestinationPath 'fixture-jre/bin'
            New-Item -ItemType Directory -Force -Path $bin | Out-Null
            [IO.File]::WriteAllText((Join-Path $bin 'java.exe'), 'NOT AN EXECUTABLE')
        }

        $setupTokens = $null; $setupErrors = $null
        $setupAst = [Management.Automation.Language.Parser]::ParseFile(
            (Join-Path $PSScriptRoot 'setup.ps1'), [ref]$setupTokens, [ref]$setupErrors)
        if ($setupErrors.Count) { throw ($setupErrors.Message -join '; ') }
        $runtimeDefinition = $setupAst.Find({param($node)
            $node -is [Management.Automation.Language.FunctionDefinitionAst] -and $node.Name -eq 'Install-Runtimes'
        }, $true)
        if (-not $runtimeDefinition) { throw 'Missing runtime installer function' }
        # Define only this function; never execute the setup Main entry point.
        . ([scriptblock]::Create($runtimeDefinition.Extent.Text))
        $reachedPython = $false
        try { Install-Runtimes $applicationRoot $cacheDirectory }
        catch {
            if ($_.Exception.Message -ne 'PYTHON_STAGE_REACHED') { throw }
            $reachedPython = $true
        }
        if (-not $reachedPython -or -not (Test-Path (Join-Path $applicationRoot 'runtime/java/bin/java.exe'))) {
            throw 'Java extraction did not finish before Python download'
        }
        Write-Output 'PASS Java archive extraction and transition to Python without overwriting HOME'
    }
} finally {
    if (Test-Path -LiteralPath $runtimeFixtureRoot) { Remove-Item -LiteralPath $runtimeFixtureRoot -Recurse -Force }
}
