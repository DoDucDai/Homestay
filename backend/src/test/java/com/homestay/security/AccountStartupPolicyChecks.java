package com.homestay.security;

import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import java.util.HashMap;

public final class AccountStartupPolicyChecks {
    private static int checks;
    private static void rejected(Runnable action) {
        try { action.run(); } catch (IllegalStateException expected) { checks++; return; }
        throw new AssertionError("Expected account startup rejection.");
    }
    public static void main(String[] args) {
        var encoder = PasswordHashing.encoder();
        String weak = encoder.encode("123456"), strong = encoder.encode("Private-test-value!42");
        var normal = new AccountStartupPolicy(true, false, "");
        rejected(() -> normal.validate("admindemo", "admin", weak, PasswordHashing.SCHEME));
        rejected(() -> normal.validate("khachdemo", "customer", weak, PasswordHashing.SCHEME));
        var demo = new AccountStartupPolicy(true, true, "123456");
        demo.validate("admindemo", "admin", weak, PasswordHashing.SCHEME); checks++;
        demo.validate("khachdemo", "customer", weak, PasswordHashing.SCHEME); checks++;
        rejected(() -> demo.validate("khachdemo", "admin", weak, PasswordHashing.SCHEME));
        rejected(() -> demo.validate("admindemo", "customer", weak, PasswordHashing.SCHEME));
        rejected(() -> demo.validate("another-admin", "admin", weak, PasswordHashing.SCHEME));
        rejected(() -> demo.validate("ADMInDEMO", "admin", weak, PasswordHashing.SCHEME));
        rejected(() -> demo.validate("admindemo", "ADMIN", weak, PasswordHashing.SCHEME));
        rejected(() -> new AccountStartupPolicy(true, true, ""));
        rejected(() -> new AccountStartupPolicy(true, true, " "));
        rejected(() -> new AccountStartupPolicy(true, true, "different").validate("admindemo", "admin", weak, PasswordHashing.SCHEME));
        rejected(() -> demo.validate("admindemo", "admin", "123456", PasswordHashing.SCHEME));
        rejected(() -> demo.validate("admindemo", "admin", weak, "unsupported"));
        normal.validate("real-admin", "admin", strong, PasswordHashing.SCHEME); checks++;
        demo.validate("real-admin", "admin", strong, PasswordHashing.SCHEME); checks++;
        new AccountStartupPolicy(false, false, "").validate("local-user", "admin", weak, PasswordHashing.SCHEME); checks++;
        var environment = new StandardEnvironment();
        environment.getPropertySources().remove("systemEnvironment");
        environment.getPropertySources().remove("systemProperties");
        environment.setActiveProfiles("prod");
        rejected(() -> AccountStartupPolicy.from(environment).validate("admindemo", "admin", weak, PasswordHashing.SCHEME));
        var demoProperties = new HashMap<String, Object>();
        demoProperties.put("DEMO_ACCOUNTS_ENABLED", "true");
        demoProperties.put("DEMO_ACCOUNT_PASSWORD", "123456");
        environment.getPropertySources().addFirst(new MapPropertySource("test", demoProperties));
        AccountStartupPolicy.from(environment).validate("admindemo", "admin", weak, PasswordHashing.SCHEME); checks++;
        System.out.println("PASS " + checks + " account startup checks; no database or account writes.");
    }
}
