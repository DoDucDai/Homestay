package com.homestay.security;

import java.time.*;
import java.util.Objects;
import org.springframework.boot.SpringApplication;

/** Existing date-based HTTP fixtures run at a deterministic valid afternoon check-in. */
final class TestStayClock {
    static void install(SpringApplication application) {
        ZoneId zone=ZoneId.of("Asia/Ho_Chi_Minh");
        Clock clock=Clock.fixed(LocalDate.now(zone).atTime(15,0).atZone(zone).toInstant(),zone);
        application.addInitializers(context -> context.getBeanFactory().registerSingleton("testStayClock",Objects.requireNonNull(clock)));
    }
}
