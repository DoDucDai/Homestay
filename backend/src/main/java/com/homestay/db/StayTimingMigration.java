package com.homestay.db;

import java.sql.Connection;

public final class StayTimingMigration {
    private StayTimingMigration() {}
    public static void migrate(Connection connection) throws Exception {
        AccountRegistrationMigration.runScript(connection,"/db/011_stay_timing.sql");
    }
    public static void main(String[] args) throws Exception {
        try(var connection=DBConnection.getConnection()) { migrate(connection); }
        System.out.println("Stay timing schema ready; historical prices and unknown actual times preserved.");
    }
}
