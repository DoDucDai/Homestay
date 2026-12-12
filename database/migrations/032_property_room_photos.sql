-- Existing properties remain open. Re-running this upgrade preserves all settings and images.
SET XACT_ABORT ON;
BEGIN TRANSACTION;
IF COL_LENGTH('dbo.Properties','accepting_bookings') IS NULL
    ALTER TABLE dbo.Properties ADD accepting_bookings BIT NOT NULL DEFAULT (1);
IF COL_LENGTH('dbo.Properties','contact_phone') IS NULL
    ALTER TABLE dbo.Properties ADD contact_phone NVARCHAR(20) NOT NULL DEFAULT N'';
IF COL_LENGTH('dbo.Properties','contact_email') IS NULL
    ALTER TABLE dbo.Properties ADD contact_email NVARCHAR(254) NOT NULL DEFAULT N'';
IF COL_LENGTH('dbo.Properties','property_revision') IS NULL
    ALTER TABLE dbo.Properties ADD property_revision INT NOT NULL DEFAULT (1);

-- Initial seed and expansion imports use explicit IDs. Never recycle a number on restart.
DECLARE @nextProperty INT = (SELECT ISNULL(MAX(property_id),0)+1 FROM dbo.Properties WITH(TABLOCKX,HOLDLOCK));
DECLARE @propertyStart VARCHAR(11)=CONVERT(VARCHAR(11),@nextProperty);
IF OBJECT_ID('dbo.PropertyIds','SO') IS NULL
    EXEC('CREATE SEQUENCE dbo.PropertyIds AS INT START WITH ' + @propertyStart + ' INCREMENT BY 1 NO CYCLE');
ELSE IF EXISTS (SELECT 1 FROM sys.sequences WHERE object_id=OBJECT_ID('dbo.PropertyIds')
                AND CONVERT(INT,current_value)<@nextProperty)
    EXEC('ALTER SEQUENCE dbo.PropertyIds RESTART WITH ' + @propertyStart);

IF OBJECT_ID('dbo.RoomPhotos','U') IS NULL
BEGIN
    CREATE TABLE dbo.RoomPhotos (
        photo_id INT IDENTITY PRIMARY KEY,
        room_id INT NOT NULL REFERENCES dbo.Rooms(room_id) ON DELETE CASCADE,
        sort_order TINYINT NOT NULL CHECK(sort_order BETWEEN 0 AND 9),
        caption NVARCHAR(160) NOT NULL DEFAULT N'',
        full_image VARBINARY(MAX) NOT NULL,
        thumbnail VARBINARY(MAX) NOT NULL
    );
    CREATE INDEX IX_RoomPhotos_Room ON dbo.RoomPhotos(room_id,sort_order,photo_id) INCLUDE(caption);
END;
COMMIT TRANSACTION;
