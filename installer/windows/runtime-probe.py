"""Installed as a file to avoid Windows PowerShell 5.1 native -c quoting."""
import json
import sqlite3
import ssl
import sys

if sys.version_info < (3, 11):
    raise SystemExit('Python 3.11 or newer is required')
with sqlite3.connect(':memory:') as connection:
    assert connection.execute('SELECT 1').fetchone()[0] == 1
ssl.create_default_context()
print(json.dumps({'status': 'ready', 'python': sys.version.split()[0],
                  'sqlite': sqlite3.sqlite_version, 'ssl': ssl.OPENSSL_VERSION}))
