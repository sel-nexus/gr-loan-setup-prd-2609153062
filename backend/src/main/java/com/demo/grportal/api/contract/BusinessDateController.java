package com.demo.grportal.api.contract;

import com.demo.grportal.config.CorrelationFilter;
import com.demo.grportal.service.calendar.BusinessDateProvider;
import jakarta.servlet.http.HttpServletRequest;
import java.time.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/** Expose authoritative calendar state only to authenticated sessions. */
@RestController
@RequestMapping("/api/business-date")
public class BusinessDateController {
    private final BusinessDateProvider dates;
    /** Inject the shared date provider, not a second clock. */
    public BusinessDateController(BusinessDateProvider dates) { this.dates = dates; }
    /** Carry the exact public date contract and correlation metadata. */
    public record Response(LocalDate businessDate, OffsetDateTime now, String zone, boolean blackoutActive,
            LocalDate blackoutReleaseDate, String correlationId) {}
    /** Delegate to a single clock snapshot after session authorization. */
    @GetMapping
    @PreAuthorize("isAuthenticated()")
    public Response current(HttpServletRequest request) {
        var state = dates.current();
        return new Response(state.businessDate(), state.now(), state.zone(), state.blackout().active(),
            state.blackout().releaseDate(), (String) request.getAttribute(CorrelationFilter.ATTRIBUTE));
    }
}
