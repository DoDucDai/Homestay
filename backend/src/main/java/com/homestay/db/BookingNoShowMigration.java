package com.homestay.db;

import java.sql.Connection;

/** Creates the no-show table without changing older booking records. */
public final class BookingNoShowMigration {
    private BookingNoShowMigration() {}

    static void migrate(Connection connection) throws Exception {
        AccountRegistrationMigration.runScript(connection, "/db/024_booking_no_shows.sql");
    }

    public static void main(String[] args) throws Exception {
        try (var connection = DBConnection.getConnection()) {
            migrate(connection);
        }
        System.out.println("Booking no-show schema ready.");
    }
}
