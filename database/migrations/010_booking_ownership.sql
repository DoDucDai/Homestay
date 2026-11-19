-- Người đặt là tài khoản; customer_id tiếp tục chỉ người lưu trú.
-- Booking cũ để NULL: không suy đoán sở hữu từ tên, điện thoại hay email.
SET XACT_ABORT ON;
BEGIN TRANSACTION;
IF COL_LENGTH('dbo.Bookings','booker_user_id') IS NULL
    ALTER TABLE dbo.Bookings ADD booker_user_id INT NULL;
GO
IF NOT EXISTS(SELECT 1 FROM sys.foreign_keys WHERE parent_object_id=OBJECT_ID('dbo.Bookings') AND name='FK_Bookings_Booker')
    ALTER TABLE dbo.Bookings WITH CHECK ADD CONSTRAINT FK_Bookings_Booker
        FOREIGN KEY(booker_user_id) REFERENCES dbo.Users(user_id);
IF NOT EXISTS(SELECT 1 FROM sys.indexes WHERE object_id=OBJECT_ID('dbo.Bookings') AND name='IX_Bookings_Booker')
    CREATE INDEX IX_Bookings_Booker ON dbo.Bookings(booker_user_id,booking_id DESC)
        INCLUDE(status,room_id,created_at) WHERE booker_user_id IS NOT NULL;
COMMIT;
