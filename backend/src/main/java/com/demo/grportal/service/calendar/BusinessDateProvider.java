package com.demo.grportal.service.calendar;

import java.time.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/** Read one injected instant and delegate all calendar policy to the shared service. */
@Service
public class BusinessDateProvider {
    public static final ZoneId ZONE = ZoneId.of("America/New_York");
    private final Clock clock;
    private final BusinessCalendarService calendar;
    /** Preserve explicit Clock construction for inquiry and context consumers. */
    public BusinessDateProvider(Clock clock) { this(clock, new BusinessCalendarService()); }
    /** Inject the sole time source and the shared immutable calendar. */
    @Autowired
    public BusinessDateProvider(Clock clock, BusinessCalendarService calendar) { this.clock = clock; this.calendar = calendar; }
    /** Describe one authoritative date snapshot, including an unrolled calendar date on holidays. */
    public record DateState(LocalDate businessDate, OffsetDateTime now, String zone, Blackout blackout) {}
    /** Separate the blackout end-day release from the following business trade day. */
    public record Blackout(boolean active, LocalDate releaseDate, LocalDate tradeDate) {}
    /** Read once independently of the container zone. */
    public DateState current() {
        var instant = clock.instant();
        var now = instant.atZone(ZONE);
        return new DateState(now.toLocalDate(), now.toOffsetDateTime(), ZONE.getId(), calendar.blackout(instant));
    }
    /** Keep existing seed validation on the centralized packaged calendar. */
    public static boolean isBusinessDay(LocalDate date) { return BusinessCalendarService.packagedBusinessDay(date); }
}
