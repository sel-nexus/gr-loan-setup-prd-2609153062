package com.demo.grportal.disbursement;

import com.demo.grportal.config.*;
import com.demo.grportal.model.LoanAggregate;
import com.demo.grportal.repo.InMemoryLoanRepository;
import com.demo.grportal.service.calendar.BusinessDateProvider;
import com.demo.grportal.service.disbursement.DisbursementService;
import com.demo.grportal.stub.DisbursementStub;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import static org.assertj.core.api.Assertions.*;
import static com.demo.grportal.model.LoanAggregate.Status.*;

/** Exercise real bounded workers, reset state, deadlines and stable acceptance evidence. */
class TriggerTest {
    InMemoryLoanRepository repository;
    DisbursementStub stub;
    ThreadPoolTaskExecutor executor;
    SimpleMeterRegistry metrics;
    DisbursementService service;
    @BeforeEach void prepare() {
        repository=new InMemoryLoanRepository();stub=new DisbursementStub();metrics=new SimpleMeterRegistry();
        executor=new AsyncConfig().disbursementExecutor(4,1);executor.initialize();
        
        var clock=new MutableClock();
        var dates=new BusinessDateProvider(clock,new com.demo.grportal.service.calendar.BusinessCalendarService());
        service=new DisbursementService(repository,stub,dates,executor,metrics,3,20,60);
    }
    @AfterEach void cleanup() {repository.clearRuntime();stub.reset();executor.shutdown();metrics.close();}
    @ParameterizedTest(name="reject retry settings attempts={0}, backoff={1}, timeout={2}")
    @CsvSource({"0,20,60", "-1,20,60", "4,20,60", "3,-1,60", "3,20,0", "3,20,-1"})
    void invalidRetrySettingsFailBeforeAnyWork(int attempts,long backoff,long timeout) {
        var dates=new BusinessDateProvider(new MutableClock(),new com.demo.grportal.service.calendar.BusinessCalendarService());
        assertThatThrownBy(()->new DisbursementService(repository,stub,dates,executor,metrics,attempts,backoff,timeout))
            .isInstanceOf(IllegalArgumentException.class).hasMessage("Invalid retry settings.");
        assertThat(repository.all()).isEmpty();assertThat(stub.list(null)).isEmpty();
    }
    @Test void minimumRetrySettingsStillTriggerExactlyOnce() throws Exception {
        var dates=new BusinessDateProvider(new MutableClock(),new com.demo.grportal.service.calendar.BusinessCalendarService());
        var minimum=new DisbursementService(repository,stub,dates,executor,metrics,1,0,1);
        stub.setMode(DisbursementStub.Mode.FAIL_ALWAYS,0);var loan=created();minimum.enqueue(loan);
        terminal(loan,DISB_FAILED);assertThat(loan.attempts()).isEqualTo(1);assertThat(stub.list(null)).isEmpty();
    }
    /** Reserve a real aggregate and record setup creation before dispatch. */
    LoanAggregate created() {
        var now=OffsetDateTime.now(ZoneId.of("America/New_York"));var id=UUID.randomUUID();
        var loan=repository.reserve(id,id.toString(),now,Duration.ofMinutes(10),(ref,generation)->new LoanAggregate(ref,id,generation,null,now,"ana.analyst","trigger-test",now.toLocalDate(),null,new BigDecimal("10000.00"),0)).loan();
        loan.transition(SUBMITTED,LOAN_CREATED,"LN"+String.format("%07d",repository.all().size()),now);return loan;
    }
    /** Await a bounded terminal outcome and fail rather than accepting arbitrary statuses. */
    void terminal(LoanAggregate loan,LoanAggregate.Status expected) throws Exception {
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(4);
        while(loan.status()==LOAN_CREATED && System.nanoTime()<deadline) Thread.sleep(5);
        assertThat(loan.status()).isEqualTo(expected);
    }
    @Test void successAndRepeatedConcurrentEnqueueProduceOneRecordAndActorAudit() throws Exception {
        var loan=created();var pool=Executors.newFixedThreadPool(8);
        try {var tasks=new ArrayList<Future<?>>();for(int i=0;i<30;i++)tasks.add(pool.submit(()->service.enqueue(loan)));for(var task:tasks)task.get();}
        finally {pool.shutdownNow();}
        terminal(loan,DISB_TRIGGERED);assertThat(loan.attempts()).isEqualTo(1);assertThat(stub.list(null)).hasSize(1);
        assertThat(stub.list(null).getFirst().idempotencyKey()).isEqualTo(loan.idempotencyKey());
        assertThat(loan.events().getLast().userId()).isEqualTo("ana.analyst");assertThat(loan.events().getLast().after()).isEqualTo("DISB_TRIGGERED");
    }
    @Test void alwaysFailAndReplayOnlyModeExhaustThreeAttemptsWithDoubledBackoff() throws Exception {
        for(var mode:List.of(DisbursementStub.Mode.FAIL_ALWAYS,DisbursementStub.Mode.FAIL_THEN_SUCCEED)) {
            stub.setMode(mode,0);var loan=created();long start=System.nanoTime();service.enqueue(loan);terminal(loan,DISB_FAILED);
            assertThat(TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-start)).isGreaterThanOrEqualTo(60);
            assertThat(loan.attempts()).isEqualTo(3);assertThat(stub.list(null)).isEmpty();assertThat(loan.events().getLast().reason()).isEqualTo("ATTEMPTS_EXHAUSTED");
        }
        assertThat(metrics.counter("loan.disbursement.failed").count()).isEqualTo(2);
    }
    @Test void slowTimeoutNeverCreatesLateSuccess() throws Exception {
        stub.setMode(DisbursementStub.Mode.SLOW,120);var loan=created();long start=System.nanoTime();service.enqueue(loan);terminal(loan,DISB_FAILED);
        assertThat(TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-start)).isGreaterThanOrEqualTo(240);
        Thread.sleep(150);assertThat(stub.list(null)).isEmpty();assertThat(loan.attempts()).isEqualTo(3);
    }
    @Test void slowWithinDeadlineSucceeds() throws Exception {stub.setMode(DisbursementStub.Mode.SLOW,10);var loan=created();service.enqueue(loan);terminal(loan,DISB_TRIGGERED);assertThat(stub.list(null)).hasSize(1);}
    @Test void resetInvalidatesPendingWorkerAndNewGenerationCanSucceed() throws Exception {
        stub.setMode(DisbursementStub.Mode.SLOW,50);var old=created();service.enqueue(old);repository.clearRuntime();stub.reset();Thread.sleep(100);
        assertThat(stub.list(null)).isEmpty();assertThat(old.status()).isEqualTo(LOAN_CREATED);assertThat(repository.all()).isEmpty();
        var current=created();service.enqueue(current);terminal(current,DISB_TRIGGERED);assertThat(stub.list(null)).hasSize(1);
    }
    @Test void fullFourThreadPoolAndFiniteQueueRejectVisiblyWithoutAttempt() throws Exception {
        var entered=new CountDownLatch(4);var release=new CountDownLatch(1);
        try {
            for(int i=0;i<4;i++)executor.execute(()->{entered.countDown();try {release.await();}catch(InterruptedException e){Thread.currentThread().interrupt();}});
            assertThat(entered.await(2,TimeUnit.SECONDS)).isTrue();executor.execute(()->{});
            var loan=created();service.enqueue(loan);assertThat(loan.status()).isEqualTo(DISB_FAILED);assertThat(loan.attempts()).isZero();
            assertThat(loan.events().getLast().reason()).isEqualTo("EXECUTOR_REJECTED");assertThat(stub.list(null)).isEmpty();
        } finally {release.countDown();}
    }
    @Test void heldRejectedAndTerminalStatesNeverEnqueue() throws Exception {
        for(var status:List.of(HELD_BLACKOUT,REJECTED)) {
            var loan=created();var id=UUID.randomUUID();var now=loan.submittedAt;
            var other=repository.reserve(id,id.toString(),now,Duration.ZERO,(ref,g)->new LoanAggregate(ref,id,g,null,now,"ana.analyst","test",now.toLocalDate(),null,BigDecimal.ONE,0)).loan();
            other.transition(SUBMITTED,status,null,now);service.enqueue(other);assertThat(other.attempts()).isZero();assertThat(other.status()).isEqualTo(status);
        }
        assertThat(stub.list(null)).isEmpty();
    }
    @Test void stubReplayModeAndRepeatedKeyAreStableAndResetInvalidatesCommit() throws Exception {
        stub.setMode(DisbursementStub.Mode.FAIL_THEN_SUCCEED,0);
        assertThatThrownBy(()->stub.attempt(false,100,()->true)).isInstanceOf(IllegalStateException.class);
        var attempt=stub.attempt(true,100,()->true);var now=OffsetDateTime.now(ZoneId.of("America/New_York"));
        assertThat(stub.accept(attempt,"LN7000001-DISB",BigDecimal.ONE,now,0)).isTrue();
        assertThat(stub.accept(attempt,"LN7000001-DISB",BigDecimal.TEN,now.plusSeconds(1),0)).isTrue();
        assertThat(stub.list("LN7000001")).hasSize(1);assertThat(stub.list("LN7000001").getFirst().amount()).isEqualTo(BigDecimal.ONE);
        stub.reset();assertThat(stub.accept(attempt,"LN7000001-DISB",BigDecimal.ONE,now,0)).isFalse();assertThat(stub.list(null)).isEmpty();
        assertThatThrownBy(()->stub.attempt(false,100,()->false)).isInstanceOf(CancellationException.class);
    }
    @Test void fourConcurrentLoansConvergeIndependently() throws Exception {
        var loans=new ArrayList<LoanAggregate>();for(int i=0;i<4;i++)loans.add(created());
        stub.setMode(DisbursementStub.Mode.SLOW,20);loans.forEach(service::enqueue);
        for(var loan:loans){terminal(loan,DISB_TRIGGERED);assertThat(loan.attempts()).isEqualTo(1);}
        assertThat(stub.list(null)).hasSize(4);assertThat(stub.list(null)).extracting(DisbursementStub.Disbursement::idempotencyKey).doesNotHaveDuplicates();
    }
    @Test void interruptedWorkerFailsAndDeadlineAndStubResetPreventCommit() throws Exception {
        var loan=created();stub.setMode(DisbursementStub.Mode.SLOW,1000);service.enqueue(loan);
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(2);while(loan.attempts()==0 && System.nanoTime()<deadline)Thread.sleep(2);
        executor.getThreadPoolExecutor().shutdownNow();terminal(loan,DISB_FAILED);assertThat(stub.list(null)).isEmpty();
        stub.setMode(DisbursementStub.Mode.SUCCESS,0);var attempt=stub.attempt(true,10,()->true);Thread.sleep(15);
        assertThat(stub.accept(attempt,"LN7000001-DISB",BigDecimal.ONE,loan.submittedAt,0)).isFalse();
    }
}
