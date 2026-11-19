package com.homestay.db;
import java.sql.Connection;
public final class RoomHousekeepingMigration {
    private RoomHousekeepingMigration() {}
    public static void migrate(Connection connection)throws Exception {AccountRegistrationMigration.runScript(connection,"/db/019_room_housekeeping.sql");}
}
