#!/usr/bin/env python3
"""Build, check SQL Server, and run Java + Mochi on Ubuntu without PowerShell."""
import argparse
import importlib.util
import os
from pathlib import Path
import re
import shutil
import signal
import socket
import subprocess
import sys
import threading
from java_runtime import project_environment

ROOT = Path(__file__).resolve().parents[1]
JAR = ROOT / "backend/target/homestay-backend-1.0.0.jar"


def local_environment():
    # Parse values as data; never execute .env as shell code.
    result = {}
    path = ROOT / ".env"
    if path.is_file():
        for raw in path.read_text(encoding="utf-8-sig").splitlines():
            line = raw.strip()
            if not line or line.startswith("#"):
                continue
            match = re.fullmatch(r"([A-Za-z_][A-Za-z_0-9]*)\s*=(.*)", line)
            if not match:
                raise ValueError("Invalid .env line; expected NAME=value.")
            value = match[2].strip()
            if len(value) >= 2 and value[0] in "\"'" and value[-1] == value[0]:
                value = value[1:-1]
            result[match[1]] = value
    result.update(os.environ)
    result.setdefault("SERVER_PORT", "8080")
    result.setdefault("SERVER_ADDRESS", "127.0.0.1")
    result.setdefault("SPRING_PROFILES_ACTIVE", "dev")
    result.setdefault("COOKIE_SECURE", "false")
    result.setdefault("APP_PUBLIC_URL", "http://localhost:" + result["SERVER_PORT"])
    result.setdefault("HOMESTAY_BACKEND_URL", "http://127.0.0.1:" + result["SERVER_PORT"])
    result.setdefault("AI_RAG_DB_PATH", str(ROOT / "ai-rag/data/assistant.sqlite3"))
    # Full startup migrations stay off by default for the local database.
    result.setdefault("HOMESTAY_DATABASE_MIGRATE_ON_STARTUP", "false")
    return project_environment(result)


def build(env):
    subprocess.run(["mvn", "-B", "-ntp", "-f", str(ROOT / "backend/pom.xml"),
                    "-DskipTests", "package"], cwd=ROOT, env=env, check=True)


def require_database(env):
    missing = [name for name in ("DB_HOST", "DB_PORT", "DB_NAME", "DB_USER", "DB_PASSWORD")
               if not env.get(name)]
    if missing:
        raise ValueError("Fill .env first. Missing: " + ", ".join(missing))


def check_database(env):
    # Run only the existing JDBC connection probe, without Spring or migrations.
    return subprocess.run(["java", "-Dloader.main=com.homestay.db.DBConnection", "-cp", str(JAR),
                           "org.springframework.boot.loader.launch.PropertiesLauncher"],
                          cwd=ROOT, env=env).returncode


def start(env):
    port = int(env["SERVER_PORT"])
    if not 1 <= port <= 65535 or port == 8091:
        raise ValueError("SERVER_PORT must be 1..65535 and different from Mochi port 8091.")
    for candidate in (port, 8091):
        with socket.socket() as probe:
            if probe.connect_ex(("127.0.0.1", candidate)) == 0:
                raise ValueError(f"Port {candidate} is already in use; stop the existing service first.")
    profiles = {profile.strip() for profile in env["SPRING_PROFILES_ACTIVE"].split(",")}
    if ("dev" in profiles and "prod" not in profiles
            and env["DB_HOST"] in {"127.0.0.1", "localhost", "::1"}
            and env["DB_NAME"] == "HomestayDB"
            and env["HOMESTAY_DATABASE_MIGRATE_ON_STARTUP"].lower() == "false"):
        # Apply the additive desk migrations to the existing local schema.
        subprocess.run(["java", "-Dloader.main=com.homestay.db.BookingDeskMigration", "-cp", str(JAR),
                        "org.springframework.boot.loader.launch.PropertiesLauncher"],
                       cwd=ROOT, env=env, check=True)
    os.environ.update(env)
    # Reuse the deployment importer; changes are confined to local Mochi SQLite.
    spec = importlib.util.spec_from_file_location("homestay_local_seed", ROOT / "docker/start.py")
    seeder = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(seeder)
    seeder.seed_knowledge()
    stopping = threading.Event()
    for number in (signal.SIGINT, signal.SIGTERM):
        signal.signal(number, lambda *_: stopping.set())
    children = []
    try:
        children.append(subprocess.Popen([sys.executable, str(ROOT / "ai-rag/app/server.py")],
                                          cwd=ROOT, env=env, start_new_session=True))
        children.append(subprocess.Popen(["java", "-jar", str(JAR)], cwd=ROOT,
                                          env=env, start_new_session=True))
        print(f"Homestay: http://localhost:{port} | Mochi: 127.0.0.1:8091 | Ctrl+C to stop both.", flush=True)
        while not stopping.wait(0.5):
            if any(child.poll() is not None for child in children):
                print("A service stopped; stopping the other service.", file=sys.stderr)
                return 1
        return 0
    finally:
        for child in children:
            if child.poll() is None:
                child.terminate()
        for child in children:
            try:
                child.wait(timeout=10)
            except subprocess.TimeoutExpired:
                child.kill()
                child.wait()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("action", choices=("doctor", "build", "check-db", "start", "dev", "demo"), nargs="?", default="start")
    parser.add_argument("--no-build", action="store_true", help="Reuse the existing JAR for start/check-db.")
    parser.add_argument("--port", type=int, default=8080, help="Local port for demo mode only.")
    parser.add_argument("--tls-cert", help="Optional trusted localhost certificate for demo mode.")
    parser.add_argument("--tls-key", help="Private key matching --tls-cert.")
    args = parser.parse_args()
    if args.action == "demo":
        from demo_proxy import run
        return run(args.port, args.tls_cert, args.tls_key)
    if args.port != 8080 or args.tls_cert or args.tls_key:
        parser.error("--port, --tls-cert and --tls-key apply only to demo mode.")
    tools = ("java", "javac", "mvn", "python3", "node")
    missing = [tool for tool in tools if not shutil.which(tool)]
    if args.action == "doctor":
        for tool in tools:
            print(tool + ": " + (shutil.which(tool) or "MISSING"))
        print(".env: " + ("present" if (ROOT / ".env").is_file() else "missing"))
        return int(bool(missing))
    if missing:
        raise ValueError("Install required tools: " + ", ".join(missing))
    env = local_environment()
    if args.action == "build":
        build(env)
        return 0
    require_database(env)
    if args.action == "dev":
        from ubuntu_dev import develop
        return develop(env)
    if not args.no_build or not JAR.is_file():
        build(env)
    return check_database(env) if args.action == "check-db" else start(env)


if __name__ == "__main__":
    try:
        sys.exit(main())
    except (ValueError, OSError, subprocess.CalledProcessError) as error:
        print("Ubuntu startup failed: " + str(error), file=sys.stderr)
        sys.exit(1)
