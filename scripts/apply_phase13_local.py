#!/usr/bin/env python3
"""Apply operations/payment schema only to local HomestayDB after regression and verified backup."""
from datetime import datetime
import hashlib
import json
from pathlib import Path
import shutil
import subprocess
import sys

import ubuntu

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "backend/target/phase13"


def main():
    env = ubuntu.local_environment()
    if (env["DB_HOST"], env["DB_PORT"], env["DB_NAME"]) != ("127.0.0.1", "1433", "HomestayDB"):
        raise ValueError("Only 127.0.0.1:1433/HomestayDB is allowed")
    jar = OUT / "build/homestay-backend-1.0.0.jar"
    report = OUT / "results.json"
    expected = {"frontend", "mochi", "security-http", "customer-accounts-http",
                "booking-ownership-http", "hourly-prices", "nightly-prices", "stay-timing-sql",
                "public-room-search-http", "guest-quotes-http", "guest-confirmations-http", "guest-services-http", "payment-ledger-http", "booking-lifecycle-http"}
    results = json.loads(report.read_text())
    if {row["suite"] for row in results} != expected or any(row["exit"] for row in results):
        raise ValueError("All fourteen phase 13 regression suites must pass")
    sources = [p for directory in ("backend/src/main", "frontend", "database/migrations")
               for p in (ROOT / directory).rglob("*") if p.is_file()]
    sources.append(ROOT / "backend/pom.xml")
    tests = [p for p in (ROOT / "backend/src/test").rglob("*") if p.is_file()]
    # Test-only edits need a later test report, not a newer runtime JAR: Maven
    # deliberately keeps the same artifact when only test sources changed.
    if (jar.stat().st_mtime > report.stat().st_mtime
            or any(p.stat().st_mtime > jar.stat().st_mtime for p in sources)
            or any(p.stat().st_mtime > report.stat().st_mtime for p in tests)):
        raise ValueError("Source/build changed since the regression run; run phase 13 tests again")
    compose = ["docker", "compose", "-f", "compose.sqlserver.yaml"]
    sqlcmd = compose + ["exec", "-T", "sqlserver", "bash", "-c",
                       'SQLCMDPASSWORD="$MSSQL_SA_PASSWORD" exec /opt/mssql-tools18/bin/sqlcmd "$@"',
                       "bash", "-S", "localhost", "-U", "sa", "-C", "-b", "-d", "HomestayDB"]

    def run(command, command_env=None):
        result = subprocess.run(command, cwd=ROOT, env=command_env or env, capture_output=True, text=True)
        def redacted(value):
            for secret in {env.get("DB_PASSWORD"), (command_env or env).get("DB_PASSWORD")}:
                if secret:
                    value = value.replace(secret, "[redacted]")
            return value
        if result.returncode:
            raise RuntimeError(redacted(result.stdout + result.stderr))
        return redacted(result.stdout)

    # Freeze the column projection before ALTER TABLE so new posting or verification fields
    # does not hide a change to any historical value. Include every existing dbo table.
    metadata = json.loads(run(sqlcmd + ["-y", "0", "-Q", """
        SET NOCOUNT ON;
        SELECT (SELECT t.name AS [table],c.name AS [column]
        FROM sys.tables t JOIN sys.schemas s ON s.schema_id=t.schema_id
        JOIN sys.columns c ON c.object_id=t.object_id
        WHERE s.name='dbo' ORDER BY t.name,c.column_id FOR JSON PATH) AS metadata;
        """]).strip())
    columns = {}
    for row in metadata:
        columns.setdefault(row["table"], []).append(row["column"])

    def identifier(value):
        return "[" + value.replace("]", "]]") + "]"

    def snapshot(database="HomestayDB"):
        result = {}
        for table, fields in columns.items():
            # JSON object per row gives a stable order even for tables without a PK.
            sql = f"""SET NOCOUNT ON;
                DECLARE @data nvarchar(max)=(SELECT j.row_json FROM dbo.{identifier(table)} source
                CROSS APPLY (SELECT (SELECT {','.join('source.'+identifier(field) for field in fields)}
                FOR JSON PATH,WITHOUT_ARRAY_WRAPPER,INCLUDE_NULL_VALUES) AS row_json) j
                ORDER BY j.row_json COLLATE Latin1_General_100_BIN2 FOR JSON PATH);
                SELECT COUNT_BIG(*) AS rows,CONVERT(varchar(64),HASHBYTES('SHA2_256',@data),2) AS sha256
                FROM dbo.{identifier(table)} FOR JSON PATH,WITHOUT_ARRAY_WRAPPER;"""
            result[table] = json.loads(run(sqlcmd[:-1] + [database] + ["-h", "-1", "-W", "-Q", sql]).strip())
        return result

    before = snapshot()
    name = "HomestayDB-before-desk-posting-" + datetime.now().strftime("%Y%m%d-%H%M%S") + ".bak"
    backup = ROOT / "database/backups" / name
    backup.parent.mkdir(parents=True, exist_ok=True)
    print(run(sqlcmd + ["-Q", f"""BACKUP DATABASE [HomestayDB] TO DISK=N'/var/opt/mssql/data/{name}'
        WITH COPY_ONLY,COMPRESSION,CHECKSUM;
        RESTORE VERIFYONLY FROM DISK=N'/var/opt/mssql/data/{name}' WITH CHECKSUM;"""]), end="")
    run(compose + ["cp", "sqlserver:/var/opt/mssql/data/" + name, str(backup)])
    backup.chmod(0o600)
    # Restore the actual backup to a separate database, verify data, then test
    # migrations twice on that copy before touching the user's local database.
    import uuid
    restore_db="HomestayRestoreTest_"+uuid.uuid4().hex
    files=json.loads(run(sqlcmd+["-y","0","-Q","SET NOCOUNT ON; SELECT name,type FROM sys.database_files ORDER BY file_id FOR JSON PATH;"]).strip())
    def literal(value):
        return "N'"+value.replace("'","''")+"'"
    moves=[]
    for index,entry in enumerate(files):
        moves.append("MOVE "+literal(entry["name"])+" TO "+literal("/var/opt/mssql/data/"+restore_db+"_"+str(index)+(".ldf" if entry["type"]==1 else ".mdf")))
    restored=False
    try:
        run(sqlcmd+["-Q","RESTORE DATABASE ["+restore_db+"] FROM DISK="+literal("/var/opt/mssql/data/"+name)+" WITH "+",".join(moves)+",CHECKSUM;"])
        restored=True
        if snapshot(restore_db)!=before:
            raise ValueError("Restored backup differs from historical data")
        sa_values=dict(line.split("=",1) for line in (ROOT/".env.sqlserver.local").read_text().splitlines() if line.strip() and not line.lstrip().startswith("#") and "=" in line)
        clone_env=dict(env,DB_NAME=restore_db,DB_USER="sa",DB_PASSWORD=sa_values["MSSQL_SA_PASSWORD"])
        command=["java","-Dloader.main=com.homestay.db.OperationsReleaseMigration","-cp",str(jar),"org.springframework.boot.loader.launch.PropertiesLauncher"]
        for _ in range(2):
            run(command,clone_env)
        if snapshot(restore_db)!=before:
            raise ValueError("Migration on restored database changed old business rows")
        run(sqlcmd+["-Q","DBCC CHECKDB(["+restore_db+"]) WITH NO_INFOMSGS;"])
        print("Backup restored; repeated migrations on the copy preserve all historical data.")
    finally:
        if restored:
            run(sqlcmd+["-Q","ALTER DATABASE ["+restore_db+"] SET SINGLE_USER WITH ROLLBACK IMMEDIATE; DROP DATABASE ["+restore_db+"];"])
    print(run(["java", "-Dloader.main=com.homestay.db.OperationsReleaseMigration", "-cp", str(jar),
               "org.springframework.boot.loader.launch.PropertiesLauncher"]), end="")
    after = snapshot()
    if before != after:
        raise ValueError("Historical data differs after migration; live JAR was not replaced")
    print(run(sqlcmd + ["-Q", "DBCC CHECKDB(N'HomestayDB') WITH NO_INFOMSGS;"]), end="")
    if ubuntu.JAR.exists():
        shutil.copy2(ubuntu.JAR, OUT / "previous-live.jar")
    pending = ubuntu.JAR.with_suffix(".jar.phase13-pending")
    shutil.copy2(jar, pending)
    pending.replace(ubuntu.JAR)
    (OUT / "local-migration.json").write_text(json.dumps({
        "database": "HomestayDB", "migration": "016-023_desk_and_posting",
        "backup": str(backup.relative_to(ROOT)), "before": before, "after": after,
        "releaseSha256": hashlib.sha256(jar.read_bytes()).hexdigest(),
        "guestBookingEnabledByDefault": False, "restoreAndMigrationDrill": "passed",
    }, indent=2) + "\n")
    print("Phase 13 applied locally; historical data preserved and live JAR updated.")


if __name__ == "__main__":
    main()
