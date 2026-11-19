SET XACT_ABORT ON;
BEGIN TRANSACTION;
IF OBJECT_ID('dbo.BookingChangeRequests','U') IS NULL
BEGIN
    CREATE TABLE dbo.BookingChangeRequests (
        request_id INT IDENTITY PRIMARY KEY,
        booking_id INT NOT NULL REFERENCES dbo.Bookings(booking_id),
        creator_user_id INT NOT NULL REFERENCES dbo.Users(user_id),
        idempotency_key VARCHAR(80) NOT NULL,
        request_hash CHAR(64) NOT NULL,
        kind VARCHAR(10) NOT NULL CHECK(kind IN ('Change','Cancel')),
        status VARCHAR(12) NOT NULL CHECK(status IN ('Requested','Quoted','Accepted','Rejected','Withdrawn')),
        revision INT NOT NULL DEFAULT 1,
        stay_revision INT NOT NULL,
        reason NVARCHAR(500) NOT NULL,
        request_json NVARCHAR(MAX) NOT NULL CHECK(ISJSON(request_json)=1),
        before_snapshot NVARCHAR(MAX) NOT NULL CHECK(ISJSON(before_snapshot)=1),
        proposal_snapshot NVARCHAR(MAX) NULL CHECK(proposal_snapshot IS NULL OR ISJSON(proposal_snapshot)=1),
        proposed_by INT NULL REFERENCES dbo.Users(user_id),
        expires_at_utc DATETIME2(0) NULL,
        created_at_utc DATETIME2(0) NOT NULL,
        accepted_at_utc DATETIME2(0) NULL,
        CONSTRAINT UQ_BookingChangeRequests_Key UNIQUE(creator_user_id,booking_id,idempotency_key)
    );
    CREATE INDEX IX_BookingChangeRequests_Booking ON dbo.BookingChangeRequests(booking_id,request_id);
END;
IF OBJECT_ID('dbo.BookingGuestState','U') IS NULL
    CREATE TABLE dbo.BookingGuestState (
        booking_id INT PRIMARY KEY REFERENCES dbo.Bookings(booking_id),
        guests INT NOT NULL CHECK(guests BETWEEN 1 AND 20),
        latest_change_id INT NOT NULL REFERENCES dbo.BookingChangeRequests(request_id)
    );
IF OBJECT_ID('dbo.BookingCancellationTerms','U') IS NULL
    CREATE TABLE dbo.BookingCancellationTerms (
        booking_id INT PRIMARY KEY REFERENCES dbo.Bookings(booking_id),
        request_id INT NOT NULL UNIQUE REFERENCES dbo.BookingChangeRequests(request_id),
        agreed_fee DECIMAL(15,0) NOT NULL CHECK(agreed_fee>=0 AND agreed_fee<=999999999999),
        accepted_at_utc DATETIME2(0) NOT NULL
    );
IF OBJECT_ID('dbo.PaymentRefundRequests','U') IS NULL
BEGIN
    CREATE TABLE dbo.PaymentRefundRequests (
        refund_id INT IDENTITY PRIMARY KEY,
        booking_id INT NOT NULL REFERENCES dbo.Bookings(booking_id),
        idempotency_key VARCHAR(80) NOT NULL,
        amount DECIMAL(15,0) NOT NULL CHECK(amount>0 AND amount<=999999999999),
        status VARCHAR(12) NOT NULL CHECK(status IN ('Pending','Refunded','Rejected')),
        reason NVARCHAR(500) NOT NULL,
        requested_by INT NOT NULL REFERENCES dbo.Users(user_id),
        resolved_by INT NULL REFERENCES dbo.Users(user_id),
        resolution_note NVARCHAR(500) NULL,
        entry_id INT NULL REFERENCES dbo.PaymentEntries(entry_id),
        created_at_utc DATETIME2(0) NOT NULL,
        resolved_at_utc DATETIME2(0) NULL,
        CONSTRAINT UQ_PaymentRefundRequests_Key UNIQUE(booking_id,idempotency_key)
    );
    CREATE UNIQUE INDEX UX_PaymentRefundRequests_Entry ON dbo.PaymentRefundRequests(entry_id) WHERE entry_id IS NOT NULL;
    CREATE INDEX IX_PaymentRefundRequests_Booking ON dbo.PaymentRefundRequests(booking_id,refund_id);
END;
IF OBJECT_ID('dbo.BookingNotices','U') IS NULL
BEGIN
    CREATE TABLE dbo.BookingNotices (
        notice_id INT IDENTITY PRIMARY KEY,
        owner_user_id INT NOT NULL REFERENCES dbo.Users(user_id),
        booking_id INT NOT NULL REFERENCES dbo.Bookings(booking_id),
        message NVARCHAR(500) NOT NULL,
        created_at_utc DATETIME2(0) NOT NULL,
        read_at_utc DATETIME2(0) NULL
    );
    CREATE INDEX IX_BookingNotices_Owner ON dbo.BookingNotices(owner_user_id,notice_id);
END;
COMMIT;
