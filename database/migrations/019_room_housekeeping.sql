SET XACT_ABORT ON;
BEGIN TRANSACTION;
IF OBJECT_ID('dbo.RoomHousekeeping','U') IS NULL
    CREATE TABLE dbo.RoomHousekeeping (
        room_id INT PRIMARY KEY REFERENCES dbo.Rooms(room_id),
        status VARCHAR(12) NOT NULL CHECK(status IN ('Ready','Dirty','Cleaning','Unknown')),
        revision INT NOT NULL,
        updated_by INT NULL REFERENCES dbo.Users(user_id),
        updated_at_utc DATETIME2(0) NOT NULL
    );
IF OBJECT_ID('dbo.RoomHousekeepingEvents','U') IS NULL
BEGIN
    CREATE TABLE dbo.RoomHousekeepingEvents (
        event_id INT IDENTITY PRIMARY KEY,
        room_id INT NOT NULL REFERENCES dbo.Rooms(room_id),
        booking_id INT NULL REFERENCES dbo.Bookings(booking_id),
        actor_user_id INT NULL REFERENCES dbo.Users(user_id),
        previous_status VARCHAR(12) NOT NULL,
        next_status VARCHAR(12) NOT NULL,
        reason NVARCHAR(500) NOT NULL,
        created_at_utc DATETIME2(0) NOT NULL
    );
    CREATE INDEX IX_RoomHousekeepingEvents_Room ON dbo.RoomHousekeepingEvents(room_id,event_id);
END;
COMMIT;
