package com.demo.grportal.config;

import java.time.Clock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Wire the authoritative mutable clock while retaining Clock replacement in tests. */
@Configuration
public class InquiryClockConfig {
    /** Allow a test or future authoritative clock bean to replace the real UTC source. */
    @Bean @ConditionalOnMissingBean(Clock.class)
    public MutableClock inquiryClock() { return new MutableClock(); }
}
