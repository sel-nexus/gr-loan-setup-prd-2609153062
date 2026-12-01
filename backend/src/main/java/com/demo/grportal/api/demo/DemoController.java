package com.demo.grportal.api.demo;

import com.demo.grportal.api.ApiError;
import com.demo.grportal.config.CorrelationFilter;
import com.demo.grportal.service.demo.DemoControlService;
import com.demo.grportal.stub.*;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.Instant;
import java.util.Map;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/** Expose authenticated, CSRF-protected controls only when the demo profile is active. */
@RestController @Profile("demo") @RequestMapping("/api/demo") @PreAuthorize("isAuthenticated()")
public class DemoController {
    private final DemoControlService controls;
    /** Inject the single coordinated control service. */
    public DemoController(DemoControlService controls) { this.controls=controls; }
    /** Accept an explicit bounded ISO instant string. */
    public record ClockRequest(@NotBlank @Size(max=64) String now) {}
    /** Reject missing modes and unbounded synthetic latency before mutating either stub. */
    public record ModeRequest(@NotNull SetupStub.Mode setup,@NotNull DisbursementStub.Mode trigger,
            @NotNull @Min(0) @Max(10000) Long triggerLatencyMs) {}
    /** Override time and return the resulting authoritative calendar state. */
    @PutMapping("/clock")
    public ResponseEntity<?> clock(@Valid @RequestBody ClockRequest body,HttpServletRequest request) {
        try { return ok(controls.clock(Instant.parse(body.now())),request); }
        catch(java.time.format.DateTimeParseException invalid) { return invalid(request); }
    }
    /** Clear the override and return real current business time. */
    @DeleteMapping("/clock")
    public ResponseEntity<?> realClock(HttpServletRequest request) { return ok(controls.realClock(),request); }
    /** Update subsequent setup and trigger calls together. */
    @PutMapping("/stub-mode")
    public ResponseEntity<?> mode(@Valid @RequestBody ModeRequest body,HttpServletRequest request) {
        controls.modes(body.setup(),body.trigger(),body.triggerLatencyMs());
        return ok(body,request);
    }
    /** Restore baseline and clear overrides without ending authenticated sessions. */
    @PostMapping("/reset")
    public ResponseEntity<?> reset(HttpServletRequest request) { return ok(controls.reset(),request); }
    /** Return an object envelope with immutable items and request correlation. */
    @GetMapping("/disbursements")
    public ResponseEntity<?> list(@RequestParam(required=false) String loanId,HttpServletRequest request) {
        if(loanId!=null && !loanId.matches("LN[0-9]{7}")) return invalid(request);
        return ResponseEntity.ok(Map.of("items",controls.disbursements(loanId),"correlationId",correlation(request)));
    }
    /** Attach correlation without changing the authoritative payload's fields. */
    private ResponseEntity<?> ok(Object data,HttpServletRequest request) {
        return ResponseEntity.ok(Map.of("result",data,"correlationId",correlation(request)));
    }
    /** Return a fixed error without reflecting untrusted values. */
    private ResponseEntity<?> invalid(HttpServletRequest request) {
        return ResponseEntity.badRequest().body(ApiError.of(request,"INVALID_REQUEST","Invalid request."));
    }
    /** Read the identifier supplied by the early correlation filter. */
    private String correlation(HttpServletRequest request) { return String.valueOf(request.getAttribute(CorrelationFilter.ATTRIBUTE)); }
}
