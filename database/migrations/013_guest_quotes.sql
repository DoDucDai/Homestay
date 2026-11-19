-- Quotes do not reserve rooms or imply payment/acceptance. Snapshot content is immutable.
SET XACT_ABORT ON;
BEGIN TRANSACTION;
IF OBJECT_ID('dbo.GuestQuotes','U') IS NULL
BEGIN
    CREATE TABLE dbo.GuestQuotes (
        quote_id VARCHAR(36) NOT NULL PRIMARY KEY,
        creator_user_id INT NOT NULL REFERENCES dbo.Users(user_id),
        version INT NOT NULL CHECK(version>0),
        created_at_utc DATETIME2(0) NOT NULL,
        expires_at_utc DATETIME2(0) NOT NULL,
        request_json NVARCHAR(4000) NOT NULL CHECK(ISJSON(request_json)=1),
        snapshot_json NVARCHAR(MAX) NOT NULL CHECK(ISJSON(snapshot_json)=1),
        superseded_by VARCHAR(36) NULL REFERENCES dbo.GuestQuotes(quote_id),
        CONSTRAINT CK_GuestQuotes_Expiry CHECK(expires_at_utc>created_at_utc)
    );
    CREATE INDEX IX_GuestQuotes_Creator ON dbo.GuestQuotes(creator_user_id,created_at_utc);
END;
COMMIT;
