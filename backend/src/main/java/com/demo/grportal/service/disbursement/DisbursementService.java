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
        try {executor.execute(()->run(loan,false,null,loan.correlation()));}
        catch(RuntimeException rejected) {fail(loan,"EXECUTOR_REJECTED",false,null,loan.correlation());}
    }
    /** Run a claimed support replay on the finite executor and wait for its bounded actual outcome.
     * Returns: Null for unknown loan, conflict for nonfailed or already claimed loans.
     */
    public LoanAggregate.Outcome replay(String ref,String actor,String correlation) {
        var found=repository.findByRef(ref);
        if(found.isEmpty()) return null;
        var loan=found.get();boolean[] claimed={false};
        repository.mutate(loan,l->claimed[0]=l.claimReplay(actor,correlation,dates.current().now()));
        if(!claimed[0]) return new LoanAggregate.Outcome(409,loan.snapshot(correlation,java.util.List.of()));
        var completed=new CompletableFuture<Void>();
        try {
            executor.execute(()->{try {run(loan,true,actor,correlation);}finally {loan.releaseReplay();completed.complete(null);}});
            completed.join();
        } catch(RuntimeException rejected) {fail(loan,"EXECUTOR_REJECTED",true,actor,correlation);loan.releaseReplay();}
        return new LoanAggregate.Outcome(200,loan.snapshot(correlation,java.util.List.of()));
    }
    /** Check identity, reset generation, cancellation and expected lifecycle before side effects. */
    private boolean active(LoanAggregate loan,boolean replay) {
        return !Thread.currentThread().isInterrupted() && repository.findByRef(loan.loanRef).filter(l->l==loan).isPresent() && loan.status()==(replay?DISB_FAILED:LOAN_CREATED);
    }
    /** Run cooperative timeout-aware stub attempts without nested unbounded worker pools. */
    private void run(LoanAggregate loan,boolean replay,String actor,String correlation) {
        long started=System.nanoTime();
        try {
            for(int attempt=1;attempt<=maxAttempts && active(loan,replay);attempt++) {
                repository.mutate(loan,LoanAggregate::attemptStarted);
                try {
                    var version=stub.attempt(replay,timeoutMs,()->active(loan,replay));
                    boolean[] accepted={false};
                    repository.mutate(loan,l->{
                        if(l.status()==(replay?DISB_FAILED:LOAN_CREATED) && stub.accept(version,l.idempotencyKey(),l.snapshot(l.correlation(),java.util.List.of()).amount(),dates.current().now(),l.generation))
                            accepted[0]=replay?l.replayTransition(DISB_TRIGGERED,dates.current().now(),null,actor,correlation):l.transition(LOAN_CREATED,DISB_TRIGGERED,null,dates.current().now());
                    });
                    if(accepted[0]) return;
                    if(!active(loan,replay)) return;
                } catch(CancellationException cancelled) {if(active(loan,replay)) fail(loan,"CANCELLED",replay,actor,correlation);return;}
                catch(TimeoutException | IllegalStateException failed) { /* Retry only after bounded cooperative failure. */ }
                if(attempt<maxAttempts && active(loan,replay)) Thread.sleep(backoffMs*(1L<<(attempt-1)));
            }
            if(active(loan,replay)) fail(loan,"ATTEMPTS_EXHAUSTED",replay,actor,correlation);
        } catch(InterruptedException cancelled) {Thread.currentThread().interrupt();fail(loan,"CANCELLED",replay,actor,correlation);}
        catch(RuntimeException failed) {fail(loan,"TRIGGER_ERROR",replay,actor,correlation);}
        finally {metrics.timer("loan.disbursement.trigger.latency").record(System.nanoTime()-started,TimeUnit.NANOSECONDS);}
    }
    /** Finalize only current created state and emit safe diagnostics with no request context assumptions. */
    private void fail(LoanAggregate loan,String reason,boolean replay,String actor,String correlation) {
        boolean[] changed={false};repository.mutate(loan,l->changed[0]=replay?l.replayTransition(DISB_FAILED,dates.current().now(),reason,actor,correlation):l.transition(LOAN_CREATED,DISB_FAILED,null,dates.current().now(),reason));
        if(changed[0]) {
            metrics.counter("loan.disbursement.failed").increment();
            LOG.warn("Disbursement failed correlationId={} loanRef={} reason={}",correlation,loan.loanRef,reason);
        }
    }
}
