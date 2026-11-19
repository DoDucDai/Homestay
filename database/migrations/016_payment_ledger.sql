SET XACT_ABORT ON;
BEGIN TRANSACTION;
IF OBJECT_ID('dbo.PaymentIntents','U') IS NULL
BEGIN
    CREATE TABLE dbo.PaymentIntents (
        intent_id VARCHAR(36) NOT NULL PRIMARY KEY,
        booking_id INT NOT NULL REFERENCES dbo.Bookings(booking_id),
        creator_user_id INT NOT NULL REFERENCES dbo.Users(user_id),
        idempotency_key VARCHAR(80) NOT NULL,
        request_hash CHAR(64) NOT NULL,
        method VARCHAR(20) NOT NULL CHECK(method IN ('Cash','ManualTransfer','Simulator')),
        purpose VARCHAR(10) NOT NULL CHECK(purpose IN ('Deposit','Balance')),
        amount DECIMAL(15,0) NOT NULL CHECK(amount>0 AND amount<=999999999999),
        currency CHAR(3) NOT NULL DEFAULT 'VND' CHECK(currency='VND'),
        status VARCHAR(12) NOT NULL CHECK(status IN ('Pending','Succeeded','Cancelled','Failed','Review')),
        expected_total DECIMAL(15,0) NOT NULL,
        created_at_utc DATETIME2(0) NOT NULL,
        expires_at_utc DATETIME2(0) NOT NULL,
        resolved_at_utc DATETIME2(0) NULL,
        CONSTRAINT UQ_PaymentIntents_Key UNIQUE(creator_user_id,booking_id,idempotency_key)
    );
    CREATE INDEX IX_PaymentIntents_Booking ON dbo.PaymentIntents(booking_id,created_at_utc);
END;
IF OBJECT_ID('dbo.PaymentEntries','U') IS NULL
BEGIN
    CREATE TABLE dbo.PaymentEntries (
        entry_id INT IDENTITY PRIMARY KEY,
        booking_id INT NOT NULL REFERENCES dbo.Bookings(booking_id),
        intent_id VARCHAR(36) NULL REFERENCES dbo.PaymentIntents(intent_id),
        kind VARCHAR(10) NOT NULL CHECK(kind IN ('Receipt','Refund')),
        amount DECIMAL(15,0) NOT NULL CHECK(amount>0 AND amount<=999999999999),
        method VARCHAR(20) NOT NULL CHECK(method IN ('Cash','ManualTransfer','Simulator')),
        external_reference VARCHAR(100) NULL,
        actor_user_id INT NULL REFERENCES dbo.Users(user_id),
        reason NVARCHAR(500) NOT NULL,
        created_at_utc DATETIME2(0) NOT NULL,
        document_snapshot NVARCHAR(MAX) NOT NULL CHECK(ISJSON(document_snapshot)=1)
    );
    CREATE UNIQUE INDEX UX_PaymentEntries_Intent ON dbo.PaymentEntries(intent_id) WHERE intent_id IS NOT NULL AND kind='Receipt';
    CREATE UNIQUE INDEX UX_PaymentEntries_Reference ON dbo.PaymentEntries(method,external_reference) WHERE external_reference IS NOT NULL;
    CREATE INDEX IX_PaymentEntries_Booking ON dbo.PaymentEntries(booking_id,entry_id);
END;
COMMIT;
