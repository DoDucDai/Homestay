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
            try(var rows=statement.executeQuery("SELECT 1")) { ready=rows.next() && rows.getInt(1)==1; }
        } catch(SQLException | RuntimeException error) {
            // Do not expose SQL hosts, credentials, or exception messages in a public endpoint.
            ready=false;
        }
        cached=new Check(clock.getAsLong(),ready);
        return ready;
    }
}
