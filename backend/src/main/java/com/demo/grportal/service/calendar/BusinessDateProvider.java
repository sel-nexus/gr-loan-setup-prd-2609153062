package com.demo.grportal.service.calendar;

import java.time.*;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.stereotype.Service;

/** Read injected time and supply New York activity dates without an override or calendar API. */
@Service
public class BusinessDateProvider {
    public static final ZoneId ZONE = ZoneId.of("America/New_York");
    private final Clock clock;
    private static final Set<LocalDate> HOLIDAYS = Stream.of(
        "2026-01-01","2026-01-19","2026-02-16","2026-04-03","2026-05-25","2026-06-19","2026-07-03","2026-09-07","2026-11-26","2026-12-25",
        "2027-01-01","2027-01-18","2027-02-15","2027-03-26","2027-05-31","2027-06-18","2027-07-05","2027-09-06","2027-11-25","2027-12-24")
        .map(LocalDate::parse).collect(Collectors.toUnmodifiableSet());
    /** Inject the sole time source. */
    public BusinessDateProvider(Clock clock) { this.clock = clock; }
    /** Describe the current date and computed blackout using one clock read. */
    public record DateState(LocalDate businessDate, OffsetDateTime now, String zone, Blackout blackout) {}
    /** Separate blackout release from the following business trade date. */
    public record Blackout(boolean active, LocalDate releaseDate, LocalDate tradeDate) {}
    /** Read the current instant once, independent of the container time zone. */
    public DateState current() {
        var now = clock.instant().atZone(ZONE);
        var date = now.toLocalDate();
        var month = YearMonth.from(date);
        for (var candidate : new YearMonth[]{month.minusMonths(1), month}) {
            var startDate = candidate.atDay(26);
            while (!isBusinessDay(startDate)) startDate = startDate.minusDays(1);
            var release = candidate.plusMonths(1).atDay(1);
            while (!isBusinessDay(release)) release = release.plusDays(1);
            var start = startDate.atTime(16,0).atZone(ZONE);
            var end = release.atTime(23,59,59).atZone(ZONE);
            if (!now.isBefore(start) && !now.isAfter(end)) {
                var trade = release.plusDays(1);
                while (!isBusinessDay(trade)) trade = trade.plusDays(1);
                return new DateState(date, now.toOffsetDateTime(), ZONE.getId(), new Blackout(true, release, trade));
            }
        }
        return new DateState(date, now.toOffsetDateTime(), ZONE.getId(), new Blackout(false, null, date));
    }
    /** Recognize supplied exchange holidays and weekends for seed and activity computations. */
    public static boolean isBusinessDay(LocalDate date) {
        return date.getDayOfWeek() != DayOfWeek.SATURDAY && date.getDayOfWeek() != DayOfWeek.SUNDAY && !HOLIDAYS.contains(date);
    }
}
