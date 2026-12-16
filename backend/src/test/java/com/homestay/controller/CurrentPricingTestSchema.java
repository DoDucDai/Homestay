package com.homestay.controller;

import com.homestay.db.HourlyPricingMigration;
import com.homestay.db.DBConnection;
import java.nio.file.*;
import java.sql.*;
import java.time.Clock;
import java.util.Map;

/** Bring disposable legacy fixtures up to the pricing schema used at application startup. */
// NOTE KIỂM THỬ: Hàm hỗ trợ nâng schema giá của dữ liệu kiểm thử cũ lên phiên bản mà ứng dụng đang sử dụng.
// File này thuộc src/test, không phải endpoint và không nằm trong mã nghiệp vụ chạy phục vụ người dùng.
final class CurrentPricingTestSchema {
    private CurrentPricingTestSchema() {}
    static void execute(Statement statement,String batch) throws SQLException {
        boolean results=statement.execute(batch);
        while(results || statement.getUpdateCount()!=-1) {
            if(results)try(var rows=statement.getResultSet()) { while(rows.next()) {} }
            results=statement.getMoreResults();
        }
    }
    static void migrate(Connection connection) throws Exception {
        if(!connection.getCatalog().matches("Homestay(?:Fix02|Core0[123])Test_[a-f0-9]{32}"))
            throw new IllegalStateException("Refusing migration outside disposable test database");
        boolean autoCommit=connection.getAutoCommit();
        try {
            try(var statement=connection.createStatement()) {
                for(String batch:Files.readString(Path.of("../database/migrations/006_hourly_bookings.sql")).split("(?im)^\\s*GO\\s*$")) {
                    if(batch.isBlank())continue;
                    execute(statement,batch);
                }
            }
            HourlyPricingMigration.migrate(connection);
            connection.setAutoCommit(true);
            try (var files=Files.list(Path.of("../database/migrations")); var statement=connection.createStatement()) {
                for (Path file : files.filter(path -> path.getFileName().toString().matches("(?:00[7-9]|01[0-9]|02[0-9]|03[0-7])_.*\\.sql")).sorted().toList()) {
                    for (String batch : Files.readString(file).split("(?im)^\\s*GO\\s*$")) {
                        if (!batch.isBlank()) execute(statement,batch);
                    }
                }
            }
        } finally { connection.setAutoCommit(autoCommit); }
    }

    static com.homestay.security.AppUser admin() throws SQLException {
        try (var connection = DBConnection.getConnection()) {
            if (!connection.getCatalog().matches("Homestay.*Test_[a-f0-9]{32}"))
                throw new IllegalStateException("Disposable test database required");
            var row = BookingWork.one(connection, "SELECT TOP(1) user_id FROM dbo.Users WHERE role='admin' ORDER BY user_id");
            if (row == null) {
                try (var statement=connection.createStatement()) { execute(statement,"IF NOT EXISTS(SELECT 1 FROM dbo.Users) DBCC CHECKIDENT (\'dbo.Users\', RESEED, 1) WITH NO_INFOMSGS"); }
                int id = BookingWork.insert(connection,
                        "INSERT dbo.Users(username,password,password_scheme,full_name,role) VALUES(?,?,?,?,?)",
                        "operations_fixture", com.homestay.security.PasswordHashing.encoder().encode("FixtureOnly@123"),
                        com.homestay.security.PasswordHashing.SCHEME, "Operations fixture", "admin");
                return new com.homestay.security.AppUser(id,"operations_fixture","","Operations fixture","admin",0);
            }
            return new com.homestay.security.AppUser(BookingWork.number(row,"user_id"),"fixture","","Operations fixture","admin",0);
        }
    }

    static void prepareArrival(int booking, Clock clock) throws Exception {
        OperationsTestSupport.readyAll();
        var actor = admin();
        try (var connection = DBConnection.getConnection()) {
            var row = BookingWork.one(connection,"SELECT customer_id,stay_revision FROM dbo.Bookings WHERE booking_id=?",booking);
            new ArrivalProfiles(clock, new PaymentLedger(clock,false)).confirm(actor,booking,Map.of(
                    "customerId",row.get("customer_id"),"expectedRevision",row.get("stay_revision"),"guests",1,"verified",true));
        }
    }

    static Map<String,Object> settle(BookingController controller, int booking) throws SQLException {
        var preview = controller.previewCheckout(booking);
        if (!Boolean.TRUE.equals(preview.get("success"))) throw new AssertionError("Checkout preview failed: " + preview);
        PaymentTestSupport.collect(booking,preview,admin());
        return Map.of("expectedGrandTotal",preview.get("grandTotal"),"expectedStayRevision",preview.get("stayRevision"));
    }

    static void clearOperations() throws SQLException {
        try (var connection = DBConnection.getConnection(); var statement = connection.createStatement()) {
            if (!connection.getCatalog().matches("Homestay.*Test_[a-f0-9]{32}"))
                throw new IllegalStateException("Disposable test database required");
            for (String table : java.util.List.of("PaymentRefundRequests","PaymentSimulatorEvents","PaymentEntries",
                    "PaymentIntents","PaymentReconciliations","DeskServiceOrders","BookingNoShows","BookingStayEvents",
                    "BookingArrivalProfiles","BookingGuestState","BookingNotices","BookingReminders","RoomAvailabilityNotices","RoomAvailabilityWatches","RoomHousekeepingEvents","RoomHousekeeping")) {
                execute(statement,"IF OBJECT_ID('dbo."+table+"','U') IS NOT NULL DELETE FROM dbo."+table);
            }
        }
    }
}
