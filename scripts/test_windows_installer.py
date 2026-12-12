"""Check the distributable and its embedded allowlist; no system installation."""
import base64
import hashlib
import io
import json
import os
from pathlib import Path
import re
import unittest
import zipfile

ROOT = Path(__file__).resolve().parents[1]
DIRECTORY = Path(os.environ.get('HOMESTAY_INSTALLER_DIR', ROOT / 'backend/target/windows-installer'))
BUILD = Path(os.environ.get('HOMESTAY_BUILD_DIR', ROOT / 'backend/target'))


class InstallerPackageTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        content = (DIRECTORY / 'Homestay-Setup-Windows.cmd').read_bytes()
        header, encoded = content.split(b'__HOMESTAY_ZIP_PAYLOAD_V1__\r\n', 1)
        cls.header = header
        cls.payload = base64.b64decode(encoded)
        cls.package = zipfile.ZipFile(io.BytesIO(cls.payload))
        cls.manifest = json.loads(cls.package.read('manifest.json'))

    def test_bootstrap_length_and_integrity(self):
        command = next(line for line in self.header.splitlines() if b'-EncodedCommand ' in line)
        self.assertLess(len(command), 8191)
        bootstrap = base64.b64decode(command.split(b'-EncodedCommand ', 1)[1]).decode('utf-16le')
        self.assertIn(hashlib.sha256(self.payload).hexdigest(), bootstrap)
        self.assertIn('-NoNewWindow', bootstrap)
        self.assertIn('exit /b %HOMESTAY_SETUP_RESULT%', self.header.decode('ascii'))

    def test_exact_payload_and_no_private_data(self):
        names = set(self.package.namelist())
        self.assertEqual(names, {entry['path'] for entry in self.manifest['files']} | {'manifest.json'})
        for name in names:
            self.assertNotIn('..', Path(name).parts)
            self.assertNotRegex(name.lower(), r'(^|/)(\.env[^/]*|settings\.json|data|backups|test-classes)(/|$)')
        for entry in self.manifest['files']:
            self.assertEqual(hashlib.sha256(self.package.read(entry['path'])).hexdigest(), entry['sha256'])

    def test_packaged_jar_is_current_with_required_features(self):
        data = self.package.read('app/homestay.jar')
        self.assertEqual(hashlib.sha256(data).hexdigest(), self.manifest['app_sha256'])
        self.assertEqual(data, (BUILD / 'homestay-backend-1.0.0.jar').read_bytes())
        with zipfile.ZipFile(io.BytesIO(data)) as jar:
            names = set(jar.namelist())
            for name in ('static/pages/landing.html', 'static/pages/operations.html', 'db/026_customer_birth_dates.sql'):
                self.assertIn('BOOT-INF/classes/' + name, names)
            self.assertFalse(any('.env' in Path(name).name for name in names))

    def test_upgrade_and_static_assets_match_the_tested_workspace(self):
        schema = self.package.read('app/database/schema.sql').decode().replace('\r\n','\n')
        self.assertEqual(schema, (ROOT / 'database/schema.sql').read_text(encoding='utf-8'))
        with zipfile.ZipFile(io.BytesIO(self.package.read('app/homestay.jar'))) as jar:
            self.assertIsNone(jar.testzip())
            for version in range(32, 38):
                source, = (ROOT / 'database/migrations').glob(f'{version:03}_*.sql')
                sql = jar.read('BOOT-INF/classes/db/' + source.name)
                self.assertEqual(sql, source.read_bytes())
                self.assertIn(sql.decode().replace('\r\n','\n').strip(), schema)
            for asset in ('js/api.js', 'js/inventory.js', 'js/revenue-insights.js', 'css/stay-tools.css',
                          'js/guest-room-search.js', 'js/guest-confirmation.js', 'js/guest-payment.js',
                          'js/guest-service-picker.js'):
                self.assertEqual(jar.read('BOOT-INF/classes/static/' + asset), (ROOT / 'frontend' / asset).read_bytes())

    def test_installer_uses_owned_local_database_and_never_deletes_it(self):
        script = self.package.read('setup.ps1').decode('utf-8-sig')
        run = self.package.read('run.ps1').decode('utf-8-sig')
        self.assertIn('HomestayInstallerId', script)
        self.assertIn('ListenOnAllIPs -Value 0', script)
        self.assertIn("$details.IpAddress -eq '127.0.0.1'", script)
        self.assertIn('SERVER_ADDRESS=\'127.0.0.1\'', run)
        self.assertNotRegex(script, re.compile(r'DROP\s+DATABASE|Set-NetFirewallProfile|netsh\s+advfirewall', re.I))
        self.assertIn('Get-AuthenticodeSignature', script)
        self.assertIn('schema.Substring($offset)', script)
        self.assertIn('seeded', self.package.read('app/seed-local.sql').decode('utf-8'))

    def test_v2_runtime_probe_and_completion_gate(self):
        self.assertEqual(self.manifest['installer_version'], '2.0.1')
        for name in ('runtime-probe.py', 'diagnose.ps1', 'common.ps1', 'run.ps1'):
            self.assertIn(name, self.package.namelist())
        setup = self.package.read('setup.ps1').decode('utf-8-sig')
        launcher = self.package.read('run.ps1').decode('utf-8-sig')
        self.assertIn("'runtime-probe.py'", setup)
        self.assertNotRegex(setup, r'(?i)\$home\s*=')
        self.assertNotRegex(setup, r'(?i)&\s*\$python\s+-c\b')
        self.assertIn("'-NoPrompt','-NoBrowser'", setup)
        self.assertLess(setup.index("'-NoPrompt','-NoBrowser'"), setup.index("Set-InstallerStatus $root 'ready'"))
        self.assertIn("'reboot_required'", setup)
        self.assertIn("'failed'", setup)
        self.assertIn("$mochi.success -eq $true", launcher)
        self.assertIn("$check.status -eq 'ready'", launcher)
        self.assertNotIn("$mochi.status", launcher)


if __name__ == '__main__':
    unittest.main()
