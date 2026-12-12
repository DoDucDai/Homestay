SET XACT_ABORT ON;
BEGIN TRANSACTION;
IF OBJECT_ID('dbo.StayMessages','U') IS NULL
BEGIN
    CREATE TABLE dbo.StayMessages(
        message_id INT IDENTITY PRIMARY KEY,
        booking_id INT REFERENCES dbo.Bookings(booking_id),
        room_id INT NOT NULL REFERENCES dbo.Rooms(room_id),
        property_id INT NOT NULL REFERENCES dbo.Properties(property_id),
        creator INT NOT NULL REFERENCES dbo.Users(user_id),
        request_key VARCHAR(80) NOT NULL,
        kind VARCHAR(12) NOT NULL CHECK(kind IN ('Request','Issue')),
        body NVARCHAR(500) NOT NULL, photo VARBINARY(MAX),
        state VARCHAR(16) NOT NULL DEFAULT 'Open' CHECK(state IN ('Open','Accepted','Rejected','Working','Resolved','Closed')),
        reply NVARCHAR(500), internal_note NVARCHAR(500),
        expense_id INT REFERENCES dbo.OperatingExpenses(expense_id),
        updated_by INT REFERENCES dbo.Users(user_id),
        revision INT NOT NULL DEFAULT 1,
        created_utc DATETIME2(0) NOT NULL DEFAULT SYSUTCDATETIME(),
        UNIQUE(creator,request_key)
    );
    CREATE UNIQUE INDEX UX_StayMessages_Expense ON dbo.StayMessages(expense_id) WHERE expense_id IS NOT NULL;
    CREATE INDEX IX_StayMessages_Booking ON dbo.StayMessages(booking_id);
    CREATE INDEX IX_StayMessages_Desk ON dbo.StayMessages(property_id,state,message_id);
END;
IF OBJECT_ID('dbo.RewardPolicy','U') IS NULL
BEGIN
    CREATE TABLE dbo.RewardPolicy(
        revision INT IDENTITY PRIMARY KEY, effective_at DATETIME2(3) NOT NULL,
        unit_amount INT NOT NULL CHECK(unit_amount>0), silver INT NOT NULL, gold INT NOT NULL,
        points_cost INT NOT NULL CHECK(points_cost>0), voucher_value INT NOT NULL CHECK(voucher_value>0),
        days_valid INT NOT NULL CHECK(days_valid BETWEEN 1 AND 365), enabled BIT NOT NULL,
        actor INT REFERENCES dbo.Users(user_id), CHECK(gold>silver AND silver>0)
    );
    INSERT dbo.RewardPolicy VALUES(DATEADD(hour,7,SYSUTCDATETIME()),10000,100,300,100,50000,30,0,NULL);
END;
IF OBJECT_ID('dbo.RewardLedger','U') IS NULL
BEGIN
    CREATE TABLE dbo.RewardLedger(
        entry_id INT IDENTITY PRIMARY KEY, user_id INT NOT NULL REFERENCES dbo.Users(user_id),
        booking_id INT REFERENCES dbo.Bookings(booking_id), voucher_id INT REFERENCES dbo.Vouchers(voucher_id),
        delta INT NOT NULL CHECK(delta<>0), policy_id INT NOT NULL REFERENCES dbo.RewardPolicy(revision),
        request_key VARCHAR(80), created_utc DATETIME2(0) NOT NULL DEFAULT SYSUTCDATETIME(),
        CHECK((booking_id IS NOT NULL AND voucher_id IS NULL AND request_key IS NULL) OR
              (booking_id IS NULL AND voucher_id IS NOT NULL AND request_key IS NOT NULL AND delta<0))
    );
    CREATE INDEX IX_RewardLedger_Owner ON dbo.RewardLedger(user_id,booking_id);
    CREATE UNIQUE INDEX UX_RewardLedger_Key ON dbo.RewardLedger(user_id,request_key) WHERE request_key IS NOT NULL;
    CREATE UNIQUE INDEX UX_RewardLedger_Voucher ON dbo.RewardLedger(voucher_id) WHERE voucher_id IS NOT NULL;
