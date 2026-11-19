-- Add facts without inventing historical check-in/out times or repricing old bookings.
SET XACT_ABORT ON;
BEGIN TRANSACTION;
IF COL_LENGTH('dbo.Properties','night_checkin_time') IS NULL
    ALTER TABLE dbo.Properties ADD night_checkin_time TIME(0) NOT NULL DEFAULT '14:00',
        night_checkout_time TIME(0) NOT NULL DEFAULT '12:00',
        grace_minutes INT NOT NULL DEFAULT 30 CHECK(grace_minutes BETWEEN 0 AND 720),
        cleaning_minutes INT NOT NULL DEFAULT 30 CHECK(cleaning_minutes BETWEEN 0 AND 720);
IF COL_LENGTH('dbo.Bookings','scheduled_start_at') IS NULL
    ALTER TABLE dbo.Bookings ADD scheduled_start_at DATETIME2(0) NULL, scheduled_end_at DATETIME2(0) NULL,
        actual_checkin_at DATETIME2(0) NULL, actual_checkout_at DATETIME2(0) NULL,
        checked_in_by_user_id INT NULL, checked_out_by_user_id INT NULL,
        room_ready_at DATETIME2(0) NULL, pricing_policy_snapshot NVARCHAR(2000) NULL,
        extension_total DECIMAL(12,0) NOT NULL DEFAULT 0, stay_revision INT NOT NULL DEFAULT 0;
GO
IF NOT EXISTS(SELECT 1 FROM sys.check_constraints WHERE parent_object_id=OBJECT_ID('dbo.Bookings') AND name='CK_Bookings_StayTiming')
    ALTER TABLE dbo.Bookings WITH CHECK ADD CONSTRAINT CK_Bookings_StayTiming CHECK(
        ((scheduled_start_at IS NULL AND scheduled_end_at IS NULL)
         OR (scheduled_start_at IS NOT NULL AND scheduled_end_at IS NOT NULL AND scheduled_end_at>scheduled_start_at))
        AND (actual_checkout_at IS NULL OR actual_checkin_at IS NULL OR actual_checkout_at>=actual_checkin_at)
        AND extension_total>=0 AND stay_revision>=0
        AND (pricing_policy_snapshot IS NULL OR ISJSON(pricing_policy_snapshot)=1));
IF NOT EXISTS(SELECT 1 FROM sys.foreign_keys WHERE parent_object_id=OBJECT_ID('dbo.Bookings') AND name='FK_Bookings_CheckedInBy')
    ALTER TABLE dbo.Bookings ADD CONSTRAINT FK_Bookings_CheckedInBy FOREIGN KEY(checked_in_by_user_id) REFERENCES dbo.Users(user_id),
        CONSTRAINT FK_Bookings_CheckedOutBy FOREIGN KEY(checked_out_by_user_id) REFERENCES dbo.Users(user_id);
-- The old hourly fields are a known planned schedule, not evidence of actual arrival.
UPDATE dbo.Bookings SET scheduled_start_at=checkin_at,scheduled_end_at=checkout_at
WHERE billing_unit='Hour' AND scheduled_start_at IS NULL AND checkin_at IS NOT NULL AND checkout_at>checkin_at;
IF OBJECT_ID('dbo.BookingStayExtensions','U') IS NULL
    CREATE TABLE dbo.BookingStayExtensions(
        extension_id INT IDENTITY PRIMARY KEY,
        booking_id INT NOT NULL REFERENCES dbo.Bookings(booking_id),
        revision INT NOT NULL, previous_end_at DATETIME2(0) NOT NULL, new_end_at DATETIME2(0) NOT NULL,
        amount DECIMAL(12,0) NOT NULL CHECK(amount>=0),
        accepted_at DATETIME2(0) NOT NULL, accepted_by_user_id INT NULL REFERENCES dbo.Users(user_id),
        CONSTRAINT UQ_BookingStayExtensions_Revision UNIQUE(booking_id,revision),
        CONSTRAINT CK_BookingStayExtensions_Times CHECK(new_end_at>previous_end_at)
    );
IF NOT EXISTS(SELECT 1 FROM sys.indexes WHERE object_id=OBJECT_ID('dbo.Bookings') AND name='IX_Bookings_Room_Timing')
    CREATE INDEX IX_Bookings_Room_Timing ON dbo.Bookings(room_id,status,scheduled_start_at,scheduled_end_at)
        INCLUDE(room_ready_at,actual_checkout_at);
COMMIT;
