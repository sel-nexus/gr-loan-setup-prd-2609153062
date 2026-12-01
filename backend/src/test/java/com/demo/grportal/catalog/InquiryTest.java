package com.demo.grportal.catalog;

import com.demo.grportal.repo.ContractRepository;
import com.demo.grportal.service.catalog.*;
import com.demo.grportal.service.context.*;
import com.demo.grportal.service.calendar.BusinessDateProvider;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.core.io.ClassPathResource;
import org.springframework.test.web.servlet.MockMvc;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;

/** Verify immutable history, authoritative policy/date prerequisites and protected inquiry reads. */
@SpringBootTest @AutoConfigureMockMvc
class InquiryTest {
    @Autowired ContractRepository repo;
    @Autowired ContractInquiryService inquiries;
    @Autowired ContractQueryService queries;
    @Autowired QuoteService quotes;
    @Autowired EligibilityService eligibility;
    @Autowired SeedLoader loader;
    @Autowired ObjectMapper mapper;
    @Autowired MockMvc mvc;
    /** Build date-dependent behavior with an explicit clock, never the machine date. */
    private ContractInquiryService at(String instant) {
        return new ContractInquiryService(repo,queries,quotes,eligibility,new BusinessDateProvider(Clock.fixed(Instant.parse(instant),ZoneOffset.UTC)));
    }
    /** Prove current-date metrics change while static seed rows remain reproducible. */
    @Test void activityMetricsAndHistoricalStates() {
        var a=at("2026-11-25T20:00:00Z").activity();
        assertThat(a.metrics().submittedOnBusinessDate()).isEqualTo(8);
        assertThat(a.metrics().straightThroughPercent()).isEqualByComparingTo("88.9");
        assertThat(a.metrics().openDisbursementFailures()).isEqualTo(4);
        assertThat(a.metrics().heldForBlackout()).isEqualTo(6); assertThat(a.metrics().staleCreated()).isEqualTo(2);
        assertThat(a.needsLook()).hasSize(8).allSatisfy(r -> assertThat(r.reason()).isNotBlank());
        assertThat(a.recent()).hasSize(12); assertThat(a.triggeredCount()).isEqualTo(32); assertThat(a.completedCount()).isEqualTo(36);
        assertThat(at("2026-11-24T20:00:00Z").activity().metrics().staleCreated()).isZero();
        assertThat(at("2026-11-25T19:50:00Z").activity().metrics().staleCreated()).isZero();
        assertThat(at("2026-11-26T20:00:00Z").activity().metrics().submittedOnBusinessDate()).isZero();
        assertThat(at("2027-01-04T20:00:00Z").activity().recent()).isEqualTo(a.recent());
    }
    /** Verify genuine parties, masked identity, open balances and no Jordan history. */
    @Test void inquiryPartiesQuoteAndOutstanding() {
        var i=inquiries.inquiry("gr1000001");
        assertThat(i.contract().contractNumber()).isEqualTo("GR1000001");
        assertThat(i.owner().ownerSsnMasked()).isEqualTo("***-**-4821");
        assertThat(i.owner().address().validAddress()).isTrue(); assertThat(i.owner().address().address2()).isEqualTo("Suite 200");
        assertThat(i.annuitantName()).isEqualTo("Jordan Avery"); assertThat(i.servicingAgent().name()).isEqualTo("Avery Whitfield");
        assertThat(i.history()).isEmpty(); assertThat(i.outstandingLoans()).isEmpty(); assertThat(i.quote().maximumAvailable()).isEqualByComparingTo("50000");
        assertThat(inquiries.inquiry("GR1000004").owner().address().validAddress()).isFalse();
        assertThat(inquiries.inquiry("GR1000005").outstandingLoans()).hasSize(1);
        assertThat(inquiries.inquiry("GR1000012").outstandingLoans().get(0).status()).isEqualTo("DEFAULT");
        assertThatThrownBy(() -> inquiries.inquiry(null)).isInstanceOf(ContractQueryService.InvalidQuery.class);
        assertThatThrownBy(() -> inquiries.inquiry("GR9999999")).isInstanceOf(ContractQueryService.NotFound.class);
        assertThatThrownBy(() -> inquiries.inquiry("../../etc")).isInstanceOf(ContractQueryService.InvalidQuery.class);
        assertThatThrownBy(() -> repo.catalog().history().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> repo.catalog().history().get(0).audit().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThat(loader.load()).isEqualTo(repo.catalog());
    }
    /** Recompute canonical maximums and every eligibility reason with approved exceptions. */
    @Test void canonicalQuoteAndEligibility() {
        String[][] maxima={{"1","50000"},{"2","10000"},{"4","30000"},{"5","0"},{"6","30000"},{"7","40000"},{"8","40000"}};
        for(var row:maxima) {
            var i=inquiries.inquiry("GR10000"+String.format("%02d",Integer.parseInt(row[0])));
            assertThat(i.quote().maximumAvailable()).isEqualByComparingTo(row[1]); assertThat(i.quote().minimumLoanAmount()).isEqualByComparingTo("1000");
        }
        String[][] reasons={{"5","maximum outstanding loans reached"},{"9","contract is not active"},{"10","product is not 403(b)"},{"11","plan does not permit loans"},{"12","a loan is in default"}};
        for(var row:reasons) { var i=inquiries.inquiry("GR10000"+String.format("%02d",Integer.parseInt(row[0]))); assertThat(i.eligibility().eligible()).isFalse(); assertThat(i.eligibility().reason()).isEqualTo(row[1]); }
        assertThat(inquiries.inquiry("GR1000010").quote()).isNull();
        assertThat(inquiries.inquiry("GR1000004").eligibility().eligible()).isTrue();
        var c=repo.find("GR1000001").orElseThrow(); assertThat(quotes.quote(c,null)).isNull();
        assertThat(eligibility.eligibility(c,null).reason()).isEqualTo("plan does not permit loans");
    }
    /** Cover inclusive reference instants, timezone conversion, weekends and supplied holidays. */
    @ParameterizedTest @ValueSource(strings={"2026-09-25T20:00:00Z","2026-11-25T21:00:00Z","2026-12-02T04:59:59Z","2027-03-25T20:00:00Z"})
    void blackoutReferenceInstants(String instant) {
        var date=new BusinessDateProvider(Clock.fixed(Instant.parse(instant),ZoneOffset.UTC)).current();
        assertThat(date.blackout().active()).isTrue(); assertThat(date.zone()).isEqualTo("America/New_York");
        assertThat(BusinessDateProvider.isBusinessDay(date.blackout().tradeDate())).isTrue();
        assertThat(date.blackout().tradeDate()).isAfter(date.blackout().releaseDate());
    }
    /** Cover exact outside endpoints and holiday/weekend predicates. */
    @Test void datesOutsideBlackout() {
        for(var instant:List.of("2026-11-25T20:59:59Z","2026-12-02T05:00:00Z","2027-03-25T19:59:59Z")) assertThat(at(instant).activity().blackout().active()).isFalse();
        for(var date:List.of("2026-09-07","2026-11-26","2027-03-26","2026-09-05","2026-09-06")) assertThat(BusinessDateProvider.isBusinessDay(LocalDate.parse(date))).isFalse();
        assertThat(BusinessDateProvider.isBusinessDay(LocalDate.parse("2026-11-25"))).isTrue();
    }
    /** Verify all historical mappings have snapshots, required audit, legitimate dates and no successful failed trigger. */
    @Test void fixtureIntegrity() {
        var history=repo.catalog().history(); assertThat(history).hasSize(48);
        assertThat(history.stream().filter(h -> h.type()==0)).hasSize(34); assertThat(history.stream().filter(h -> h.type()==2)).hasSize(14);
        assertThat(history).extracting(h -> h.amount().intValueExact()).contains(5000,7500,10000,12000,15000,25000,50000);
        for(var h:history) {
            assertThat(BusinessDateProvider.isBusinessDay(h.businessDate())).isTrue(); assertThat(h.contractNumber()).isNotEqualTo("GR1000001");
            assertThat(h.audit().get(h.audit().size()-1).after()).isEqualTo(h.status());
            var p=repo.plan(repo.find(h.contractNumber()).orElseThrow().planId()).orElseThrow();
            assertThat(h.setupRecord().loanType()).isEqualTo(p.loanType().equals("ENHANCED")?"E":"S");
            if(p.erisaIndicator().equals("Y")) assertThat(h.audit()).anyMatch(a -> a.event().equals("SPOUSAL_APPROVAL_CAPTURED"));
            if(p.employerApprovalRequired()) assertThat(h.audit()).anyMatch(a -> a.event().equals("EMPLOYER_APPROVAL_CAPTURED"));
            if(h.status().equals("DISB_FAILED")) { assertThat(h.successfulDisbursement()).isFalse(); assertThat(h.idempotencyKey()).isEqualTo(h.loanId()+"-DISB"); }
            if(h.status().equals("HELD_BLACKOUT")) assertThat(h.setupRecord().tradeDate()).isEqualTo("10022026");
        }
    }
    /** Reject malformed historical references, mappings and evidence using copied seed streams. */
    @ParameterizedTest @ValueSource(strings={"historyMissing","duplicate","status","date","snapshot","audit","open","seedInstant","amount","approval","transition","rate","deduction"})
    void invalidHistoricalSeed(String field) throws Exception {
        ObjectNode b; byte[] population;
        try(var in=new ClassPathResource("stub-data/contracts.json").getInputStream()) { b=(ObjectNode)mapper.readTree(in); }
        try(var in=new ClassPathResource("stub-data/population.json").getInputStream()) { population=in.readAllBytes(); }
        var h=(ObjectNode)b.withArray("history").get(0);
        switch(field) {
            case "historyMissing" -> b.remove("history");
            case "duplicate" -> b.withArray("history").add(h.deepCopy());
            case "status" -> h.put("status","UNKNOWN");
            case "date" -> h.put("businessDate","2026-09-07");
            case "snapshot" -> ((ObjectNode)h.get("setupRecord")).put("fundFlag",0);
            case "audit" -> h.withArray("audit").removeAll();
            case "open" -> b.withArray("outstandingLoans").removeAll();
            case "seedInstant" -> b.put("seedInstant","2026-11-25T16:00:00-05:00");
            case "amount" -> h.put("amount","-1.00");
            case "approval" -> ((ObjectNode)h.get("setupRecord")).put("spousalApprovalReceived","Y");
            case "transition" -> ((ObjectNode)h.withArray("audit").get(h.withArray("audit").size()-1)).put("before","REJECTED");
            case "rate" -> ((ObjectNode)h.get("setupRecord")).put("interestRate","0.00");
            case "deduction" -> ((ObjectNode)h.get("setupRecord")).put("otherDeduction","Y");
        }
        assertThatThrownBy(() -> loader.load(new ByteArrayInputStream(b.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)),new ByteArrayInputStream(population)))
            .hasMessage("Invalid packaged catalog.").hasNoCause();
    }
    /** Exercise configured session roles, correlation and exact read response shape. */
    @ParameterizedTest @ValueSource(strings={"ana.analyst","tom.lead","sam.support","vic.viewer"})
    void roleReadMatrix(String id) throws Exception {
        var session=(org.springframework.mock.web.MockHttpSession)mvc.perform(post("/api/auth/login").with(csrf()).contentType("application/json")
            .content("{\"userId\":\""+id+"\",\"password\":\"demo\"}")).andExpect(status().isOk()).andReturn().getRequest().getSession(false);
        mvc.perform(get("/api/contracts/GR1000001").session(session).header("X-Correlation-Id","inquiry-proof"))
            .andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store, private"))
            .andExpect(jsonPath("$.correlationId").value("inquiry-proof")).andExpect(jsonPath("$.owner.ownerSsnMasked").value("***-**-4821"))
            .andExpect(jsonPath("$.contract.ssnLastFour").doesNotExist()).andExpect(jsonPath("$.history.length()").value(0))
            .andExpect(jsonPath("$.servicingAgent.name").value("Avery Whitfield")).andExpect(jsonPath("$.quote.maximumAvailable").value(50000));
        mvc.perform(get("/api/activity").session(session)).andExpect(status().isOk()).andExpect(jsonPath("$.needsLook.length()").value(8))
            .andExpect(jsonPath("$.metrics.straightThroughPercent").value(88.9)).andExpect(jsonPath("$.metrics.openDisbursementFailures").value(4));
    }
    /** Reject unauthorized reads before lookup and distinguish malformed versus unknown inquiry. */
    @Test void httpNegativeBoundaries() throws Exception {
        for(var path:List.of("/api/activity","/api/contracts/GR9999999")) {
            mvc.perform(get(path)).andExpect(status().isUnauthorized());
            mvc.perform(get(path).with(user("wrong").roles("LOAN_SETUP"))).andExpect(status().isForbidden());
        }
        mvc.perform(get("/api/contracts/GR9999999").with(user("viewer").roles("PORTAL_VIEW"))).andExpect(status().isNotFound());
        for(var number:List.of("bad!","1234567890","<script>")) mvc.perform(get("/api/contracts/"+number).with(user("viewer").roles("PORTAL_VIEW"))).andExpect(status().isBadRequest());
        mvc.perform(get("/api/contracts/GR1000010").with(user("viewer").roles("PORTAL_VIEW"))).andExpect(status().isOk()).andExpect(jsonPath("$.quote").isEmpty());
    }
}
