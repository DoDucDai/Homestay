SET XACT_ABORT ON;
BEGIN TRANSACTION;
IF COL_LENGTH('dbo.Customers','birth_date') IS NULL
    ALTER TABLE dbo.Customers ADD birth_date DATE NULL;
IF COL_LENGTH('dbo.BookingArrivalProfiles','birth_date') IS NULL
    ALTER TABLE dbo.BookingArrivalProfiles ADD birth_date DATE NULL;
COMMIT;
