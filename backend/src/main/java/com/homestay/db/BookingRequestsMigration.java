package com.homestay.db;
import java.sql.Connection;
public final class BookingRequestsMigration {
    private BookingRequestsMigration() {}
    public static void migrate(Connection connection)throws Exception {AccountRegistrationMigration.runScript(connection,"/db/018_booking_requests.sql");}
}
