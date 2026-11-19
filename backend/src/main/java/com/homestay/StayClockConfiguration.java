package com.homestay;

import java.time.*;
import org.springframework.context.annotation.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;

@Configuration
public class StayClockConfiguration {
    @Bean @ConditionalOnMissingBean(Clock.class)
    Clock stayClock() { return Clock.system(ZoneId.of("Asia/Ho_Chi_Minh")); }
}
