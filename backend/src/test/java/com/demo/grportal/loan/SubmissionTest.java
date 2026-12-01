package com.demo.grportal.loan;

import com.demo.grportal.config.MutableClock;
import com.demo.grportal.model.LoanAggregate;
import com.demo.grportal.repo.InMemoryLoanRepository;
import com.demo.grportal.stub.SetupStub;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.*;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

/** Exercise production submission HTTP, real session/CSRF, concurrency and guarded runtime evidence. */
@SpringBootTest(classes=com.demo.grportal.Application.class) @AutoConfigureMockMvc
class SubmissionTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired MutableClock clock;
    @Autowired SetupStub stub;
    @Autowired com.demo.grportal.stub.DisbursementStub trigger;
    @Autowired InMemoryLoanRepository repository;
    MockHttpSession analyst;
    @BeforeEach void prepare() throws Exception {
        repository.clearRuntime();stub.reset();trigger.reset();trigger.setMode(com.demo.grportal.stub.DisbursementStub.Mode.FAIL_ALWAYS,0);clock.setOverride(Instant.parse("2026-11-17T17:00:00Z"));analyst=login("ana.analyst");
    }
    @AfterEach void clean() {clock.clearOverride();stub.reset();repository.clearRuntime();}
    /** Authenticate through the real login endpoint, not a mocked principal. */
    MockHttpSession login(String id) throws Exception {
        return (MockHttpSession)mvc.perform(post("/api/auth/login").with(csrf()).contentType("application/json")
            .content("{\"userId\":\""+id+"\",\"password\":\"demo\"}")).andExpect(status().isOk()).andReturn().getRequest().getSession(false);
    }
    /** Build the exact public DTO with unique identity. */
    ObjectNode valid() throws Exception {
        var n=(ObjectNode)json.readTree("""
          {"contractNumber":"GR1000001","tradeDate":"2026-11-17","type":0,"loanAmount":10000.00,"loanAmountConfirm":10000.00,
          "interestRate":7.50,"payrollDeduction":false,"autoTransfer":true,"loanUse":"FIVE_YEAR","confirmationHandling":"0",
          "otherDeduction":{"apply":false},"checkStatus":"PRINT","spousalApprovalReceived":true}
          """);n.put("clientRequestId",UUID.randomUUID().toString());return n;
    }
    /** Submit actual HTTP and preserve response bytes and original correlation evidence. */
    MvcResult submit(ObjectNode n,String correlation) throws Exception {
        return mvc.perform(post("/api/loans").session(analyst).with(csrf()).contentType("application/json").content(n.toString()).header("X-Correlation-Id",correlation)).andReturn();
    }
    @Test void createsOneLoanWithSafeStatusAndImmutableOriginalResponse() throws Exception {
        var n=valid();var result=submit(n,"original");assertThat(result.getResponse().getStatus()).isEqualTo(202);
        var body=json.readTree(result.getResponse().getContentAsString());String ref=body.get("loanRef").asText();
        assertThat(ref).matches("GRL-20261117-[0-9]{6}");assertThat(body.get("loanId").asText()).matches("LN[0-9]{7}");
        var loan=repository.findByRef(ref).orElseThrow();assertThat(loan.setupRecord.fundFlag()).isEqualTo(1);assertThat(loan.setupRecord.tradeDate()).isEqualTo("11172026");
        assertThat(loan.idempotencyKey()).isEqualTo(body.get("loanId").asText()+"-DISB");
        awaitFailed(loan);
        n.put("loanAmount",20000);n.put("loanAmountConfirm",20000);n.put("tradeDate","2020-01-01");
        var retry=submit(n,"retry");assertThat(retry.getResponse().getStatus()).isEqualTo(202);assertThat(retry.getResponse().getContentAsString()).isEqualTo(result.getResponse().getContentAsString());
        assertThat(retry.getResponse().getHeader("X-Correlation-Id")).isEqualTo("original");
        mvc.perform(get("/api/loans/"+ref).session(login("sam.support"))).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("DISB_FAILED"))
          .andExpect(jsonPath("$.contractNumber").doesNotExist()).andExpect(jsonPath("$.owner").doesNotExist()).andExpect(header().string("Cache-Control","no-store, private"));
        assertThat(repository.all()).hasSize(1);
    }
    @Test void automaticApiSuccessRetainsCreatedPostAndCurrentStatusWithOneRecord() throws Exception {
        trigger.setMode(com.demo.grportal.stub.DisbursementStub.Mode.SUCCESS,0);
        var request=valid();var response=submit(request,"success");
        assertThat(response.getResponse().getStatus()).isEqualTo(202);
        var body=json.readTree(response.getResponse().getContentAsString());assertThat(body.get("status").asText()).isEqualTo("LOAN_CREATED");
        var loan=repository.findByRef(body.get("loanRef").asText()).orElseThrow();
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(3);while(loan.status()==LoanAggregate.Status.LOAN_CREATED && System.nanoTime()<deadline)Thread.sleep(5);
        assertThat(loan.status()).isEqualTo(LoanAggregate.Status.DISB_TRIGGERED);assertThat(loan.attempts()).isEqualTo(1);
        assertThat(trigger.list(body.get("loanId").asText())).hasSize(1);
        assertThat(submit(request,"retry").getResponse().getContentAsString()).isEqualTo(response.getResponse().getContentAsString());
        mvc.perform(get("/api/loans/"+loan.loanRef).session(analyst)).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("DISB_TRIGGERED"));
        mvc.perform(get("/api/loans/"+loan.loanRef).session(login("vic.viewer"))).andExpect(status().isForbidden());
        mvc.perform(get("/api/loans/"+loan.loanRef)).andExpect(status().isUnauthorized());
    }
    @Test void holdBypassesRejectAndTimeoutStubAndCreatesNoIdentity() throws Exception {
        clock.setOverride(Instant.parse("2026-11-25T21:05:00Z"));stub.setMode(SetupStub.Mode.TIMEOUT);
        var n=valid();n.put("tradeDate","2026-12-02");var response=submit(n,"held");
        assertThat(response.getResponse().getStatus()).isEqualTo(202);var body=json.readTree(response.getResponse().getContentAsString());
        assertThat(body.get("status").asText()).isEqualTo("HELD_BLACKOUT");assertThat(body.get("loanId").isNull()).isTrue();
        var loan=repository.all().getFirst();assertThat(loan.setupRecord.holdIndicator()).isEqualTo("Y");assertThat(loan.idempotencyKey()).isNull();
        assertThatThrownBy(()->loan.transition(LoanAggregate.Status.HELD_BLACKOUT,LoanAggregate.Status.LOAN_CREATED,"LN7000999",clock.instant().atZone(clock.getZone()).toOffsetDateTime())).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void rejectAndTimeoutReturnOriginalHttpAndNeverCreateLate() throws Exception {
        for(var mode:List.of(SetupStub.Mode.REJECT,SetupStub.Mode.TIMEOUT)) {
            repository.clearRuntime();stub.setMode(mode);var n=valid();var result=submit(n,"failure");
            assertThat(result.getResponse().getStatus()).isEqualTo(mode==SetupStub.Mode.REJECT?422:504);
            assertThat(repository.all().getFirst().snapshot("x",List.of()).status()).isEqualTo(LoanAggregate.Status.REJECTED);
            stub.reset();var repeated=submit(n,"new-correlation");assertThat(repeated.getResponse().getContentAsString()).isEqualTo(result.getResponse().getContentAsString());
            assertThat(repeated.getResponse().getStatus()).isEqualTo(result.getResponse().getStatus());assertThat(repository.all().getFirst().idempotencyKey()).isNull();
        }
    }
    @Test void revalidatesDateEligibilityAddressAndStrictDtoWithoutWriting() throws Exception {
        var n=valid();n.put("loanAmount",50000.01);assertThat(submit(n,"validation").getResponse().getStatus()).isEqualTo(400);
        n=valid();n.put("tradeDate","2026-11-26");assertThat(submit(n,"date").getResponse().getStatus()).isEqualTo(400);
        for(String contract:List.of("GR1000004","GR1000005","GR1000009","GR1000012")) {n=valid();n.put("contractNumber",contract);assertThat(submit(n,"policy").getResponse().getStatus()).isEqualTo(400);}
        n=valid();n.put("holdIndicator","N");assertThat(submit(n,"strict").getResponse().getStatus()).isEqualTo(400);
        n=valid();n.put("contractNumber","GR9999999");assertThat(submit(n,"missing").getResponse().getStatus()).isEqualTo(404);
        assertThat(repository.all()).isEmpty();
    }
    @Test void normalizesDecimalDuplicatesAndExpiresAtTenMinutes() throws Exception {
        var first=valid();assertThat(submit(first,"first").getResponse().getStatus()).isEqualTo(202);
        var second=valid();second.put("loanAmount",10000);second.put("loanAmountConfirm",10000);var duplicate=submit(second,"duplicate");
        assertThat(duplicate.getResponse().getStatus()).isEqualTo(409);assertThat(json.readTree(duplicate.getResponse().getContentAsString()).get("messages").get(0).get("code").asText()).isEqualTo("MSG-19");
        clock.setOverride(Instant.parse("2026-11-17T17:10:00Z"));assertThat(submit(second,"expired").getResponse().getStatus()).isEqualTo(202);assertThat(repository.all()).hasSize(2);
    }
    @Test void maximumUsesCurrentAmountAndOmitsSetupAmount() throws Exception {
        var n=valid();n.put("type",2);n.remove(List.of("loanAmount","loanAmountConfirm"));assertThat(submit(n,"max").getResponse().getStatus()).isEqualTo(202);
        assertThat(repository.all().getFirst().setupRecord.amount()).isNull();assertThat(repository.all().getFirst().snapshot("x",List.of()).amount()).isEqualByComparingTo("50000");
        n.put("clientRequestId",UUID.randomUUID().toString());assertThat(submit(n,"maxdup").getResponse().getStatus()).isEqualTo(409);
    }
    @Test void simultaneousSameUuidDifferentKeysReturnsExactlyOriginal() throws Exception { concurrent(true); }
    @Test void simultaneousDistinctUuidMatchingKeysCreatesOnlyOne() throws Exception { concurrent(false); }
    /** Drive simultaneous real production requests and inspect persisted state rather than mock counts. */
    void concurrent(boolean sameId) throws Exception {
        var first=valid();var second=valid();if(sameId) {second.put("clientRequestId",first.get("clientRequestId").asText());second.put("loanAmount",20000);second.put("loanAmountConfirm",20000);}
        var ready=new CountDownLatch(2);var start=new CountDownLatch(1);var pool=Executors.newFixedThreadPool(2);
        try {
            Callable<MvcResult> a=()->{ready.countDown();start.await();return submit(first,"a");};Callable<MvcResult> b=()->{ready.countDown();start.await();return submit(second,"b");};
            var x=pool.submit(a);var y=pool.submit(b);assertThat(ready.await(5,TimeUnit.SECONDS)).isTrue();start.countDown();var left=x.get(10,TimeUnit.SECONDS);var right=y.get(10,TimeUnit.SECONDS);
            if(sameId) {assertThat(left.getResponse().getStatus()).isEqualTo(202);assertThat(right.getResponse().getContentAsString()).isEqualTo(left.getResponse().getContentAsString());assertThat(right.getResponse().getHeader("X-Correlation-Id")).isEqualTo(left.getResponse().getHeader("X-Correlation-Id"));}
            else assertThat(List.of(left.getResponse().getStatus(),right.getResponse().getStatus())).containsExactlyInAnyOrder(202,409);
            assertThat(repository.all()).hasSize(1);
        } finally {pool.shutdownNow();}
    }
    @Test void sessionCsrfAndRolesDenyBeforeProtectedLookup() throws Exception {
        mvc.perform(post("/api/loans").with(csrf()).contentType("application/json").content("{}")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/loans").session(analyst).contentType("application/json").content(valid().toString())).andExpect(status().isForbidden());
        for(String id:List.of("sam.support","vic.viewer")) mvc.perform(post("/api/loans").session(login(id)).with(csrf()).contentType("application/json").content("{}")).andExpect(status().isForbidden());
        mvc.perform(get("/api/loans/unknown").session(analyst)).andExpect(status().isNotFound()).andExpect(jsonPath("$.messages[0].text").value("Loan not found."));
        mvc.perform(get("/api/loans/unknown").session(login("vic.viewer"))).andExpect(status().isForbidden());assertThat(repository.all()).isEmpty();
    }
    /** Await real worker convergence instead of racing an artificial status mutation. */
    void awaitFailed(LoanAggregate loan) throws Exception {
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
        while(loan.status()==LoanAggregate.Status.LOAN_CREATED && System.nanoTime()<deadline) Thread.sleep(10);
        assertThat(loan.status()).isEqualTo(LoanAggregate.Status.DISB_FAILED);
    }
    @Test void resetGenerationAndLegalTransitionGuardsAndAuditEvidence() throws Exception {
        var n=valid();n.put("interestRate",6.25);n.put("interestOverrideReason","Rate error");submit(n,"audit");var loan=repository.all().getFirst();
        awaitFailed(loan);
        assertThat(loan.events().subList(0,4)).extracting(LoanAggregate.Event::event).containsExactly("LOAN_SUBMITTED","INTEREST_OVERRIDE","SPOUSAL_APPROVAL","STATUS_TRANSITION");
        assertThat(json.writeValueAsString(loan.events())).doesNotContain("Jordan","100 Main","GR1000001","4821");
        assertThat(loan.transition(LoanAggregate.Status.SUBMITTED,LoanAggregate.Status.REJECTED,null,loan.submittedAt)).isFalse();
        assertThatThrownBy(()->loan.transition(LoanAggregate.Status.DISB_FAILED,LoanAggregate.Status.HELD_BLACKOUT,null,loan.submittedAt)).isInstanceOf(IllegalArgumentException.class);
        long generation=repository.generation();repository.clearRuntime();assertThat(repository.generation()).isGreaterThan(generation);
        assertThat(repository.mutate(loan,l->l.transition(LoanAggregate.Status.LOAN_CREATED,LoanAggregate.Status.DISB_TRIGGERED,null,loan.submittedAt))).isFalse();assertThat(repository.findByRef(loan.loanRef)).isEmpty();
    }
}
