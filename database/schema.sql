-- ============================================
-- schema.sql - TAO DATABASE VA CAC BANG
-- NGUOI LAM: LONG + HUNG
-- Chay file nay trong SQL Server Management Studio (SSMS)
-- ============================================

-- Tao database
CREATE DATABASE HomestayDB;
GO

USE HomestayDB;
GO

-- ============================================
-- BANG 1: USERS (Tai khoan dang nhap)
-- NGUOI LAM: HUNG
-- ============================================
CREATE TABLE Users (
    user_id    INT IDENTITY(1,1) PRIMARY KEY,
    username   NVARCHAR(50)  NOT NULL UNIQUE,
    password   NVARCHAR(255) NOT NULL,
    password_scheme NVARCHAR(32) NOT NULL DEFAULT 'pbkdf2-v58',
    auth_version INT NOT NULL DEFAULT 0,
    full_name  NVARCHAR(100) NOT NULL,
    role       NVARCHAR(20)  NOT NULL DEFAULT 'customer' CONSTRAINT CK_Users_Role CHECK(role IN('admin','customer')), -- admin / customer
    created_at DATETIME      DEFAULT GETDATE()
);

-- ============================================
-- BANG 2: ROOMS (Phong)
-- NGUOI LAM: LONG
-- ============================================
CREATE TABLE Properties (
    property_id INT PRIMARY KEY,
    property_name NVARCHAR(100) NOT NULL,
    address NVARCHAR(250) NOT NULL
);
INSERT INTO Properties(property_id,property_name,address)
VALUES(1,N'Cơ sở 1',N'123 Đường Hoa Mai, TP. Hồ Chí Minh');

CREATE TABLE Rooms (
    room_id     INT IDENTITY(1,1) PRIMARY KEY,
    room_code   NVARCHAR(20)  NOT NULL UNIQUE,   -- VD: Room 101, Room 102
    property_id INT NOT NULL CONSTRAINT DF_Rooms_Property DEFAULT 1
        CONSTRAINT FK_Rooms_Property REFERENCES Properties(property_id),
    room_name   NVARCHAR(100) NOT NULL,
    room_type   NVARCHAR(50)  NOT NULL,           -- Single, Double, VIP, Family
    price       DECIMAL(12,0) NOT NULL,           -- Gia / dem
    status      NVARCHAR(30)  NOT NULL DEFAULT N'Trống', -- Trống / Đã đặt / Đang sử dụng / Bảo trì
    description NVARCHAR(500),
    created_at  DATETIME      DEFAULT GETDATE()
);

-- ============================================
-- BANG 3: CUSTOMERS (Khach hang)
-- NGUOI LAM: HUNG
-- ============================================
CREATE TABLE Customers (
    customer_id INT IDENTITY(1,1) PRIMARY KEY,
    full_name   NVARCHAR(100) NOT NULL,
    cccd        NVARCHAR(20)  NOT NULL UNIQUE,    -- So CCCD hoac Passport
    document_type NVARCHAR(12) NOT NULL DEFAULT 'CCCD' CHECK (document_type IN ('CCCD','PASSPORT','LEGACY')),
    phone       NVARCHAR(15)  NOT NULL,
    email       NVARCHAR(100),
    address     NVARCHAR(200),
    birth_date  DATE NULL,
    created_at  DATETIME      DEFAULT GETDATE()
);

-- ============================================
-- BANG 4: BOOKINGS (Dat phong)
-- NGUOI LAM: LONG
-- ============================================
CREATE TABLE Bookings (
    booking_id    INT IDENTITY(1,1) PRIMARY KEY,
    customer_id   INT           NOT NULL REFERENCES Customers(customer_id),
    booker_user_id INT          NULL CONSTRAINT FK_Bookings_Booker REFERENCES Users(user_id),
    room_id       INT           NOT NULL REFERENCES Rooms(room_id),
    checkin_date  DATE          NOT NULL,
    checkout_date DATE          NOT NULL,
    status        NVARCHAR(30)  NOT NULL DEFAULT 'Confirmed', -- Confirmed / CheckedIn / CheckedOut / Cancelled
    note          NVARCHAR(500),
    price_per_night DECIMAL(18,6) NOT NULL CHECK (price_per_night >= 0),
    snapshot_estimated BIT NOT NULL DEFAULT 0,
    created_at    DATETIME      DEFAULT GETDATE(),
    CONSTRAINT CHK_Dates CHECK (checkout_date > checkin_date)
);

