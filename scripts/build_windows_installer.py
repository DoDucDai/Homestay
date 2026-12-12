#!/usr/bin/env python3
"""Build a single self-extracting Windows CMD setup from an allowlisted payload."""
import argparse
import base64
import hashlib
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
import zipfile

ROOT = Path(__file__).resolve().parents[1]
SOURCE = ROOT / 'installer/windows'
OUTPUT = ROOT / 'backend/target/windows-installer'
MARKER = '__HOMESTAY_ZIP_PAYLOAD_V1__'


def sha(path):
    with path.open('rb') as file:
        return hashlib.file_digest(file, 'sha256').hexdigest()


def build(output=OUTPUT, build_directory=ROOT / 'backend/target'):
    from java_runtime import project_environment
    environment = project_environment(os.environ)
    jar = build_directory / 'homestay-backend-1.0.0.jar'
    if not jar.is_file():
        raise ValueError('Build backend/pom.xml with Java 25 before packaging.')
    output.mkdir(parents=True, exist_ok=True)
    stage = output / 'payload'
    if stage.exists():
        shutil.rmtree(stage)
    (stage / 'app/database/migrations').mkdir(parents=True)
    for name in ('setup.ps1', 'common.ps1', 'run.ps1', 'seed-knowledge.py', 'runtime-probe.py', 'diagnose.ps1', 'HUONG-DAN.txt'):
        # Windows PowerShell 5.1 needs BOM for Vietnamese UTF-8 SQL/text content.
        text = (SOURCE / name).read_text(encoding='utf-8')
        (stage / name).write_text(text.replace('\n', '\r\n'), encoding='utf-8-sig')
    shutil.copy2(jar, stage / 'app/homestay.jar')
    shutil.copy2(SOURCE / 'seed-local.sql', stage / 'app/seed-local.sql')
    shutil.copy2(ROOT / 'database/schema.sql', stage / 'app/database/schema.sql')
    for name in ('008_account_registration.sql', '025_operations_read_indexes.sql', '026_customer_birth_dates.sql'):
        shutil.copy2(ROOT / 'database/migrations' / name, stage / 'app/database/migrations' / name)
    shutil.copytree(ROOT / 'ai-rag/app', stage / 'app/ai-rag/app', ignore=shutil.ignore_patterns('__pycache__', '*.pyc'))
    (stage / 'app/ai-rag/knowledge').mkdir(parents=True)
    shutil.copy2(ROOT / 'ai-rag/import-knowledge.py', stage / 'app/ai-rag/import-knowledge.py')
    shutil.copy2(ROOT / 'ai-rag/knowledge/published.json', stage / 'app/ai-rag/knowledge/published.json')
    classes = output / 'tool-classes'
    classes.mkdir(exist_ok=True)
    subprocess.run([str(Path(environment['JAVA_HOME']) / 'bin/javac'), '-encoding', 'UTF-8',
                    '-cp', str(build_directory / 'classes'), '-d', str(classes),
                    str(SOURCE / 'LocalPricingSetup.java')], check=True, env=environment)
    subprocess.run([str(Path(environment['JAVA_HOME']) / 'bin/jar'), '--create',
                    '--file', str(stage / 'app/installer-tools.jar'), '-C', str(classes), '.'], check=True, env=environment)
    files = sorted(path for path in stage.rglob('*') if path.is_file())
    manifest = {'schema': 1, 'installer_version': '2.0.1', 'app_sha256': sha(jar), 'files': [
        {'path': path.relative_to(stage).as_posix(), 'sha256': sha(path)} for path in files]}
    (stage / 'manifest.json').write_text(json.dumps(manifest, indent=2), encoding='utf-8')
    archive = output / 'Homestay-Windows-Payload.zip'
    with zipfile.ZipFile(archive, 'w', zipfile.ZIP_DEFLATED, compresslevel=6) as package:
        for path in sorted(stage.rglob('*')):
            if path.is_file():
                package.write(path, path.relative_to(stage).as_posix())
    checksum = sha(archive)
    # This code is encoded in the CMD header; its payload marker appears only once in the file.
    bootstrap = r'''
$ErrorActionPreference='Stop'
try {
  $self=$env:HOMESTAY_SETUP_FILE
  $text=[IO.File]::ReadAllText($self)
  $marker='__HOMESTAY_ZIP_PAYLOAD_V1__'
  $offset=$text.IndexOf($marker,[StringComparison]::Ordinal)
  if($offset -lt 0){throw 'Missing setup payload'}
  $bytes=[Convert]::FromBase64String($text.Substring($offset+$marker.Length))
  $sha=[Security.Cryptography.SHA256]::Create()
  try {$hash=([BitConverter]::ToString($sha.ComputeHash($bytes))).Replace('-','').ToLowerInvariant()} finally {$sha.Dispose()}
  if($hash -ne '__CHECKSUM__'){throw 'Setup payload checksum mismatch'}
  $root=Join-Path $env:LOCALAPPDATA 'HomestaySetupCache\__VERSION__'
  New-Item -ItemType Directory -Force -Path $root | Out-Null
  $archive=Join-Path $root 'payload.zip'
  [IO.File]::WriteAllBytes($archive,$bytes)
  Expand-Archive -LiteralPath $archive -DestinationPath $root -Force
  $arguments='-NoProfile -ExecutionPolicy Bypass -File "'+(Join-Path $root 'setup.ps1')+'"'
  $process=Start-Process powershell.exe -ArgumentList $arguments -NoNewWindow -Wait -PassThru
  exit $process.ExitCode
} catch {Write-Host ('Setup error: '+$_.Exception.Message) -ForegroundColor Red; exit 1}
'''.replace('__CHECKSUM__', checksum).replace('__VERSION__', checksum[:16])
    command = base64.b64encode(bootstrap.encode('utf-16le')).decode('ascii')
    destination = output / 'Homestay-Setup-Windows.cmd'
    with destination.open('wb') as setup:
        setup.write(('@echo off\r\nsetlocal\r\nset "HOMESTAY_SETUP_FILE=%~f0"\r\n'
                     'echo Homestay Local Setup 2.0.1 - Windows 10/11 x64\r\n'
                     'powershell.exe -NoProfile -ExecutionPolicy Bypass -EncodedCommand ' + command + '\r\n'
                     'set "HOMESTAY_SETUP_RESULT=%ERRORLEVEL%"\r\n'
                     'if not "%HOMESTAY_SETUP_RESULT%"=="0" pause\r\n'
                     'exit /b %HOMESTAY_SETUP_RESULT%\r\n' + MARKER + '\r\n').encode('ascii'))
        with archive.open('rb') as payload:
            # 57 bytes => 76 base64 columns; stays within CMD physical line limits.
            while block := payload.read(57 * 1024):
                setup.write(base64.encodebytes(block).replace(b'\n', b'\r\n'))
    (output / 'SHA256SUMS.txt').write_text(sha(destination) + '  ' + destination.name + '\n', encoding='ascii')
    print(json.dumps({'setup': str(destination), 'bytes': destination.stat().st_size,
                      'sha256': sha(destination), 'payload_files': len(files) + 1}, indent=2))
    return destination


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--output', type=Path, default=OUTPUT)
    parser.add_argument('--build-dir', type=Path, default=ROOT / 'backend/target',
                        help='Maven package directory with the tested JAR and its classes')
    args = parser.parse_args()
    try:
        build(args.output.resolve(), args.build_dir.resolve())
    except (OSError, ValueError, subprocess.CalledProcessError) as error:
        print(str(error), file=sys.stderr)
        raise SystemExit(1)
