package com.demo.grportal.service.calendar;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.InputStream;
import java.time.*;
import java.util.*;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

/** Centralize exchange holidays and reusable blackout and trade-date rules. */
@Service
public class BusinessCalendarService {
    private static final Set<LocalDate> PACKAGED = packagedHolidays();
    private final Set<LocalDate> holidays;
    /** Reuse the validated immutable packaged holiday catalog. */
    public BusinessCalendarService() { holidays = PACKAGED; }
    /** Validate an isolated seed stream without modifying the application catalog.
     * Raises: IllegalStateException for invalid packaged dates or structure.
     */
    public BusinessCalendarService(InputStream input) { holidays = readHolidays(input); }
    /** Load the sole holiday file, keeping filesystem details out of errors. */
    private static Set<LocalDate> packagedHolidays() {
        try (var input = new ClassPathResource("stub-data/nyse-holidays.json").getInputStream()) {
            return readHolidays(input);
        } catch (Exception error) { throw new IllegalStateException("Invalid packaged calendar."); }
    }
    /** Reject malformed, duplicate, weekend and incorrectly grouped holiday dates. */
    private static Set<LocalDate> readHolidays(InputStream input) {
        try {
            var root = new ObjectMapper().readTree(input);
            if (!root.isObject() || root.size() != 2 || !root.has("2026") || !root.has("2027")) throw new IllegalArgumentException();
            var dates = new HashSet<LocalDate>();
            for (var year : List.of("2026", "2027")) {
                var entries = root.get(year);
                if (!entries.isArray() || entries.size() != 10) throw new IllegalArgumentException();
                for (var entry : entries) {
                    if (!entry.isTextual() || !entry.asText().matches(year + "-\\d{2}-\\d{2}")) throw new IllegalArgumentException();
                    var date = LocalDate.parse(entry.asText());
                    if (date.getDayOfWeek() == DayOfWeek.SATURDAY || date.getDayOfWeek() == DayOfWeek.SUNDAY || !dates.add(date)) throw new IllegalArgumentException();
                }
            }
            return Set.copyOf(dates);
        } catch (Exception error) { throw new IllegalStateException("Invalid packaged calendar."); }
    }
    /** Recognize weekends and the supplied observed exchange holidays. */
    public boolean isBusinessDay(LocalDate date) {
        return date != null && date.getDayOfWeek() != DayOfWeek.SATURDAY && date.getDayOfWeek() != DayOfWeek.SUNDAY && !holidays.contains(date);
    }
    /** Preserve the historical static seed-validation entry point against the same catalog. */
    static boolean packagedBusinessDay(LocalDate date) { return new BusinessCalendarService().isBusinessDay(date); }
    /** Find the first business day on or after a calendar date. */
    public LocalDate onOrAfter(LocalDate date) {
        Objects.requireNonNull(date);
        while (!isBusinessDay(date)) date = date.plusDays(1);
        return date;
    }
    /** Return inclusive blackout state with end-day release and following business trade day. */
    public BusinessDateProvider.Blackout blackout(Instant instant) {
        var now = instant.atZone(BusinessDateProvider.ZONE);
        var month = YearMonth.from(now);
        for (var candidate : new YearMonth[]{month.minusMonths(1), month}) {
            var startDate = candidate.atDay(26);
            while (!isBusinessDay(startDate)) startDate = startDate.minusDays(1);
            var release = onOrAfter(candidate.plusMonths(1).atDay(1));
            var start = startDate.atTime(16, 0).atZone(BusinessDateProvider.ZONE).toInstant();
            var end = release.atTime(23, 59, 59).atZone(BusinessDateProvider.ZONE).toInstant();
            if (!instant.isBefore(start) && !instant.isAfter(end))
                return new BusinessDateProvider.Blackout(true, release, onOrAfter(release.plusDays(1)));
        }
        return new BusinessDateProvider.Blackout(false, null, now.toLocalDate());
    }
    /** Validate the inclusive calendar-day window and forced blackout trade date.
     * Args: tradeDate is submitted ISO date; state is one authoritative clock snapshot.
     * Returns: False for missing, holiday, weekend, out-of-range or wrong blackout dates.
     */
    public boolean isValidTradeDate(LocalDate tradeDate, BusinessDateProvider.DateState state) {
        return isBusinessDay(tradeDate) && !tradeDate.isBefore(state.businessDate().minusDays(60))
            && !tradeDate.isAfter(state.businessDate().plusDays(30))
            && (!state.blackout().active() || tradeDate.equals(state.blackout().tradeDate()));
    }
}