-- ============================================
-- BANG 5: SERVICES (Dich vu)
-- NGUOI LAM: LONG
-- ============================================
CREATE TABLE Services (
    service_id   INT IDENTITY(1,1) PRIMARY KEY,
    service_name NVARCHAR(100) NOT NULL UNIQUE,
    unit_price   DECIMAL(12,0) NOT NULL CHECK (unit_price >= 0),
    status       NVARCHAR(20)  NOT NULL DEFAULT N'Hoạt động' -- Hoạt động / Ngừng
);

-- ============================================
-- BANG 6: BOOKING_SERVICES (Dich vu cua tung booking)
-- NGUOI LAM: LONG
-- ============================================
CREATE TABLE Booking_Services (
    id          INT IDENTITY(1,1) PRIMARY KEY,
    booking_id  INT           NOT NULL REFERENCES Bookings(booking_id),
    service_id  INT           NOT NULL REFERENCES Services(service_id),
    quantity    INT           NOT NULL DEFAULT 1 CHECK (quantity > 0),
    service_name_snapshot NVARCHAR(100) NOT NULL,
    unit_price_snapshot DECIMAL(18,6) NOT NULL CHECK (unit_price_snapshot >= 0),
    snapshot_estimated BIT NOT NULL DEFAULT 0,
    total_price DECIMAL(12,0) NOT NULL  -- = unit_price * quantity
);

-- ============================================
-- BANG 7: PAYMENTS (Hoa don / Thanh toan)
-- NGUOI LAM: HUNG
-- ============================================
CREATE TABLE Payments (
    payment_id      INT IDENTITY(1,1) PRIMARY KEY,
    booking_id      INT           NOT NULL REFERENCES Bookings(booking_id),
    room_total      DECIMAL(12,0) NOT NULL,  -- Tien phong
    service_total   DECIMAL(12,0) NOT NULL DEFAULT 0, -- Tien dich vu
    grand_total     DECIMAL(12,0) NOT NULL,  -- Tong cong
    payment_method  NVARCHAR(50)  NOT NULL DEFAULT N'Tiền mặt',
    payment_status  NVARCHAR(30)  NOT NULL DEFAULT N'Đã thanh toán',
    paid_at         DATETIME      DEFAULT GETDATE(),
    invoice_snapshot NVARCHAR(MAX) NULL,
    snapshot_estimated BIT NOT NULL DEFAULT 0,
    reconciliation_warning NVARCHAR(500) NULL,
    CONSTRAINT CHK_Payments_SnapshotJson CHECK (invoice_snapshot IS NULL OR ISJSON(invoice_snapshot) = 1),
    CONSTRAINT UQ_Payments_Booking UNIQUE (booking_id)
);

GO

-- CORE-02: overlap, occupancy and current-status queries.
CREATE INDEX IX_Bookings_Room_Status_Dates ON dbo.Bookings(room_id,status,checkin_date,checkout_date);
GO

CREATE INDEX IX_Bookings_Booker ON dbo.Bookings(booker_user_id,booking_id DESC)
    INCLUDE(status,room_id,created_at) WHERE booker_user_id IS NOT NULL;
GO

GO
-- Additive migration. Existing nightly reservations and invoice JSON stay intact.
SET XACT_ABORT ON;
BEGIN TRANSACTION;
IF COL_LENGTH('dbo.Rooms','hourly_price') IS NULL
    ALTER TABLE dbo.Rooms ADD hourly_price DECIMAL(12,0) NULL
        CONSTRAINT CHK_Rooms_HourlyPrice CHECK (hourly_price > 0);
