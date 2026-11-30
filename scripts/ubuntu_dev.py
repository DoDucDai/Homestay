"""Local-only development supervisor; no database migrations or new dependencies."""
import fcntl
import importlib.util
import os
from pathlib import Path
import shlex
import signal
import socket
import subprocess
import sys
import threading
import time
import zipfile

ROOT = Path(__file__).resolve().parents[1]
WORK = ROOT / "backend/target/dev"
BUILD = WORK / "build"


def development_environment(source):
    env = dict(source)
    if env.get("DB_HOST") not in {"localhost", "127.0.0.1"} or env.get("DB_PORT") != "1433":
        raise ValueError("dev requires local SQL Server on port 1433; remote databases are refused.")
    env.update(SPRING_PROFILES_ACTIVE="dev", SERVER_ADDRESS="127.0.0.1",
               HOMESTAY_DATABASE_MIGRATE_ON_STARTUP="false", COOKIE_SECURE="false",
               APP_PUBLIC_URL="http://localhost:" + env["SERVER_PORT"],
               HOMESTAY_BACKEND_URL="http://127.0.0.1:" + env["SERVER_PORT"],
               FRONTEND_DIRECTORY=str(ROOT / "frontend"),
               SPRING_WEB_RESOURCES_CACHE_PERIOD="0",
               SPRING_WEB_RESOURCES_CHAIN_CACHE="false")
    env.setdefault("MAVEN_OPTS", "-Xmx512m")
    return env


def check_ports(env):
    port = int(env["SERVER_PORT"])
    if not 1 <= port <= 65535 or port == 8091:
        raise ValueError("SERVER_PORT must be 1..65535 and different from 8091.")
    for candidate in (port, 8091):
        with socket.socket() as probe:
            if probe.connect_ex(("127.0.0.1", candidate)) == 0:
                raise ValueError(f"Port {candidate} is in use; stop the existing app first. No process was stopped.")


def snapshot(paths):
    result = {}
    for base in paths:
        for path in ([base] if base.is_file() else base.rglob("*")):
            if not path.is_file() or "__pycache__" in path.parts or path.suffix == ".pyc":
                continue
            try:
                stat = path.stat()
                result[str(path)] = (stat.st_mtime_ns, stat.st_size)
            except FileNotFoundError:
                pass  # Editors may atomically replace a file while scanning.
    return result


def stop_process(child):
    if child is None:
        return
    # Also reap descendants, including javac/Maven, rather than leaving an orphan.
    try:
        os.killpg(child.pid, signal.SIGTERM)
    except ProcessLookupError:
        pass
    try:
        child.wait(timeout=10)
    except subprocess.TimeoutExpired:
        os.killpg(child.pid, signal.SIGKILL)
        child.wait()


def run_command(command, env, stopping):
    child = subprocess.Popen(command, cwd=ROOT, env=env, start_new_session=True)
    try:
        while child.poll() is None:
            if stopping.wait(0.2):
                return False
        return child.returncode == 0
    finally:
        stop_process(child)


def compile_backend(env, stopping, package=False, clean=False):
    started = time.monotonic()
    command = ["mvn", "-B", "-ntp", "-f", str(ROOT / "backend/pom.xml"),
               "-Dhomestay.build.directory=" + str(BUILD), "-Dmaven.test.skip=true"]
    if clean:
        command.append("clean")
    command.append("package" if package else "compile")
    ok = run_command(command, env, stopping)
    print(f"DEV {'build OK' if ok else 'build FAILED'} ({time.monotonic() - started:.1f}s)", flush=True)
    return ok


def runtime_classpath():
    artifact = BUILD / "homestay-backend-1.0.0.jar"
    # Unique directory per dependency bundle prevents old dependency versions being used.
    import hashlib
    with zipfile.ZipFile(artifact) as jar:
        members = sorted((info for info in jar.infolist()
                          if info.filename.startswith("BOOT-INF/lib/") and info.filename.endswith(".jar")),
                         key=lambda info: info.filename)
        signature = repr([(info.filename, info.CRC, info.file_size) for info in members]).encode()
        libraries = WORK / "lib" / hashlib.sha256(signature).hexdigest()[:16]
        libraries.mkdir(parents=True, exist_ok=True)
        for member in members:
            target = libraries / Path(member.filename).name
            if not target.is_file() or target.stat().st_size != member.file_size:
                target.write_bytes(jar.read(member))
    return os.pathsep.join((str(BUILD / "classes"), str(libraries / "*")))


