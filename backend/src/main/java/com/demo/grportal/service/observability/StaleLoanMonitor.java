package com.demo.grportal.service.observability;

import com.demo.grportal.repo.InMemoryLoanRepository;
import java.time.Clock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Refresh stale evidence every minute using the injected clock and merged lifecycle truth. */
@Component
public class StaleLoanMonitor {
    private final InMemoryLoanRepository loans;
    private final Clock clock;
    private final long thresholdSeconds;
    private volatile long count;
    /** Require at least the approved thirty-minute threshold. */
    public StaleLoanMonitor(InMemoryLoanRepository loans,Clock clock,
            @Value("${loan.stale-threshold-minutes:30}") long minutes) {
        if(minutes<30 || minutes>525600) throw new IllegalArgumentException("Invalid stale threshold.");
        this.loans=loans;this.clock=clock;this.thresholdSeconds=minutes*60;refresh();
    }
    /** Count created loans older than the threshold under the reset write guard. */
    @Scheduled(fixedRate=60000)
    public void refresh() {
        synchronized(loans) {
            var cutoff=clock.instant().minusSeconds(thresholdSeconds);
            count=loans.views().stream().filter(v->v.status().equals("LOAN_CREATED") && v.createdAt()!=null
                && v.createdAt().toInstant().isBefore(cutoff)).count();
        }
    }
    /** Expose the most recent scheduled measurement. */
    public long count() { return count; }
}