IF COL_LENGTH('dbo.Bookings','billing_unit') IS NULL
    ALTER TABLE dbo.Bookings ADD billing_unit VARCHAR(5) NOT NULL
        CONSTRAINT DF_Bookings_BillingUnit DEFAULT 'Night',
        checkin_at DATETIME2(0) NULL, checkout_at DATETIME2(0) NULL,
        price_per_hour DECIMAL(12,0) NULL;
GO
IF NOT EXISTS(SELECT 1 FROM sys.check_constraints WHERE name='CHK_Bookings_Hourly')
    ALTER TABLE dbo.Bookings ADD CONSTRAINT CHK_Bookings_Hourly CHECK (
        (billing_unit='Night' AND checkin_at IS NULL AND checkout_at IS NULL AND price_per_hour IS NULL)
        OR (billing_unit='Hour' AND checkin_at IS NOT NULL AND checkout_at IS NOT NULL
            AND checkout_at>checkin_at AND price_per_hour IS NOT NULL AND price_per_hour>0));
COMMIT;

-- Optional for existing accounts until their first profile update. Never invent personal data.
IF COL_LENGTH('Users','phone') IS NULL ALTER TABLE Users ADD phone VARCHAR(10) NULL;
IF COL_LENGTH('Users','email') IS NULL ALTER TABLE Users ADD email NVARCHAR(254) NULL;
IF COL_LENGTH('Users','birth_date') IS NULL ALTER TABLE Users ADD birth_date DATE NULL;
IF COL_LENGTH('Users','city') IS NULL ALTER TABLE Users ADD city NVARCHAR(100) NULL;
GO
-- Phase 3: planned and actual stay times.
-- Add facts without inventing historical check-in/out times or repricing old bookings.
SET XACT_ABORT ON;
BEGIN TRANSACTION;
IF COL_LENGTH('dbo.Properties','night_checkin_time') IS NULL
    ALTER TABLE dbo.Properties ADD night_checkin_time TIME(0) NOT NULL DEFAULT '14:00',
        night_checkout_time TIME(0) NOT NULL DEFAULT '12:00',
        grace_minutes INT NOT NULL DEFAULT 30 CHECK(grace_minutes BETWEEN 0 AND 720),
        cleaning_minutes INT NOT NULL DEFAULT 30 CHECK(cleaning_minutes BETWEEN 0 AND 720);
IF COL_LENGTH('dbo.Bookings','scheduled_start_at') IS NULL
    ALTER TABLE dbo.Bookings ADD scheduled_start_at DATETIME2(0) NULL, scheduled_end_at DATETIME2(0) NULL,
        actual_checkin_at DATETIME2(0) NULL, actual_checkout_at DATETIME2(0) NULL,
        checked_in_by_user_id INT NULL, checked_out_by_user_id INT NULL,
        room_ready_at DATETIME2(0) NULL, pricing_policy_snapshot NVARCHAR(2000) NULL,
        extension_total DECIMAL(12,0) NOT NULL DEFAULT 0, stay_revision INT NOT NULL DEFAULT 0;
GO
IF NOT EXISTS(SELECT 1 FROM sys.check_constraints WHERE parent_object_id=OBJECT_ID('dbo.Bookings') AND name='CK_Bookings_StayTiming')
    ALTER TABLE dbo.Bookings WITH CHECK ADD CONSTRAINT CK_Bookings_StayTiming CHECK(
        ((scheduled_start_at IS NULL AND scheduled_end_at IS NULL)
         OR (scheduled_start_at IS NOT NULL AND scheduled_end_at IS NOT NULL AND scheduled_end_at>scheduled_start_at))
        AND (actual_checkout_at IS NULL OR actual_checkin_at IS NULL OR actual_checkout_at>=actual_checkin_at)
        AND extension_total>=0 AND stay_revision>=0
        AND (pricing_policy_snapshot IS NULL OR ISJSON(pricing_policy_snapshot)=1));
IF NOT EXISTS(SELECT 1 FROM sys.foreign_keys WHERE parent_object_id=OBJECT_ID('dbo.Bookings') AND name='FK_Bookings_CheckedInBy')
    ALTER TABLE dbo.Bookings ADD CONSTRAINT FK_Bookings_CheckedInBy FOREIGN KEY(checked_in_by_user_id) REFERENCES dbo.Users(user_id),
        CONSTRAINT FK_Bookings_CheckedOutBy FOREIGN KEY(checked_out_by_user_id) REFERENCES dbo.Users(user_id);
