package com.demo.grportal.service.demo;

import com.demo.grportal.config.MutableClock;
import com.demo.grportal.repo.InMemoryLoanRepository;
import com.demo.grportal.service.calendar.BusinessDateProvider;
import com.demo.grportal.service.loan.LoanSubmissionService;
import com.demo.grportal.stub.*;
import java.time.Instant;
import java.util.List;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

/** Coordinate API-only controls with setup and the short repository write guard. */
@Service @Profile("demo")
public class DemoControlService {
    private final com.demo.grportal.repo.ContractRepository catalog;
    private final com.demo.grportal.service.observability.StaleLoanMonitor stale;
    private final MutableClock clock;
    private final BusinessDateProvider dates;
    private final InMemoryLoanRepository loans;
    private final SetupStub setup;
    private final DisbursementStub trigger;
    private final LoanSubmissionService submission;
    /** Inject the same lifecycle monitors used by setup and worker commits. */
    public DemoControlService(MutableClock clock,BusinessDateProvider dates,InMemoryLoanRepository loans,
            SetupStub setup,DisbursementStub trigger,LoanSubmissionService submission,
            com.demo.grportal.repo.ContractRepository catalog,com.demo.grportal.service.observability.StaleLoanMonitor stale) {
        this.catalog=catalog;this.stale=stale;this.clock=clock;this.dates=dates;this.loans=loans;this.setup=setup;this.trigger=trigger;this.submission=submission;
    }
    /** Set one ISO instant without permitting partial updates during setup. */
    public BusinessDateProvider.DateState clock(Instant now) {
        synchronized(submission) { synchronized(loans) { clock.setOverride(now);return dates.current(); } }
    }
    /** Restore the actual advancing source rather than a seed instant. */
    public BusinessDateProvider.DateState realClock() {
        synchronized(submission) { synchronized(loans) { clock.clearOverride();return dates.current(); } }
    }
    /** Apply validated modes atomically for subsequent calls. */
    public void modes(SetupStub.Mode setupMode,DisbursementStub.Mode triggerMode,long latency) {
        if(setupMode==null || triggerMode==null || latency<0 || latency>10000) throw new IllegalArgumentException("Invalid stub mode.");
        synchronized(submission) { synchronized(loans) { setup.setMode(setupMode);trigger.setMode(triggerMode,latency); } }
    }
    /** Invalidate workers and restore all runtime stores while retaining the immutable catalog.
     * Notes: Setup finishes before reset; workers never hold the submission monitor and commits hold loans first.
     */
    public BusinessDateProvider.DateState reset() {
        synchronized(submission) { synchronized(loans) {
            loans.clearRuntime();trigger.reset();setup.reset();clock.clearOverride();stale.refresh();return dates.current();
        } }
    }
    /** Read one guarded acceptance list, optionally filtered by issued identity. */
    public List<DisbursementStub.Disbursement> disbursements(String loanId) {
        synchronized(loans) {
            java.util.Map<String,DisbursementStub.Disbursement> merged=new java.util.TreeMap<>();
            catalog.catalog().history().stream().filter(h->h.successfulDisbursement())
                .filter(h->loanId==null || loanId.equals(h.loanId())).forEach(h->merged.put(h.idempotencyKey(),
                    new DisbursementStub.Disbursement(h.idempotencyKey(),h.loanId(),h.amount(),h.submittedAt(),loans.generation())));
            trigger.list(loanId).forEach(d->merged.put(d.idempotencyKey(),d));return List.copyOf(merged.values());
        }
    }
}
