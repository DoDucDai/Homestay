SET XACT_ABORT ON;
BEGIN TRANSACTION;
IF OBJECT_ID('dbo.BookingReminders', 'U') IS NULL
BEGIN
    CREATE TABLE dbo.BookingReminders (
        booking_id INT NOT NULL REFERENCES dbo.Bookings(booking_id),
        kind VARCHAR(8) NOT NULL CHECK (kind IN ('Arrival', 'Checkout')),
        scheduled_at DATETIME2(0) NOT NULL,
        created_at_utc DATETIME2(0) NOT NULL,
        email_state VARCHAR(10) NOT NULL CHECK (email_state IN ('Skipped', 'Pending', 'Sending', 'Sent', 'Failed')),
        PRIMARY KEY (booking_id, kind, scheduled_at)
    );
    CREATE INDEX IX_BookingReminders_PendingEmail ON dbo.BookingReminders(created_at_utc, booking_id) INCLUDE(kind,scheduled_at) WHERE email_state='Pending';
END;
COMMIT TRANSACTION;
