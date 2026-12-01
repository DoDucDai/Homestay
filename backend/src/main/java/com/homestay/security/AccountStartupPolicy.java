package com.homestay.security;

import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.security.crypto.password.PasswordEncoder;

/** Validates existing accounts only; never provisions or resets credentials. */
final class AccountStartupPolicy {
    private final boolean production;
    private final boolean demoEnabled;
    private final String demoPassword;
    private final PasswordEncoder encoder = PasswordHashing.encoder();

    AccountStartupPolicy(boolean production, boolean demoEnabled, String demoPassword) {
        this.production = production;
        this.demoEnabled = demoEnabled;
        this.demoPassword = demoPassword == null ? "" : demoPassword;
        if (production && demoEnabled && this.demoPassword.isBlank()) {
            throw new IllegalStateException("Explicit demo mode requires DEMO_ACCOUNT_PASSWORD.");
        }
    }

    static AccountStartupPolicy from(Environment environment) {
        return new AccountStartupPolicy(environment.acceptsProfiles(Profiles.of("prod")),
                "true".equalsIgnoreCase(environment.getProperty("DEMO_ACCOUNTS_ENABLED", "false").trim()),
                environment.getProperty("DEMO_ACCOUNT_PASSWORD", ""));
    }

    void validate(String username, String role, String password, String scheme) {
        if (!PasswordHashing.SCHEME.equals(scheme) || !PasswordHashing.validHash(password)) {
            throw new IllegalStateException("Account password migration required. Stop writes and run scripts/migrate-passwords.ps1 after SQL migration 004.");
        }
        if (!production || !encoder.matches("123456", password)) return;
        boolean namedDemo = ("admindemo".equals(username) && "admin".equals(role))
                || ("khachdemo".equals(username) && "customer".equals(role));
        if (demoEnabled && namedDemo && encoder.matches(demoPassword, password)) return;
        throw new IllegalStateException("Production contains default credentials outside the explicitly configured demo accounts.");
    }
}
