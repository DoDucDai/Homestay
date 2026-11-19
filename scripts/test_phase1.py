#!/usr/bin/env python3
"""Phase 1 regression checks against disposable databases on local SQL Server."""
import argparse
import json
import os
from pathlib import Path
import subprocess
import sys
import time
import zipfile
import hashlib
from java_runtime import project_environment

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "backend/target/phase1"


def main(extra_suites=(), output_directory=OUT):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--sql-env", type=Path, required=True,
                        help="Local Docker env file containing MSSQL_SA_PASSWORD (never use the app .env)")
    parser.add_argument("--port", type=int, default=11433)
    parser.add_argument("--skip-build", action="store_true")
    parser.add_argument("--online", action="store_true", help="Allow Maven to download missing dependencies.")
    parser.add_argument("--suite",action="append",help="Run only the named suite (repeatable); retain other recorded results.")
    args = parser.parse_args()
    # VS Code may compile target/classes with its bundled JDK. Keep CLI Java 25
    # output isolated, so editing a source file cannot replace classes mid-test.
    build_directory=output_directory / "build"
    if args.sql_env.resolve() == (ROOT / ".env").resolve():
        parser.error("Use a dedicated local SQL Server test configuration, not the application .env")
    if not 1 <= args.port <= 65535:
        parser.error("Invalid SQL Server port")
    values = dict(line.split("=", 1) for line in args.sql_env.read_text().splitlines()
                  if line.strip() and not line.lstrip().startswith("#") and "=" in line)
    password = values.get("MSSQL_SA_PASSWORD")
    if not password:
        parser.error("Test env file must contain MSSQL_SA_PASSWORD")
    runtime_environment=project_environment(os.environ)
    if not args.skip_build:
        subprocess.run(
            ["mvn"]+([] if args.online else ["-o"])+["-B", "-ntp", "-f", "backend/pom.xml",
             "-Dhomestay.build.directory="+str(build_directory), "-DskipTests", "package"],cwd=ROOT,env=runtime_environment,check=True)
    output_directory.mkdir(parents=True, exist_ok=True)
    # Reuse the packaged runtime libraries; no platform-specific Maven classpath needed.
    artifact=build_directory / "homestay-backend-1.0.0.jar"
    libraries=output_directory / "lib" / hashlib.sha256(artifact.read_bytes()).hexdigest()[:16]
    with zipfile.ZipFile(artifact) as jar:
        for member in jar.namelist():
            if member.startswith("BOOT-INF/lib/") and member.endswith(".jar"):
                target = libraries / Path(member).name
                target.parent.mkdir(exist_ok=True,parents=True)
                target.write_bytes(jar.read(member))
    cp = os.pathsep.join(str(p) for p in (build_directory / "test-classes",
                                        build_directory / "classes", libraries / "*"))
    env = runtime_environment.copy()
    # Account tests toggle these settings themselves. Host demo settings must not
    # override their system properties or change deterministic email assertions.
    for key in ("EMAIL_VERIFICATION_ENABLED", "APP_PUBLIC_URL"):
        env.pop(key, None)
    env.update(DB_HOST="127.0.0.1", DB_PORT=str(args.port), DB_NAME="master", DB_USER="sa",
               DB_PASSWORD=password, DB_ENCRYPT="true", DB_TRUST_SERVER_CERTIFICATE="true",
               SPRING_PROFILES_ACTIVE="dev", COOKIE_SECURE="false", JAVA_TOOL_OPTIONS="-Xmx384m",
               HOMESTAY_DATABASE_MIGRATE_ON_STARTUP="true",
               AUTH_TOKEN_SECRET="phase1-disposable-test-secret-at-least-32-characters")
    results = []
    suites = [
        ("frontend", [sys.executable, "-c", """
from pathlib import Path
import subprocess
for test in sorted(Path('backend/src/test/js').glob('*.test.cjs')):
    subprocess.run(['node',str(test)],check=True)
"""], ROOT),
        ("mochi", [sys.executable, "-m", "unittest", "discover", "-s", "ai-rag/tests", "-v"], ROOT),
        ("security-http", ["java", "-cp", cp, "com.homestay.security.SecurityHttpSqlServerIT"], ROOT / "backend"),
        ("customer-accounts-http", ["java", "-cp", cp, "com.homestay.security.CustomerAccountsHttpSqlServerIT"], ROOT / "backend"),
    ]
    suites.extend((name, ["java", "-cp", cp, class_name], ROOT / "backend")
                  for name, class_name in extra_suites)
    if args.suite:
        unknown=set(args.suite)-{name for name,_,_ in suites}
        if unknown: parser.error("Unknown suite: "+", ".join(sorted(unknown)))
        suites=[suite for suite in suites if suite[0] in args.suite]
    for name, command, cwd in suites:
        started = time.monotonic()
        try:
            run = subprocess.run(command, cwd=cwd, env=env, capture_output=True, text=True, timeout=360)
            log, code = run.stdout + run.stderr, run.returncode
        except subprocess.TimeoutExpired:
            log, code = "Timed out after 360 seconds", 124
        # Secrets are never written to console or reports, including failure traces.
        log = log.replace(password, "[redacted]")
        (output_directory / (name + ".log")).write_text(log)
        result = {"suite": name, "exit": code, "seconds": round(time.monotonic() - started, 2)}
        results.append(result)
        print(json.dumps(result), flush=True)
        if code:
            print(log[-6000:], flush=True)
    report=output_directory / "results.json"
    if args.suite and report.exists():
        merged={row['suite']:row for row in json.loads(report.read_text())}
        merged.update({row['suite']:row for row in results})
        report.write_text(json.dumps(list(merged.values()),indent=2))
    else:
        report.write_text(json.dumps(results, indent=2))
    return int(any(result["exit"] for result in results))


if __name__ == "__main__":
    sys.exit(main())
