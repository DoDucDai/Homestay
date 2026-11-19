SET XACT_ABORT ON;
BEGIN TRANSACTION;
IF OBJECT_ID('dbo.PaymentSimulatorEvents','U') IS NULL
    CREATE TABLE dbo.PaymentSimulatorEvents (
        event_id VARCHAR(80) NOT NULL PRIMARY KEY,
        intent_id VARCHAR(36) NOT NULL REFERENCES dbo.PaymentIntents(intent_id),
        payload_hash CHAR(64) NOT NULL,
        outcome VARCHAR(12) NOT NULL,
        received_at_utc DATETIME2(0) NOT NULL
    );
COMMIT;
