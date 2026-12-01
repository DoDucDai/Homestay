"""Safety and preservation regressions for the restore runner; no SQL or Docker required."""
from contextlib import redirect_stdout
import hashlib
import io
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

import rehearse_shared_demo as rehearsal

TEST_NAME = "HomestaySharedDemoTest_a12b34c56d78"


class RehearsalTests(unittest.TestCase):
    def test_database_guard_rejects_live_names_and_injection(self):
        for name in ("master", "homestaymochi", "HomestayDB", "HomestaySharedDemoTest_abc",
                     TEST_NAME + "];DROP DATABASE master;--"):
            with self.subTest(name=name), self.assertRaises(ValueError):
                rehearsal.test_database(name)
        self.assertEqual(rehearsal.test_database(TEST_NAME), TEST_NAME)

    def test_sql_refuses_non_test_catalog_before_running_a_command(self):
        with patch.object(rehearsal, "run") as command, self.assertRaises(ValueError):
            rehearsal.sql("SELECT 1", "homestaymochi")
        command.assert_not_called()

    def test_filelist_sqlcmd_avoids_mutually_exclusive_options_and_wrapping(self):
        with patch.object(rehearsal, "run", return_value="") as command:
            rehearsal.sql("RESTORE FILELISTONLY FROM DISK=N'fixture.bak'", tabular=True)
        args=command.call_args.args[0]
        self.assertIn("-h",args)
        self.assertNotIn("-y",args)
        self.assertIn("-W",args)
        self.assertEqual(args[args.index("-w")+1],"65535")

    def valid_container(self):
        return {"image": "mcr.microsoft.com/mssql/server:2022-latest", "running": True,
                "bindings": {"1433/tcp": [{"HostIp": "127.0.0.1", "HostPort": "1433"}]}}

    def test_only_expected_running_loopback_container_is_allowed(self):
        rehearsal.validate_container(self.valid_container())
        for info in ({**self.valid_container(), "running": False},
                     {**self.valid_container(), "image": "untrusted/sql:latest"},
                     {**self.valid_container(), "bindings": {}},
                     {**self.valid_container(), "bindings": {"1433/tcp": [
                         {"HostIp": "0.0.0.0", "HostPort": "1433"}]}},
                     {**self.valid_container(), "bindings": {"1433/tcp": [
                         {"HostIp": "127.0.0.1", "HostPort": "1433"},
                         {"HostIp": "::", "HostPort": "1433"}]}}):
            with self.subTest(info=info), self.assertRaises(ValueError):
                rehearsal.validate_container(info)

    def backup_manifest(self, path, data):
        return {"backup": {"downloaded": True, "local_path": str(path),
                           "size_bytes": len(data), "sha256": hashlib.sha256(data).hexdigest()}}

    def test_backup_requires_matching_size_header_hash_and_download_status(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "test.bak";data = b"TAPEowned-backup-fixture";path.write_bytes(data)
            manifest = self.backup_manifest(path, data)
            self.assertEqual(rehearsal.backup_file(manifest), path)
            for change in ({"downloaded": False}, {"size_bytes": 1}, {"sha256": "bad"}):
                bad = {"backup": {**manifest["backup"], **change}}
                with self.subTest(change=change), self.assertRaises(ValueError):
                    rehearsal.backup_file(bad)
            path.write_bytes(b"HTMLowned-backup-fixture")
            with self.assertRaises(ValueError):
                rehearsal.backup_file(self.backup_manifest(path, path.read_bytes()))

    def test_filelist_handles_spaces_and_quotes_without_reusing_old_file_paths(self):
        text = "Homestay data|D:\\old path\\x.mdf|D|PRIMARY\nHomestay'log|D:\\old path\\x.ldf|L|NULL\n(2 rows affected)\n"
        moves = rehearsal.moves_from_filelist(text, TEST_NAME)
        self.assertIn("MOVE N'Homestay data'", moves)
        self.assertIn("MOVE N'Homestay''log'", moves)
        self.assertIn("/var/opt/mssql/data/" + TEST_NAME + "_0.mdf", moves)
        self.assertNotIn("old path", moves)
        self.assertNotIn("REPLACE", moves)

    def test_unknown_backup_layout_is_rejected(self):
        for text in ("", "x|path|D", "x|path|S\ny|path|L", "not-a-file-list"):
            with self.subTest(text=text), self.assertRaises(ValueError):
                rehearsal.moves_from_filelist(text, TEST_NAME)

    def test_existing_rows_and_password_fingerprints_must_remain_identical(self):
        before = {"database": TEST_NAME, "tables": [{"table": "Users", "rowCount": 3,
            "columns": ["password", "email_verified_at"], "sha256": "before"}]}
        rehearsal.preservation(before, json.loads(json.dumps(before)))
        after = json.loads(json.dumps(before));after["tables"][0]["sha256"] = "changed"
        with self.assertRaisesRegex(ValueError, "Users"):
            rehearsal.preservation(before, after)

    def test_prepare_only_never_contacts_docker_or_loads_credentials(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory);path = root / "test.bak";data = b"TAPEdry-run";path.write_bytes(data)
            (root / "online-schema-before.json").write_text(json.dumps(self.backup_manifest(path, data)))
            with patch.object(rehearsal, "EVIDENCE", root), patch("sys.argv", ["rehearse", "--prepare-only"]), \
                 patch.object(rehearsal, "run") as command, patch.object(rehearsal, "local_password") as credentials, \
                 redirect_stdout(io.StringIO()) as output:
                self.assertEqual(rehearsal.main(), 0)
            command.assert_not_called();credentials.assert_not_called()
            self.assertFalse(json.loads(output.getvalue())["sql_executed"])

    def test_production_preflight_preview_never_runs_migrations(self):
        with tempfile.TemporaryDirectory() as directory:
            root=Path(directory);path=root/"test.bak";data=b"TAPEproduction-preview";path.write_bytes(data)
            (root/"online-schema-before.json").write_text(json.dumps(self.backup_manifest(path,data)))
            with patch.object(rehearsal,"EVIDENCE",root), \
                 patch("sys.argv",["rehearse","--prepare-only","--production-check-only"]), \
                 patch.object(rehearsal,"run") as command, redirect_stdout(io.StringIO()) as output:
                self.assertEqual(rehearsal.main(),0)
            command.assert_not_called()
            result=json.loads(output.getvalue())
            self.assertEqual(result["migration_repetitions"],0)
            self.assertEqual(result["operation"],"production-account-preflight")
            self.assertEqual(result["account_policy"],"strict-production")

    def test_named_demo_policy_is_explicit_and_still_never_uses_production(self):
        with tempfile.TemporaryDirectory() as directory:
            root=Path(directory);path=root/"test.bak";data=b"TAPEdemo-preview";path.write_bytes(data)
            (root/"online-schema-before.json").write_text(json.dumps(self.backup_manifest(path,data)))
            with patch.object(rehearsal,"EVIDENCE",root), \
                 patch("sys.argv",["rehearse","--prepare-only","--demo-accounts"]), \
                 patch.object(rehearsal,"run") as command, redirect_stdout(io.StringIO()) as output:
                self.assertEqual(rehearsal.main(),0)
            command.assert_not_called()
            result=json.loads(output.getvalue())
            self.assertEqual(result["account_policy"],"named-demo")
            self.assertFalse(result["production_connections"])
            self.assertNotIn("123456",output.getvalue())


if __name__ == "__main__":
    unittest.main()
