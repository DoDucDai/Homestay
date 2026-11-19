#!/usr/bin/env python3
"""Run actual backend against a disposable local browser-test DB. Stop with backend/target/phase13/ui/stop."""
import argparse
import fcntl
import signal
import hashlib
import os
from pathlib import Path
import subprocess
import zipfile
from java_runtime import project_environment
ROOT=Path(__file__).resolve().parents[1]
OUT=ROOT/'backend/target/phase13'
parser=argparse.ArgumentParser(description="Run a local, disposable Homestay database and web server for 45 minutes.")
parser.add_argument('--demo',action='store_true',help='Internship demo with five rooms on port 18082')
parser.add_argument('--skip-build',action='store_true',help='Reuse the most recent phase13 build')
args=parser.parse_args()
ui=OUT/('demo' if args.demo else 'ui')
ui.mkdir(parents=True,exist_ok=True)
lock=(ui/'preview.lock').open('a')
try:
    fcntl.flock(lock,fcntl.LOCK_EX|fcntl.LOCK_NB)
except BlockingIOError:
    parser.exit(1,'Đang có một phiên chạy. Dừng phiên đó trước khi tạo lại.\n')
if args.demo and not args.skip_build:
    subprocess.run(['mvn','-o','-B','-ntp','-f','backend/pom.xml','-Dhomestay.build.directory='+str(OUT/'build'),'-DskipTests','package'],cwd=ROOT,env=project_environment(os.environ),check=True)
values=dict(line.split('=',1) for line in (ROOT/'.env.sqlserver.local').read_text().splitlines() if line.strip() and not line.lstrip().startswith('#') and '=' in line)
jar=OUT/'build/homestay-backend-1.0.0.jar'
lib=OUT/'ui-lib'/hashlib.sha256(jar.read_bytes()).hexdigest()[:16]
with zipfile.ZipFile(jar) as archive:
    for name in archive.namelist():
        if name.startswith('BOOT-INF/lib/') and name.endswith('.jar'):
            lib.mkdir(parents=True,exist_ok=True)
            (lib/Path(name).name).write_bytes(archive.read(name))
env=project_environment(os.environ)
env.update(DB_HOST='127.0.0.1',DB_PORT='1433',DB_NAME='master',DB_USER='sa',DB_PASSWORD=values['MSSQL_SA_PASSWORD'],DB_ENCRYPT='true',DB_TRUST_SERVER_CERTIFICATE='true',SPRING_PROFILES_ACTIVE='dev',COOKIE_SECURE='false',HOMESTAY_DATABASE_MIGRATE_ON_STARTUP='true',AUTH_TOKEN_SECRET='disposable-browser-test-auth-secret-0123456789')
for name in ('ready','stop'):(ui/name).unlink(missing_ok=True)
cp=os.pathsep.join(map(str,[OUT/'build/test-classes',OUT/'build/classes',lib/'*']))
def stop(*_):
    (ui/'stop').touch()
signal.signal(signal.SIGINT,stop)
signal.signal(signal.SIGTERM,stop)
process=subprocess.Popen(['java','-Xmx384m','-cp',cp,'com.homestay.controller.BookingLifecycleHttpSqlServerIT','--demo' if args.demo else '--browser'],cwd=ROOT/'backend',env=env,start_new_session=True)
try:
    raise SystemExit(process.wait())
finally:
    (ui/'ready').unlink(missing_ok=True)
