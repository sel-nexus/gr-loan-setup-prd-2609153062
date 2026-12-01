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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;
import java.util.stream.Stream;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.beans.factory.annotation.Value;
import static org.mockito.Mockito.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.*;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Exercise production submission HTTP, real session/CSRF, concurrency and guarded runtime evidence. */
@SpringBootTest(classes=com.demo.grportal.Application.class) @AutoConfigureMockMvc
class SubmissionTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired MutableClock clock;
    @SpyBean SetupStub stub;
    @Value("${request.max-bytes}") int maxRequestBytes;
    @Autowired com.demo.grportal.stub.DisbursementStub trigger;
    @Autowired InMemoryLoanRepository repository;
    MockHttpSession analyst;
    @BeforeEach void prepare() throws Exception {
        repository.clearRuntime();stub.reset();trigger.reset();trigger.setMode(com.demo.grportal.stub.DisbursementStub.Mode.FAIL_ALWAYS,0);clock.setOverride(Instant.parse("2026-11-17T17:00:00Z"));analyst=login("ana.analyst");
    }
    @AfterEach void clean() {clock.clearOverride();reset(stub);stub.reset();repository.clearRuntime();}
    /** Authenticate through the real login endpoint, not a mocked principal. */
    MockHttpSession login(String id) throws Exception {
        var bootstrap=mvc.perform(get("/api/auth/csrf")).andExpect(status().isOk()).andReturn();
        var token=new jakarta.servlet.http.Cookie("XSRF-TOKEN",json.readTree(bootstrap.getResponse().getContentAsString()).get("token").asText());
        return (MockHttpSession)mvc.perform(post("/api/auth/login").cookie(token).header("X-XSRF-TOKEN",token.getValue()).contentType("application/json")
            .content("{\"userId\":\""+id+"\",\"password\":\"demo\"}")).andExpect(status().isOk()).andReturn().getRequest().getSession(false);
    }
    /** Obtain actual cookie/header CSRF credentials without replacing the production repository. */
    org.springframework.test.web.servlet.request.RequestPostProcessor realCsrf() throws Exception {
        var bootstrap=mvc.perform(get("/api/auth/csrf")).andExpect(status().isOk()).andReturn();
        String value=json.readTree(bootstrap.getResponse().getContentAsString()).get("token").asText();
        return r->{r.setCookies(new jakarta.servlet.http.Cookie("XSRF-TOKEN",value));r.addHeader("X-XSRF-TOKEN",value);return r;};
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
        return submitRaw(n.toString(),correlation,false);
    }
    /** Bootstrap the actual readable CSRF cookie for the authenticated session. */
    MvcResult submitRaw(String body,String correlation,boolean unknownLength) throws Exception {
        var bootstrap=mvc.perform(get("/api/auth/csrf").session(analyst)).andExpect(status().isOk()).andReturn();
        var token=new jakarta.servlet.http.Cookie("XSRF-TOKEN",json.readTree(bootstrap.getResponse().getContentAsString()).get("token").asText());
        var request=post("/api/loans").session(analyst).cookie(token).header("X-XSRF-TOKEN",token.getValue())
            .contentType("application/json").content(body).header("X-Correlation-Id",correlation);
        if(unknownLength) request.header("Transfer-Encoding","chunked").with(r->{
            var streamed=spy(r);doReturn(-1).when(streamed).getContentLength();doReturn(-1L).when(streamed).getContentLengthLong();return streamed;
        });
        return mvc.perform(request).andReturn();
    }
    /** Inventory every base omission and its independently enabled conditional field. */
    static Stream<Arguments> requiredFields() {
        return Stream.of("clientRequestId","contractNumber","tradeDate","type","interestRate","payrollDeduction","autoTransfer","loanUse","confirmationHandling","otherDeduction","checkStatus","loanAmount","loanAmountConfirm","otherDeduction.apply","otherDeduction.amount","years","interestOverrideReason","spousalApprovalReceived","employerApprovalReceived")
            .flatMap(field->Stream.of(Arguments.of(field,false),Arguments.of(field,true)));
    }
    @ParameterizedTest(name="{0} missing/null={1}") @MethodSource("requiredFields")
    void requiredFieldsRejectThroughProductionControllerWithoutWrites(String field,boolean explicitNull) throws Exception {
        var n=valid();
        if(field.equals("otherDeduction.amount")) ((ObjectNode)n.get("otherDeduction")).put("apply",true).put("amount",100);
        if(field.equals("years")) n.put("loanUse","OTHER").put("years",3);
        if(field.equals("interestOverrideReason")) n.put("interestRate",8).put("interestOverrideReason","Rate error");
        if(field.equals("employerApprovalReceived")) {n.put("contractNumber","GR1000008");n.remove("spousalApprovalReceived");n.put("employerApprovalReceived",true);}
        ObjectNode parent=n;String key=field;
        if(field.startsWith("otherDeduction.")) {parent=(ObjectNode)n.get("otherDeduction");key=field.substring(field.indexOf('.')+1);}
        if(explicitNull) parent.putNull(key);else parent.remove(key);
        var result=submit(n,"required-field");assertSafeFailure(result,400,"required-field");
        var messages=json.readTree(result.getResponse().getContentAsString()).get("messages");
        if(field.equals("clientRequestId") || field.equals("contractNumber")) {
            assertThat(messages.get(0).get("code").asText()).isEqualTo("MSG-14");
            assertThat(messages.get(0).get("text").asText()).isEqualTo("Required request identity is missing or invalid.");
        } else {
            String expectedField=field.equals("otherDeduction.apply")?"otherDeduction":field.equals("otherDeduction.amount")?"otherDeductionAmount":field;
            if(field.equals("loanAmount")) assertThat(messages.findValuesAsText("field")).containsExactly("loanAmount","loanAmountConfirm");
            else assertThat(messages.findValuesAsText("field")).containsExactly(expectedField);
        }
        assertNoWrites();
    }
    /** Invalid token types cover all public fields, including nested elections and amounts. */
    @ParameterizedTest @ValueSource(strings={"clientRequestId","contractNumber","tradeDate","type","loanAmount","loanAmountConfirm","interestRate","interestOverrideReason","payrollDeduction","autoTransfer","loanUse","years","confirmationHandling","otherDeduction","checkStatus","spousalApprovalReceived","employerApprovalReceived","otherDeduction.apply","otherDeduction.amount"})
    void everyFieldRejectsWrongJsonType(String field) throws Exception {
        var n=valid();ObjectNode parent=n;String key=field;
        if(field.startsWith("otherDeduction.")) {parent=(ObjectNode)n.get("otherDeduction");key=field.substring(field.indexOf('.')+1);}
        parent.set(key,json.createArrayNode().add("private-input"));
        var result=submit(n,"wrong-type");assertSafeFailure(result,400,"wrong-type");
        assertThat(json.readTree(result.getResponse().getContentAsString()).at("/messages/0/code").asText()).isEqualTo("INVALID_REQUEST");assertNoWrites();
    }
    @ParameterizedTest @CsvSource({"contractNumber,MSG-14","loanUse,MSG-09","confirmationHandling,MSG-14","checkStatus,MSG-14","interestOverrideReason,MSG-08"})
    void string80ReachesBusinessValidationAnd81RejectsAtReader(String field,String businessCode) throws Exception {
        var n=valid();n.put(field,"x".repeat(80));
        if(field.equals("interestOverrideReason")) n.put("interestRate",8);
        var at=submit(n,"string-at");assertSafeFailure(at,400,"string-at");
        assertThat(at.getResponse().getContentAsString()).contains(businessCode).doesNotContain("INVALID_REQUEST");assertNoWrites();
        n.put(field,"x".repeat(81));var beyond=submit(n,"string-beyond");assertSafeFailure(beyond,400,"string-beyond");
        assertThat(json.readTree(beyond.getResponse().getContentAsString()).at("/messages/0/code").asText()).isEqualTo("INVALID_REQUEST");assertNoWrites();
    }
    @ParameterizedTest @ValueSource(strings={"clientRequestId","tradeDate"})
    void fixedFormatStringsReject80And81WithoutReflectingInput(String field) throws Exception {
        for(int size:List.of(80,81)) {
            var n=valid();n.put(field,"x".repeat(size));var result=submit(n,"fixed-string");
            assertSafeFailure(result,400,"fixed-string");assertThat(result.getResponse().getContentAsString()).contains("INVALID_REQUEST").doesNotContain("x".repeat(size));assertNoWrites();
        }
    }
    @ParameterizedTest @ValueSource(strings={"type","years"})
    void integerTokens32And33RejectRatherThanOverflowOrTruncate(String field) throws Exception {
        for(int size:List.of(32,33)) {
            var n=valid();if(field.equals("years")) n.put("loanUse","OTHER");n.put(field,"TOKEN");
            var result=submitRaw(n.toString().replace("\"TOKEN\"","9".repeat(size)),"integer-token",false);
            assertSafeFailure(result,400,"integer-token");assertThat(result.getResponse().getContentAsString()).contains("INVALID_REQUEST");assertNoWrites();
        }
    }
    /** Numeric exponent padding distinguishes token length from value precision without rounding. */
    @ParameterizedTest @ValueSource(strings={"loanAmount","loanAmountConfirm","interestRate","otherDeduction.amount"})
    void numericToken32IsParsedBut33IsRejected(String field) throws Exception {
        var n=valid();String base=field.equals("interestRate")?"8":field.equals("otherDeduction.amount")?"100":"10000";
        if(field.equals("interestRate")) n.put("interestOverrideReason","Rate error");
        if(field.equals("otherDeduction.amount")) ((ObjectNode)n.get("otherDeduction")).put("apply",true);
        ObjectNode parent=field.contains(".")?(ObjectNode)n.get("otherDeduction"):n;
        String key=field.contains(".")?"amount":field;parent.put(key,"TOKEN");
        String token=base+"e+"+"0".repeat(32-base.length()-2);assertThat(token).hasSize(32);
        var at=submitRaw(n.toString().replace("\"TOKEN\"",token),"numeric-at",false);
        assertThat(at.getResponse().getStatus()).isEqualTo(202);
        var loan=repository.all().getFirst();awaitFailed(loan);assertThat(loan.snapshot("x",List.of()).amount()).isEqualByComparingTo("10000");
        repository.clearRuntime();trigger.reset();clearInvocations(stub);
        var beyond=submitRaw(n.toString().replace("\"TOKEN\"",token+"0"),"numeric-beyond",false);
        assertSafeFailure(beyond,400,"numeric-beyond");assertThat(beyond.getResponse().getContentAsString()).contains("INVALID_REQUEST");assertNoWrites();
    }
    @ParameterizedTest @CsvSource({"loanAmount,MSG-04,MSG-14","loanAmountConfirm,MSG-03,MSG-03","interestRate,MSG-08,MSG-08","otherDeduction.amount,MSG-21,MSG-21"})
    void precision16And17NeverRoundOrWrite(String field,String atCode,String beyondCode) throws Exception {
        for(int precision:List.of(16,17)) {
            var n=valid();ObjectNode parent=n;String key=field;
            if(field.contains(".")) {parent=(ObjectNode)n.get("otherDeduction");parent.put("apply",true);key="amount";}
            parent.put(key,new java.math.BigDecimal("9".repeat(precision-2)+".99"));
            var result=submit(n,"precision");assertSafeFailure(result,400,"precision");
            assertThat(result.getResponse().getContentAsString()).contains(precision==16?atCode:beyondCode).doesNotContain("INVALID_REQUEST");assertNoWrites();
        }
    }
    @ParameterizedTest @ValueSource(booleans={false,true})
    void transportLimitIncludesExactBytesAndRejectsOneBeyondEvenWithoutLength(boolean unknownLength) throws Exception {
        String body=valid().toString();String at=body+" ".repeat(maxRequestBytes-body.getBytes(java.nio.charset.StandardCharsets.UTF_8).length);
        assertThat(at.getBytes(java.nio.charset.StandardCharsets.UTF_8)).hasSize(maxRequestBytes);
        var accepted=submitRaw(at,"transport-at",unknownLength);assertThat(accepted.getResponse().getStatus()).isEqualTo(202);
        awaitFailed(repository.all().getFirst());repository.clearRuntime();trigger.reset();clearInvocations(stub);
        var rejected=submitRaw(at+" ","transport-beyond",unknownLength);assertSafeFailure(rejected,413,"transport-beyond");
        assertThat(json.readTree(rejected.getResponse().getContentAsString()).at("/messages/0/code").asText()).isEqualTo("REQUEST_TOO_LARGE");
        assertThat(json.readTree(rejected.getResponse().getContentAsString()).at("/messages/0/text").asText()).isEqualTo("Request body is too large.");assertNoWrites();
    }
    @ParameterizedTest @ValueSource(booleans={false,true})
    void invalidBodyAtTransportLimitIs400WithNoWritesAndBeyondIs413(boolean unknownLength) throws Exception {
        String at="{}"+" ".repeat(maxRequestBytes-2);
        var invalid=submitRaw(at,"invalid-at",unknownLength);assertSafeFailure(invalid,400,"invalid-at");assertNoWrites();
        var beyond=submitRaw(at+" ","invalid-beyond",unknownLength);assertSafeFailure(beyond,413,"invalid-beyond");
        assertThat(beyond.getResponse().getContentAsString()).contains("REQUEST_TOO_LARGE");assertNoWrites();
    }
    @Test void unexpectedSetupFailureRetainsSafe500AndOriginalRetryWithoutCreation() throws Exception {
        doThrow(new IllegalStateException("private-host Jordan 4821")).when(stub).setup(any());
        var n=valid();var result=submit(n,"setup-error");assertSafeFailure(result,500,"setup-error");
        var loan=repository.all().getFirst();assertThat(loan.status()).isEqualTo(LoanAggregate.Status.REJECTED);
        assertThat(loan.snapshot("x",List.of()).loanId()).isNull();assertThat(loan.idempotencyKey()).isNull();assertThat(loan.attempts()).isZero();
        assertThat(loan.events()).extracting(LoanAggregate.Event::after).doesNotContain("LOAN_CREATED","DISB_TRIGGERED");
        assertThat(result.getResponse().getContentAsString()).contains("INTERNAL_ERROR","Unable to complete request.").doesNotContain("private-host","Jordan","4821","IllegalStateException");
        doCallRealMethod().when(stub).setup(any());n.put("tradeDate","2020-01-01");
        var retry=submit(n,"new-error-correlation");assertThat(retry.getResponse().getStatus()).isEqualTo(500);
        assertThat(retry.getResponse().getContentAsString()).isEqualTo(result.getResponse().getContentAsString());
        assertThat(retry.getResponse().getHeader("X-Correlation-Id")).isEqualTo("setup-error");
        assertThat(repository.all()).containsExactly(loan);assertThat(trigger.list(null)).isEmpty();assertThat(loan.attempts()).isZero();
    }
    @Test void resetDuringSetupReturnsControlledConflictAndCannotCreateOrTrigger() throws Exception {
        doAnswer(call->{repository.clearRuntime();return new SetupStub.Result("LN7000999",null);}).when(stub).setup(any());
        var response=submit(valid(),"reset-setup");assertSafeFailure(response,409,"reset-setup");
        assertThat(response.getResponse().getContentAsString()).contains("DEMO_RESET").doesNotContain("LOAN_CREATED");
        assertThat(repository.all()).isEmpty();assertThat(trigger.list(null)).isEmpty();
    }
    /** Assert public status, correlation, cache policy and nonempty safe messages. */
    void assertSafeFailure(MvcResult result,int status,String correlation) throws Exception {
        var response=result.getResponse();assertThat(response.getStatus()).isEqualTo(status);
        assertThat(response.getHeader("X-Correlation-Id")).isEqualTo(correlation);assertThat(response.getHeader("Cache-Control")).isEqualTo("no-store, private");
        var body=json.readTree(response.getContentAsString());assertThat(body.get("correlationId").asText()).isEqualTo(correlation);
        assertThat(body.get("messages").isArray()).isTrue();assertThat(body.get("messages").size()).isPositive();
        for(var message:body.get("messages")) {assertThat(message.get("code").asText()).isNotBlank();assertThat(message.get("text").asText()).isNotBlank();}
        assertThat(response.getContentAsString()).doesNotContain("private-input","com.demo","stackTrace","Exception","Jordan","4821");
    }
    /** Inspect real state and supplement it with proof the setup dependency was not invoked. */
    void assertNoWrites() {
        assertThat(repository.all()).isEmpty();assertThat(trigger.list(null)).isEmpty();verify(stub,never()).setup(any());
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
        mvc.perform(post("/api/loans").with(realCsrf()).contentType("application/json").content("{}")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/loans").session(analyst).contentType("application/json").content(valid().toString())).andExpect(status().isForbidden());
        for(String id:List.of("sam.support","vic.viewer")) mvc.perform(post("/api/loans").session(login(id)).with(realCsrf()).contentType("application/json").content("{}")).andExpect(status().isForbidden());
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
