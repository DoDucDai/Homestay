package com.homestay.security;

import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;

/** Offline preparation only. The owner must review and execute the credential change. */
public final class DemoAccountResetSql {
    public static void main(String[] args) throws Exception {
        if (args.length != 1 || !args[0].endsWith(".sql"))
            throw new IllegalArgumentException("Supply a new private .sql output file; this utility never connects to SQL.");
        var encoder = PasswordHashing.encoder();
        String admin = encoder.encode("123456"), customer = encoder.encode("123456");
        if (!PasswordHashing.validHash(admin) || !PasswordHashing.validHash(customer)
                || !encoder.matches("123456", admin) || !encoder.matches("123456", customer))
            throw new IllegalStateException("Could not prepare supported demo password hashes.");
        String sql = """
            -- Owner-reviewed, one-time demo reset. Backup created 2026-12-01 before this change.
            -- Only admindemo (id 2/admin) and khachdemo (id 3/customer).
            -- Keep roles, customer links, email addresses and verification state unchanged.
            -- Invalidate their existing sessions and outstanding OTP/reset challenges.
            SET NOCOUNT ON;
            SET XACT_ABORT ON;
            IF DB_NAME() COLLATE Latin1_General_100_BIN2 <> N'homestaymochi'
                THROW 51000, 'Wrong database: stop without changes.', 1;
            BEGIN TRY
                BEGIN TRANSACTION;
                IF NOT EXISTS (SELECT 1 FROM dbo.Users WITH (UPDLOCK,HOLDLOCK)
                    WHERE user_id=2 AND username COLLATE Latin1_General_100_BIN2=N'admindemo'
                    AND role COLLATE Latin1_General_100_BIN2='admin' AND auth_version=1 AND email_version=1)
                    THROW 51001, 'Admin identity or version changed: audit again before resetting.', 1;
                IF NOT EXISTS (SELECT 1 FROM dbo.Users WITH (UPDLOCK,HOLDLOCK)
                    WHERE user_id=3 AND username COLLATE Latin1_General_100_BIN2=N'khachdemo'
                    AND role COLLATE Latin1_General_100_BIN2='customer' AND auth_version=0 AND email_version=0)
                    THROW 51002, 'Customer identity or version changed: audit again before resetting.', 1;
                UPDATE dbo.Users SET password=N'%s', password_scheme='pbkdf2-v58', auth_version=auth_version+1
                    WHERE user_id=2;
                IF @@ROWCOUNT<>1 THROW 51003, 'Unexpected admin update count.', 1;
                UPDATE dbo.Users SET password=N'%s', password_scheme='pbkdf2-v58', auth_version=auth_version+1
                    WHERE user_id=3;
                IF @@ROWCOUNT<>1 THROW 51004, 'Unexpected customer update count.', 1;
                UPDATE dbo.AccountChallenges SET used_at=SYSUTCDATETIME()
                    WHERE user_id IN (2,3) AND used_at IS NULL;
                COMMIT TRANSACTION;
                SELECT user_id,username,role,auth_version,email_version,
                    CASE WHEN email_verified_at IS NOT NULL THEN 1 ELSE 0 END AS email_verified
                    FROM dbo.Users ORDER BY user_id;
            END TRY
            BEGIN CATCH
                IF XACT_STATE()<>0 ROLLBACK TRANSACTION;
                THROW;
            END CATCH;
            """.formatted(admin, customer);
        var output = Path.of(args[0]);
        Files.createFile(output, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        Files.writeString(output, sql);
        System.out.println("Prepared a private SQL file for the owner; no database connection or account write occurred.");
    }
}
