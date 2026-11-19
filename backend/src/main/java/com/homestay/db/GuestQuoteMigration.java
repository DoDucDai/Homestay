package com.homestay.db;

import java.sql.Connection;

public final class GuestQuoteMigration {
    private GuestQuoteMigration() {}
    public static void migrate(Connection connection) throws Exception {
        AccountRegistrationMigration.runScript(connection,"/db/013_guest_quotes.sql");
    }
    public static void main(String[] args) throws Exception {
        try(var connection=DBConnection.getConnection()) { migrate(connection); }
        System.out.println("Guest quote schema ready; existing business records preserved.");
    }
}
