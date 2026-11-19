SET XACT_ABORT ON;
BEGIN TRANSACTION;
IF OBJECT_ID('dbo.ServiceGuestPolicies','U') IS NULL
    CREATE TABLE dbo.ServiceGuestPolicies (
        service_id INT NOT NULL PRIMARY KEY REFERENCES dbo.Services(service_id),
        revision INT NOT NULL CHECK(revision>0),
        details_json NVARCHAR(4000) NOT NULL CHECK(ISJSON(details_json)=1),
        updated_by INT NOT NULL REFERENCES dbo.Users(user_id),
        updated_at_utc DATETIME2(0) NOT NULL
    );
IF OBJECT_ID('dbo.GuestServiceRequests','U') IS NULL
BEGIN
    CREATE TABLE dbo.GuestServiceRequests (
        request_id INT IDENTITY PRIMARY KEY,
        booking_id INT NOT NULL REFERENCES dbo.Bookings(booking_id),
        service_id INT NOT NULL REFERENCES dbo.Services(service_id),
        creator_user_id INT NOT NULL REFERENCES dbo.Users(user_id),
        idempotency_key VARCHAR(80) NOT NULL,
        request_hash CHAR(64) NOT NULL,
        origin VARCHAR(10) NOT NULL CHECK(origin IN ('Quote','Stay')),
        status VARCHAR(12) NOT NULL CHECK(status IN ('Requested','Accepted','Fulfilled','Rejected','Cancelled','Voided')),
        revision INT NOT NULL DEFAULT 1,
        line_snapshot NVARCHAR(4000) NOT NULL CHECK(ISJSON(line_snapshot)=1),
        booking_service_id INT NULL REFERENCES dbo.Booking_Services(id),
        created_at_utc DATETIME2(0) NOT NULL,
        CONSTRAINT UQ_GuestServiceRequests_Key UNIQUE(creator_user_id,booking_id,idempotency_key)
    );
    CREATE INDEX IX_GuestServiceRequests_Booking ON dbo.GuestServiceRequests(booking_id,request_id);
    CREATE UNIQUE INDEX UX_GuestServiceRequests_Line ON dbo.GuestServiceRequests(booking_service_id) WHERE booking_service_id IS NOT NULL;
END;
IF OBJECT_ID('dbo.GuestServiceRequestEvents','U') IS NULL
    CREATE TABLE dbo.GuestServiceRequestEvents (
        event_id INT IDENTITY PRIMARY KEY,
        request_id INT NOT NULL REFERENCES dbo.GuestServiceRequests(request_id),
        actor_user_id INT NOT NULL REFERENCES dbo.Users(user_id),
        previous_status VARCHAR(12) NULL,
        next_status VARCHAR(12) NOT NULL,
        reason NVARCHAR(500) NOT NULL,
        created_at_utc DATETIME2(0) NOT NULL
    );
COMMIT;
