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