def start_java(env, classpath):
    options = shlex.split(env.get("HOMESTAY_JAVA_OPTS", "-Xms64m -Xmx512m"))
    return subprocess.Popen(["java", *options, "-cp", classpath,
                             "com.homestay.HomestayApplication",
                             "--spring.profiles.active=dev",
                             "--homestay.database.migrate-on-startup=false",
                             "--server.address=127.0.0.1"],
                            cwd=ROOT, env=env, start_new_session=True)


def start_mochi(env):
    return subprocess.Popen([sys.executable, str(ROOT / "ai-rag/app/server.py")],
                            cwd=ROOT, env=env, start_new_session=True)


def seed_new_knowledge(env):
    # Existing local SQLite is never re-imported by DEV startup/restarts.
    if Path(env["AI_RAG_DB_PATH"]).exists():
        return
    os.environ.update(env)
    spec = importlib.util.spec_from_file_location("dev_knowledge", ROOT / "docker/start.py")
    seeder = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(seeder)
    seeder.seed_knowledge()


def supervise(env, stopping):
    java_paths = [ROOT / "backend/src/main", ROOT / "database/migrations", ROOT / "backend/pom.xml"]
    python_paths = [ROOT / "ai-rag/app"]
    before_java, before_python = snapshot(java_paths), snapshot(python_paths)
    if not compile_backend(env, stopping, package=True, clean=True):
        return 1
    if stopping.is_set():
        return 0
    classpath = runtime_classpath()
    seed_new_knowledge(env)
    java = mochi = None
    needs_package = False
    try:
        mochi, java = start_mochi(env), start_java(env, classpath)
        print(f"DEV http://localhost:{env['SERVER_PORT']} | HTML/CSS/JS: refresh | Java/Python: auto restart", flush=True)
        print("No SQL migrations. Ctrl+C stops this app; SQL Server and its volume are kept.", flush=True)
        while not stopping.wait(0.75):
            current_java, current_python = snapshot(java_paths), snapshot(python_paths)
            if current_java != before_java or current_python != before_python:
                # Wait for a quiet interval to combine a burst of editor saves.
                if stopping.wait(0.75):
                    break
                stable_java, stable_python = snapshot(java_paths), snapshot(python_paths)
                if (current_java, current_python) != (stable_java, stable_python):
                    continue
                if current_java != before_java:
                    print("Java/resources changed: compiling, then restarting backend...", flush=True)
                    stop_process(java)
                    java = None
                    pom_changed = current_java.get(str(ROOT / "backend/pom.xml")) != before_java.get(str(ROOT / "backend/pom.xml"))
                    needs_package = needs_package or pom_changed
                    removed = bool(before_java.keys() - current_java.keys())
                    before_java = current_java
                    if compile_backend(env, stopping, package=needs_package, clean=removed):
                        if needs_package:
                            classpath = runtime_classpath()
                            needs_package = False
                        if not stopping.is_set():
                            java = start_java(env, classpath)
                    elif not stopping.is_set():
                        print("Fix the compile error and save again; backend stays stopped until the build succeeds.", flush=True)
                if current_python != before_python and not stopping.is_set():
                    before_python = current_python
                    stop_process(mochi)
                    mochi = start_mochi(env)
            if mochi is not None and mochi.poll() is not None:
                print("Mochi stopped unexpectedly; stopping DEV.", file=sys.stderr)
                return 1
            if java is not None and java.poll() is not None:
                print("Backend stopped unexpectedly; stopping DEV. Check startup errors above.", file=sys.stderr)
                return 1
        return 0
    finally:
        stop_process(java)
        stop_process(mochi)


def develop(source):
    env = development_environment(source)
    WORK.mkdir(parents=True, exist_ok=True)
    with (WORK / "supervisor.lock").open("w") as lock:
        try:
            fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except BlockingIOError:
            raise ValueError("Another DEV supervisor is already running.") from None
        check_ports(env)  # Refuse to interfere with an existing app, before any Docker action.
        stopping = threading.Event()
        previous = {}
        for number in (signal.SIGINT, signal.SIGTERM):
            previous[number] = signal.signal(number, lambda *_: stopping.set())
        try:
            print("Starting existing local SQL Server (no recreate/reset/migration)...", flush=True)
            if not run_command(["docker", "compose", "-f", "compose.sqlserver.yaml", "up", "-d",
                                "--no-recreate", "--wait", "--wait-timeout", "120", "sqlserver"], env, stopping):
                return 1
            return supervise(env, stopping)
        finally:
            for number, handler in previous.items():
                signal.signal(number, handler)
