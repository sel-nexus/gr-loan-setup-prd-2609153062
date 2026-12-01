package com.demo.grportal.context;

import com.demo.grportal.model.ContractRecord;
import com.demo.grportal.repo.ContractRepository;
import com.demo.grportal.service.catalog.ContractQueryService;
import com.demo.grportal.service.context.*;
import com.demo.grportal.service.calendar.BusinessDateProvider;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import com.demo.grportal.config.MutableClock;
import org.junit.jupiter.api.AfterEach;
import org.springframework.test.web.servlet.MockMvc;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;

/** Exercise real catalog context, every policy branch, decimal edges and protected HTTP shape. */
@SpringBootTest(properties="test.security.cookie-contract=ContextTest") @AutoConfigureMockMvc
class ContextTest {
    @Autowired ContractRepository repo;
    @Autowired ContractQueryService queries;
    @Autowired QuoteService quotes;
    @Autowired EligibilityService eligibility;
    @Autowired MockMvc mvc;
    /** Bootstrap production cookie/header credentials without mutating the cached CSRF repository. */
    private org.springframework.test.web.servlet.request.RequestPostProcessor realCsrf() throws Exception {
        var bootstrap = mvc.perform(get("/api/auth/csrf")).andExpect(status().isOk())
            .andExpect(cookie().exists("XSRF-TOKEN")).andReturn();
        var token = bootstrap.getResponse().getCookie("XSRF-TOKEN");
        return request -> { request.setCookies(token); request.addHeader("X-XSRF-TOKEN", token.getValue()); return request; };
    }

