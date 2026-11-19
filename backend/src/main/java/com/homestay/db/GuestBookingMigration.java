package com.homestay.db;
import java.sql.Connection;
public final class GuestBookingMigration {
    private GuestBookingMigration() {}
    public static void migrate(Connection connection) throws Exception { AccountRegistrationMigration.runScript(connection,"/db/014_guest_booking_confirmation.sql"); }
    public static void main(String[] args) throws Exception {
        try(var connection=DBConnection.getConnection()){migrate(connection);}
        System.out.println("Guest confirmation schema ready; historical identities and bookings preserved.");
    }
}
