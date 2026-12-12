package com.homestay.db;

import java.sql.Connection;

/** Additive schema changes needed by the current booking and front-desk screens. */
public final class BookingDeskMigration {
    private BookingDeskMigration() { }

    public static void migrate(Connection connection) throws Exception {
        BookingNoShowMigration.migrate(connection);
        AccountRegistrationMigration.runScript(connection,"/db/025_operations_read_indexes.sql");
        AccountRegistrationMigration.runScript(connection,"/db/026_customer_birth_dates.sql");
        try (var statement=connection.createStatement()) {
            HourlyPricingMigration.addHolidayPricing(statement);
        }
        AccountRegistrationMigration.runScript(connection,"/db/027_room_availability_watches.sql");
        AccountRegistrationMigration.runScript(connection,"/db/028_booking_reminders.sql");
        AccountRegistrationMigration.runScript(connection,"/db/029_front_desk_access.sql");
        AccountRegistrationMigration.runScript(connection,"/db/030_desk_handover.sql");
        AccountRegistrationMigration.runScript(connection,"/db/031_vnpay_sandbox.sql");
        AccountRegistrationMigration.runScript(connection,"/db/032_property_room_photos.sql");
        AccountRegistrationMigration.runScript(connection,"/db/033_room_reviews_favorites.sql");
        AccountRegistrationMigration.runScript(connection,"/db/034_vouchers.sql");
        AccountRegistrationMigration.runScript(connection,"/db/035_arrival_codes.sql");
        AccountRegistrationMigration.runScript(connection,"/db/036_operating_performance.sql");
        AccountRegistrationMigration.runScript(connection,"/db/037_guest_operations.sql");
    }

    public static void main(String[] args) throws Exception {
        try (var connection = DBConnection.getConnection()) {
            migrate(connection);
        }
        System.out.println("Booking desk schema ready.");
    }
}
