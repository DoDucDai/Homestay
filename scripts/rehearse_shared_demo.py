#!/usr/bin/env python3
"""Restore the recorded online backup into a unique local test DB and rehearse the real startup migrations."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import sys
from uuid import uuid4
import zipfile

from java_runtime import project_environment

ROOT = Path(__file__).resolve().parents[1]
EVIDENCE = ROOT / "database/backups/shared-demo-20261130"
OUTPUT = ROOT / "backend/target/shared-demo-20261130"
CONTAINER = "homestay-sqlserver"
CLASS = "com.homestay.db.SharedDemoMigrationChecks"


def test_database(name):
    if not re.fullmatch(r"HomestaySharedDemoTest_[0-9a-f]{12}", name):
        raise ValueError("Only a freshly generated shared-demo test database is allowed.")
    return name


def sql_string(value):
    return "N'" + value.replace("'", "''") + "'"


def validate_container(info):
    if not str(info.get("image", "")).startswith("mcr.microsoft.com/mssql/server:"):
        raise ValueError("The local container is not the expected Microsoft SQL Server image.")
    bindings = info.get("bindings") or {}
    ports = bindings.get("1433/tcp") or []
    if len(ports) != 1 or ports[0].get("HostIp") != "127.0.0.1" or ports[0].get("HostPort") != "1433":
        raise ValueError("Require SQL Server bound only to 127.0.0.1:1433.")
    if not info.get("running"):
        raise ValueError("The local SQL container must already be running.")


def backup_file(manifest):
    backup = manifest["backup"]
    path = Path(backup["local_path"]).resolve()
    if not backup.get("downloaded") or not path.is_file():
        raise ValueError("Download the recorded Somee backup first.")
    data = path.read_bytes()
    if data[:4] != b"TAPE" or len(data) != backup.get("size_bytes"):
        raise ValueError("The backup header or size differs from the recorded file.")
    if hashlib.sha256(data).hexdigest() != backup.get("sha256"):
        raise ValueError("The backup SHA-256 differs from the recorded file.")
    return path


def run(command, *, env=None, stdin=None):
    try:
        result = subprocess.run(command, cwd=ROOT, env=env, stdin=stdin, capture_output=True,
                                text=stdin is None, timeout=180)
    except subprocess.TimeoutExpired as error:
        raise RuntimeError("Command exceeded 180 seconds; inspect the test database before retrying.") from error
    stdout = result.stdout.decode() if isinstance(result.stdout, bytes) else result.stdout
    stderr = result.stderr.decode() if isinstance(result.stderr, bytes) else result.stderr
    if result.returncode:
        raise RuntimeError((stderr or stdout or "Command failed").strip())
    return stdout.strip()


def sql(query, database="master", *, tabular=False):
    if database != "master":
        test_database(database)
    command = ["docker", "exec", CONTAINER, "bash", "-c",
        'SQLCMDPASSWORD="$MSSQL_SA_PASSWORD" exec /opt/mssql-tools18/bin/sqlcmd "$@"', "bash",
        "-S", "localhost", "-U", "sa", "-C", "-b", "-I", "-d", database]
    if tabular:
        # sqlcmd rejects -h with -y 0. Wide, trimmed rows keep FILELISTONLY parseable.
        command += ["-s", "|", "-h", "-1", "-W", "-w", "65535"]
    else:
        command += ["-y", "0"]
    return run(command + ["-Q", "SET NOCOUNT ON; " + query])


def moves_from_filelist(text, database):
    test_database(database)
    files = []
    for line in text.splitlines():
        if not line.strip():
            continue
        if re.fullmatch(r"\(\d+ rows? affected\)",line.strip()):
            continue
        fields = [part.strip() for part in line.split("|")]
        if len(fields) < 3 or fields[2] not in ("D", "L") or not fields[0]:
            raise ValueError("Unsupported backup file layout; inspect before restoring.")
        files.append((fields[0], fields[2]))
    if not files or not any(kind == "D" for _, kind in files) or not any(kind == "L" for _, kind in files):
        raise ValueError("Backup must contain data and log files.")
    return ",".join("MOVE " + sql_string(name) + " TO " + sql_string(
        f"/var/opt/mssql/data/{database}_{index}{'.mdf' if kind == 'D' else '.ldf'}")
        for index, (name, kind) in enumerate(files))


def preservation(before, after):
    if before != after:
        a = {row["table"]: row for row in before["tables"]}
        b = {row["table"]: row for row in after["tables"]}
        changed = sorted(name for name in a.keys() | b.keys() if a.get(name) != b.get(name))
        raise ValueError("Original data changed after migration: " + ", ".join(changed))


def java_classpath(build):
    artifact = build / "homestay-backend-1.0.0.jar"
    libs = build / "migration-libs"
    libs.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(artifact) as jar:
        for name in jar.namelist():
            if name.startswith("BOOT-INF/lib/") and name.endswith(".jar"):
                (libs / Path(name).name).write_bytes(jar.read(name))
    return os.pathsep.join(map(str, (build / "test-classes", build / "classes", libs / "*")))


def local_password():
    # Parse the dedicated local admin configuration as data. Never print or put it in argv.
    for raw in (ROOT / ".env.sqlserver.local").read_text().splitlines():
        if raw.strip().startswith("MSSQL_SA_PASSWORD="):
            value = raw.strip().split("=", 1)[1].strip()
            if len(value) > 1 and value[0] == value[-1] and value[0] in "\"'":
                value = value[1:-1]
            if value:
                return value
    raise ValueError("Local MSSQL_SA_PASSWORD is missing.")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--prepare-only", action="store_true", help="Validate the backup and print the scope; no Docker or SQL commands.")
    parser.add_argument("--keep-test-database", action="store_true", help="Keep the generated restore after the run for investigation.")
    parser.add_argument("--production-check-only", action="store_true", help="Restore a test copy and check the production account rule without rerunning migrations.")
    parser.add_argument("--demo-accounts", action="store_true", help="Check the explicit named-demo policy with the requested demo password, only on the disposable restore.")
    args = parser.parse_args()
    manifest = json.loads((EVIDENCE / "online-schema-before.json").read_text())
    backup = backup_file(manifest)
    name = test_database("HomestaySharedDemoTest_" + uuid4().hex[:12])
    if args.prepare_only:
        print(json.dumps({"backup": str(backup), "backup_sha256": manifest["backup"]["sha256"],
            "container": CONTAINER, "test_database": name, "migration_repetitions": 0 if args.production_check_only else 2,
            "operation": "production-account-preflight" if args.production_check_only else "migration-rehearsal",
            "account_policy": "named-demo" if args.demo_accounts else "strict-production",
            "production_connections": False, "sql_executed": False}, indent=2))
        return 0
    info = json.loads(run(["docker", "inspect", "--format",
        '{"image":{{json .Config.Image}},"bindings":{{json .HostConfig.PortBindings}},"running":{{.State.Running}}}', CONTAINER]))
    validate_container(info)
    runtime = project_environment(os.environ)
    work = OUTPUT / ("rehearsal-" + name.rsplit("_", 1)[1]);work.mkdir(parents=True)
    build = work / "build"
    build_log = work / "build.log"
    with build_log.open("w") as log:
        subprocess.run(["mvn", "-o", "-B", "-ntp", "-f", "backend/pom.xml",
                        "-Dhomestay.build.directory=" + str(build), "-DskipTests", "package"],
                       cwd=ROOT, env=runtime, stdout=log, stderr=subprocess.STDOUT, check=True)
    cp = java_classpath(build)
    password = local_password()
    runtime.update(DB_HOST="127.0.0.1", DB_PORT="1433", DB_NAME=name, DB_USER="sa", DB_PASSWORD=password,
                   DB_ENCRYPT="true", DB_TRUST_SERVER_CERTIFICATE="true", SPRING_PROFILES_ACTIVE="dev",
                   COOKIE_SECURE="false", HOMESTAY_DATABASE_MIGRATE_ON_STARTUP="false")
    # Do not silently inherit a demo exemption from the operator's environment.
    runtime.update(DEMO_ACCOUNTS_ENABLED="true" if args.demo_accounts else "false",
                   DEMO_ACCOUNT_PASSWORD="123456" if args.demo_accounts else "")
    container_backup = "/var/opt/mssql/data/SharedDemoBackup_" + name.rsplit("_", 1)[1] + ".bak"
    created = False
    restore_attempted = False
    report = {"test_database": name, "backup_sha256": manifest["backup"]["sha256"],
              "backup_verified": False, "restore_completed": False, "preservation_checks": [],
              "checkdb": False, "test_database_dropped": False, "status": "failed"}
    report["operation"] = "production-account-preflight" if args.production_check_only else "migration-rehearsal"
    report["production_accounts_checked"] = False
    report["account_policy"] = "named-demo" if args.demo_accounts else "strict-production"
    report["artifact_sha256"] = hashlib.sha256((build / "homestay-backend-1.0.0.jar").read_bytes()).hexdigest()
    report["migration_check_class_sha256"] = hashlib.sha256(
        (build / "test-classes/com/homestay/db/SharedDemoMigrationChecks.class").read_bytes()).hexdigest()
    try:
        with backup.open("rb") as source:
            run(["docker", "exec", "-i", "-u", "mssql", CONTAINER, "sh", "-c",
                 'umask 077; cat > "$1"', "sh", container_backup], stdin=source)
        sql("RESTORE VERIFYONLY FROM DISK=" + sql_string(container_backup) + ";")
        report["backup_verified"] = True
        moves = moves_from_filelist(sql("RESTORE FILELISTONLY FROM DISK=" + sql_string(container_backup) + ";", tabular=True), name)
        # Never REPLACE or overwrite an existing database, including a previous test run.
        sql("IF DB_ID(" + sql_string(name) + ") IS NOT NULL THROW 51000,'Test database already exists',1;")
        restore_attempted = True
        sql(f"RESTORE DATABASE [{name}] FROM DISK={sql_string(container_backup)} WITH {moves};")
        created = True;report["restore_completed"] = True
        before_path = work / "before.json"
        run(["java", "-cp", cp, CLASS, "snapshot", str(before_path)], env=runtime)
        before = json.loads(before_path.read_text())
        for number in (() if args.production_check_only else (1, 2)):
            migration_log = run(["java", "-cp", cp, CLASS, "migrate"], env=runtime)
            (work / f"migration-{number}.log").write_text(migration_log.replace(password, "[redacted]"))
            after_path = work / f"after-{number}.json"
            run(["java", "-cp", cp, CLASS, "snapshot", str(after_path), str(before_path)], env=runtime)
            preservation(before, json.loads(after_path.read_text()))
            report["preservation_checks"].append({"pass": number, "original_tables_unchanged": True})
        run(["java", "-cp", cp, CLASS, "production-accounts"], env=runtime)
        report["production_accounts_checked"] = True
        after_accounts = work / "after-account-check.json"
        run(["java", "-cp", cp, CLASS, "snapshot", str(after_accounts), str(before_path)], env=runtime)
        preservation(before, json.loads(after_accounts.read_text()))
        sql(f"DBCC CHECKDB([{name}]) WITH NO_INFOMSGS;", name)
        report["checkdb"] = True;report["status"] = "passed"
    except Exception as error:
        report["error"] = str(error).replace(password, "[redacted]")
        print(report["error"], file=sys.stderr)
    finally:
        if created and not args.keep_test_database:
            try:
                test_database(name)
                sql(f"ALTER DATABASE [{name}] SET SINGLE_USER WITH ROLLBACK IMMEDIATE; DROP DATABASE [{name}];")
                report["test_database_dropped"] = True
            except Exception as error:
                report["cleanup_error"] = str(error).replace(password, "[redacted]")
                if report["status"] == "passed":
                    report["status"] = "cleanup_failed"
        if restore_attempted and not created:
            report["partial_restore_may_remain"] = True
        try:
            run(["docker", "exec", "-u", "mssql", CONTAINER, "rm", "-f", "--", container_backup])
        except Exception:
            report["backup_copy_cleanup_failed"] = True
        (work / "result.json").write_text(json.dumps(report, indent=2) + "\n")
        print("Evidence:", work / "result.json")
    if report["status"] == "passed":
        print("PASS production account check and preserved restored data." if args.production_check_only else
              "PASS backup verification, restore, two migration runs, production accounts, data fingerprints and CHECKDB.")
        return 0
    return 1


if __name__ == "__main__":
    try:
        raise SystemExit(main())
    except (ValueError, OSError, KeyError, RuntimeError, subprocess.CalledProcessError) as error:
        print("Rehearsal stopped: " + str(error), file=sys.stderr)
        raise SystemExit(1)
