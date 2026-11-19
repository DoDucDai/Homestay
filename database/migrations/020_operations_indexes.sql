SET XACT_ABORT ON;
BEGIN TRANSACTION;
IF NOT EXISTS(SELECT 1 FROM sys.indexes WHERE object_id=OBJECT_ID('dbo.PaymentIntents') AND name='IX_PaymentIntents_CreatorTime')
    CREATE INDEX IX_PaymentIntents_CreatorTime ON dbo.PaymentIntents(creator_user_id,created_at_utc) INCLUDE(booking_id,status);
IF NOT EXISTS(SELECT 1 FROM sys.indexes WHERE object_id=OBJECT_ID('dbo.BookingChangeRequests') AND name='IX_BookingChangeRequests_CreatorTime')
    CREATE INDEX IX_BookingChangeRequests_CreatorTime ON dbo.BookingChangeRequests(creator_user_id,created_at_utc);
IF NOT EXISTS(SELECT 1 FROM sys.indexes WHERE object_id=OBJECT_ID('dbo.Bookings') AND name='IX_Bookings_OperationsStatus')
    CREATE INDEX IX_Bookings_OperationsStatus ON dbo.Bookings(status,scheduled_start_at,booking_id) INCLUDE(room_id,scheduled_end_at,actual_checkin_at,booker_user_id);
IF OBJECT_ID('dbo.PaymentReconciliations','U') IS NULL
    CREATE TABLE dbo.PaymentReconciliations (
        review_id INT IDENTITY PRIMARY KEY,
        booking_id INT NOT NULL REFERENCES dbo.Bookings(booking_id),
        actor_user_id INT NOT NULL REFERENCES dbo.Users(user_id),
        reason NVARCHAR(500) NOT NULL,
        reviewed_count INT NOT NULL,
        created_at_utc DATETIME2(0) NOT NULL
    );
COMMIT;
