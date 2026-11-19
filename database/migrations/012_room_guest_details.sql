-- Guest-facing facts retain their provenance. An illustration is not a verified capacity.
SET XACT_ABORT ON;
BEGIN TRANSACTION;
IF COL_LENGTH('dbo.Rooms','guest_details') IS NULL
    ALTER TABLE dbo.Rooms ADD guest_details NVARCHAR(4000) NULL,
        guest_details_source VARCHAR(12) NULL,
        guest_details_revision INT NOT NULL CONSTRAINT DF_Rooms_GuestDetailsRevision DEFAULT 0,
        guest_details_verified_at_utc DATETIME2(0) NULL,
        guest_details_updated_by INT NULL;
GO
IF NOT EXISTS(SELECT 1 FROM sys.check_constraints WHERE parent_object_id=OBJECT_ID('dbo.Rooms') AND name='CK_Rooms_GuestDetails')
    ALTER TABLE dbo.Rooms WITH CHECK ADD CONSTRAINT CK_Rooms_GuestDetails CHECK(
        (guest_details IS NULL OR ISJSON(guest_details)=1)
        AND (guest_details_source IS NULL OR guest_details_source IN ('image','confirmed','draft'))
        AND guest_details_revision>=0
        AND (guest_details_verified_at_utc IS NULL OR guest_details_source='confirmed'));
IF NOT EXISTS(SELECT 1 FROM sys.foreign_keys WHERE parent_object_id=OBJECT_ID('dbo.Rooms') AND name='FK_Rooms_GuestDetailsUpdatedBy')
    ALTER TABLE dbo.Rooms ADD CONSTRAINT FK_Rooms_GuestDetailsUpdatedBy FOREIGN KEY(guest_details_updated_by) REFERENCES dbo.Users(user_id);
IF OBJECT_ID('dbo.RoomGuestDetailsImports','U') IS NULL
    CREATE TABLE dbo.RoomGuestDetailsImports(import_key VARCHAR(80) PRIMARY KEY,applied_at_utc DATETIME2(0) NOT NULL DEFAULT SYSUTCDATETIME());
COMMIT;
