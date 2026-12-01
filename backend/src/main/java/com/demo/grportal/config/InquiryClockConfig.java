package com.demo.grportal.config;

import java.time.Clock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Supply real time until the later mutable demo-clock slice replaces this bean. */
@Configuration
public class InquiryClockConfig {
    /** Allow a test or future authoritative clock bean to replace the real UTC source. */
    @Bean @ConditionalOnMissingBean(Clock.class)
    public Clock inquiryClock() { return Clock.systemUTC(); }
}
