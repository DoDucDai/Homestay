#!/usr/bin/env python3
"""Rehearse migration 024 on a restored local SQL Server backup."""
import argparse
import json
from pathlib import Path
import re
import subprocess
from uuid import uuid4

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / 'backend/target/booking-plan'
MIGRATION = ROOT / 'database/migrations/024_booking_no_shows.sql'
COMPOSE = ['docker', 'compose', '-f', 'compose.sqlserver.yaml', 'exec', '-T', 'sqlserver']


def sql(query, database='master'):
    command = COMPOSE + [
        'bash', '-c', 'SQLCMDPASSWORD="$MSSQL_SA_PASSWORD" exec /opt/mssql-tools18/bin/sqlcmd "$@"',
        'bash', '-S', 'localhost', '-U', 'sa', '-C', '-b', '-I', '-y', '0', '-d', database, '-Q', 'SET NOCOUNT ON; ' + query,
    ]
    result = subprocess.run(command, cwd=ROOT, text=True, capture_output=True)
    if result.returncode:
        raise RuntimeError(result.stderr.strip() or result.stdout.strip())
    return result.stdout.strip()


def quoted(value):
    return "N'" + value.replace("'", "''") + "'"


def file_moves(backup, name):
    result = sql('RESTORE FILELISTONLY FROM DISK=' + quoted(backup) + ' WITH CHECKSUM;')
    files = [(match[1].strip(), match[2]) for line in result.splitlines()
             if (match := re.match(r'^\s*(\S+)\s+/\S+\s+([DL])\s+', line))]
    assert files and all(kind in {'D', 'L'} for _, kind in files), 'Missing backup logical files'
    return ','.join(
        'MOVE ' + quoted(logical) + ' TO ' + quoted(f"/var/opt/mssql/data/{name}_{index}{'.mdf' if kind == 'D' else '.ldf'}")
        for index, (logical, kind) in enumerate(files)
    )


def snapshot(database):
    result = {}
    tables = {'Bookings':'booking_id', 'Payments':'payment_id', 'PaymentEntries':'entry_id',
              'GuestBookingReservations':'booking_id', 'BookingCancellationTerms':'booking_id'}
    for table, key in tables.items():
        result[table] = json.loads(sql(f"""
            DECLARE @rows nvarchar(max)=(SELECT * FROM dbo.{table} ORDER BY {key} FOR JSON PATH, INCLUDE_NULL_VALUES);
            SELECT COUNT_BIG(*) AS rows,CONVERT(varchar(64),HASHBYTES('SHA2_256',@rows),2) AS sha256
            FROM dbo.{table} FOR JSON PATH, WITHOUT_ARRAY_WRAPPER;
        """, database))
    return result


def seed_documents(database):
    sql("""
        INSERT dbo.Customers(full_name,cccd,phone,document_type)
            VALUES(N'Migration fixture','DEMO024','0900000024','PASSPORT');
        DECLARE @customer int=SCOPE_IDENTITY(), @room int=(SELECT MIN(room_id) FROM dbo.Rooms);
        INSERT dbo.Bookings(customer_id,room_id,checkin_date,checkout_date,status,price_per_night)
            VALUES(@customer,@room,'2026-01-10','2026-01-11','CheckedOut',300000),
                  (@customer,@room,'2026-01-14','2026-01-15','Confirmed',300000),
                  (@customer,@room,'2026-01-16','2026-01-17','Cancelled',400000);
        DECLARE @booking int=(SELECT MIN(booking_id) FROM dbo.Bookings WHERE customer_id=@customer);
        INSERT dbo.Payments(booking_id,room_total,service_total,grand_total,invoice_snapshot)
            VALUES(@booking,300000,50000,350000,N'{"kind":"Statement","grandTotal":350000,"documentNumber":"DEMO-024"}');
        INSERT dbo.PaymentEntries(booking_id,kind,amount,method,reason,created_at_utc,document_snapshot)
            VALUES(@booking,'Receipt',350000,'Cash',N'Migration fixture','2026-01-11T05:00:00',
                N'{"kind":"Receipt","amount":350000,"documentNumber":"DEMO-RECEIPT-024"}');
    """, database)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--backup', required=True, help='Name of an existing HomestayDB .bak inside the SQL Server container')
    parser.add_argument('--seed-fixture', action='store_true', help='Add simulated bookings and documents after restoring an empty backup')
    args = parser.parse_args()
    if not re.fullmatch(r'HomestayDB-[A-Za-z0-9-]+\.bak', args.backup):
        parser.error('Use the filename of an existing HomestayDB backup')
    backup = '/var/opt/mssql/data/' + args.backup
    name = 'HomestayPlanMigrationTest_' + uuid4().hex
    sql('RESTORE VERIFYONLY FROM DISK=' + quoted(backup) + ' WITH CHECKSUM;')
    moves = file_moves(backup, name)
    sql(f'RESTORE DATABASE [{name}] FROM DISK={quoted(backup)} WITH {moves},CHECKSUM;')
    try:
        assert sql("SELECT IIF(OBJECT_ID('dbo.BookingNoShows') IS NULL,1,0);", name) == '1', 'Backup is already migrated'
        original = snapshot(name)
        if args.seed_fixture and not original['Bookings']['rows']:
            seed_documents(name)
        before = snapshot(name)
        assert before['Bookings']['rows'] and before['Payments']['rows'], 'Backup needs old bookings and issued statements'
        for _ in range(2):
            sql(MIGRATION.read_text(), name)
        assert sql('SELECT COUNT(*) FROM dbo.BookingNoShows;', name) == '0'
        assert snapshot(name) == before, 'Migration changed historical contents'
        sql(f'DBCC CHECKDB([{name}]) WITH NO_INFOMSGS;', name)
    finally:
        sql(f'ALTER DATABASE [{name}] SET SINGLE_USER WITH ROLLBACK IMMEDIATE; DROP DATABASE [{name}];')
    OUT.mkdir(parents=True,exist_ok=True)
    evidence = {'backup': args.backup, 'migration': MIGRATION.name, 'repetitions': 2, 'preserved': before,
                'originalBookingCount': original['Bookings']['rows'], 'usedSyntheticDocuments': before != original,
                'checkdb': 'passed', 'disposableDatabaseDropped': True}
    (OUT / 'migration.json').write_text(json.dumps(evidence, indent=2) + '\n')
    print(json.dumps(evidence))


if __name__ == '__main__':
    main()