-- The old hourly fields are a known planned schedule, not evidence of actual arrival.
UPDATE dbo.Bookings SET scheduled_start_at=checkin_at,scheduled_end_at=checkout_at
WHERE billing_unit='Hour' AND scheduled_start_at IS NULL AND checkin_at IS NOT NULL AND checkout_at>checkin_at;
IF OBJECT_ID('dbo.BookingStayExtensions','U') IS NULL
    CREATE TABLE dbo.BookingStayExtensions(
        extension_id INT IDENTITY PRIMARY KEY,
        booking_id INT NOT NULL REFERENCES dbo.Bookings(booking_id),
        revision INT NOT NULL, previous_end_at DATETIME2(0) NOT NULL, new_end_at DATETIME2(0) NOT NULL,
        amount DECIMAL(12,0) NOT NULL CHECK(amount>=0),
        accepted_at DATETIME2(0) NOT NULL, accepted_by_user_id INT NULL REFERENCES dbo.Users(user_id),
        CONSTRAINT UQ_BookingStayExtensions_Revision UNIQUE(booking_id,revision),
        CONSTRAINT CK_BookingStayExtensions_Times CHECK(new_end_at>previous_end_at)
    );
IF NOT EXISTS(SELECT 1 FROM sys.indexes WHERE object_id=OBJECT_ID('dbo.Bookings') AND name='IX_Bookings_Room_Timing')
    CREATE INDEX IX_Bookings_Room_Timing ON dbo.Bookings(room_id,status,scheduled_start_at,scheduled_end_at)
        INCLUDE(room_ready_at,actual_checkout_at);
COMMIT;
GO
-- Phase 4: guest room details and provenance.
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

GO
-- Phase 5: immutable server quotes.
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

GO
-- Phase 6: guest confirmations and expiring payment holds.
-- Guest contact is captured before verified on-arrival identity. Never infer a Customer.
SET XACT_ABORT ON;
BEGIN TRANSACTION;
IF COL_LENGTH('dbo.Bookings','hold_expires_at') IS NULL
    ALTER TABLE dbo.Bookings ADD hold_expires_at DATETIME2(0) NULL;
ALTER TABLE dbo.Bookings ALTER COLUMN customer_id INT NULL;
IF OBJECT_ID('dbo.GuestBookingReservations','U') IS NULL
BEGIN
    CREATE TABLE dbo.GuestBookingReservations (
        booking_id INT NOT NULL PRIMARY KEY REFERENCES dbo.Bookings(booking_id),
        quote_id VARCHAR(36) NOT NULL UNIQUE REFERENCES dbo.GuestQuotes(quote_id),
        creator_user_id INT NOT NULL REFERENCES dbo.Users(user_id),
        idempotency_key VARCHAR(64) NOT NULL,
        request_hash CHAR(64) NOT NULL,
        reference VARCHAR(32) NOT NULL UNIQUE,
        quote_version INT NOT NULL CHECK(quote_version>0),
        accepted_at_utc DATETIME2(0) NOT NULL,
        accepted_snapshot NVARCHAR(MAX) NOT NULL CHECK(ISJSON(accepted_snapshot)=1),
        contact_snapshot NVARCHAR(4000) NOT NULL CHECK(ISJSON(contact_snapshot)=1),
        amount_due DECIMAL(12,0) NOT NULL CHECK(amount_due>=0),
        CONSTRAINT UQ_GuestBookingReservations_Idempotency UNIQUE(creator_user_id,idempotency_key)
    );
    CREATE INDEX IX_Bookings_ExpiringHolds ON dbo.Bookings(hold_expires_at,room_id) WHERE status=N'PendingPayment';
END;
COMMIT;

GO
-- Phase 7: explicit guest catalog and audited service requests.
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

GO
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

GO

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

GO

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

GO

