package com.homestay.installer;

import com.homestay.db.DBConnection;
import com.homestay.db.BookingDeskMigration;
import com.homestay.db.HourlyPricingMigration;

/** An offline setup entry point, deliberately unavailable as an HTTP endpoint. */
public final class LocalPricingSetup {
    public static void main(String[] args) throws Exception {
        if (!"HomestayLocal".equals(System.getenv("DB_NAME"))
                || !"127.0.0.1".equals(System.getenv("DB_HOST"))) {
            throw new IllegalStateException("Installer requires its own loopback database.");
        }
        try (var connection = DBConnection.getConnection(); var statement = connection.prepareStatement(
                "SELECT CONVERT(nvarchar(80),value) FROM sys.extended_properties WHERE class=0 AND name=N'HomestayInstallerId'")) {
            try (var rows = statement.executeQuery()) {
                if (!rows.next() || !rows.getString(1).equals(System.getenv("HOMESTAY_INSTALL_ID"))) {
                    throw new IllegalStateException("Database is not owned by this installation.");
                }
            }
            HourlyPricingMigration.migrate(connection);
            BookingDeskMigration.migrate(connection);
        }
        System.out.println("Local pricing schema ready.");
    }
}
