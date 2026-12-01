package com.demo.grportal.service.observability;

import com.demo.grportal.model.LoanAggregate;
import com.demo.grportal.repo.InMemoryLoanRepository;
import io.micrometer.core.instrument.*;
import io.micrometer.core.instrument.config.MeterFilter;
import java.util.Set;
import org.springframework.context.annotation.Bean;
import org.springframework.stereotype.Component;

/** Register the four approved loan series without participant or contract tags. */
@Component
public class LoanMetrics {
    private static final Set<String> APPROVED=Set.of("loan.status.count","loan.disbursement.trigger.latency",
        "loan.disbursement.failed","loan.created.stale.count");
    /** Register every status including zero values and initialize trigger instruments. */
    public LoanMetrics(MeterRegistry registry,InMemoryLoanRepository loans,StaleLoanMonitor stale) {
        for(var status:LoanAggregate.Status.values()) Gauge.builder("loan.status.count",loans,
            r->r.views().stream().filter(v->v.status().equals(status.name())).count()).tag("status",status.name()).register(registry);
        Gauge.builder("loan.created.stale.count",stale,StaleLoanMonitor::count).register(registry);
        registry.timer("loan.disbursement.trigger.latency");registry.counter("loan.disbursement.failed");
    }
    /** Keep the metrics endpoint inventory limited to the approved measurements. */
    @Bean public static MeterFilter approvedLoanMetrics() { return MeterFilter.deny(id->!APPROVED.contains(id.getName())); }
}
