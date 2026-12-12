SET XACT_ABORT ON;
BEGIN TRANSACTION;
IF OBJECT_ID('dbo.ArrivalCodes','U') IS NULL
BEGIN
    CREATE TABLE dbo.ArrivalCodes (
        booking_id INT PRIMARY KEY REFERENCES dbo.Bookings(booking_id) ON DELETE CASCADE,
        token_hash CHAR(64) NOT NULL UNIQUE,
        room_id INT NOT NULL,
        property_id INT NOT NULL,
        owner_id INT NOT NULL,
        stay_revision INT NOT NULL,
        expires_at_utc DATETIME2(0) NOT NULL
    );
END;
COMMIT TRANSACTION;
