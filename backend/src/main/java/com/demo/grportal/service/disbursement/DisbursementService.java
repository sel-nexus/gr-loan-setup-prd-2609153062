package com.demo.grportal.service.disbursement;

import com.demo.grportal.model.LoanAggregate;
import com.demo.grportal.repo.InMemoryLoanRepository;
import com.demo.grportal.service.calendar.BusinessDateProvider;
import com.demo.grportal.stub.DisbursementStub;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.concurrent.*;
import org.slf4j.*;
import org.springframework.beans.factory.annotation.*;
import org.springframework.core.task.TaskExecutor;
import org.springframework.stereotype.Service;
import static com.demo.grportal.model.LoanAggregate.Status.*;

/** Enqueue exactly once and finalize bounded attempts under the reset-generation guard. */
@Service
public class DisbursementService {
    private static final Logger LOG=LoggerFactory.getLogger(DisbursementService.class);
    private final InMemoryLoanRepository repository;
    private final DisbursementStub stub;
    private final BusinessDateProvider dates;
    private final TaskExecutor executor;
    private final MeterRegistry metrics;
    private final int maxAttempts;
    private final long backoffMs,timeoutMs;
    /** Inject process-local dependencies; worker audit uses the aggregate's explicit submitting actor. */
    public DisbursementService(InMemoryLoanRepository repository,DisbursementStub stub,BusinessDateProvider dates,
            @Qualifier("disbursementExecutor") TaskExecutor executor,MeterRegistry metrics,
            @Value("${loan.disbursement.max-attempts:3}") int attempts,
            @Value("${loan.disbursement.initial-backoff-ms:500}") long backoff,
            @Value("${loan.disbursement.timeout-ms:2000}") long timeout) {
        if(attempts<1 || attempts>3 || backoff<0 || timeout<1) throw new IllegalArgumentException("Invalid retry settings.");
        this.repository=repository;this.stub=stub;this.dates=dates;this.executor=executor;this.metrics=metrics;
        this.maxAttempts=attempts;this.backoffMs=backoff;this.timeoutMs=timeout;
    }
    /** Claim automatic work once; rejected execution is a visible audited failure. */
    public void enqueue(LoanAggregate loan) {
        boolean[] claimed={false};repository.mutate(loan,l->claimed[0]=l.claimTrigger());
        if(!claimed[0]) return;
        try {executor.execute(()->run(loan));}
        catch(RuntimeException rejected) {fail(loan,"EXECUTOR_REJECTED");}
    }
    /** Check identity, reset generation, cancellation and expected lifecycle before side effects. */
    private boolean active(LoanAggregate loan) {
        return !Thread.currentThread().isInterrupted() && repository.findByRef(loan.loanRef).filter(l->l==loan).isPresent() && loan.status()==LOAN_CREATED;
    }
    /** Run cooperative timeout-aware stub attempts without nested unbounded worker pools. */
    private void run(LoanAggregate loan) {
        long started=System.nanoTime();
        try {
            for(int attempt=1;attempt<=maxAttempts && active(loan);attempt++) {
                repository.mutate(loan,LoanAggregate::attemptStarted);
                try {
                    var version=stub.attempt(false,timeoutMs,()->active(loan));
                    boolean[] accepted={false};
                    repository.mutate(loan,l->{
                        if(l.status()==LOAN_CREATED && stub.accept(version,l.idempotencyKey(),l.snapshot(l.correlation(),java.util.List.of()).amount(),dates.current().now(),l.generation))
                            accepted[0]=l.transition(LOAN_CREATED,DISB_TRIGGERED,null,dates.current().now());
                    });
                    if(accepted[0]) return;
                    if(!active(loan)) return;
                } catch(CancellationException cancelled) {if(active(loan)) fail(loan,"CANCELLED");return;}
                catch(TimeoutException | IllegalStateException failed) { /* Retry only after bounded cooperative failure. */ }
                if(attempt<maxAttempts && active(loan)) Thread.sleep(backoffMs*(1L<<(attempt-1)));
            }
            if(active(loan)) fail(loan,"ATTEMPTS_EXHAUSTED");
        } catch(InterruptedException cancelled) {Thread.currentThread().interrupt();fail(loan,"CANCELLED");}
        catch(RuntimeException failed) {fail(loan,"TRIGGER_ERROR");}
        finally {metrics.timer("loan.disbursement.trigger.latency").record(System.nanoTime()-started,TimeUnit.NANOSECONDS);}
    }
    /** Finalize only current created state and emit safe diagnostics with no request context assumptions. */
    private void fail(LoanAggregate loan,String reason) {
        boolean[] changed={false};repository.mutate(loan,l->changed[0]=l.transition(LOAN_CREATED,DISB_FAILED,null,dates.current().now(),reason));
        if(changed[0]) {
            metrics.counter("loan.disbursement.failed").increment();
            LOG.warn("Disbursement failed correlationId={} loanRef={} reason={}",loan.correlation(),loan.loanRef,reason);
        }
    }
}
