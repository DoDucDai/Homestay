package com.homestay.db;
import java.sql.Connection;
public final class PaymentLedgerMigration {
    private PaymentLedgerMigration() {}
    public static void migrate(Connection connection)throws Exception {AccountRegistrationMigration.runScript(connection,"/db/016_payment_ledger.sql");}
    public static void main(String[] args)throws Exception {try(var c=DBConnection.getConnection()){migrate(c);}System.out.println("Payment ledger ready; historical invoices preserved.");}
}
