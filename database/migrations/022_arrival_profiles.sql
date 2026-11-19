SET XACT_ABORT ON;
BEGIN TRANSACTION;
IF OBJECT_ID('dbo.BookingArrivalProfiles','U') IS NULL
BEGIN
    CREATE TABLE dbo.BookingArrivalProfiles(
        booking_id INT NOT NULL REFERENCES dbo.Bookings(booking_id),
        revision INT NOT NULL,
        customer_id INT NOT NULL REFERENCES dbo.Customers(customer_id),
        guests INT NOT NULL CHECK(guests BETWEEN 1 AND 20),
        verified_by INT NOT NULL REFERENCES dbo.Users(user_id),
        verified_at_utc DATETIME2(0) NOT NULL,
        PRIMARY KEY(booking_id,revision)
    );
END;
COMMIT;