SET XACT_ABORT ON;
BEGIN TRANSACTION;
IF OBJECT_ID('dbo.RoomHousekeeping','U') IS NULL
    CREATE TABLE dbo.RoomHousekeeping (
        room_id INT PRIMARY KEY REFERENCES dbo.Rooms(room_id),
        status VARCHAR(12) NOT NULL CHECK(status IN ('Ready','Dirty','Cleaning','Unknown')),
        revision INT NOT NULL,
        updated_by INT NULL REFERENCES dbo.Users(user_id),
        updated_at_utc DATETIME2(0) NOT NULL
    );
IF OBJECT_ID('dbo.RoomHousekeepingEvents','U') IS NULL
BEGIN
    CREATE TABLE dbo.RoomHousekeepingEvents (
        event_id INT IDENTITY PRIMARY KEY,
        room_id INT NOT NULL REFERENCES dbo.Rooms(room_id),
        booking_id INT NULL REFERENCES dbo.Bookings(booking_id),
        actor_user_id INT NULL REFERENCES dbo.Users(user_id),
        previous_status VARCHAR(12) NOT NULL,
        next_status VARCHAR(12) NOT NULL,
        reason NVARCHAR(500) NOT NULL,
        created_at_utc DATETIME2(0) NOT NULL
    );
    CREATE INDEX IX_RoomHousekeepingEvents_Room ON dbo.RoomHousekeepingEvents(room_id,event_id);
END;
COMMIT;

GO

SET XACT_ABORT ON;
BEGIN TRANSACTION;
IF NOT EXISTS(SELECT 1 FROM sys.indexes WHERE object_id=OBJECT_ID('dbo.PaymentIntents') AND name='IX_PaymentIntents_CreatorTime')
    CREATE INDEX IX_PaymentIntents_CreatorTime ON dbo.PaymentIntents(creator_user_id,created_at_utc) INCLUDE(booking_id,status);
IF NOT EXISTS(SELECT 1 FROM sys.indexes WHERE object_id=OBJECT_ID('dbo.BookingChangeRequests') AND name='IX_BookingChangeRequests_CreatorTime')
    CREATE INDEX IX_BookingChangeRequests_CreatorTime ON dbo.BookingChangeRequests(creator_user_id,created_at_utc);
IF NOT EXISTS(SELECT 1 FROM sys.indexes WHERE object_id=OBJECT_ID('dbo.Bookings') AND name='IX_Bookings_OperationsStatus')
    CREATE INDEX IX_Bookings_OperationsStatus ON dbo.Bookings(status,scheduled_start_at,booking_id) INCLUDE(room_id,scheduled_end_at,actual_checkin_at,booker_user_id);
IF OBJECT_ID('dbo.PaymentReconciliations','U') IS NULL
    CREATE TABLE dbo.PaymentReconciliations (
        review_id INT IDENTITY PRIMARY KEY,
        booking_id INT NOT NULL REFERENCES dbo.Bookings(booking_id),
        actor_user_id INT NOT NULL REFERENCES dbo.Users(user_id),
        reason NVARCHAR(500) NOT NULL,
        reviewed_count INT NOT NULL,
        created_at_utc DATETIME2(0) NOT NULL
    );
COMMIT;

GO

GO
SET XACT_ABORT ON;
BEGIN TRANSACTION;
IF COL_LENGTH('dbo.RoomHousekeeping','ready_after_at') IS NULL
    ALTER TABLE dbo.RoomHousekeeping ADD ready_after_at DATETIME2(0) NULL;
IF COL_LENGTH('dbo.BookingStayExtensions','reason') IS NULL
    ALTER TABLE dbo.BookingStayExtensions ADD reason NVARCHAR(500) NULL;
IF EXISTS(SELECT 1 FROM sys.columns WHERE object_id=OBJECT_ID('dbo.BookingGuestState') AND name='latest_change_id' AND is_nullable=0)
    ALTER TABLE dbo.BookingGuestState ALTER COLUMN latest_change_id INT NULL;
