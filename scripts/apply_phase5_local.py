#!/usr/bin/env python3
"""Apply migration 013 to HomestayDB local after regression checks and verified SQL backup.
Never connects to Somee. Existing business tables are hashed before and after.
"""
from pathlib import Path
from datetime import datetime
import hashlib,json,shutil,subprocess,sys
root=Path(__file__).resolve().parents[1];out=root/'backend/target/phase5'
sys.path.insert(0,str(root/'scripts'))
import ubuntu
env=ubuntu.local_environment()
assert (env['DB_HOST'],env['DB_PORT'],env['DB_NAME'])==('127.0.0.1','1433','HomestayDB'),'Local database required'
jar=out/'build/homestay-backend-1.0.0.jar';results=json.loads((out/'results.json').read_text())
assert len(results)==10 and all(x['exit']==0 for x in results),'All ten suites must pass'
compose=['docker','compose','-f','compose.sqlserver.yaml']
sqlcmd=compose+['exec','-T','sqlserver','bash','-c','SQLCMDPASSWORD="$MSSQL_SA_PASSWORD" exec /opt/mssql-tools18/bin/sqlcmd "$@"','bash','-S','localhost','-U','sa','-C','-b','-d','HomestayDB']
def run(command):
    return subprocess.run(command,cwd=root,env=env,capture_output=True,text=True,check=True).stdout
tables={'Users':'user_id','Properties':'property_id','Rooms':'room_id','Services':'service_id','Customers':'customer_id','Bookings':'booking_id','Booking_Services':'id','Payments':'payment_id'}
def snapshot():
    result={}
    for table,key in tables.items():
        columns="STRING_AGG(CAST(QUOTENAME(name) AS nvarchar(max)),',') WITHIN GROUP(ORDER BY column_id)"
        sql=f"SET NOCOUNT ON; DECLARE @columns nvarchar(max)=(SELECT {columns} FROM sys.columns WHERE object_id=OBJECT_ID('dbo.{table}')); DECLARE @query nvarchar(max)=N'DECLARE @data nvarchar(max)=(SELECT '+@columns+N' FROM dbo.[{table}] ORDER BY [{key}] FOR JSON PATH,INCLUDE_NULL_VALUES); SELECT COUNT_BIG(*) AS rows,CONVERT(varchar(64),HASHBYTES(''SHA2_256'',@data),2) AS sha256 FROM dbo.[{table}] FOR JSON PATH,WITHOUT_ARRAY_WRAPPER'; EXEC sp_executesql @query;"
        result[table]=json.loads(run(sqlcmd+['-h','-1','-W','-Q',sql]).strip())
    return result
before=snapshot();stamp=datetime.now().strftime('%Y%m%d-%H%M%S')
name='HomestayDB-before-phase5-'+stamp+'.bak';backup=root/'database/backups'/name
print(run(sqlcmd+['-Q',f"BACKUP DATABASE [HomestayDB] TO DISK=N'/var/opt/mssql/data/{name}' WITH COPY_ONLY,COMPRESSION,CHECKSUM; RESTORE VERIFYONLY FROM DISK=N'/var/opt/mssql/data/{name}' WITH CHECKSUM;"]),end='')
run(compose+['cp','sqlserver:/var/opt/mssql/data/'+name,str(backup)]);backup.chmod(0o600)
print(run(['java','-Dloader.main=com.homestay.db.GuestQuoteMigration','-cp',str(jar),'org.springframework.boot.loader.launch.PropertiesLauncher']),end='')
after=snapshot();assert before==after,'Existing business data changed'
print(run(sqlcmd+['-Q',"DBCC CHECKDB(N'HomestayDB') WITH NO_INFOMSGS; SELECT COUNT(*) AS guest_quotes FROM dbo.GuestQuotes;"]),end='')
if ubuntu.JAR.exists():shutil.copy2(ubuntu.JAR,out/'previous-live.jar')
pending=ubuntu.JAR.with_suffix('.jar.phase5-pending');shutil.copy2(jar,pending);pending.replace(ubuntu.JAR)
report={'database':'HomestayDB','migration':'013_guest_quotes','jdk':env['JAVA_HOME'],'backup':str(backup.relative_to(root)),
        'before':before,'after':after,'releaseSha256':hashlib.sha256(jar.read_bytes()).hexdigest()}
(out/'local-migration.json').write_text(json.dumps(report,indent=2)+'\n')
print('Phase 5 applied locally; existing business values and row counts preserved.')
