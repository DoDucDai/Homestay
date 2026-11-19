package com.homestay.db;
import java.sql.Connection;
/** Forward-only additive release; old business rows and final invoice snapshots are untouched. */
public final class OperationsReleaseMigration {
    private OperationsReleaseMigration() {}
    public static void migrate(Connection c)throws Exception {
        PaymentLedgerMigration.migrate(c);PaymentSimulatorMigration.migrate(c);BookingRequestsMigration.migrate(c);RoomHousekeepingMigration.migrate(c);AccountRegistrationMigration.runScript(c,"/db/020_operations_indexes.sql");AccountRegistrationMigration.runScript(c,"/db/021_stay_exceptions.sql");
        AccountRegistrationMigration.runScript(c,"/db/022_arrival_profiles.sql");
        AccountRegistrationMigration.runScript(c,"/db/023_desk_and_posting.sql");
        AccountRegistrationMigration.runScript(c,"/db/024_booking_no_shows.sql");
    }
    public static void main(String[] args)throws Exception {try(var c=DBConnection.getConnection()){migrate(c);}System.out.println("Operations/payment release schema ready.");}
}