IF OBJECT_ID('dbo.BookingStayEvents','U') IS NULL
BEGIN
    CREATE TABLE dbo.BookingStayEvents (
        event_id INT IDENTITY PRIMARY KEY,
        booking_id INT NOT NULL REFERENCES dbo.Bookings(booking_id),
        revision INT NOT NULL,
        kind VARCHAR(20) NOT NULL CHECK(kind IN ('EarlyCheckin','RoomMove')),
        old_room_id INT NOT NULL REFERENCES dbo.Rooms(room_id),
        new_room_id INT NOT NULL REFERENCES dbo.Rooms(room_id),
        actor_user_id INT NOT NULL REFERENCES dbo.Users(user_id),
        reason NVARCHAR(500) NOT NULL,
        snapshot NVARCHAR(MAX) NOT NULL CHECK(ISJSON(snapshot)=1),
        created_at_utc DATETIME2(0) NOT NULL,
        CONSTRAINT UQ_BookingStayEvents_Revision UNIQUE(booking_id,revision)
    );
END;
COMMIT;

GO
SET XACT_ABORT ON;
BEGIN TRANSACTION;
IF OBJECT_ID('dbo.BookingArrivalProfiles','U') IS NULL
BEGIN
    CREATE TABLE dbo.BookingArrivalProfiles(
        booking_id INT NOT NULL REFERENCES dbo.Bookings(booking_id),
        revision INT NOT NULL,
        customer_id INT NOT NULL REFERENCES dbo.Customers(customer_id),
        guests INT NOT NULL CHECK(guests BETWEEN 1 AND 20),
        verified_by INT NOT NULL REFERENCES dbo.Users(user_id),
        verified_at_utc DATETIME2(0) NOT NULL,
        PRIMARY KEY(booking_id,revision)
    );
END;
COMMIT;

GO
SET XACT_ABORT ON;
BEGIN TRANSACTION;
-- Older postings did not record a property. Keep them in the unassigned subtotal.
IF COL_LENGTH('dbo.PaymentEntries','posted_property_id') IS NULL
    ALTER TABLE dbo.PaymentEntries ADD posted_property_id INT NULL REFERENCES dbo.Properties(property_id);
IF COL_LENGTH('dbo.BookingCancellationTerms','posted_property_id') IS NULL
    ALTER TABLE dbo.BookingCancellationTerms ADD posted_property_id INT NULL REFERENCES dbo.Properties(property_id);
IF COL_LENGTH('dbo.BookingArrivalProfiles','guest_count_reason') IS NULL
    ALTER TABLE dbo.BookingArrivalProfiles ADD guest_count_reason NVARCHAR(500) NULL;
IF COL_LENGTH('dbo.BookingArrivalProfiles','birth_date') IS NULL
    ALTER TABLE dbo.BookingArrivalProfiles ADD birth_date DATE NULL;
IF OBJECT_ID('dbo.DeskServiceOrders','U') IS NULL
    CREATE TABLE dbo.DeskServiceOrders(
        booking_id INT NOT NULL REFERENCES dbo.Bookings(booking_id),
        operation_key VARCHAR(80) COLLATE Latin1_General_100_BIN2 NOT NULL,
        service_id INT NOT NULL,
        quantity INT NOT NULL,
        response_json NVARCHAR(MAX) NOT NULL CHECK(ISJSON(response_json)=1),
        PRIMARY KEY(booking_id,operation_key)
    );
COMMIT;
IF OBJECT_ID('dbo.BookingNoShows','U') IS NULL
    CREATE TABLE dbo.BookingNoShows (
        booking_id INT NOT NULL PRIMARY KEY REFERENCES dbo.Bookings(booking_id),
        actor_user_id INT NOT NULL REFERENCES dbo.Users(user_id),
        reason NVARCHAR(500) NOT NULL,
        recorded_at_utc DATETIME2 NOT NULL,
        arrival_deadline DATETIME2 NOT NULL,
        policy_version VARCHAR(80) NULL,
        retained_amount DECIMAL(15,0) NOT NULL CHECK(retained_amount>=0),
        posted_property_id INT NOT NULL REFERENCES dbo.Properties(property_id)
    );

