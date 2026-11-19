SET XACT_ABORT ON;
BEGIN TRANSACTION;
IF COL_LENGTH('dbo.RoomHousekeeping','ready_after_at') IS NULL
    ALTER TABLE dbo.RoomHousekeeping ADD ready_after_at DATETIME2(0) NULL;
IF COL_LENGTH('dbo.BookingStayExtensions','reason') IS NULL
    ALTER TABLE dbo.BookingStayExtensions ADD reason NVARCHAR(500) NULL;
IF EXISTS(SELECT 1 FROM sys.columns WHERE object_id=OBJECT_ID('dbo.BookingGuestState') AND name='latest_change_id' AND is_nullable=0)
    ALTER TABLE dbo.BookingGuestState ALTER COLUMN latest_change_id INT NULL;
IF OBJECT_ID('dbo.BookingStayEvents','U') IS NULL
BEGIN
    CREATE TABLE dbo.BookingStayEvents (
        event_id INT IDENTITY PRIMARY KEY,
        booking_id INT NOT NULL REFERENCES dbo.Bookings(booking_id),
        revision INT NOT NULL,
        kind VARCHAR(20) NOT NULL CHECK(kind IN ('EarlyCheckin','RoomMove')),
        old_room_id INT NOT NULL REFERENCES dbo.Rooms(room_id),
        new_room_id INT NOT NULL REFERENCES dbo.Rooms(room_id),
        actor_user_id INT NOT NULL REFERENCES dbo.Users(user_id),
        reason NVARCHAR(500) NOT NULL,
        snapshot NVARCHAR(MAX) NOT NULL CHECK(ISJSON(snapshot)=1),
        created_at_utc DATETIME2(0) NOT NULL,
        CONSTRAINT UQ_BookingStayEvents_Revision UNIQUE(booking_id,revision)
    );
END;
COMMIT;
