SET XACT_ABORT ON;
BEGIN TRANSACTION;
SELECT COUNT(*) FROM dbo.Users WITH (TABLOCKX,HOLDLOCK);
IF OBJECT_ID('dbo.DeskAssignments','U') IS NULL
BEGIN
    CREATE TABLE dbo.DeskAssignments (
        user_id INT PRIMARY KEY REFERENCES dbo.Users(user_id),
        property_id INT NOT NULL REFERENCES dbo.Properties(property_id),
        assigned_by INT NOT NULL REFERENCES dbo.Users(user_id),
        updated_at_utc DATETIME2(0) NOT NULL
    );
    ALTER TABLE dbo.Users DROP CONSTRAINT CK_Users_Role;
    ALTER TABLE dbo.Users WITH CHECK ADD CONSTRAINT CK_Users_Role CHECK (role IN ('admin','customer','receptionist'));
END;
COMMIT TRANSACTION;
