SET XACT_ABORT ON;
BEGIN TRANSACTION;
IF OBJECT_ID('dbo.OperatingExpenses','U') IS NULL
BEGIN
    CREATE TABLE dbo.OperatingExpenses (
        expense_id INT IDENTITY PRIMARY KEY,
        property_id INT NOT NULL REFERENCES dbo.Properties(property_id),
        expense_date DATE NOT NULL,
        category VARCHAR(20) NOT NULL CHECK(category IN ('Utilities','Cleaning','Payroll','Supplies','Maintenance','Rent','Marketing','Other')),
        amount DECIMAL(12,0) NOT NULL CHECK(amount>0),
        note NVARCHAR(500) NOT NULL,
        created_by INT NOT NULL REFERENCES dbo.Users(user_id),
        request_key VARCHAR(80) NOT NULL,
        revision INT NOT NULL DEFAULT 1,
        voided BIT NOT NULL DEFAULT 0,
        UNIQUE(created_by,request_key)
    );
    CREATE INDEX IX_OperatingExpenses_Period ON dbo.OperatingExpenses(expense_date,property_id);
END;
IF OBJECT_ID('dbo.ExpenseHistory','U') IS NULL
BEGIN
    CREATE TABLE dbo.ExpenseHistory (
        expense_id INT NOT NULL REFERENCES dbo.OperatingExpenses(expense_id),
        revision INT NOT NULL,
        actor_id INT NOT NULL REFERENCES dbo.Users(user_id),
        changed_at_utc DATETIME2(0) NOT NULL,
        snapshot_json NVARCHAR(MAX) NOT NULL CHECK(ISJSON(snapshot_json)=1),
        PRIMARY KEY(expense_id,revision)
    );
END;
IF OBJECT_ID('dbo.GuestFunnelEvents','U') IS NULL
BEGIN
    CREATE TABLE dbo.GuestFunnelEvents (
        event_hash CHAR(64) NOT NULL PRIMARY KEY,
        kind VARCHAR(10) NOT NULL CHECK(kind IN ('Search','Quote','Hold','Paid')),
        property_id INT NULL,
        event_at_utc DATETIME2(0) NOT NULL,
        simulated BIT NOT NULL
    );
    CREATE INDEX IX_GuestFunnelEvents_Period ON dbo.GuestFunnelEvents(event_at_utc,property_id) INCLUDE(kind,simulated);
END;
COMMIT TRANSACTION;
