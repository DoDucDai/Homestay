package com.homestay.controller;

import com.homestay.db.DBConnection;
import java.sql.*;
import java.util.function.LongSupplier;
import org.springframework.stereotype.Component;

/** Small read-only SQL probe, cached to avoid a connection per health poll. */
@Component
public final class DatabaseReadiness {
    @FunctionalInterface interface SqlOpener { Connection open() throws SQLException; }
    private record Check(long completedAt, boolean ready) {}
    private static final long CACHE_NANOS = 5_000_000_000L;
    // A successful login is insufficient when the shared DB is migrated separately.
    // Check metadata only, so an empty catalog is still a valid deployment.
    private static final String SCHEMA_CHECK = """
        SELECT CASE WHEN
            COL_LENGTH('dbo.Properties','accepting_bookings') IS NOT NULL
            AND COL_LENGTH('dbo.Properties','contact_phone') IS NOT NULL
            AND COL_LENGTH('dbo.Properties','contact_email') IS NOT NULL
            AND COL_LENGTH('dbo.Properties','property_revision') IS NOT NULL
            AND COL_LENGTH('dbo.InventoryJournal','request_hash') IS NOT NULL
            AND OBJECT_ID('dbo.PropertyIds','SO') IS NOT NULL
            AND NOT EXISTS (
                SELECT 1 FROM (VALUES
                    ('Rooms'),('RoomPhotos'),('RoomReviews'),('RoomReviewModeration'),('FavoriteRooms'),
                    ('Vouchers'),('VoucherRedemptions'),('ArrivalCodes'),('OperatingExpenses'),
                    ('ExpenseHistory'),('GuestFunnelEvents'),('StayMessages'),('RewardPolicy'),
                    ('RewardLedger'),('ReviewImages'),('SupplyStock'),('RoomAssets'),
                    ('InventoryJournal'),('PriceDecisions'),('RoomSearchViews')
                ) AS required_tables(table_name)
                WHERE OBJECT_ID('dbo.' + table_name,'U') IS NULL
            )
        THEN 1 ELSE 0 END
        """;
    private final SqlOpener connections;
    private final LongSupplier clock;
    private Check cached;

    public DatabaseReadiness() { this(() -> DBConnection.getConnection(3), System::nanoTime); }
    DatabaseReadiness(SqlOpener connections, LongSupplier clock) {
        this.connections=connections;this.clock=clock;
    }

    public synchronized boolean isReady() {
        long now=clock.getAsLong();
        if(cached!=null && now-cached.completedAt()<CACHE_NANOS) return cached.ready();
        boolean ready;
        try(var connection=connections.open();var statement=connection.createStatement()) {
            statement.setQueryTimeout(2);
            try(var rows=statement.executeQuery(SCHEMA_CHECK)) { ready=rows.next() && rows.getInt(1)==1; }
        } catch(SQLException | RuntimeException error) {
            // Do not expose SQL hosts, credentials, or exception messages in a public endpoint.
            ready=false;
        }
        cached=new Check(clock.getAsLong(),ready);
        return ready;
    }
}
