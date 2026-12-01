package com.demo.grportal.loan;

import com.demo.grportal.api.*;
import com.demo.grportal.api.loan.LoanSubmitRequest;
import com.demo.grportal.config.*;
import com.demo.grportal.service.calendar.*;
import com.demo.grportal.service.context.LoanContextService;
import com.demo.grportal.service.loan.*;
import com.demo.grportal.stub.SetupRecordMapper;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.context.annotation.*;
import org.springframework.http.ResponseEntity;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.*;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;

/** Exercise real core validation and HTTP binding with a test-only controller, never setup creation. */
@SpringBootTest(classes=com.demo.grportal.Application.class) @AutoConfigureMockMvc @Import(ValidationTest.BoundaryConfig.class)
class ValidationTest {
    @Autowired ObjectMapper json;
    @Autowired MockMvc mvc;
    @Autowired MutableClock clock;
    @Autowired LoanContextService contexts;
    @Autowired BusinessDateProvider dates;
    @Autowired LoanValidationService validation;
    @Autowired RepaymentService repayment;
    @Autowired SetupRecordMapper setup;
    /** Register a controller only in this test context to exercise the future request boundary. */
    @TestConfiguration static class BoundaryConfig {
        /** Preserve isolated validation proof without a colliding production submission endpoint. */
        @Bean static org.springframework.beans.factory.config.BeanFactoryPostProcessor isolateBoundary() {
            return factory -> ((org.springframework.beans.factory.support.BeanDefinitionRegistry)factory).removeBeanDefinition("loanController");
        }
        /** Bind the real services to the isolated HTTP proof. */
        @Bean Boundary boundary(LoanValidationService v, LoanContextService c, BusinessDateProvider d) {return new Boundary(v,c,d);}
    }
    /** Test-only request boundary; no production loan endpoint is supplied by this slice. */
    @TestConfiguration @RestController static class Boundary {
        private final LoanValidationService validation;
        private final LoanContextService contexts;
        private final BusinessDateProvider dates;
        /** Retain actual validation and authoritative context providers. */
        Boundary(LoanValidationService v,LoanContextService c,BusinessDateProvider d) {validation=v;contexts=c;dates=d;}
        /** Return only validation evidence, not a created loan or stub response. */
        @PostMapping("/api/loans") ResponseEntity<ApiError> validate(@RequestBody LoanSubmitRequest r, HttpServletRequest request) {
            var messages=validation.validate(r,contexts.context("GR1000001","proof"),dates.current());
            return ResponseEntity.status(messages.isEmpty()?200:400).body(new ApiError((String)request.getAttribute(CorrelationFilter.ATTRIBUTE),messages));
        }
    }
    /** Freeze a nonblackout business date with inclusive business-day endpoints. */
    @BeforeEach void freeze() {clock.setOverride(Instant.parse("2026-11-17T17:00:00Z"));}
    /** Restore shared real clock after each independent case. */
    @AfterEach void restore() {clock.clearOverride();}
    /** Produce the exact PRD public request object with explicit controls. */
    private ObjectNode valid() throws Exception {
        return (ObjectNode)json.readTree("""
            {"clientRequestId":"7c9b2034-9d46-4b81-bb44-27133f70eac9","contractNumber":"GR1000001","tradeDate":"2026-11-17","type":0,
            "loanAmount":10000.00,"loanAmountConfirm":10000.00,"interestRate":7.50,"interestOverrideReason":null,
            "payrollDeduction":false,"autoTransfer":true,"loanUse":"FIVE_YEAR","years":null,"confirmationHandling":"0",
            "otherDeduction":{"apply":false,"amount":null},"checkStatus":"PRINT","spousalApprovalReceived":true}
            """);
    }
    /** Bind through the same strict reader used by HTTP. */
    private LoanSubmitRequest request(ObjectNode n) throws Exception {return json.readValue(n.toString(),LoanSubmitRequest.class);}
    /** Invoke actual service using independent authoritative snapshots. */
    private List<ApiError.Message> errors(ObjectNode n) throws Exception {return validation.validate(request(n),contexts.context("GR1000001","proof"),dates.current());}
    /** Validate and map both plan repayment branches and both type fund branches. */
    @ParameterizedTest @CsvSource({"GR1000001,ENHANCED,E,M,1,60","GR1000002,STANDARD,S,Q,2,20"})
    void canonicalMapping(String number,String plan,String code,String frequency,int option,int payments) throws Exception {
        var n=valid();n.put("contractNumber",number);if(number.equals("GR1000002")) n.remove("spousalApprovalReceived");n.put("interestRate",number.equals("GR1000001")?7.5:8.0);
        var c=contexts.context(number,"proof");var r=request(n);
        assertThat(validation.validate(r,c,dates.current())).isEmpty();
        var record=setup.map(r,c,dates.current());
        assertThat(record.tradeDate()).isEqualTo("11172026");assertThat(record.fundId()).isEqualTo("***");assertThat(record.fundFlag()).isEqualTo(1);
        assertThat(record.amount()).isEqualByComparingTo("10000");assertThat(record.payrollDeduction()).isEqualTo("N");assertThat(record.autoTransfer()).isEqualTo("Y");
        assertThat(record.loanType()).isEqualTo(code);assertThat(record.paymentFrequency()).isEqualTo(frequency);assertThat(record.repayOption()).isEqualTo(option);assertThat(record.numberOfPayments()).isEqualTo(payments);
        assertThat(record.upFrontInterest()).isEqualTo(1);assertThat(record.otherPayee()).isZero();assertThat(record.specialCheckHandling()).isEqualTo("N");assertThat(record.sendAgentNotification()).isEqualTo("N");assertThat(record.holdIndicator()).isEqualTo("N");
        assertThat(record.checkStatus()).isEqualTo("P");assertThat(record.payeeName()).isEqualTo(c.owner().name());assertThat(record.payeeAddress1()).isEqualTo(c.owner().address1());
        n.put("type",2);n.remove(List.of("loanAmount","loanAmountConfirm"));n.put("payrollDeduction",true);n.put("autoTransfer",false);n.put("checkStatus","HOLD");
        var maximum=setup.map(request(n),c,dates.current());
        assertThat(maximum.fundFlag()).isZero();assertThat(json.valueToTree(maximum).has("amount")).isFalse();assertThat(maximum.payrollDeduction()).isEqualTo("Y");assertThat(maximum.autoTransfer()).isEqualTo("N");assertThat(maximum.checkStatus()).isEqualTo("H");
    }
    /** Verify every allowed custom year and the residential branch on both plans. */
    @ParameterizedTest @CsvSource({"ENHANCED,1,12","ENHANCED,2,24","ENHANCED,3,36","ENHANCED,4,48","ENHANCED,5,60","STANDARD,1,4","STANDARD,2,8","STANDARD,3,12","STANDARD,4,16","STANDARD,5,20"})
    void allCustomYears(String plan,int years,int count) {
        assertThat(repayment.derive(plan,"OTHER",years).numberOfPayments()).isEqualTo(count);
        assertThat(repayment.derive(plan,"TEN_YEAR_RESIDENTIAL",null).numberOfPayments()).isEqualTo(plan.equals("ENHANCED")?120:40);
    }
    /** Reject bad terms rather than inventing a payment count. */
    @ParameterizedTest @CsvSource({"OTHER,0","OTHER,6","OTHER,-1","OTHER,","FIVE_YEAR,2","TEN_YEAR_RESIDENTIAL,10","INVALID,"," ,"})
    void badTerms(String use,Integer years) {assertThatThrownBy(()->repayment.termYears(use,years)).isInstanceOf(IllegalArgumentException.class);}
    /** Fail closed on unknown or absent plan type. */
    @Test void noPlanDefault() {assertThatThrownBy(()->repayment.derive("BAD","FIVE_YEAR",null)).isInstanceOf(IllegalArgumentException.class);}
    /** Accept exact inclusive amount and rate boundaries. */
    @ParameterizedTest @ValueSource(strings={"1000.00","50000.00","10000.01"})
    void amountBounds(String amount) throws Exception {
        var n=valid();n.set("loanAmount",json.readTree(amount));n.set("loanAmountConfirm",json.readTree(amount));assertThat(errors(n)).isEmpty();
    }
    /** Report exact ordered field codes for invalid values in each core branch. */
    @ParameterizedTest @CsvSource({
        "loanAmount,999.99,MSG-05,loanAmount","loanAmount,50000.01,MSG-04,loanAmount","loanAmount,-1,MSG-05,loanAmount",
        "loanAmount,10000.001,MSG-14,loanAmount","loanAmountConfirm,10000.001,MSG-03,loanAmountConfirm","loanAmountConfirm,10001,MSG-03,loanAmountConfirm",
        "interestRate,0,MSG-08,interestRate","interestRate,25.01,MSG-08,interestRate","interestRate,7.501,MSG-08,interestRate",
        "type,1,MSG-14,type","type,-1,MSG-14,type","type,3,MSG-14,type",
        "loanUse,\"BAD\",MSG-09,loanUse","confirmationHandling,\"3\",MSG-14,confirmationHandling",
        "tradeDate,\"2026-11-26\",MSG-20,tradeDate","tradeDate,\"2026-11-21\",MSG-20,tradeDate",
        "tradeDate,\"2026-09-17\",MSG-20,tradeDate","tradeDate,\"2026-12-18\",MSG-20,tradeDate"})
    void invalidValues(String field,String value,String code,String errorField) throws Exception {
        var n=valid();n.set(field,json.readTree(value));assertThat(errors(n)).anySatisfy(m->{assertThat(m.code()).isEqualTo(code);assertThat(m.field()).isEqualTo(errorField);});
    }
    /** Missing required values do not silently turn into business defaults. */
    @ParameterizedTest @ValueSource(strings={"clientRequestId","contractNumber","tradeDate","type","loanAmount","loanAmountConfirm","interestRate","payrollDeduction","autoTransfer","loanUse","confirmationHandling"})
    void missingRequired(String field) throws Exception {var n=valid();n.remove(field);assertThat(errors(n)).isNotEmpty();}
    /** Check every reason in the allowlist, both rate endpoints and a cleared stale reason. */
    @ParameterizedTest @ValueSource(strings={"Plan amendment","Rate error","Management approval","Other"})
    void allowedReasons(String reason) throws Exception {
        var n=valid();n.put("interestOverrideReason",reason);
        n.put("interestRate",0.01);assertThat(errors(n)).isEmpty();n.put("interestRate",25.00);assertThat(errors(n)).isEmpty();
        n.put("interestRate",7.5);assertThat(errors(n)).extracting(ApiError.Message::field).containsExactly("interestOverrideReason");
    }
    /** Require an allowlisted reason for an override and produce stable screen ordering. */
    @Test void reasonAndOrdering() throws Exception {
        var n=valid();n.put("interestRate",8);assertThat(errors(n)).extracting(ApiError.Message::field).containsExactly("interestOverrideReason");
        n.put("interestOverrideReason","<script>alert(1)</script>");assertThat(errors(n)).extracting(ApiError.Message::code).containsExactly("MSG-08");
        n.put("tradeDate","2026-11-21");n.put("loanAmount",999);n.put("loanUse","OTHER");n.put("years",6);
        assertThat(errors(n)).extracting(ApiError.Message::code).containsExactly("MSG-20","MSG-05","MSG-03","MSG-08","MSG-09");
        assertThat(errors(n).get(1).text()).isEqualTo("Loan amount is below the plan minimum of $1,000.00.");
    }
    /** Accept inclusive date endpoints and enforce authoritative blackout hold and trade date. */
    @Test void datesAndHold() throws Exception {
        var n=valid();for(var d:List.of("2026-09-18","2026-12-17")){n.put("tradeDate",d);assertThat(errors(n)).isEmpty();}
        clock.setOverride(Instant.parse("2026-11-25T21:05:00Z"));n.put("tradeDate","2026-12-01");assertThat(errors(n)).extracting(ApiError.Message::code).contains("MSG-20");
        n.put("tradeDate","2026-12-02");assertThat(errors(n)).isEmpty();assertThat(setup.map(request(n),contexts.context("GR1000001","proof"),dates.current()).holdIndicator()).isEqualTo("Y");
    }
    /** Reject core-invalid mapping and preserve eligibility messages alongside complete payee rules. */
    @Test void mappingGuardsAndEligibility() throws Exception {
        var n=valid();n.put("loanAmount",1);assertThatThrownBy(()->setup.map(request(n),contexts.context("GR1000001","proof"),dates.current())).isInstanceOf(IllegalArgumentException.class);
        var ineligible=valid();ineligible.put("contractNumber","GR1000005");assertThat(validation.validate(request(ineligible),contexts.context("GR1000005","proof"),dates.current())).extracting(ApiError.Message::code).contains("MSG-16");
        var bad=valid();bad.put("checkStatus","WIRE");assertThatThrownBy(()->setup.map(request(bad),contexts.context("GR1000001","proof"),dates.current())).isInstanceOf(IllegalArgumentException.class);
    }
    /** Exercise strict unknown fields, forbidden hidden policy, invalid shapes and coercions over HTTP. */
    @ParameterizedTest @CsvSource({
        "type,\"0\"","type,0.1","years,2.5","payrollDeduction,\"N\"","autoTransfer,1","loanAmount,\"10000\"",
        "interestRate,true","tradeDate,\"11/17/2026\"","tradeDate,\"2026-02-30\"","clientRequestId,\"bad\"",
        "holdIndicator,\"N\"","fundFlag,1","loanType,\"STANDARD\"","owner,{}","contractNumber,[]","otherDeduction,[]"})
    void strictHttp(String field,String value) throws Exception {
        var n=valid();n.set(field,json.readTree(value));
        mvc.perform(post("/api/loans").with(user("analyst").roles("LOAN_SETUP")).with(csrf()).contentType("application/json").content(n.toString()).header("X-Correlation-Id","strict-proof"))
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.messages[0].text").value("Invalid request."))
            .andExpect(jsonPath("$.correlationId").value("strict-proof"));
    }
    /** Reject even explicit null Type Two amounts, unknown nested fields and duplicated keys. */
    @Test void strictPresenceAndDuplicate() throws Exception {
        var n=valid();n.put("type",2);n.putNull("loanAmount");n.remove("loanAmountConfirm");
        for(String body:List.of(n.toString(),valid().toString().replace("\"apply\":false","\"apply\":false,\"hidden\":true"),valid().toString().replace("\"type\":0","\"type\":0,\"type\":2")))
            mvc.perform(post("/api/loans").with(user("a").roles("LOAN_SETUP")).with(csrf()).contentType("application/json").content(body)).andExpect(status().isBadRequest());
    }
    /** Verify security denial occurs before DTO parsing and valid boundary returns only evidence. */
    @Test void httpSecurityAndValidation() throws Exception {
        mvc.perform(post("/api/loans").with(csrf()).contentType("application/json").content("{}" )).andExpect(status().isUnauthorized());
        for(String role:List.of("PORTAL_VIEW","LOAN_SUPPORT")) mvc.perform(post("/api/loans").with(user("r").roles(role)).with(csrf()).contentType("application/json").content("{}" )).andExpect(status().isForbidden());
        mvc.perform(post("/api/loans").with(user("a").roles("LOAN_SETUP")).contentType("application/json").content(valid().toString())).andExpect(status().isForbidden());
        mvc.perform(post("/api/loans").with(user("a").roles("LOAN_SETUP")).with(csrf()).contentType("application/json").content(valid().toString()))
            .andExpect(status().isOk()).andExpect(jsonPath("$.messages").isEmpty()).andExpect(jsonPath("$.loanId").doesNotExist());
        var n=valid();n.put("loanAmount",50000.01);
        mvc.perform(post("/api/loans").with(user("a").roles("LOAN_SETUP")).with(csrf()).contentType("application/json").content(n.toString()))
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.messages[0].code").value("MSG-04"))
            .andExpect(jsonPath("$.messages[0].field").value("loanAmount")).andExpect(jsonPath("$.messages[0].text").value("Loan amount exceeds the maximum available of $50,000.00."));
    }
}
