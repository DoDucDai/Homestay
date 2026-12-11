SET XACT_ABORT ON;
BEGIN TRANSACTION;
IF OBJECT_ID('dbo.RoomAvailabilityWatches', 'U') IS NULL
BEGIN
    CREATE TABLE dbo.RoomAvailabilityWatches (
        watch_id INT IDENTITY PRIMARY KEY,
        owner_user_id INT NOT NULL REFERENCES dbo.Users(user_id),
        filters_json NVARCHAR(1200) NOT NULL,
        filter_hash CHAR(64) NOT NULL,
        state VARCHAR(10) NOT NULL CHECK (state IN ('Watching', 'Notified', 'Cancelled', 'Expired')),
        created_at_utc DATETIME2(0) NOT NULL,
        expires_at_utc DATETIME2(0) NOT NULL,
        next_check_at_utc DATETIME2(0) NOT NULL
    );
    CREATE UNIQUE INDEX UX_RoomAvailabilityWatches_Active ON dbo.RoomAvailabilityWatches(owner_user_id, filter_hash) WHERE state = 'Watching';
    CREATE INDEX IX_RoomAvailabilityWatches_Owner ON dbo.RoomAvailabilityWatches(owner_user_id, watch_id DESC);
    CREATE INDEX IX_RoomAvailabilityWatches_Due ON dbo.RoomAvailabilityWatches(next_check_at_utc, watch_id) WHERE state = 'Watching';
    CREATE INDEX IX_RoomAvailabilityWatches_Expiry ON dbo.RoomAvailabilityWatches(expires_at_utc, watch_id) WHERE state = 'Watching';
END;
IF OBJECT_ID('dbo.RoomAvailabilityNotices', 'U') IS NULL
BEGIN
    CREATE TABLE dbo.RoomAvailabilityNotices (
        watch_id INT PRIMARY KEY REFERENCES dbo.RoomAvailabilityWatches(watch_id),
        created_at_utc DATETIME2(0) NOT NULL,
        read_at_utc DATETIME2(0) NULL
    );
END;
COMMIT TRANSACTION;