GO
-- Existing properties remain open. Re-running this upgrade preserves all settings and images.
SET XACT_ABORT ON;
BEGIN TRANSACTION;
IF COL_LENGTH('dbo.Properties','accepting_bookings') IS NULL
    ALTER TABLE dbo.Properties ADD accepting_bookings BIT NOT NULL DEFAULT (1);
IF COL_LENGTH('dbo.Properties','contact_phone') IS NULL
    ALTER TABLE dbo.Properties ADD contact_phone NVARCHAR(20) NOT NULL DEFAULT N'';
IF COL_LENGTH('dbo.Properties','contact_email') IS NULL
    ALTER TABLE dbo.Properties ADD contact_email NVARCHAR(254) NOT NULL DEFAULT N'';
IF COL_LENGTH('dbo.Properties','property_revision') IS NULL
    ALTER TABLE dbo.Properties ADD property_revision INT NOT NULL DEFAULT (1);

-- Initial seed and expansion imports use explicit IDs. Never recycle a number on restart.
DECLARE @nextProperty INT = (SELECT ISNULL(MAX(property_id),0)+1 FROM dbo.Properties WITH(TABLOCKX,HOLDLOCK));
DECLARE @propertyStart VARCHAR(11)=CONVERT(VARCHAR(11),@nextProperty);
IF OBJECT_ID('dbo.PropertyIds','SO') IS NULL
    EXEC('CREATE SEQUENCE dbo.PropertyIds AS INT START WITH ' + @propertyStart + ' INCREMENT BY 1 NO CYCLE');
ELSE IF EXISTS (SELECT 1 FROM sys.sequences WHERE object_id=OBJECT_ID('dbo.PropertyIds')
                AND CONVERT(INT,current_value)<@nextProperty)
    EXEC('ALTER SEQUENCE dbo.PropertyIds RESTART WITH ' + @propertyStart);

IF OBJECT_ID('dbo.RoomPhotos','U') IS NULL
BEGIN
    CREATE TABLE dbo.RoomPhotos (
        photo_id INT IDENTITY PRIMARY KEY,
        room_id INT NOT NULL REFERENCES dbo.Rooms(room_id) ON DELETE CASCADE,
        sort_order TINYINT NOT NULL CHECK(sort_order BETWEEN 0 AND 9),
        caption NVARCHAR(160) NOT NULL DEFAULT N'',
        full_image VARBINARY(MAX) NOT NULL,
        thumbnail VARBINARY(MAX) NOT NULL
    );
    CREATE INDEX IX_RoomPhotos_Room ON dbo.RoomPhotos(room_id,sort_order,photo_id) INCLUDE(caption);
END;
COMMIT TRANSACTION;

GO
SET XACT_ABORT ON;
BEGIN TRANSACTION;
IF OBJECT_ID('dbo.RoomReviews','U') IS NULL
BEGIN
    CREATE TABLE dbo.RoomReviews (
        review_id INT IDENTITY PRIMARY KEY,
        booking_id INT NOT NULL UNIQUE REFERENCES dbo.Bookings(booking_id),
        room_id INT NOT NULL REFERENCES dbo.Rooms(room_id),
        rating TINYINT NOT NULL CHECK (rating BETWEEN 1 AND 5),
        review_text NVARCHAR(1000) NOT NULL CHECK(LEN(review_text)>0),
        created_at_utc DATETIME2(0) NOT NULL DEFAULT SYSUTCDATETIME(),
        reply NVARCHAR(1000) NULL,
        replied_by INT NULL REFERENCES dbo.Users(user_id),
        is_visible BIT NOT NULL DEFAULT 1,
        revision INT NOT NULL DEFAULT 1
    );
    CREATE INDEX IX_RoomReviews_Public ON dbo.RoomReviews(room_id,is_visible,review_id DESC) INCLUDE(rating);
END;
IF OBJECT_ID('dbo.RoomReviewModeration','U') IS NULL
BEGIN
    CREATE TABLE dbo.RoomReviewModeration (
        action_id INT IDENTITY PRIMARY KEY,
        review_id INT NOT NULL REFERENCES dbo.RoomReviews(review_id),
        actor_id INT NOT NULL REFERENCES dbo.Users(user_id),
        is_visible BIT NOT NULL,
        reason NVARCHAR(300) NOT NULL CHECK(LEN(reason)>0),
        created_at_utc DATETIME2(0) NOT NULL DEFAULT SYSUTCDATETIME()
    );
    CREATE INDEX IX_RoomReviewModeration_Review ON dbo.RoomReviewModeration(review_id,action_id DESC);
