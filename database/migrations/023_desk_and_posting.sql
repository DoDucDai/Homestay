SET XACT_ABORT ON;
BEGIN TRANSACTION;
-- Older postings did not record a property. Keep them in the unassigned subtotal.
IF COL_LENGTH('dbo.PaymentEntries','posted_property_id') IS NULL
    ALTER TABLE dbo.PaymentEntries ADD posted_property_id INT NULL REFERENCES dbo.Properties(property_id);
IF COL_LENGTH('dbo.BookingCancellationTerms','posted_property_id') IS NULL
    ALTER TABLE dbo.BookingCancellationTerms ADD posted_property_id INT NULL REFERENCES dbo.Properties(property_id);
IF COL_LENGTH('dbo.BookingArrivalProfiles','guest_count_reason') IS NULL
    ALTER TABLE dbo.BookingArrivalProfiles ADD guest_count_reason NVARCHAR(500) NULL;
IF OBJECT_ID('dbo.DeskServiceOrders','U') IS NULL
    CREATE TABLE dbo.DeskServiceOrders(
        booking_id INT NOT NULL REFERENCES dbo.Bookings(booking_id),
        operation_key VARCHAR(80) COLLATE Latin1_General_100_BIN2 NOT NULL,
        service_id INT NOT NULL,
        quantity INT NOT NULL,
        response_json NVARCHAR(MAX) NOT NULL CHECK(ISJSON(response_json)=1),
        PRIMARY KEY(booking_id,operation_key)
    );
COMMIT;
