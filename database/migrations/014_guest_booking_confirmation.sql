-- Guest contact is captured before verified on-arrival identity. Never infer a Customer.
SET XACT_ABORT ON;
BEGIN TRANSACTION;
IF COL_LENGTH('dbo.Bookings','hold_expires_at') IS NULL
    ALTER TABLE dbo.Bookings ADD hold_expires_at DATETIME2(0) NULL;
ALTER TABLE dbo.Bookings ALTER COLUMN customer_id INT NULL;
IF OBJECT_ID('dbo.GuestBookingReservations','U') IS NULL
BEGIN
    CREATE TABLE dbo.GuestBookingReservations (
        booking_id INT NOT NULL PRIMARY KEY REFERENCES dbo.Bookings(booking_id),
        quote_id VARCHAR(36) NOT NULL UNIQUE REFERENCES dbo.GuestQuotes(quote_id),
        creator_user_id INT NOT NULL REFERENCES dbo.Users(user_id),
        idempotency_key VARCHAR(64) NOT NULL,
        request_hash CHAR(64) NOT NULL,
        reference VARCHAR(32) NOT NULL UNIQUE,
        quote_version INT NOT NULL CHECK(quote_version>0),
        accepted_at_utc DATETIME2(0) NOT NULL,
        accepted_snapshot NVARCHAR(MAX) NOT NULL CHECK(ISJSON(accepted_snapshot)=1),
        contact_snapshot NVARCHAR(4000) NOT NULL CHECK(ISJSON(contact_snapshot)=1),
        amount_due DECIMAL(12,0) NOT NULL CHECK(amount_due>=0),
        CONSTRAINT UQ_GuestBookingReservations_Idempotency UNIQUE(creator_user_id,idempotency_key)
    );
    CREATE INDEX IX_Bookings_ExpiringHolds ON dbo.Bookings(hold_expires_at,room_id) WHERE status=N'PendingPayment';
END;
COMMIT;
