SET XACT_ABORT ON;
BEGIN TRANSACTION;
IF OBJECT_ID('dbo.DeskHandovers','U') IS NULL
BEGIN
    CREATE TABLE dbo.DeskHandovers (
        handover_id INT IDENTITY PRIMARY KEY,
        property_id INT NOT NULL REFERENCES dbo.Properties(property_id),
        author_user_id INT NOT NULL REFERENCES dbo.Users(user_id),
        request_key VARCHAR(80) NOT NULL,
        note NVARCHAR(1000) NOT NULL,
        snapshot_json NVARCHAR(MAX) NOT NULL CHECK (ISJSON(snapshot_json)=1),
        created_at_utc DATETIME2(0) NOT NULL,
        acknowledged_by INT NULL REFERENCES dbo.Users(user_id),
        acknowledged_at_utc DATETIME2(0) NULL,
        CONSTRAINT UQ_DeskHandovers_Request UNIQUE (author_user_id,request_key)
    );
    CREATE INDEX IX_DeskHandovers_Property ON dbo.DeskHandovers(property_id,handover_id DESC);
END;
COMMIT TRANSACTION;
