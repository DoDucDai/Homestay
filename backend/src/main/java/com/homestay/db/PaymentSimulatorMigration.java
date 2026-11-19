package com.homestay.db;
import java.sql.Connection;
public final class PaymentSimulatorMigration {
    private PaymentSimulatorMigration() {}
    public static void migrate(Connection connection)throws Exception {AccountRegistrationMigration.runScript(connection,"/db/017_payment_simulator.sql");}
}
