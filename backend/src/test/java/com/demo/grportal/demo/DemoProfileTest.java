package com.demo.grportal.demo;

import com.demo.grportal.config.MutableClock;
import com.demo.grportal.repo.*;
import com.demo.grportal.service.demo.DemoControlService;
import com.demo.grportal.service.catalog.ContractInquiryService;
import com.demo.grportal.service.observability.StaleLoanMonitor;
import com.demo.grportal.model.LoanAggregate;
import com.demo.grportal.stub.*;
import com.fasterxml.jackson.databind.*;
import jakarta.servlet.http.Cookie;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Verify profile controls against real authenticated APIs and the actual in-memory stores. */
@SpringBootTest(properties={"loan.disbursement.initial-backoff-ms=5","loan.disbursement.timeout-ms=200"})
@AutoConfigureMockMvc
class DemoProfileTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired DemoControlService controls;
    @Autowired InMemoryLoanRepository loans;
    @Autowired ContractRepository catalog;
    @Autowired MutableClock clock;
    @Autowired ContractInquiryService inquiry;
    @Autowired StaleLoanMonitor stale;
    @Autowired org.springframework.context.ApplicationContext app;
    @Autowired SetupStub setup;
    @Autowired DisbursementStub trigger;
    /** Isolate runtime state without changing the packaged catalog. */
    @BeforeEach void prepare() { controls.reset(); }
    /** Invalidate any remaining worker and restore advancing real time. */
    @AfterEach void cleanup() { controls.reset(); }
    /** Carry a real session and its rotated CSRF token. */
    record Session(MockHttpSession session,Cookie token) {
        MockHttpServletRequestBuilder with(MockHttpServletRequestBuilder r) {
            return r.session(session).cookie(token).header("X-XSRF-TOKEN",token.getValue());
        }
    }
    /** Authenticate through the actual login endpoint rather than a mock user. */
    Session login(String user) throws Exception {
        Cookie token=mvc.perform(get("/api/auth/csrf")).andReturn().getResponse().getCookie("XSRF-TOKEN");
        var result=mvc.perform(post("/api/auth/login").cookie(token).header("X-XSRF-TOKEN",token.getValue())
            .contentType("application/json").content("{\"userId\":\""+user+"\",\"password\":\"demo\"}"))
            .andExpect(status().isOk()).andReturn();
        var session=(MockHttpSession)result.getRequest().getSession(false);
        token=mvc.perform(get("/api/auth/csrf").session(session)).andReturn().getResponse().getCookie("XSRF-TOKEN");
        return new Session(session,token);
    }
    /** Build a fresh valid request using the canonical contract and fixed outside-blackout date. */
    String request(UUID id) { return """
        {"clientRequestId":"%s","contractNumber":"GR1000001","tradeDate":"2026-11-17","type":0,
        "loanAmount":10000,"loanAmountConfirm":10000,"interestRate":7.5,"payrollDeduction":false,
        "autoTransfer":true,"loanUse":"FIVE_YEAR","confirmationHandling":"0","otherDeduction":{"apply":false},
        "checkStatus":"PRINT","spousalApprovalReceived":true}
        """.formatted(id); }
    /** Submit via the real controller and return its authoritative reference. */
    JsonNode submit(Session s,UUID id) throws Exception {
        return mapper.readTree(mvc.perform(s.with(post("/api/loans")).contentType("application/json").content(request(id)))
            .andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString());
    }
    /** Check authentication and missing/incorrect CSRF on every mutating control. */
    @Test void everyControlRequiresSessionAndMutationsRequireCsrf() throws Exception {
        var vic=login("vic.viewer");
        for(var path:List.of("/api/demo/clock","/api/demo/stub-mode","/api/demo/reset")) {
            var methods=path.endsWith("clock")?List.of("PUT","DELETE"):List.of(path.endsWith("reset")?"POST":"PUT");
            for(var method:methods) {
                mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request(org.springframework.http.HttpMethod.valueOf(method),path)
                    .cookie(vic.token()).header("X-XSRF-TOKEN",vic.token().getValue())).andExpect(status().isUnauthorized());
                mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request(org.springframework.http.HttpMethod.valueOf(method),path)
                    .session(vic.session())).andExpect(status().isForbidden());
                mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request(org.springframework.http.HttpMethod.valueOf(method),path)
                    .session(vic.session()).cookie(vic.token()).header("X-XSRF-TOKEN","wrong")).andExpect(status().isForbidden());
            }
        }
        mvc.perform(get("/api/demo/disbursements")).andExpect(status().isUnauthorized());
        mvc.perform(vic.with(get("/api/demo/disbursements"))).andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(32));
        mvc.perform(vic.with(post("/api/demo/reset"))).andExpect(status().isOk());
    }
    /** Reject malformed, unknown, missing, empty and oversized clock values safely. */
    @Test void clockValidationAndActualRestore() throws Exception {
        var vic=login("vic.viewer");
        for(var body:List.of("{}","[]","not-json","{\"now\":null}","{\"now\":\"\"}","{\"now\":\"2026-11-17\"}",
                "{\"now\":\"private-host <script>\"}","{\"now\":\""+"x".repeat(100)+"\"}","{\"now\":\"2026-11-17T17:00:00Z\",\"secret\":true}"))
            mvc.perform(vic.with(put("/api/demo/clock")).contentType("application/json").content(body))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.messages[0].text").value("Invalid request."));
        mvc.perform(vic.with(put("/api/demo/clock")).contentType("application/json").content("{\"now\":\"2026-11-25T16:05:00-05:00\"}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.result.blackout.active").value(true));
        assertThat(clock.instant()).isEqualTo(Instant.parse("2026-11-25T21:05:00Z"));
        mvc.perform(vic.with(delete("/api/demo/clock"))).andExpect(status().isOk());
        assertThat(Duration.between(Clock.systemUTC().instant(),clock.instant()).abs()).isLessThan(Duration.ofSeconds(2));
    }
    /** Validate both modes before applying either one, including bounded latency. */
    @Test void stubModesValidationAndHappyCombinations() throws Exception {
        var vic=login("vic.viewer");
        for(var body:List.of("{}","[]","not-json","{\"setup\":\"OTHER\",\"trigger\":\"SUCCESS\",\"triggerLatencyMs\":0}",
                "{\"setup\":\"SUCCESS\",\"trigger\":\"OTHER\",\"triggerLatencyMs\":0}",
                "{\"setup\":\"SUCCESS\",\"trigger\":\"SUCCESS\",\"triggerLatencyMs\":-1}",
                "{\"setup\":\"SUCCESS\",\"trigger\":\"SUCCESS\",\"triggerLatencyMs\":10001}",
                "{\"setup\":null,\"trigger\":\"SUCCESS\",\"triggerLatencyMs\":0}"))
            mvc.perform(vic.with(put("/api/demo/stub-mode")).contentType("application/json").content(body)).andExpect(status().isBadRequest());
        for(var s:SetupStub.Mode.values()) for(var t:DisbursementStub.Mode.values())
            mvc.perform(vic.with(put("/api/demo/stub-mode")).contentType("application/json")
                .content("{\"setup\":\""+s+"\",\"trigger\":\""+t+"\",\"triggerLatencyMs\":10000}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.result.setup").value(s.name()));
    }
    /** Prove selected setup modes affect actual requests and reset returns both stubs to success. */
    @Test void modesDriveSetupErrorsAndResetRestoresSuccess() throws Exception {
        var ana=login("ana.analyst");
        for(var mode:List.of(SetupStub.Mode.REJECT,SetupStub.Mode.TIMEOUT)) {
            controls.reset();controls.clock(Instant.parse("2026-11-17T17:00:00Z"));
            mvc.perform(ana.with(put("/api/demo/stub-mode")).contentType("application/json")
                .content("{\"setup\":\""+mode+"\",\"trigger\":\"FAIL_ALWAYS\",\"triggerLatencyMs\":0}"))
                .andExpect(status().isOk());
            var result=mvc.perform(ana.with(post("/api/loans")).contentType("application/json").content(request(UUID.randomUUID())))
                .andExpect(status().is(mode==SetupStub.Mode.REJECT?422:504)).andReturn();
            var body=mapper.readTree(result.getResponse().getContentAsString());
            assertThat(body.get("status").asText()).isEqualTo("REJECTED");assertThat(body.get("loanId").isNull()).isTrue();
            assertThat(trigger.list(null)).isEmpty();
        }
        controls.reset();controls.clock(Instant.parse("2026-11-17T17:00:00Z"));var body=submit(ana,UUID.randomUUID());
        var current=loans.findByRef(body.get("loanRef").asText()).orElseThrow();
        long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(2);
        while(current.status()==LoanAggregate.Status.LOAN_CREATED && System.nanoTime()<end)Thread.sleep(2);
        assertThat(current.status()).isEqualTo(LoanAggregate.Status.DISB_TRIGGERED);
        assertThat(inquiry.inquiry("GR1000001").history()).hasSize(1);
        assertThat(inquiry.activity().triggeredCount()).isEqualTo(33);
    }
    /** Restore exact catalog, lazy history, audit, UUID and duplicates after real submission and replay. */
    @Test void resetRestoresExactBaselineAndRemovesRuntimeIndexes() throws Exception {
        var baseline=catalog.catalog();var ana=login("ana.analyst");var sam=login("sam.support");
        controls.clock(Instant.parse("2026-11-17T17:00:00Z"));UUID id=UUID.randomUUID();var created=submit(ana,id);
        var runtime=loans.findByRef(created.get("loanRef").asText()).orElseThrow();
        var failed=baseline.history().stream().filter(h->h.status().equals("DISB_FAILED")).findFirst().orElseThrow();
        mvc.perform(sam.with(post("/api/loans/"+failed.loanRef()+"/disbursement/replay"))).andExpect(status().isOk());
        assertThat(loans.views()).hasSize(49);assertThat(inquiry.activity().metrics().openDisbursementFailures()).isEqualTo(3);
        mvc.perform(ana.with(post("/api/demo/reset")).header("X-Correlation-Id","reset-proof")).andExpect(status().isOk())
            .andExpect(jsonPath("$.correlationId").value("reset-proof")).andExpect(header().string("X-Correlation-Id","reset-proof"));
        assertThat(catalog.catalog()).isSameAs(baseline);assertThat(loans.byRequest(id)).isEmpty();assertThat(loans.findByRef(runtime.loanRef)).isEmpty();
        assertThat(loans.mutate(runtime,l->l.attemptStarted())).isFalse();assertThat(inquiry.inquiry("GR1000001").history()).isEmpty();
        for(var h:baseline.history()) {
            var loan=loans.findByRef(h.loanRef()).orElseThrow();assertThat(loan.status().name()).isEqualTo(h.status());assertThat(loan.events()).hasSize(h.audit().size());
        }
        assertThat(loans.views()).hasSize(48);assertThat(inquiry.activity().triggeredCount()).isEqualTo(32);
        assertThat(inquiry.activity().metrics().openDisbursementFailures()).isEqualTo(4);assertThat(stale.count()).isEqualTo(2);
        assertThat(controls.disbursements(null)).hasSize(32);assertThat(trigger.list(null)).isEmpty();
        controls.clock(Instant.parse("2026-11-17T17:00:00Z"));var again=submit(ana,id);assertThat(again.get("loanRef").asText()).isNotEqualTo(runtime.loanRef);
    }
    /** Filter baseline and runtime acceptance lists with an exact object envelope. */
    @Test void listFilteringCorrelationAndInvalidInput() throws Exception {
        var vic=login("vic.viewer");var h=catalog.catalog().history().stream().filter(v->v.successfulDisbursement()).findFirst().orElseThrow();
        mvc.perform(vic.with(get("/api/demo/disbursements").param("loanId",h.loanId())).header("X-Correlation-Id","list-proof"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(1)).andExpect(jsonPath("$.items[0].idempotencyKey").value(h.idempotencyKey()))
            .andExpect(jsonPath("$.correlationId").value("list-proof"));
        mvc.perform(vic.with(get("/api/demo/disbursements").param("loanId","LN9999999"))).andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(0));
        for(var value:List.of("","bad","../private","<script>","x".repeat(200)))
            mvc.perform(vic.with(get("/api/demo/disbursements").param("loanId",value))).andExpect(status().isBadRequest());
    }
    /** Reset during a slow active worker, then prove no old acceptance or audit can return. */
    @Test void resetDuringWorkerIsolatesNewGeneration() throws Exception {
        var ana=login("ana.analyst");controls.clock(Instant.parse("2026-11-17T17:00:00Z"));
        controls.modes(SetupStub.Mode.SUCCESS,DisbursementStub.Mode.SLOW,10000);var body=submit(ana,UUID.randomUUID());
        var old=loans.findByRef(body.get("loanRef").asText()).orElseThrow();
        long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(2);while(old.attempts()==0 && System.nanoTime()<end) Thread.sleep(2);
        assertThat(old.attempts()).isPositive();controls.reset();int auditSize=old.events().size();Thread.sleep(250);
        assertThat(loans.findByRef(old.loanRef)).isEmpty();assertThat(trigger.list(null)).isEmpty();assertThat(old.events()).hasSize(auditSize);
        controls.clock(Instant.parse("2026-11-17T17:00:00Z"));var next=submit(ana,UUID.randomUUID());var current=loans.findByRef(next.get("loanRef").asText()).orElseThrow();
        end=System.nanoTime()+TimeUnit.SECONDS.toNanos(2);while(current.status()==LoanAggregate.Status.LOAN_CREATED && System.nanoTime()<end) Thread.sleep(2);
        assertThat(current.status()).isEqualTo(LoanAggregate.Status.DISB_TRIGGERED);assertThat(trigger.list(null)).hasSize(1);
    }
    /** Reset waits for an in-flight setup, then clears its commit before any later generation can use it. */
    @Test void resetAndSetupShareLifecycleWithoutOldCommit() throws Exception {
        controls.clock(Instant.parse("2026-11-17T17:00:00Z"));
        var entered=new CountDownLatch(1);var release=new CountDownLatch(1);
        var blocking=new SetupStub() {
            @Override public Result setup(com.demo.grportal.model.SetupRecord record) {
                entered.countDown();try { if(!release.await(2,TimeUnit.SECONDS)) throw new IllegalStateException("Setup gate expired."); }
                catch(InterruptedException interrupted) { Thread.currentThread().interrupt();throw new IllegalStateException("Setup interrupted."); }
                return super.setup(record);
            }
        };
        var submission=new com.demo.grportal.service.loan.LoanSubmissionService(loans,
            app.getBean(com.demo.grportal.service.context.LoanContextService.class),
            app.getBean(com.demo.grportal.service.calendar.BusinessDateProvider.class),
            app.getBean(com.demo.grportal.service.loan.LoanValidationService.class),app.getBean(SetupRecordMapper.class),blocking,10,
            app.getBean(com.demo.grportal.service.disbursement.DisbursementService.class));
        var reset=new DemoControlService(clock,app.getBean(com.demo.grportal.service.calendar.BusinessDateProvider.class),
            loans,blocking,trigger,submission,catalog,stale);
        var pool=Executors.newFixedThreadPool(2);UUID id=UUID.randomUUID();
        try {
            var request=mapper.readValue(request(id),com.demo.grportal.api.loan.LoanSubmitRequest.class);
            var pending=pool.submit(()->submission.submit(request,"ana.analyst","setup-race"));
            assertThat(entered.await(1,TimeUnit.SECONDS)).isTrue();
            var resetStarted=new CountDownLatch(1);
            var resetting=pool.submit(()->{resetStarted.countDown();return reset.reset();});
            assertThat(resetStarted.await(1,TimeUnit.SECONDS)).isTrue();assertThat(resetting.isDone()).isFalse();
            release.countDown();var outcome=pending.get(2,TimeUnit.SECONDS);resetting.get(2,TimeUnit.SECONDS);
            assertThat(outcome.httpStatus()).isEqualTo(202);assertThat(loans.byRequest(id)).isEmpty();
            assertThat(loans.findByRef(outcome.body().loanRef())).isEmpty();assertThat(trigger.list(null)).isEmpty();
            assertThat(loans.views()).hasSize(48);
        } finally {release.countDown();pool.shutdownNow();}
    }
    /** Verify public health, SPA forwards and restricted Actuator inventory. */
    @Test void healthDeepLinksAndMetricRoleBoundaries() throws Exception {
        mvc.perform(get("/api/health")).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("UP"));
        for(var path:List.of("/","/search","/contracts/GR1000001/loan","/other/deep/link")) mvc.perform(get(path)).andExpect(status().isOk()).andExpect(forwardedUrl("/index.html"));
        mvc.perform(get("/assets/missing.js")).andExpect(status().isNotFound());
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());
        var vic=login("vic.viewer");var sam=login("sam.support");
        mvc.perform(get("/actuator/metrics")).andExpect(status().isUnauthorized());
        mvc.perform(vic.with(get("/actuator/metrics"))).andExpect(status().isForbidden());
        mvc.perform(sam.with(get("/actuator/metrics"))).andExpect(status().isOk()).andExpect(jsonPath("$.names.length()").value(4));
        for(var name:List.of("loan.status.count","loan.created.stale.count","loan.disbursement.trigger.latency","loan.disbursement.failed"))
            mvc.perform(sam.with(get("/actuator/metrics/"+name))).andExpect(status().isOk());
        mvc.perform(sam.with(get("/actuator/env"))).andExpect(status().isForbidden());
        mvc.perform(sam.with(get("/actuator/metrics/jvm.memory.used"))).andExpect(status().isForbidden());
        mvc.perform(vic.with(get("/actuator/info"))).andExpect(status().isOk());
    }
    /** Count only loans older than the threshold and verify the exact boundary. */
    @Test void staleThresholdAndScheduleAreAuthoritative() throws Exception {
        var h=catalog.catalog().history().stream().filter(v->v.status().equals("LOAN_CREATED")).findFirst().orElseThrow();
        controls.clock(h.createdAt().toInstant().plusSeconds(1799));stale.refresh();assertThat(stale.count()).isZero();
        controls.clock(h.createdAt().toInstant().plusSeconds(1800));stale.refresh();assertThat(stale.count()).isZero();
        controls.clock(h.createdAt().toInstant().plusSeconds(1801));stale.refresh();assertThat(stale.count()).isEqualTo(2);
        assertThat(StaleLoanMonitor.class.getMethod("refresh").getAnnotation(org.springframework.scheduling.annotation.Scheduled.class).fixedRate()).isEqualTo(60000);
        assertThatThrownBy(()->new StaleLoanMonitor(loans,clock,29)).isInstanceOf(IllegalArgumentException.class);
    }
    /** Scan production sources only; prevent unrelated test configurations entering a separately booted context. */
    @org.springframework.boot.test.context.TestConfiguration
    @org.springframework.boot.autoconfigure.EnableAutoConfiguration(exclude=org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration.class)
    @org.springframework.context.annotation.ComponentScan(basePackages="com.demo.grportal",excludeFilters={
        @org.springframework.context.annotation.ComponentScan.Filter(type=org.springframework.context.annotation.FilterType.REGEX,pattern=".*Test.*"),
        @org.springframework.context.annotation.ComponentScan.Filter(type=org.springframework.context.annotation.FilterType.ASSIGNABLE_TYPE,classes=com.demo.grportal.Application.class)})
    static class OffProfile {}
    /** Start a separate non-demo context and prove controllers are absent, not merely forbidden. */
    @Test void demoOffProfileRoutesAre404() throws Exception {
        try(var context=new org.springframework.boot.builder.SpringApplicationBuilder(OffProfile.class)
                .run("--spring.profiles.active=production","--server.port=0")) {
            assertThat(context.getBeansOfType(com.demo.grportal.api.demo.DemoController.class)).isEmpty();
            var off=org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup(
                (org.springframework.web.context.WebApplicationContext)context).build();
            for(var path:List.of("/api/demo/clock","/api/demo/stub-mode","/api/demo/reset","/api/demo/disbursements")) {
                var method=path.endsWith("disbursements")?get(path):path.endsWith("reset")?post(path):put(path);
                off.perform(method).andExpect(status().isNotFound());
            }
            off.perform(delete("/api/demo/clock")).andExpect(status().isNotFound());
        }
    }
}
