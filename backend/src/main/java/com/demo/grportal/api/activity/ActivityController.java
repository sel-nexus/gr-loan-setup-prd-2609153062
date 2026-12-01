package com.demo.grportal.api.activity;

import com.demo.grportal.config.CorrelationFilter;
import com.demo.grportal.service.catalog.ContractInquiryService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/** Expose protected operational reads without implementing controls or replay. */
@RestController
@RequestMapping("/api/activity")
@PreAuthorize("hasRole('PORTAL_VIEW')")
public class ActivityController {
    private final ContractInquiryService inquiries;
    /** Inject authoritative activity composition. */
    public ActivityController(ContractInquiryService inquiries) { this.inquiries=inquiries; }
    /** Add request correlation without changing the prescribed activity shape. */
    @GetMapping
    public java.util.Map<String,Object> activity(HttpServletRequest request) {
        var a=inquiries.activity();
        var result=new java.util.LinkedHashMap<String,Object>();
        result.put("correlationId",request.getAttribute(CorrelationFilter.ATTRIBUTE));
        result.put("businessDate",a.businessDate()); result.put("zone",a.zone()); result.put("blackout",a.blackout());
        result.put("metrics",a.metrics()); result.put("recent",a.recent()); result.put("needsLook",a.needsLook());
        result.put("seedInstant",a.seedInstant()); result.put("triggeredCount",a.triggeredCount()); result.put("completedCount",a.completedCount());
        return result;
    }
}