    @Autowired ObjectMapper mapper;
    @Autowired MutableClock clock;
    /** Restore the authoritative clock after each HTTP case. */
    @AfterEach void restoreClock() { clock.clearOverride(); }
    /** Read exact JSON keys using the pinned Jackson API. */
    private static List<String> keys(com.fasterxml.jackson.databind.JsonNode node) {
        var keys = new ArrayList<String>(); node.fieldNames().forEachRemaining(keys::add); return keys;
    }
    /** Construct an isolated snapshot with an explicit authoritative instant. */
    private LoanContextService at(String instant) {
        return new LoanContextService(repo, queries, quotes, eligibility,
            new BusinessDateProvider(Clock.fixed(Instant.parse(instant), ZoneOffset.UTC)));
    }
    /** Recompute every canonical maximum from stored inputs including the approved count exception. */
    @ParameterizedTest @CsvSource({"GR1000001,50000","GR1000002,10000","GR1000004,30000","GR1000005,0","GR1000006,30000","GR1000007,40000","GR1000008,40000"})
    void canonicalQuote(String number, String maximum) {
        var c=repo.find(number).orElseThrow(); var p=repo.plan(c.planId()).orElseThrow();
        var q=quotes.quote(c,p);
        var expected=new BigDecimal("50000").subtract(c.highestBalanceLast12Months().subtract(c.outstandingLoanBalance()))
            .min(c.vestedBalance().multiply(new BigDecimal("0.5")).max(new BigDecimal("10000")))
            .min(c.vestedBalance()).max(BigDecimal.ZERO);
        if(c.outstandingLoanCount()>=c.effectiveMaxLoans()) expected=BigDecimal.ZERO;
        assertThat(q.maximumAvailable()).isEqualByComparingTo(expected).isEqualByComparingTo(maximum);
        assertThat(q.minimumLoanAmount()).isEqualByComparingTo(p.minimumLoanAmount()).isEqualByComparingTo("1000");
        assertThat(q.outstandingLoanBalance()).isEqualByComparingTo(c.outstandingLoanBalance());
        assertThat(q.highestBalanceLast12Months()).isEqualByComparingTo(c.highestBalanceLast12Months());
    }
    /** Cover the cap clamp, vested floor, precision and effective two-loan limit without mutating fixtures. */
    @ParameterizedTest @CsvSource({"5000.00,0,0,5000.00","24000.03,0,0,12000.01","120000,0,60000,0.00","120000,12000,20000,42000.00"})
    void decimalQuoteEdges(String vested, String outstanding, String highest, String expected) {
        var original=repo.find("GR1000001").orElseThrow();
        var c=new ContractRecord(original.contractNumber(),original.ownerName(),original.annuitantName(),original.ssnLastFour(),
            original.product(),original.status(),original.planId(),original.agentId(),original.ownerAddress(),new BigDecimal(vested),1,
            new BigDecimal(outstanding),new BigDecimal(highest),false,2);
        assertThat(quotes.quote(c,repo.plan(c.planId()).orElseThrow()).maximumAvailable()).isEqualByComparingTo(expected);
        assertThat(eligibility.eligibility(c,repo.plan(c.planId()).orElseThrow()).eligible()).isTrue();
        assertThat(repo.find("GR1000001").orElseThrow()).isEqualTo(original);
    }
    /** Verify every canonical policy reason and approved default-before-count precedence. */
    @ParameterizedTest @CsvSource({"GR1000005,maximum outstanding loans reached","GR1000009,contract is not active","GR1000010,product is not 403(b)","GR1000011,plan does not permit loans","GR1000012,a loan is in default"})
    void canonicalEligibility(String number, String reason) {
        var c=at("2026-11-25T20:00:00Z").context(number,"policy");
        assertThat(c.eligibility().eligible()).isFalse(); assertThat(c.eligibility().reason()).isEqualTo(reason);
    }
    /** Keep missing plans absent and invalid address independent of eligibility. */
    @Test void absentPlanAndAddress() {
        var unsupported=at("2026-11-25T20:00:00Z").context("GR1000010","absent");
        assertThat(unsupported.quote()).isNull(); assertThat(unsupported.planRules()).isNull(); assertThat(unsupported.contract().tpaName()).isNull();
        var jordan=repo.find("GR1000001").orElseThrow();
        assertThat(quotes.quote(jordan,null)).isNull();
        assertThat(eligibility.eligibility(jordan,null).reason()).isEqualTo("plan does not permit loans");
        var riley=at("2026-11-25T20:00:00Z").context("GR1000004","address");
        assertThat(riley.owner().validAddress()).isFalse(); assertThat(riley.eligibility().eligible()).isTrue();
        assertThat(riley.eligibility().reason()).isNull();
    }
    /** Prove the context preserves release versus trade date and outside state from the existing provider. */
    @ParameterizedTest @CsvSource({"2026-11-25T20:59:59Z,false,,2026-11-25","2026-11-25T21:00:00Z,true,2026-12-01,2026-12-02"})
    void exactHttpShapeAndDates(String instant, boolean active, String release, String trade) throws Exception {
        clock.setOverride(Instant.parse(instant));
        var response=mvc.perform(get("/api/contracts/GR1000001/loan-context").with(user("analyst").roles("LOAN_SETUP"))
            .header("X-Correlation-Id","context-proof")).andExpect(status().isOk())
            .andExpect(header().string("X-Correlation-Id","context-proof"))
            .andExpect(header().string("Cache-Control","no-store, private"))
            .andExpect(jsonPath("$.contract.ownerSsnMasked").value("***-**-4821"))
            .andExpect(jsonPath("$.blackout.active").value(active)).andExpect(jsonPath("$.blackout.tradeDate").value(trade))
            .andExpect(jsonPath("$.businessDate").value("2026-11-25")).andReturn();
        var json=mapper.readTree(response.getResponse().getContentAsString());
        assertThat(keys(json)).containsExactlyInAnyOrder("contract","eligibility","quote","planRules","owner","blackout","businessDate","correlationId");
        assertThat(keys(json.get("contract"))).containsExactlyInAnyOrder("contractNumber","product","ownerName","annuitantName","tpaName","ownerSsnMasked");
        assertThat(keys(json.get("quote"))).containsExactlyInAnyOrder("vestedBalance","maximumAvailable","minimumLoanAmount","outstandingLoanCount","outstandingLoanBalance","highestBalanceLast12Months");
        assertThat(keys(json.get("planRules"))).containsExactlyInAnyOrder("loanType","defaultInterestRate","erisaIndicator","employerApprovalRequired");
        assertThat(keys(json.get("owner"))).containsExactlyInAnyOrder("name","address1","address2","city","state","zip","validAddress");
        assertThat(json.at("/owner/address2").asText()).isEqualTo("Suite 200");
        assertThat(json.at("/owner/zip").asText()).isEqualTo("06103");
        assertThat(json.at("/planRules/defaultInterestRate").decimalValue()).isEqualByComparingTo("7.50");
        assertThat(json.at("/blackout/releaseDate").isNull()).isEqualTo(release==null);
        if(release!=null) assertThat(json.at("/blackout/releaseDate").asText()).isEqualTo(release);
        assertThat(json.at("/correlationId").asText()).isEqualTo("context-proof");
        assertThat(response.getResponse().getContentAsString()).doesNotContain("ssnLastFour","ownerAddress","seedInstant");
    }
    /** Test configured account sessions rather than assuming their roles. */
    @ParameterizedTest @ValueSource(strings={"ana.analyst","tom.lead","sam.support","vic.viewer"})
    void sessionRoleMatrix(String id) throws Exception {
        clock.setOverride(Instant.parse("2026-11-25T20:00:00Z"));
        var session=(org.springframework.mock.web.MockHttpSession)mvc.perform(post("/api/auth/login").with(realCsrf()).contentType("application/json")
            .content("{\"userId\":\""+id+"\",\"password\":\"demo\"}")).andExpect(status().isOk()).andReturn().getRequest().getSession(false);
        var result=mvc.perform(get("/api/contracts/GR1000001/loan-context").session(session));
        if(id.equals("ana.analyst")||id.equals("tom.lead")) result.andExpect(status().isOk()).andExpect(jsonPath("$.quote.maximumAvailable").value(50000));
        else result.andExpect(status().isForbidden()).andExpect(jsonPath("$.messages[0].code").value("MSG-02"))
            .andExpect(jsonPath("$.messages[0].text").value("You do not have access to Loan transactions. Contact your team lead."));
    }
    /** Deny before lookup, distinguish malformed and absent identity, and generate correlation on failures. */
    @Test void negativeHttpBoundaries() throws Exception {
        for(var number:List.of("GR1000001","GR9999999")) {
            mvc.perform(get("/api/contracts/"+number+"/loan-context")).andExpect(status().isUnauthorized());
            mvc.perform(get("/api/contracts/"+number+"/loan-context").with(user("viewer").roles("PORTAL_VIEW")))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.messages[0].code").value("MSG-02"));
        }
        for(var number:List.of("GR9999999","GR1000003")) {
            var r=mvc.perform(get("/api/contracts/"+number+"/loan-context").with(user("analyst").roles("LOAN_SETUP")))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.messages[0].text").value("Contract not found."))
                .andReturn().getResponse();
            assertThat(r.getHeader("X-Correlation-Id")).isNotBlank();
            assertThat(mapper.readTree(r.getContentAsString()).get("correlationId").asText()).isEqualTo(r.getHeader("X-Correlation-Id"));
        }
        for(var number:List.of("bad!","1234567890","<script>")) mvc.perform(get("/api/contracts/"+number+"/loan-context")
            .with(user("analyst").roles("LOAN_SETUP"))).andExpect(status().isBadRequest());
        clock.setOverride(Instant.parse("2026-11-25T20:00:00Z"));
        mvc.perform(get("/api/contracts/GR1000010/loan-context").with(user("analyst").roles("LOAN_SETUP")))
            .andExpect(status().isOk()).andExpect(jsonPath("$.quote").isEmpty()).andExpect(jsonPath("$.planRules").isEmpty());
    }
}
