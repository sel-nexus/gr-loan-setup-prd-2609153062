package com.demo.grportal.model;

import java.time.OffsetDateTime;
import java.util.Map;

/** Publish allowlisted evidence rather than internal setup or participant data. */
public record AuditEntry(OffsetDateTime timestamp,String userId,String loanRef,String event,String before,
        String after,String correlationId,Map<String,String> details) {
    /** Freeze public detail values. */
    public AuditEntry { details=Map.copyOf(details); }
}
