SET XACT_ABORT ON;
BEGIN TRANSACTION;
IF OBJECT_ID('dbo.Vouchers','U') IS NULL
BEGIN
    CREATE TABLE dbo.Vouchers (
        voucher_id INT IDENTITY PRIMARY KEY,
        code VARCHAR(32) NOT NULL UNIQUE,
        property_id INT NULL REFERENCES dbo.Properties(property_id),
        discount_type VARCHAR(10) NOT NULL,
        discount_value DECIMAL(12,0) NOT NULL CHECK (discount_value>0),
        max_discount DECIMAL(12,0) NULL,
        min_room_total DECIMAL(12,0) NOT NULL CHECK (min_room_total>=0),
        starts_at DATETIME2(0) NOT NULL,
        ends_at DATETIME2(0) NOT NULL,
        total_limit INT NOT NULL CHECK (total_limit>0),
        account_limit INT NOT NULL,
        enabled BIT NOT NULL DEFAULT 1,
        revision INT NOT NULL DEFAULT 1,
        CHECK (starts_at<ends_at),
        CHECK (account_limit BETWEEN 1 AND total_limit),
        CHECK ((discount_type='Fixed' AND max_discount IS NULL) OR
               (discount_type='Percent' AND discount_value<=100 AND max_discount IS NOT NULL AND max_discount>0))
    );
END;
IF OBJECT_ID('dbo.VoucherRedemptions','U') IS NULL
BEGIN
    CREATE TABLE dbo.VoucherRedemptions (
        booking_id INT PRIMARY KEY REFERENCES dbo.Bookings(booking_id),
        voucher_id INT NOT NULL REFERENCES dbo.Vouchers(voucher_id),
        user_id INT NOT NULL REFERENCES dbo.Users(user_id),
        discount_amount DECIMAL(12,0) NOT NULL CHECK (discount_amount>0),
        state VARCHAR(10) NOT NULL CHECK (state IN ('Held','Used','Released')),
        held_at DATETIME2(0) NOT NULL,
        hold_until DATETIME2(0) NOT NULL,
        resolved_at DATETIME2(0) NULL,
        CHECK (hold_until>held_at),
        CHECK ((state='Held' AND resolved_at IS NULL) OR (state<>'Held' AND resolved_at IS NOT NULL))
    );
    CREATE INDEX IX_VoucherRedemptions_Quota ON dbo.VoucherRedemptions(voucher_id,state,user_id) INCLUDE(hold_until);
END;
COMMIT TRANSACTION;