END;
IF OBJECT_ID('dbo.ReviewImages','U') IS NULL
BEGIN
    CREATE TABLE dbo.ReviewImages(
        image_id INT IDENTITY PRIMARY KEY, review_id INT NOT NULL REFERENCES dbo.RoomReviews(review_id),
        slot TINYINT NOT NULL CHECK(slot BETWEEN 1 AND 3), image_bytes VARBINARY(MAX) NOT NULL,
        approved BIT NOT NULL DEFAULT 0, moderated_by INT REFERENCES dbo.Users(user_id),
        revision INT NOT NULL DEFAULT 1, UNIQUE(review_id,slot)
    );
END;
IF OBJECT_ID('dbo.SupplyStock','U') IS NULL
BEGIN
    CREATE TABLE dbo.SupplyStock(
        property_id INT REFERENCES dbo.Properties(property_id), sku NVARCHAR(80) NOT NULL,
        quantity INT NOT NULL DEFAULT 0 CHECK(quantity>=0), minimum_qty INT NOT NULL DEFAULT 0 CHECK(minimum_qty>=0),
        PRIMARY KEY(property_id,sku)
    );
    CREATE TABLE dbo.RoomAssets(
        tag NVARCHAR(50) PRIMARY KEY, label NVARCHAR(100) NOT NULL,
        room_id INT NOT NULL REFERENCES dbo.Rooms(room_id), condition_label NVARCHAR(100) NOT NULL,
        revision INT NOT NULL DEFAULT 1
    );
    CREATE TABLE dbo.InventoryJournal(
        movement_id INT IDENTITY PRIMARY KEY, actor INT NOT NULL REFERENCES dbo.Users(user_id), request_key VARCHAR(80) NOT NULL,
        operation VARCHAR(16) NOT NULL, item NVARCHAR(100) NOT NULL, delta INT NOT NULL,
        origin INT REFERENCES dbo.Properties(property_id), destination INT REFERENCES dbo.Properties(property_id),
        old_room INT REFERENCES dbo.Rooms(room_id), new_room INT REFERENCES dbo.Rooms(room_id),
        reason NVARCHAR(500) NOT NULL, created_utc DATETIME2(0) NOT NULL DEFAULT SYSUTCDATETIME(),
        UNIQUE(actor,request_key)
    );
END;
IF COL_LENGTH('dbo.InventoryJournal','request_hash') IS NULL
    ALTER TABLE dbo.InventoryJournal ADD request_hash CHAR(64) NULL;
IF OBJECT_ID('dbo.PriceDecisions','U') IS NULL
BEGIN
    CREATE TABLE dbo.PriceDecisions(
        decision_id INT IDENTITY PRIMARY KEY, room_id INT NOT NULL REFERENCES dbo.Rooms(room_id),
        stay_date DATE NOT NULL, actor INT NOT NULL REFERENCES dbo.Users(user_id),
        action_name VARCHAR(12) NOT NULL, previous_json NVARCHAR(MAX), applied_json NVARCHAR(MAX),
        rate DECIMAL(12,0) NOT NULL, request_key VARCHAR(80) NOT NULL,
        created_utc DATETIME2(0) NOT NULL DEFAULT SYSUTCDATETIME(), UNIQUE(actor,request_key)
    );
    CREATE INDEX IX_PriceDecisions_Room ON dbo.PriceDecisions(room_id,decision_id);
END;
IF OBJECT_ID('dbo.RoomSearchViews','U') IS NULL
BEGIN
    CREATE TABLE dbo.RoomSearchViews(
        event_hash CHAR(64) NOT NULL, room_id INT NOT NULL, viewed_utc DATETIME2(0) NOT NULL,
        PRIMARY KEY(event_hash,room_id)
    );
    CREATE INDEX IX_RoomSearchViews_Date ON dbo.RoomSearchViews(viewed_utc,room_id);
END;
COMMIT TRANSACTION;
