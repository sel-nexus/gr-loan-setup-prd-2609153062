package com.demo.grportal.support;

import com.demo.grportal.config.*;
import com.demo.grportal.model.*;
import com.demo.grportal.repo.*;
import com.demo.grportal.service.audit.AuditService;
import com.demo.grportal.service.calendar.BusinessDateProvider;
import com.demo.grportal.service.disbursement.DisbursementService;
import com.demo.grportal.stub.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.servlet.http.Cookie;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static com.demo.grportal.model.LoanAggregate.Status.*;

/** Verify real session/CSRF APIs and bounded replay against the actual process-local stores. */
@SpringBootTest(properties={"loan.disbursement.initial-backoff-ms=5","loan.disbursement.timeout-ms=100"})
@AutoConfigureMockMvc
class SupportEvidenceTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired InMemoryLoanRepository loans;
    @Autowired ContractRepository catalog;
    @Autowired DisbursementStub stub;
    @Autowired SetupStub setup;
    @Autowired MutableClock clock;
    @Autowired AuditService audit;
    @Autowired DisbursementService service;
    private final OffsetDateTime now=OffsetDateTime.parse("2026-11-17T12:00:00-05:00");
    /** Isolate runtime data without altering the packaged baseline. */
    @BeforeEach void prepare() {loans.clearRuntime();stub.reset();setup.reset();clock.setOverride(now.toInstant());}
    /** Cancel old workers before restoring shared test state. */
    @AfterEach void cleanup() {loans.clearRuntime();stub.reset();clock.clearOverride();}
    /** Retain a real logged-in session and its post-login cookie token. */
    record Session(MockHttpSession session,Cookie token) {
        MockHttpServletRequestBuilder request(MockHttpServletRequestBuilder request) {
            return request.session(session).cookie(token).header("X-XSRF-TOKEN",token.getValue());
        }
    }
    /** Bootstrap and rotate CSRF through the actual authentication controller. */
    Session login(String id) throws Exception {
        var token=mvc.perform(get("/api/auth/csrf")).andExpect(status().isOk()).andReturn().getResponse().getCookie("XSRF-TOKEN");
        var result=mvc.perform(post("/api/auth/login").cookie(token).header("X-XSRF-TOKEN",token.getValue())
            .contentType("application/json").content("{\"userId\":\""+id+"\",\"password\":\"demo\"}"))
            .andExpect(status().isOk()).andReturn();
        var session=(MockHttpSession)result.getRequest().getSession(false);
        var rotated=mvc.perform(get("/api/auth/csrf").session(session)).andReturn().getResponse().getCookie("XSRF-TOKEN");
        return new Session(session,rotated);
    }
    /** Reserve a fresh aggregate in a specified supported state. */
    LoanAggregate loan(LoanAggregate.Status state) {
        var id=UUID.randomUUID();var loan=loans.reserve(id,id.toString(),now,Duration.ZERO,(ref,g)->
            new LoanAggregate(ref,id,g,null,now,"ana.analyst","submit-correlation",now.toLocalDate(),null,new BigDecimal("10000.00"),0)).loan();
        if(state==HELD_BLACKOUT || state==REJECTED) loan.transition(SUBMITTED,state,null,now);
        else if(state!=SUBMITTED) {
            loan.transition(SUBMITTED,LOAN_CREATED,"LN"+String.format("%07d",8000000+loans.all().size()),now);
            if(state!=LOAN_CREATED) loan.transition(LOAN_CREATED,state,null,now);
        }
        return loan;
    }
    /** Build the support replay URL. */
    String replay(String ref) {return "/api/loans/"+ref+"/disbursement/replay";}
    /** Require all protected endpoints to authorize before revealing resource existence. */
    @Test void roleMatrixAndRealCsrfFailClosed() throws Exception {
        var loan=loan(DISB_FAILED);var sam=login("sam.support");var ana=login("ana.analyst");var vic=login("vic.viewer");
        for(var ref:List.of(loan.loanRef,"unknown")) {
            for(var suffix:List.of("","/audit")) {
                mvc.perform(get("/api/loans/"+ref+suffix)).andExpect(status().isUnauthorized());
                mvc.perform(vic.request(get("/api/loans/"+ref+suffix))).andExpect(status().isForbidden());
            }
            mvc.perform(ana.request(post(replay(ref)))).andExpect(status().isForbidden());
            mvc.perform(post(replay(ref)).cookie(sam.token()).header("X-XSRF-TOKEN",sam.token().getValue())).andExpect(status().isUnauthorized());
        }
        mvc.perform(post(replay(loan.loanRef)).session(sam.session())).andExpect(status().isForbidden());
        mvc.perform(post(replay(loan.loanRef)).session(sam.session()).cookie(sam.token()).header("X-XSRF-TOKEN","wrong")).andExpect(status().isForbidden());
        mvc.perform(sam.request(post("/api/loans")).contentType("application/json").content("{}")).andExpect(status().isForbidden());
        mvc.perform(sam.request(get("/api/contracts/GR1000001/loan-context"))).andExpect(status().isForbidden());
        assertThat(loans.findByRef(loan.loanRef).orElseThrow().status()).isEqualTo(DISB_FAILED);
        assertThat(loan.events()).noneMatch(e->e.event().equals("DISBURSEMENT_REPLAY"));
    }
    /** Return fixed safe not-found responses for both roles and malformed reference strings. */
    @Test void statusAuditAndReplayUnknownAre404() throws Exception {
        for(var id:List.of("ana.analyst","sam.support")) {
            var session=login(id);
            for(var ref:List.of("GRL-20261117-999999","bad-ref","a".repeat(200))) {
                for(var suffix:List.of("","/audit")) mvc.perform(session.request(get("/api/loans/"+ref+suffix)))
                    .andExpect(status().isNotFound()).andExpect(jsonPath("$.messages[0].text").value("Loan not found."));
                if(id.equals("sam.support")) mvc.perform(session.request(post(replay(ref)))).andExpect(status().isNotFound());
            }
        }
        assertThat(audit.audit(null)).isEmpty();assertThat(service.replay(null,"sam.support","test")).isNull();
    }
    /** Reject every nonfailed lifecycle exactly, without attempts or replay evidence. */
    @Test void allNonfailedStatesAreExact409() throws Exception {
        var sam=login("sam.support");
        for(var state:List.of(SUBMITTED,LOAN_CREATED,HELD_BLACKOUT,REJECTED,DISB_TRIGGERED)) {
            var loan=loan(state);int evidence=loan.events().size();
            mvc.perform(sam.request(post(replay(loan.loanRef))).header("X-Correlation-Id","conflict"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.messages[0].text").value("Replay allowed only for DISB_FAILED loans."))
                .andExpect(jsonPath("$.correlationId").value("conflict"));
            assertThat(loans.findByRef(loan.loanRef).orElseThrow().status()).isEqualTo(state);
            assertThat(loan.events()).hasSize(evidence);assertThat(loan.attempts()).isZero();
        }
    }
    /** Reject malformed and client-controlled replay fields before performing side effects. */
    @ParameterizedTest @ValueSource(strings={"not-json","[]","{\"status\":\"DISB_TRIGGERED\"}","{\"actor\":\"ana.analyst\"}","{\"idempotencyKey\":\"fake\"}"})
    void malformedReplayBodyIs400(String body) throws Exception {
        var loan=loan(DISB_FAILED);var sam=login("sam.support");
        mvc.perform(sam.request(post(replay(loan.loanRef))).contentType("application/json").content(body))
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.messages[0].text").value("Invalid request."));
        assertThat(loan.attempts()).isZero();assertThat(stub.list(null)).isEmpty();
    }
    /** Reuse the automatic failure's issued identity and return actual success with support evidence. */
    @Test void automaticFailureThenReplaySuccessAndReadBack() throws Exception {
        var loan=loan(LOAN_CREATED);stub.setMode(DisbursementStub.Mode.FAIL_THEN_SUCCEED,0);service.enqueue(loan);
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(3);
        while(loan.status()==LOAN_CREATED && System.nanoTime()<deadline) Thread.sleep(5);
        assertThat(loan.status()).isEqualTo(DISB_FAILED);assertThat(loan.attempts()).isEqualTo(3);
        var key=loan.idempotencyKey();var sam=login("sam.support");
        mvc.perform(sam.request(post(replay(loan.loanRef))).header("X-Correlation-Id","sam-replay"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("DISB_TRIGGERED"))
            .andExpect(jsonPath("$.correlationId").value("sam-replay")).andExpect(header().string("X-Correlation-Id","sam-replay"));
        mvc.perform(sam.request(get("/api/loans/"+loan.loanRef))).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("DISB_TRIGGERED"));
        assertThat(loan.attempts()).isEqualTo(4);assertThat(stub.list(null)).hasSize(1);
        assertThat(stub.list(null).getFirst().idempotencyKey()).isEqualTo(key);
        assertThat(loan.events().getLast().userId()).isEqualTo("sam.support");
        assertThat(loan.events().getLast().correlationId()).isEqualTo("sam-replay");
        assertThat(loan.events().getLast().before()).isEqualTo("DISB_FAILED");
        mvc.perform(sam.request(post(replay(loan.loanRef)))).andExpect(status().isConflict());assertThat(stub.list(null)).hasSize(1);
    }
    /** Return actual exhausted failure rather than an optimistic success claim, and allow another replay. */
    @Test void failedReplayReturnsFailureAndCanLaterSucceed() throws Exception {
        var loan=loan(DISB_FAILED);var sam=login("sam.support");stub.setMode(DisbursementStub.Mode.FAIL_ALWAYS,0);
        mvc.perform(sam.request(post(replay(loan.loanRef))).header("X-Correlation-Id","failure"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("DISB_FAILED"));
        assertThat(loans.findByRef(loan.loanRef).orElseThrow().attempts()).isEqualTo(3);
        assertThat(loan.events().getLast().before()).isEqualTo("DISB_FAILED");assertThat(loan.events().getLast().after()).isEqualTo("DISB_FAILED");
        assertThat(stub.list(null)).isEmpty();stub.setMode(DisbursementStub.Mode.SUCCESS,0);
        mvc.perform(sam.request(post(replay(loan.loanRef)))).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("DISB_TRIGGERED"));
        assertThat(stub.list(null)).hasSize(1);
    }
    /** Race real HTTP handlers while the claimed worker is active; only one can succeed. */
    @Test void concurrentReplayHasOne200One409AndOneAcceptance() throws Exception {
        var loan=loan(DISB_FAILED);var sam=login("sam.support");stub.setMode(DisbursementStub.Mode.SLOW,60);
        var pool=Executors.newFixedThreadPool(2);var gate=new CountDownLatch(1);
        try {
            Callable<Integer> call=()->{gate.await();return mvc.perform(sam.request(post(replay(loan.loanRef)))).andReturn().getResponse().getStatus();};
            var first=pool.submit(call);var second=pool.submit(call);gate.countDown();
            assertThat(List.of(first.get(3,TimeUnit.SECONDS),second.get(3,TimeUnit.SECONDS))).containsExactlyInAnyOrder(200,409);
        } finally {pool.shutdownNow();}
        assertThat(loans.findByRef(loan.loanRef).orElseThrow().status()).isEqualTo(DISB_TRIGGERED);
        assertThat(stub.list(null)).hasSize(1);assertThat(loan.events()).filteredOn(e->e.event().equals("DISBURSEMENT_REPLAY")).hasSize(1);
    }
    /** Serve packaged historical evidence and replay through the same aggregate without mutating the fixture. */
    @Test void historicalReadThroughSupportsBothRolesAndFailedReplay() throws Exception {
        var history=catalog.catalog().history();var sam=login("sam.support");var ana=login("ana.analyst");
        for(var row:history) {
            mvc.perform(ana.request(get("/api/loans/"+row.loanRef()))).andExpect(status().isOk()).andExpect(jsonPath("$.status").value(row.status()));
            var result=mvc.perform(sam.request(get("/api/loans/"+row.loanRef()+"/audit"))).andExpect(status().isOk()).andReturn();
            assertThat(mapper.readTree(result.getResponse().getContentAsString()).size()).isEqualTo(row.audit().size());
        }
        var failed=history.stream().filter(h->h.status().equals("DISB_FAILED")).findFirst().orElseThrow();
        mvc.perform(sam.request(post(replay(failed.loanRef())))).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("DISB_TRIGGERED"));
        assertThat(stub.list(failed.loanId()).getFirst().idempotencyKey()).isEqualTo(failed.idempotencyKey());
        assertThat(failed.status()).isEqualTo("DISB_FAILED");assertThat(failed.audit()).noneMatch(e->e.userId().equals("sam.support"));
    }
    /** Verify the actual submit service writes override and conditional approval evidence. */
    @Test void submittedOverridesApprovalsAndTransitionsArePublicAudit() throws Exception {
        var ana=login("ana.analyst");
        for(var number:List.of("GR1000001","GR1000002")) {
            var context=mvc.perform(ana.request(get("/api/contracts/"+number+"/loan-context"))).andExpect(status().isOk()).andReturn();
            var rules=mapper.readTree(context.getResponse().getContentAsString()).get("planRules");
            var body=mapper.createObjectNode();body.put("clientRequestId",UUID.randomUUID().toString());body.put("contractNumber",number);
            body.put("tradeDate","2026-11-17");body.put("type",0);body.put("loanAmount",5000);body.put("loanAmountConfirm",5000);
            body.put("interestRate",9);body.put("interestOverrideReason","Management approval");body.put("payrollDeduction",false);
            body.put("autoTransfer",true);body.put("loanUse","FIVE_YEAR");body.put("confirmationHandling","0");body.putObject("otherDeduction").put("apply",false);body.put("checkStatus","PRINT");
            if(rules.get("erisaIndicator").asText().equals("Y")) body.put("spousalApprovalReceived",true);
            if(rules.get("employerApprovalRequired").asBoolean()) body.put("employerApprovalReceived",true);
            var created=mvc.perform(ana.request(post("/api/loans")).contentType("application/json").content(body.toString()).header("X-Correlation-Id","actual-submit"))
                .andExpect(status().isAccepted()).andReturn();
            String ref=mapper.readTree(created.getResponse().getContentAsString()).get("loanRef").asText();
            var aggregate=loans.findByRef(ref).orElseThrow();long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(2);
            while(aggregate.status()==LOAN_CREATED && System.nanoTime()<deadline)Thread.sleep(5);
            var rows=audit.audit(ref).orElseThrow();
            assertThat(rows).anyMatch(e->e.event().equals("LOAN_SUBMITTED"));
            assertThat(rows).anyMatch(e->e.event().equals("INTEREST_OVERRIDE") && e.details().get("reason").equals("Management approval") && new BigDecimal(e.before()).compareTo(rules.get("defaultInterestRate").decimalValue())==0 && e.after().equals("9"));
            assertThat(rows).filteredOn(e->e.event().equals("STATUS_TRANSITION")).hasSize(2);
            if(body.has("spousalApprovalReceived"))assertThat(rows).anyMatch(e->e.event().equals("SPOUSAL_APPROVAL"));
            if(body.has("employerApprovalReceived"))assertThat(rows).anyMatch(e->e.event().equals("EMPLOYER_APPROVAL"));
            assertThat(rows).allMatch(e->e.userId().equals("ana.analyst") && e.correlationId().equals("actual-submit"));
        }
    }
    /** Preserve all required fields, safe reasons, offsets and chronological stable order. */
    @Test void auditAdapterRedactsArbitraryDetailsAndRetainsAllFields() throws Exception {
        var loan=loan(DISB_FAILED);
        loan.evidence("INTEREST_OVERRIDE","7.50","8.00","Management approval",now.plusMinutes(1));
        loan.evidence("SPOUSAL_APPROVAL",null,"true",null,now.plusMinutes(2));
        loan.evidence("EMPLOYER_APPROVAL",null,"true",null,now.plusMinutes(3));
        String secret="Jordan Avery 100 Main Street 123-45-4821 GR1000001 password cookie";
        loan.evidence("INTEREST_OVERRIDE",secret,secret,secret,now.minusMinutes(1));
        var sam=login("sam.support");
        var result=mvc.perform(sam.request(get("/api/loans/"+loan.loanRef+"/audit"))).andExpect(status().isOk()).andReturn();
        var rows=mapper.readTree(result.getResponse().getContentAsString());
        assertThat(rows.size()).isEqualTo(loan.events().size());assertThat(result.getResponse().getContentAsString()).doesNotContain(secret,"Jordan","Main Street","4821","GR1000001","password","cookie");
        Instant previous=Instant.MIN;
        for(var row:rows) {
            assertThat(row.has("timestamp") && row.has("userId") && row.has("loanRef") && row.has("event") && row.has("before") && row.has("after") && row.has("correlationId")).isTrue();
            var time=OffsetDateTime.parse(row.get("timestamp").asText());assertThat(time.getOffset()).isEqualTo(ZoneOffset.ofHours(-5));
            assertThat(time.toInstant()).isAfterOrEqualTo(previous);previous=time.toInstant();
            assertThat(row.get("userId").asText()).isEqualTo("ana.analyst");assertThat(row.get("loanRef").asText()).isEqualTo(loan.loanRef);
        }
        assertThat(rows.get(0).get("before").isNull()).isTrue();assertThat(rows.get(0).get("details").size()).isZero();
        assertThat(audit.audit(loan.loanRef).orElseThrow()).anyMatch(e->e.details().equals(Map.of("reason","Management approval")) && "8.00".equals(e.after()));
        assertThatThrownBy(()->loan.events().clear()).isInstanceOf(UnsupportedOperationException.class);
    }
    /** Capture actual worker diagnostics and prove failure logs contain safe correlation only. */
    @Test void capturedFailureLogsContainNoParticipantOrCredentialData() throws Exception {
        var logger=(Logger)LoggerFactory.getLogger(DisbursementService.class);var appender=new ListAppender<ILoggingEvent>();appender.start();logger.addAppender(appender);
        try {
            var loan=loan(DISB_FAILED);stub.setMode(DisbursementStub.Mode.FAIL_ALWAYS,0);
            service.replay(loan.loanRef,"sam.support","safe-log-correlation");
            assertThat(appender.list).isNotEmpty();
            String logs=appender.list.stream().map(ILoggingEvent::getFormattedMessage).reduce("",(a,b)->a+b);
            assertThat(logs).contains("safe-log-correlation",loan.loanRef,"ATTEMPTS_EXHAUSTED")
                .doesNotContain("Jordan Avery","100 Main Street","4821","GR1000001","JSESSIONID","XSRF-TOKEN","password","demo", "Cookie");
        } finally {logger.detachAppender(appender);appender.stop();}
    }
    /** Exercise cooperative cancellation, unexpected dependency error, interrupted sleep and reset invalidation. */
    @Test void replayWorkerErrorCancellationAndResetBranchesRemainSafe() throws Exception {
        var metrics=new SimpleMeterRegistry();var dates=new BusinessDateProvider(clock,new com.demo.grportal.service.calendar.BusinessCalendarService());
        for(var branch:List.of("cancel","error","interrupt")) {
            var dependency=new DisbursementStub() {
                @Override public Attempt attempt(boolean replay,long timeout,java.util.function.BooleanSupplier active) throws InterruptedException {
                    if(branch.equals("cancel")) throw new CancellationException();
                    if(branch.equals("error")) throw new UnsupportedOperationException("secret participant payload");
                    throw new InterruptedException();
                }
            };
            var direct=new DisbursementService(loans,dependency,dates,Runnable::run,metrics,3,0,100);
            var failed=loan(DISB_FAILED);
            try {assertThat(direct.replay(failed.loanRef,"sam.support","branch-test").body().status()).isEqualTo(DISB_FAILED);}
            finally {Thread.interrupted();}
            assertThat(failed.events().getLast().reason()).isEqualTo(branch.equals("error")?"TRIGGER_ERROR":"CANCELLED");
            assertThat(failed.events().getLast().userId()).isEqualTo("sam.support");assertThat(dependency.list(null)).isEmpty();
        }
        var executor=new AsyncConfig().disbursementExecutor(1,1);executor.initialize();var caller=Executors.newSingleThreadExecutor();
        try {
            var bounded=new DisbursementService(loans,stub,dates,executor,metrics,3,1,500);
            var failed=loan(DISB_FAILED);stub.setMode(DisbursementStub.Mode.SLOW,300);
            var result=caller.submit(()->bounded.replay(failed.loanRef,"sam.support","reset"));
            long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(2);
            while(failed.attempts()==0 && System.nanoTime()<deadline)Thread.sleep(2);
            assertThat(failed.attempts()).isEqualTo(1);loans.clearRuntime();stub.reset();result.get(2,TimeUnit.SECONDS);
            assertThat(stub.list(null)).isEmpty();assertThat(loans.findByRef(failed.loanRef)).isEmpty();
        } finally {executor.shutdown();caller.shutdownNow();metrics.close();}
    }
    /** Normalize UTC summer evidence to the New York daylight offset. */
    @Test void auditSummerOffsetAndApprovalRedactionAreSafe() {
        var failed=loan(DISB_FAILED);
        failed.evidence("EMPLOYER_APPROVAL","bad-owner","bad-address",null,OffsetDateTime.parse("2026-07-01T16:00:00Z"));
        var row=audit.audit(failed.loanRef).orElseThrow().getFirst();
        assertThat(row.timestamp().getOffset()).isEqualTo(ZoneOffset.ofHours(-4));
        assertThat(row.timestamp().getHour()).isEqualTo(12);assertThat(row.before()).isNull();assertThat(row.after()).isNull();
        assertThatThrownBy(()->row.details().put("owner","name")).isInstanceOf(UnsupportedOperationException.class);
    }
    /** Exercise timeout, finite-executor rejection and cancellation branches with real worker stores. */
    @Test void boundedTimeoutRejectionAndInterruptNeverAcceptLate() throws Exception {
        var metrics=new SimpleMeterRegistry();var dates=new BusinessDateProvider(clock,new com.demo.grportal.service.calendar.BusinessCalendarService());
        var executor=new AsyncConfig().disbursementExecutor(1,1);executor.initialize();
        var bounded=new DisbursementService(loans,stub,dates,executor,metrics,3,2,20);
        try {
            var slow=loan(DISB_FAILED);stub.setMode(DisbursementStub.Mode.SLOW,100);
            assertThat(bounded.replay(slow.loanRef,"sam.support","timeout").body().status()).isEqualTo(DISB_FAILED);
            assertThat(slow.attempts()).isEqualTo(3);Thread.sleep(110);assertThat(stub.list(null)).isEmpty();
            var blocked=new CountDownLatch(1);var entered=new CountDownLatch(1);
            executor.execute(()->{entered.countDown();try {blocked.await();}catch(InterruptedException e){Thread.currentThread().interrupt();}});
            assertThat(entered.await(1,TimeUnit.SECONDS)).isTrue();executor.execute(()->{});
            try {var rejected=loan(DISB_FAILED);assertThat(bounded.replay(rejected.loanRef,"sam.support","reject").body().status()).isEqualTo(DISB_FAILED);
                assertThat(rejected.attempts()).isZero();assertThat(rejected.events().getLast().reason()).isEqualTo("EXECUTOR_REJECTED");}
            finally {blocked.countDown();}
            var direct=new DisbursementService(loans,stub,dates,Runnable::run,metrics,3,2,20);
            var interrupted=loan(DISB_FAILED);Thread.currentThread().interrupt();
            try {assertThat(direct.replay(interrupted.loanRef,"sam.support","interrupt").body().status()).isEqualTo(DISB_FAILED);}
            finally {Thread.interrupted();}
            assertThat(stub.list(null)).isEmpty();
        } finally {executor.shutdown();metrics.close();}
    }
}
