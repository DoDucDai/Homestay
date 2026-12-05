package com.homestay.db;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.homestay.HourlyPricingStartup;
import com.homestay.security.SecurityConfig;
import java.nio.file.*;
import java.sql.*;
import java.util.*;

/** Runs only against an explicitly named disposable local restore, never the demo DB. */
public final class SharedDemoMigrationChecks {
    private static final ObjectMapper JSON = new ObjectMapper();
    public record TableState(String table, List<String> columns, List<String> orderColumns,
                             long rowCount, String sha256) {}
    public record Snapshot(String database, List<TableState> tables) {}

    private static String testDatabase() {
        String host = System.getenv("DB_HOST"), database = System.getenv("DB_NAME");
        if (!Set.of("127.0.0.1", "localhost", "::1").contains(host == null ? "" : host)
                || database == null || !database.matches("HomestaySharedDemoTest_[0-9a-f]{12}")) {
            throw new IllegalArgumentException("Refusing migration checks outside a disposable local shared-demo database.");
        }
        return database;
    }

    private static String identifier(String value) { return "[" + value.replace("]", "]]") + "]"; }

    private static List<String> names(Connection c, String sql, String table) throws SQLException {
        var result = new ArrayList<String>();
        try (var s = c.prepareStatement(sql)) {
            s.setString(1, table);
            try (var r = s.executeQuery()) { while (r.next()) result.add(r.getString(1)); }
        }
        return result;
    }

    private static List<String> columns(Connection c, String table) throws SQLException {
        return names(c, "SELECT c.name FROM sys.columns c JOIN sys.tables t ON t.object_id=c.object_id "
                + "WHERE SCHEMA_NAME(t.schema_id)='dbo' AND t.name=? ORDER BY c.column_id", table);
    }

    private static List<String> primaryColumns(Connection c, String table) throws SQLException {
        return names(c, "SELECT c.name FROM sys.indexes i JOIN sys.index_columns k "
                + "ON k.object_id=i.object_id AND k.index_id=i.index_id JOIN sys.columns c "
                + "ON c.object_id=k.object_id AND c.column_id=k.column_id JOIN sys.tables t "
                + "ON t.object_id=i.object_id WHERE i.is_primary_key=1 AND SCHEMA_NAME(t.schema_id)='dbo' "
                + "AND t.name=? ORDER BY k.key_ordinal", table);
    }

    private static Snapshot snapshot(Connection c, String database, Snapshot baseline) throws SQLException {
        var layouts = new ArrayList<TableState>();
        if (baseline == null) {
            try (var s = c.createStatement(); var r = s.executeQuery(
                    "SELECT name FROM sys.tables WHERE SCHEMA_NAME(schema_id)='dbo' ORDER BY name")) {
                while (r.next()) layouts.add(new TableState(r.getString(1), List.of(), List.of(), 0, ""));
            }
        } else {
            if (!database.equals(baseline.database())) throw new IllegalArgumentException("Snapshot belongs to another database.");
            layouts.addAll(baseline.tables());
        }
        var result = new ArrayList<TableState>();
        for (var layout : layouts) {
            var available = columns(c, layout.table());
            var selected = baseline == null ? available : layout.columns();
            var order = baseline == null ? primaryColumns(c, layout.table()) : layout.orderColumns();
            if (order.isEmpty()) order = selected;
            if (selected.isEmpty() || !available.containsAll(selected) || !selected.containsAll(order))
                throw new IllegalStateException("Missing original columns: " + layout.table());
            String fields = String.join(",", selected.stream().map(SharedDemoMigrationChecks::identifier).toList());
            String ordering = String.join(",", order.stream().map(SharedDemoMigrationChecks::identifier).toList());
            String table = "dbo." + identifier(layout.table());
            String sql = "SELECT (SELECT COUNT_BIG(*) FROM " + table + "),CONVERT(varchar(64),"
                    + "HASHBYTES('SHA2_256',(SELECT " + fields + " FROM " + table + " ORDER BY " + ordering
                    + " FOR JSON PATH,INCLUDE_NULL_VALUES)),2)";
            try (var s = c.createStatement(); var r = s.executeQuery(sql)) {
                r.next();
                result.add(new TableState(layout.table(), List.copyOf(selected), List.copyOf(order),
                        r.getLong(1), r.getString(2)));
            }
        }
        return new Snapshot(database, result);
    }

    private static void requireTargetSchema(Connection c) throws SQLException {
        for (String table : List.of("GuestQuotes", "GuestBookingReservations", "PaymentEntries", "BookingNoShows")) {
            try (var s = c.prepareStatement("SELECT OBJECT_ID(?, 'U')")) {
                s.setString(1, "dbo." + table);
                try (var r = s.executeQuery()) {
                    r.next(); if (r.getObject(1) == null) throw new IllegalStateException("Missing target table: " + table);
                }
            }
        }
        try (var s = c.createStatement(); var r = s.executeQuery(
                "SELECT COL_LENGTH('dbo.Bookings','booker_user_id'),"
                + "COL_LENGTH('dbo.Bookings','scheduled_start_at'),COL_LENGTH('dbo.Customers','birth_date')")) {
            r.next();
            for (int n = 1; n <= 3; n++) if (r.getObject(n) == null)
                throw new IllegalStateException("Target booking/customer columns are missing.");
        }
    }

    public static void main(String[] args) throws Exception {
        String database = testDatabase(); // Guard before reading files or opening any connection.
        if (args.length == 1 && args[0].equals("production-accounts")) {
            try (var c = DBConnection.getConnection()) {
                if (!database.equals(c.getCatalog())) throw new IllegalStateException("Unexpected database catalog.");
            }
            // Check real restored credentials using the production rule, without a production SQL connection.
            var environment = new org.springframework.core.env.StandardEnvironment();
            environment.setActiveProfiles("prod");
            new SecurityConfig().checkAccountMigration(environment).run(null);
            System.out.println("Restored accounts pass the production credential rule; no account was changed.");
        } else if (args.length == 1 && args[0].equals("migrate")) {
            try (var c = DBConnection.getConnection()) {
                if (!database.equals(c.getCatalog())) throw new IllegalStateException("Unexpected database catalog.");
            }
            // Reuse the production sequence without starting Spring, mail, web servers, or demo-account seeds.
            new HourlyPricingStartup(null).run(null);
            try (var c = DBConnection.getConnection()) { requireTargetSchema(c); }
            System.out.println("Shared demo migration applied to disposable database.");
        } else if ((args.length == 2 || args.length == 3) && args[0].equals("snapshot")) {
            Snapshot baseline = args.length == 3 ? JSON.readValue(Path.of(args[2]).toFile(), Snapshot.class) : null;
            try (var c = DBConnection.getConnection()) {
                if (!database.equals(c.getCatalog())) throw new IllegalStateException("Unexpected database catalog.");
                var state = snapshot(c, database, baseline);
                JSON.writerWithDefaultPrettyPrinter().writeValue(Path.of(args[1]).toFile(), state);
                System.out.println("Snapshot saved: " + state.tables().size() + " tables; no row values exported.");
            }
        } else throw new IllegalArgumentException("Use migrate, production-accounts or snapshot OUTPUT [BASELINE].");
    }
}
