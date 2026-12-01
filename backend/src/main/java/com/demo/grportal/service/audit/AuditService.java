package com.demo.grportal.service.audit;

import com.demo.grportal.model.AuditEntry;
import com.demo.grportal.model.LoanAggregate;
import com.demo.grportal.repo.AuditRepository;
import java.time.ZoneId;
import java.util.*;
import org.springframework.stereotype.Service;

/** Redact internal evidence into a chronological, New York public audit contract. */
@Service
public class AuditService {
    private static final Set<String> EVENTS=Set.of("LOAN_SUBMITTED","INTEREST_OVERRIDE","SPOUSAL_APPROVAL",
        "EMPLOYER_APPROVAL","SPOUSAL_APPROVAL_CAPTURED","EMPLOYER_APPROVAL_CAPTURED","STATUS_TRANSITION","DISBURSEMENT_REPLAY");
    private static final Set<String> REASONS=Set.of("Plan amendment","Rate error","Management approval","Other",
        "EXECUTOR_REJECTED","CANCELLED","ATTEMPTS_EXHAUSTED","TRIGGER_ERROR");
    private final AuditRepository repository;
    /** Inject the read-only adapter to the sole evidence source. */
    public AuditService(AuditRepository repository) { this.repository=repository; }
    /** Return fixed safe fields and allowlisted details, sorted stably by instant. */
    public Optional<List<AuditEntry>> audit(String ref) {
        return repository.find(ref).map(rows->rows.stream().filter(e->EVENTS.contains(e.event()))
            .sorted(Comparator.comparing(e->e.timestamp().toInstant())).map(this::redact).toList());
    }
    /** Allow only lifecycle values, approval values and bounded decimal interest values. */
    private String value(String event,String value) {
        if(value==null) return null;
        if(event.equals("INTEREST_OVERRIDE")) return value.matches("[0-9]{1,2}(\\.[0-9]{1,2})?") ? value : null;
        if(event.contains("APPROVAL")) return Set.of("true","false","Y","N").contains(value)?value:null;
        return Arrays.stream(LoanAggregate.Status.values()).anyMatch(s->s.name().equals(value))?value:null;
    }
    /** Translate a typed internal row without ever reflecting arbitrary reason text. */
    private AuditEntry redact(LoanAggregate.Event row) {
        var details=row.reason()!=null && REASONS.contains(row.reason())?Map.of("reason",row.reason()):Map.<String,String>of();
        return new AuditEntry(row.timestamp().atZoneSameInstant(ZoneId.of("America/New_York")).toOffsetDateTime(),
            row.userId(),row.loanRef(),row.event(),value(row.event(),row.before()),value(row.event(),row.after()),row.correlationId(),details);
    }
}
