package com.demo.grportal.auth;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;

/** Verify role decisions through real login sessions and the production security filter. */
@SpringBootTest(properties="test.security.cookie-contract=NavigationTest")
@AutoConfigureMockMvc
class NavigationTest {
    @Autowired com.demo.grportal.config.MutableClock clock;
    @Autowired com.demo.grportal.repo.InMemoryLoanRepository loans;
    @Autowired com.demo.grportal.stub.DisbursementStub disbursement;
    @org.junit.jupiter.api.BeforeEach void prepare() {
        loans.clearRuntime(); disbursement.reset();
        clock.setOverride(java.time.Instant.parse("2026-11-25T21:05:00Z"));
    }
    @org.junit.jupiter.api.AfterEach void restore() { loans.clearRuntime(); clock.clearOverride(); disbursement.reset(); }
    /** Send a mismatched header through production CSRF validation. */
    private org.springframework.test.web.servlet.request.RequestPostProcessor realCsrfInvalid() throws Exception {
        var valid = realCsrf();
        return request -> { valid.postProcessRequest(request); request.removeHeader("X-XSRF-TOKEN"); request.addHeader("X-XSRF-TOKEN", "invalid"); return request; };
    }
    /** Complete an eligible held request, with no asynchronous disbursement or fake destination. */
    private String validSubmit() {
        return """
            {"clientRequestId":"%s","contractNumber":"GR1000001","tradeDate":"2026-12-02","type":0,
             "loanAmount":10000,"loanAmountConfirm":10000,"interestRate":7.50,"payrollDeduction":false,
             "autoTransfer":true,"loanUse":"FIVE_YEAR","confirmationHandling":"0",
             "otherDeduction":{"apply":false},"checkStatus":"PRINT","spousalApprovalReceived":true}
            """.formatted(java.util.UUID.randomUUID());
    }
    private static final String DENIED = "You do not have access to Loan transactions. Contact your team lead.";
    @Autowired MockMvc mvc;
    /** Bootstrap production cookie/header credentials without mutating the cached CSRF repository. */
    private org.springframework.test.web.servlet.request.RequestPostProcessor realCsrf() throws Exception {
        var bootstrap = mvc.perform(get("/api/auth/csrf")).andExpect(status().isOk())
            .andExpect(cookie().exists("XSRF-TOKEN")).andReturn();
        var token = bootstrap.getResponse().getCookie("XSRF-TOKEN");
        return request -> { request.setCookies(token); request.addHeader("X-XSRF-TOKEN", token.getValue()); return request; };
    }


    /** Create an actual configured session rather than injecting role claims. */
    private MockHttpSession login(String id) throws Exception {
        return (MockHttpSession) mvc.perform(post("/api/auth/login").with(realCsrf())
            .contentType("application/json").content("{\"userId\":\"" + id + "\",\"password\":\"demo\"}"))
            .andExpect(status().isOk()).andReturn().getRequest().getSession(false);
    }
    /** Prove setup roles reach handlers while support and viewer receive genuine denial. */
    @ParameterizedTest
    @ValueSource(strings = {"ana.analyst", "tom.lead", "sam.support", "vic.viewer"})
    void setupMatrix(String id) throws Exception {
        var session = login(id);
        boolean setup = id.equals("ana.analyst") || id.equals("tom.lead");
        var context = mvc.perform(get("/api/contracts/GR1000001/loan-context").session(session));
        var submit = mvc.perform(post("/api/loans").session(session).with(realCsrf()).contentType("application/json").content(validSubmit()));
        if (setup) {
            context.andExpect(status().isOk()).andExpect(jsonPath("$.contract.contractNumber").value("GR1000001"))
                .andExpect(jsonPath("$.quote.maximumAvailable").value(50000));
            submit.andExpect(status().isAccepted()).andExpect(jsonPath("$.status").value("HELD_BLACKOUT"));
        } else {
            context.andExpect(status().isForbidden()).andExpect(jsonPath("$.messages[0].code").value("MSG-02"))
                .andExpect(jsonPath("$.messages[0].text").value(DENIED));
            submit.andExpect(status().isForbidden()).andExpect(jsonPath("$.messages[0].text").value(DENIED));
            mvc.perform(get("/api/contracts/UNKNOWN/loan-context").session(session))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.messages[0].text").value(DENIED));
        }
        mvc.perform(get("/api/contracts/GR1000001").session(session))
            .andExpect(status().isOk()).andExpect(jsonPath("$.contract.contractNumber").value("GR1000001"));
    }
    /** Restrict replay to support and status/audit to setup or support. */
    @ParameterizedTest
    @ValueSource(strings = {"ana.analyst", "tom.lead", "sam.support", "vic.viewer"})
    void supportMatrix(String id) throws Exception {
        var session = login(id);
        var now = java.time.OffsetDateTime.parse("2026-11-25T16:05:00-05:00");
        var loan = loans.reserve(java.util.UUID.randomUUID(), "navigation-replay", now, java.time.Duration.ofMinutes(10),
            (ref, generation) -> new com.demo.grportal.model.LoanAggregate(ref, java.util.UUID.randomUUID(), generation,
                null, now, "ana.analyst", "navigation-submit", java.time.LocalDate.parse("2026-11-25"), null,
                new java.math.BigDecimal("10000.00"), 0)).loan();
        loan.transition(com.demo.grportal.model.LoanAggregate.Status.SUBMITTED, com.demo.grportal.model.LoanAggregate.Status.LOAN_CREATED, "LN9999999", now);
        loan.transition(com.demo.grportal.model.LoanAggregate.Status.LOAN_CREATED, com.demo.grportal.model.LoanAggregate.Status.DISB_FAILED, null, now);
        mvc.perform(post("/api/loans/" + loan.loanRef + "/disbursement/replay").session(session).with(realCsrf()))
            .andExpect(status().is(id.equals("sam.support") ? 200 : 403));
        for (var path : new String[]{"/api/loans/" + loan.loanRef, "/api/loans/" + loan.loanRef + "/audit"}) {
            mvc.perform(get(path).session(session)).andExpect(status().is(id.equals("vic.viewer") ? 403 : 200));
        }
    }
    /** Keep anonymous denial distinct from role errors and preserve generic CSRF failures. */
    @Test void anonymousCsrfAndCorrelation() throws Exception {
        mvc.perform(get("/api/contracts/GR1000001/loan-context"))
            .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.messages[0].code").value("AUTH_REQUIRED"));
        mvc.perform(post("/api/loans").with(realCsrf())).andExpect(status().isUnauthorized());
        var session = login("sam.support");
        mvc.perform(post("/api/loans").session(session)).andExpect(status().isForbidden())
            .andExpect(jsonPath("$.messages[0].text").value("Access denied."));
        mvc.perform(post("/api/loans").session(session).with(realCsrfInvalid()))
            .andExpect(status().isForbidden()).andExpect(jsonPath("$.messages[0].code").value("ACCESS_DENIED"));
        mvc.perform(post("/api/loans").session(session).with(realCsrf()).header("X-Correlation-Id", "navigation-denied"))
            .andExpect(status().isForbidden()).andExpect(header().string("X-Correlation-Id", "navigation-denied"))
            .andExpect(header().string("Cache-Control", "no-store, private"))
            .andExpect(jsonPath("$.correlationId").value("navigation-denied"))
            .andExpect(jsonPath("$.messages[0].text").value(DENIED));
    }
}
