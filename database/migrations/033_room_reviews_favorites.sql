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
