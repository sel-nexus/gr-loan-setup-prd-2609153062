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

/** Exercise complete payee validation and HTTP binding with a test-only controller, never setup creation. */
@SpringBootTest(classes=com.demo.grportal.Application.class) @AutoConfigureMockMvc @Import(PayeeTest.BoundaryConfig.class)
class PayeeTest {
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
        /** Preserve isolated payee validation without colliding with the production submission endpoint. */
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
            var messages=validation.validate(r,contexts.context(r.contractNumber(),"proof"),dates.current());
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
    /** Validate and map every canonical approval branch with authoritative owner fields. */
    @ParameterizedTest @ValueSource(strings={"GR1000001","GR1000002","GR1000007","GR1000008"})
    void canonicalPayee(String number) throws Exception {
        var n=valid();var c=contexts.context(number,"proof");n.put("contractNumber",number);n.put("interestRate",c.planRules().defaultInterestRate());
        n.remove("spousalApprovalReceived");if("Y".equals(c.planRules().erisaIndicator())) n.put("spousalApprovalReceived",true);
        if(c.planRules().employerApprovalRequired()) n.put("employerApprovalReceived",true);
        var r=request(n);assertThat(validation.validate(r,c,dates.current())).isEmpty();
        var mapped=setup.map(r,c,dates.current());
        assertThat(mapped.payeeName()).isEqualTo(c.owner().name());assertThat(mapped.payeeAddress1()).isEqualTo(c.owner().address1());
        assertThat(mapped.payeeAddress2()).isEqualTo(c.owner().address2());assertThat(mapped.payeeCity()).isEqualTo(c.owner().city());assertThat(mapped.payeeState()).isEqualTo(c.owner().state());assertThat(mapped.payeeZip()).isEqualTo(c.owner().zip());
        assertThat(mapped.otherPayee()).isZero();assertThat(mapped.upFrontInterest()).isEqualTo(1);assertThat(mapped.specialCheckHandling()).isEqualTo("N");assertThat(mapped.sendAgentNotification()).isEqualTo("N");
        assertThat(mapped.otherDeductionAmount()).isZero();assertThat(mapped.checkStatus()).isEqualTo("P");assertThat(mapped.employerApproval()).isEqualTo(c.planRules().employerApprovalRequired()?"Y":null);
        assertThat(json.valueToTree(mapped).has("spousalApprovalReceived")).isFalse();
        mvc.perform(post("/api/loans").with(user("a").roles("LOAN_SETUP")).with(csrf()).contentType("application/json").content(n.toString())).andExpect(status().isOk()).andExpect(jsonPath("$.messages").isEmpty()).andExpect(jsonPath("$.loanId").doesNotExist());
    }
    /** Check strict decimal limits for both requested amount and maximum amount. */
    @ParameterizedTest @CsvSource({"0,0.00,true","0,35.00,true","0,9999.99,true","0,-0.01,false","0,10000.00,false","0,10000.01,false","0,0.001,false","2,49999.99,true","2,50000.00,false","2,50000.01,false","2,-1,false"})
    void deductions(int type,String amount,boolean accepted) throws Exception {
        var n=valid();n.put("type",type);if(type==2)n.remove(List.of("loanAmount","loanAmountConfirm"));
        var d=(ObjectNode)n.get("otherDeduction");d.put("apply",true);d.set("amount",json.readTree(amount));
        var e=errors(n);if(accepted){assertThat(e).isEmpty();n.put("checkStatus","HOLD");var mapped=setup.map(request(n),contexts.context("GR1000001","proof"),dates.current());assertThat(mapped.otherDeductionAmount()).isEqualByComparingTo(amount);assertThat(mapped.checkStatus()).isEqualTo("H");}
        else {assertThat(e).extracting(ApiError.Message::code).containsExactly("MSG-21");assertThatThrownBy(()->setup.map(request(n),contexts.context("GR1000001","proof"),dates.current())).isInstanceOf(IllegalArgumentException.class);}
        mvc.perform(post("/api/loans").with(user("a").roles("LOAN_SETUP")).with(csrf()).contentType("application/json").content(n.toString())).andExpect(status().is(accepted?200:400));
    }
    /** Reject absent mandatory evidence and hidden approval tampering. */
    @ParameterizedTest @CsvSource({"GR1000001,spousalApprovalReceived,MSG-10","GR1000002,spousalApprovalReceived,MSG-10","GR1000007,spousalApprovalReceived,MSG-10","GR1000008,spousalApprovalReceived,MSG-10","GR1000008,employerApprovalReceived,MSG-11","GR1000001,employerApprovalReceived,MSG-11"})
    void approvals(String number,String field,String code) throws Exception {
        var n=valid();var c=contexts.context(number,"proof");n.put("contractNumber",number);n.put("interestRate",c.planRules().defaultInterestRate());n.remove("spousalApprovalReceived");
        if("Y".equals(c.planRules().erisaIndicator()))n.put("spousalApprovalReceived",true);if(c.planRules().employerApprovalRequired())n.put("employerApprovalReceived",true);
        n.put(field,false);assertThat(validation.validate(request(n),c,dates.current())).extracting(ApiError.Message::code).containsExactly(code);
        mvc.perform(post("/api/loans").with(user("a").roles("LOAN_SETUP")).with(csrf()).contentType("application/json").content(n.toString())).andExpect(status().isBadRequest()).andExpect(jsonPath("$.messages[0].code").value(code));
    }
    /** Require explicit deduction controls and reject stale hidden amounts and unsupported checks. */
    @ParameterizedTest @CsvSource({"otherDeduction,null,MSG-14","otherDeduction,{},MSG-14","otherDeduction,{\"apply\":true},MSG-21","otherDeduction,{\"apply\":false},OK","checkStatus,\"WIRE\",MSG-14","checkStatus,null,MSG-14"})
    void controls(String field,String value,String code) throws Exception {
        var n=valid();n.set(field,json.readTree(value));if(code.equals("OK"))assertThat(errors(n)).isEmpty();else assertThat(errors(n)).extracting(ApiError.Message::code).containsExactly(code);
    }
    /** Omitted/null disabled amount maps zero but any supplied hidden amount is rejected. */
    @Test void hiddenDeduction() throws Exception {
        var n=valid();assertThat(setup.map(request(n),contexts.context("GR1000001","proof"),dates.current()).otherDeductionAmount()).isZero();
        ((ObjectNode)n.get("otherDeduction")).put("amount",35);assertThat(errors(n)).extracting(ApiError.Message::code).containsExactly("MSG-21");
    }
    /** Enforce invalid address even when every analyst field is otherwise valid. */
    @Test void address() throws Exception {
        var n=valid();n.put("contractNumber","GR1000004");var c=contexts.context("GR1000004","proof");
        assertThat(validation.validate(request(n),c,dates.current())).extracting(ApiError.Message::code).containsExactly("MSG-15");assertThatThrownBy(()->setup.map(request(n),c,dates.current())).isInstanceOf(IllegalArgumentException.class);
        mvc.perform(post("/api/loans").with(user("a").roles("LOAN_SETUP")).with(csrf()).contentType("application/json").content(n.toString()).header("X-Correlation-Id","address-proof")).andExpect(status().isBadRequest()).andExpect(jsonPath("$.messages[0].code").value("MSG-15")).andExpect(jsonPath("$.messages[0].field").value("owner")).andExpect(jsonPath("$.correlationId").value("address-proof"));
    }
    /** Reject client-owned payee/default fields and JSON coercion at the real DTO boundary. */
    @ParameterizedTest @ValueSource(strings={"payeeName","payeeAddress1","otherPayee","upFrontInterest","specialCheckHandling","sendAgentNotification","validAddress"})
    void forbiddenDefaults(String key) throws Exception {
        var n=valid();n.put(key,"tampered");mvc.perform(post("/api/loans").with(user("a").roles("LOAN_SETUP")).with(csrf()).contentType("application/json").content(n.toString())).andExpect(status().isBadRequest()).andExpect(jsonPath("$.messages[0].text").value("Invalid request."));
    }
    /** Missing and null mandatory approvals fail; blank ERISA omits spousal evidence. */
    @Test void missingApprovalsAndBlankPlan() throws Exception {
        var n=valid();n.remove("spousalApprovalReceived");assertThat(errors(n)).extracting(ApiError.Message::code).containsExactly("MSG-10");
        n.putNull("spousalApprovalReceived");assertThat(errors(n)).extracting(ApiError.Message::code).containsExactly("MSG-10");
        var c=contexts.context("GR1000001","proof");var blank=new LoanContextService.Context(c.contract(),c.eligibility(),c.quote(),new LoanContextService.PlanRules(c.planRules().loanType(),c.planRules().defaultInterestRate(),"",false),c.owner(),c.blackout(),c.businessDate(),c.correlationId());
        assertThat(validation.validate(request(n),blank,dates.current())).isEmpty();n.put("spousalApprovalReceived",true);assertThat(validation.validate(request(n),blank,dates.current())).extracting(ApiError.Message::code).containsExactly("MSG-10");
        n.remove("spousalApprovalReceived");n.put("contractNumber","GR1000008");assertThat(validation.validate(request(n),contexts.context("GR1000008","proof"),dates.current())).extracting(ApiError.Message::code).containsExactly("MSG-11");
    }
    /** Reject coercions in the payee DTO object rather than trusting browser field types. */
    @ParameterizedTest @ValueSource(strings={"{\"apply\":\"true\",\"amount\":35}","{\"apply\":true,\"amount\":\"35.00\"}","{\"apply\":true,\"amount\":true}","{\"apply\":true,\"hidden\":0}"})
    void strictDeductionBoundary(String value) throws Exception {
        var n=valid();n.set("otherDeduction",json.readTree(value));mvc.perform(post("/api/loans").with(user("a").roles("LOAN_SETUP")).with(csrf()).contentType("application/json").content(n.toString())).andExpect(status().isBadRequest()).andExpect(jsonPath("$.messages[0].text").value("Invalid request."));
    }

}