END;
IF OBJECT_ID('dbo.FavoriteRooms','U') IS NULL
BEGIN
    CREATE TABLE dbo.FavoriteRooms (
        user_id INT NOT NULL REFERENCES dbo.Users(user_id) ON DELETE CASCADE,
        room_id INT NOT NULL REFERENCES dbo.Rooms(room_id) ON DELETE CASCADE,
        saved_at_utc DATETIME2(0) NOT NULL DEFAULT SYSUTCDATETIME(),
        PRIMARY KEY(user_id,room_id)
    );
END;
COMMIT TRANSACTION;

GO
SET XACT_ABORT ON;
BEGIN TRANSACTION;
IF OBJECT_ID('dbo.Vouchers','U') IS NULL
BEGIN
    CREATE TABLE dbo.Vouchers (
        voucher_id INT IDENTITY PRIMARY KEY,
        code VARCHAR(32) NOT NULL UNIQUE,
        property_id INT NULL REFERENCES dbo.Properties(property_id),
        discount_type VARCHAR(10) NOT NULL,
        discount_value DECIMAL(12,0) NOT NULL CHECK (discount_value>0),
        max_discount DECIMAL(12,0) NULL,
        min_room_total DECIMAL(12,0) NOT NULL CHECK (min_room_total>=0),
        starts_at DATETIME2(0) NOT NULL,
        ends_at DATETIME2(0) NOT NULL,
        total_limit INT NOT NULL CHECK (total_limit>0),
        account_limit INT NOT NULL,
        enabled BIT NOT NULL DEFAULT 1,
        revision INT NOT NULL DEFAULT 1,
        CHECK (starts_at<ends_at),
        CHECK (account_limit BETWEEN 1 AND total_limit),
        CHECK ((discount_type='Fixed' AND max_discount IS NULL) OR
               (discount_type='Percent' AND discount_value<=100 AND max_discount IS NOT NULL AND max_discount>0))
    );
END;
IF OBJECT_ID('dbo.VoucherRedemptions','U') IS NULL
BEGIN
    CREATE TABLE dbo.VoucherRedemptions (
        booking_id INT PRIMARY KEY REFERENCES dbo.Bookings(booking_id),
        voucher_id INT NOT NULL REFERENCES dbo.Vouchers(voucher_id),
        user_id INT NOT NULL REFERENCES dbo.Users(user_id),
        discount_amount DECIMAL(12,0) NOT NULL CHECK (discount_amount>0),
        state VARCHAR(10) NOT NULL CHECK (state IN ('Held','Used','Released')),
        held_at DATETIME2(0) NOT NULL,
        hold_until DATETIME2(0) NOT NULL,
        resolved_at DATETIME2(0) NULL,
        CHECK (hold_until>held_at),
        CHECK ((state='Held' AND resolved_at IS NULL) OR (state<>'Held' AND resolved_at IS NOT NULL))
    );
    CREATE INDEX IX_VoucherRedemptions_Quota ON dbo.VoucherRedemptions(voucher_id,state,user_id) INCLUDE(hold_until);
END;
COMMIT TRANSACTION;

GO
SET XACT_ABORT ON;
BEGIN TRANSACTION;
IF OBJECT_ID('dbo.ArrivalCodes','U') IS NULL
BEGIN
    CREATE TABLE dbo.ArrivalCodes (
        booking_id INT PRIMARY KEY REFERENCES dbo.Bookings(booking_id) ON DELETE CASCADE,
        token_hash CHAR(64) NOT NULL UNIQUE,
        room_id INT NOT NULL,
        property_id INT NOT NULL,
        owner_id INT NOT NULL,
        stay_revision INT NOT NULL,
        expires_at_utc DATETIME2(0) NOT NULL
    );
END;
COMMIT TRANSACTION;

GO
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

GO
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
