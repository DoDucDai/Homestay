package com.homestay.db;
import java.sql.Connection;
public final class GuestServicesMigration {
    private GuestServicesMigration() {}
    public static void migrate(Connection connection)throws Exception {AccountRegistrationMigration.runScript(connection,"/db/015_guest_services.sql");}
    public static void main(String[] args)throws Exception {try(var connection=DBConnection.getConnection()){migrate(connection);}System.out.println("Guest service policies and requests ready; existing service data preserved.");}
}
