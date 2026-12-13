#!/usr/bin/env python3
"""Run Homestay regressions offline or with disposable local SQL Server databases."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import subprocess
import sys
import time
import zipfile

from java_runtime import project_environment

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "backend/target/phase13"

OFFLINE_JAVA_SUITES = (
    ("account-policy", "com.homestay.security.AccountPolicyChecks"),
    ("account-startup", "com.homestay.security.AccountStartupPolicyChecks"),
    ("database-readiness", "com.homestay.controller.DatabaseReadinessChecks"),
    ("alternatives", "com.homestay.controller.GuestRoomAlternativesChecks"),
    ("expansion", "com.homestay.controller.HomestayExpansionChecks"),
    ("hourly-prices", "com.homestay.controller.HourlyPricingChecks"),
    ("room-images", "com.homestay.controller.RoomImageChecks"),
    ("room-interactions", "com.homestay.controller.RoomInteractionChecks"),
    ("vouchers", "com.homestay.controller.VoucherChecks"),
    ("arrival-performance", "com.homestay.controller.ArrivalPerformanceChecks"),
    ("stay-upgrade", "com.homestay.controller.StayUpgradeChecks"),
    ("nightly-prices", "com.homestay.controller.NightlyPricingChecks"),
)

SQL_JAVA_SUITES = (
    ("security-http", "com.homestay.security.SecurityHttpSqlServerIT"),
    ("customer-accounts-http", "com.homestay.security.CustomerAccountsHttpSqlServerIT"),
    ("booking-ownership-http", "com.homestay.security.BookingOwnershipHttpSqlServerIT"),
    ("stay-timing-sql", "com.homestay.controller.StayTimingSqlServerIT"),
    ("public-room-search-http", "com.homestay.controller.GuestRoomSearchHttpSqlServerIT"),
    ("guest-quotes-http", "com.homestay.controller.GuestQuoteHttpSqlServerIT"),
    ("guest-confirmations-http", "com.homestay.controller.GuestConfirmationHttpSqlServerIT"),
    ("guest-services-http", "com.homestay.controller.GuestServicesHttpSqlServerIT"),
    ("payment-ledger-http", "com.homestay.controller.PaymentLedgerHttpSqlServerIT"),
    ("booking-lifecycle-http", "com.homestay.controller.BookingLifecycleHttpSqlServerIT"),
)


def parse_arguments():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--sql-env", type=Path,
                        help="Local Docker env file containing MSSQL_SA_PASSWORD (never use the app .env)")
    parser.add_argument("--offline", action="store_true",
                        help="Run only standalone Java, frontend and in-memory Mochi tests, without SQL or sockets.")
    parser.add_argument("--port", type=int, default=11433)
    parser.add_argument("--skip-build", action="store_true")
    parser.add_argument("--reuse-build", type=Path, metavar="DIR",
                        help="Use an existing Maven build for both modes without recompiling it.")
    parser.add_argument("--online", action="store_true", help="Allow Maven to download missing dependencies.")
    parser.add_argument("--suite", action="append", help="Run only the named suite (repeatable).")

    args = parser.parse_args()
    output_directory = OUT
    if args.offline:
        if args.online or args.sql_env:
            parser.error("--offline cannot be combined with --online or --sql-env")
        output_directory = output_directory / "offline"
    elif not args.sql_env:
        parser.error("--sql-env is required for integration tests")
    # VS Code may compile target/classes with its bundled JDK. Keep CLI Java 25
    # output isolated, so editing a source file cannot replace classes mid-test.
    build_directory = args.reuse_build.resolve() if args.reuse_build else output_directory / "build"
    if args.reuse_build:
        if args.online:
            parser.error("--reuse-build cannot be combined with --online")
        if not all((build_directory / name).is_dir() for name in ("classes", "test-classes")):
            parser.error("--reuse-build requires classes and test-classes from the same Maven package")
        args.skip_build = True
    if args.sql_env and args.sql_env.resolve() == (ROOT / ".env").resolve():
        parser.error("Use a dedicated local SQL Server test configuration, not the application .env")
    if not 1 <= args.port <= 65535:
        parser.error("Invalid SQL Server port")
    values = dict(line.split("=", 1) for line in args.sql_env.read_text().splitlines()
                  if line.strip() and not line.lstrip().startswith("#") and "=" in line) if args.sql_env else {}
    password = values.get("MSSQL_SA_PASSWORD")
    if not args.offline and not password:
        parser.error("Test env file must contain MSSQL_SA_PASSWORD")
    java_suites = OFFLINE_JAVA_SUITES if args.offline else OFFLINE_JAVA_SUITES + SQL_JAVA_SUITES
    available = {"frontend", "mochi"} | {name for name, _ in java_suites}
    unknown = set(args.suite or ()) - available
    if unknown:
        parser.error("Unknown suite: " + ", ".join(sorted(unknown)))
    return args, output_directory, build_directory, password, java_suites


def prepare_build(args, output_directory, build_directory, runtime_environment):
    if not args.skip_build:
        command = ["mvn"]
        if not args.online:
            command.append("-o")
        command.extend([
            "-B", "-ntp", "-f", "backend/pom.xml",
            f"-Dhomestay.build.directory={build_directory}", "-DskipTests", "package",
        ])
        subprocess.run(command, cwd=ROOT, env=runtime_environment, check=True)
    output_directory.mkdir(parents=True, exist_ok=True)
    # Reuse the packaged runtime libraries; no platform-specific Maven classpath needed.
    artifact = build_directory / "homestay-backend-1.0.0.jar"
    build_hash = hashlib.sha256(artifact.read_bytes()).hexdigest()
    libraries = output_directory / "lib" / build_hash[:16]
    with zipfile.ZipFile(artifact) as jar:
        for member in jar.namelist():
            if member.startswith("BOOT-INF/lib/") and member.endswith(".jar"):
                target = libraries / Path(member).name
                target.parent.mkdir(exist_ok=True, parents=True)
                target.write_bytes(jar.read(member))
    cp = os.pathsep.join(str(p) for p in (build_directory / "test-classes",
                                        build_directory / "classes", libraries / "*"))
    return cp, build_hash


def test_environment(args, runtime_environment, password):
    env = runtime_environment.copy()
    # Account tests toggle these settings themselves. Host demo settings must not
    # override their system properties or change deterministic email assertions.
    for key in ("EMAIL_VERIFICATION_ENABLED", "APP_PUBLIC_URL"):
        env.pop(key, None)
    env["JAVA_TOOL_OPTIONS"] = "-Xmx384m -Djava.awt.headless=true"
    env["HOMESTAY_TEST_IN_MEMORY"] = "1" if args.offline else "0"
    if not args.offline:
        env.update(DB_HOST="127.0.0.1", DB_PORT=str(args.port), DB_NAME="master", DB_USER="sa",
                   DB_PASSWORD=password, DB_ENCRYPT="true", DB_TRUST_SERVER_CERTIFICATE="true",
                   SPRING_PROFILES_ACTIVE="dev", COOKIE_SECURE="false",
                   HOMESTAY_DATABASE_MIGRATE_ON_STARTUP="true", HOMESTAY_UPGRADE_ENABLED="true",
                   AUTH_TOKEN_SECRET="phase1-disposable-test-secret-at-least-32-characters")
    return env


def suite_commands(java_suites, classpath):
    frontend_tests = sorted((ROOT / "backend/src/test/js").glob("*.test.cjs"))
    if not frontend_tests:
        raise FileNotFoundError("Missing frontend tests in backend/src/test/js")
    suites = [
        ("frontend", ["node", "--test", "--test-concurrency=2", *map(str, frontend_tests)], ROOT),
        ("mochi", [sys.executable, "-m", "unittest", "discover", "-s", "ai-rag/tests", "-v"], ROOT),
    ]
    for name, class_name in java_suites:
        suites.append((name, ["java", "-cp", classpath, class_name], ROOT / "backend"))
    return suites


def main():
    args, output_directory, build_directory, password, java_suites = parse_arguments()
    runtime = project_environment(os.environ)
    classpath, build_hash = prepare_build(args, output_directory, build_directory, runtime)
    env = test_environment(args, runtime, password)
    if args.offline:
        print("Offline checks only. No HTTP server, SQL Server or migration runs.", flush=True)
    suites = suite_commands(java_suites, classpath)
    if args.suite:
        suites = [suite for suite in suites if suite[0] in args.suite]
    results = []
    log_directory = output_directory / "selected" if args.suite else output_directory
    log_directory.mkdir(exist_ok=True)
    for name, command, cwd in suites:
        started = time.monotonic()
        try:
            run = subprocess.run(command, cwd=cwd, env=env, capture_output=True, text=True, timeout=360)
            log, code = run.stdout + run.stderr, run.returncode
        except subprocess.TimeoutExpired:
            log, code = "Timed out after 360 seconds", 124
        # Secrets are never written to console or reports, including failure traces.
        if password:
            log = log.replace(password, "[redacted]")
        (log_directory / (name + ".log")).write_text(log)
        result = {"suite": name, "exit": code, "seconds": round(time.monotonic() - started, 2),
                  "mode": "offline" if args.offline else "integration", "jarSha256": build_hash}
        results.append(result)
        print(json.dumps({k: v for k, v in result.items() if k != "jarSha256"}), flush=True)
        if code:
            print(log[-6000:], flush=True)
    # A partial rerun must never make a previous build's results look current.
    report = output_directory / ("selected-results.json" if args.suite else "results.json")
    report.write_text(json.dumps(results, indent=2))
    return int(any(result["exit"] for result in results))


if __name__ == "__main__":
    sys.exit(main())
