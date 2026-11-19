#!/usr/bin/env python3
"""Read-only smoke check of the deployed local release."""
import hashlib,json,time,urllib.request,urllib.error
from pathlib import Path
ROOT=Path(__file__).resolve().parents[1]
BASE='http://127.0.0.1:8080'
checks=[]
for path,expected in [('/api/health',200),('/pages/landing.html',200),('/api/public/rooms',200),('/api/guest/bookings',401),('/api/operations',401),('/api/documents/entries/1',401)]:
    started=time.monotonic()
    try:
        response=urllib.request.urlopen(BASE+path,timeout=10);status=response.status;body=response.read()
    except urllib.error.HTTPError as error:
        status=error.code;body=error.read()
    assert status==expected,(path,status)
    if path=='/api/health':assert json.loads(body)['status']=='ready'
    checks.append({'path':path,'status':status,'milliseconds':round((time.monotonic()-started)*1000,2)})
for asset in ('checkin.js','front-desk.js','checkout.js','operations-page.js','cashflow.js'):
    with urllib.request.urlopen(BASE+'/js/'+asset,timeout=10) as response:
        assert response.read()==(ROOT/'frontend/js'/asset).read_bytes(), 'Runtime serves a different '+asset
migration_file=ROOT/'backend/target/phase13/local-migration.json'
migration=json.loads(migration_file.read_text())
audit_release=ROOT/'backend/target/phase13/audit-ui-release.json'
expected=json.loads(audit_release.read_text())['sha256'] if audit_release.exists() and audit_release.stat().st_mtime>migration_file.stat().st_mtime else migration['releaseSha256']
assert hashlib.sha256((ROOT/'backend/target/homestay-backend-1.0.0.jar').read_bytes()).hexdigest()==expected
result={'local':True,'readOnly':True,'releaseMatchesTestedArtifact':True,'verifiedRuntimeAssets':5,'checks':checks}
(ROOT/'backend/target/phase13/local-smoke.json').write_text(json.dumps(result,indent=2)+'\n')
print(json.dumps(result))
