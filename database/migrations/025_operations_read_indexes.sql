SET XACT_ABORT ON;
BEGIN TRANSACTION;

IF NOT EXISTS(SELECT 1 FROM sys.indexes WHERE object_id=OBJECT_ID('dbo.Bookings') AND name='IX_Bookings_RoomReady')
    CREATE INDEX IX_Bookings_RoomReady ON dbo.Bookings(room_id,room_ready_at DESC) INCLUDE(actual_checkout_at)
        WHERE status='CheckedOut' AND room_ready_at IS NOT NULL;
IF NOT EXISTS(SELECT 1 FROM sys.indexes WHERE object_id=OBJECT_ID('dbo.Bookings') AND name='IX_Bookings_CreatedAt')
    CREATE INDEX IX_Bookings_CreatedAt ON dbo.Bookings(created_at) INCLUDE(room_id);
IF NOT EXISTS(SELECT 1 FROM sys.indexes WHERE object_id=OBJECT_ID('dbo.Payments') AND name='IX_Payments_PaidAt')
    CREATE INDEX IX_Payments_PaidAt ON dbo.Payments(paid_at) INCLUDE(booking_id,grand_total)
        WHERE payment_status=N'Đã thanh toán';

COMMIT;
