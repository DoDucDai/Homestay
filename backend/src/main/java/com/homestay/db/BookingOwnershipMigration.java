package com.homestay.db;

import java.sql.Connection;

/** Add ownership without assigning any legacy booking to an account. */
public final class BookingOwnershipMigration {
    private BookingOwnershipMigration() {}

    public static void migrate(Connection connection) throws Exception {
        AccountRegistrationMigration.runScript(connection,"/db/010_booking_ownership.sql");
    }

    public static void main(String[] args) throws Exception {
        try(var connection=DBConnection.getConnection()) { migrate(connection); }
        System.out.println("Booking ownership schema ready; legacy ownership remains unchanged.");
    }
}
