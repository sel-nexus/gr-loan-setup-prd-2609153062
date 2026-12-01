package com.demo.grportal.service.catalog;

import com.demo.grportal.model.ContractRecord;
import com.demo.grportal.model.ActivityRecord;
import java.time.OffsetDateTime;
import java.time.LocalDate;
import com.demo.grportal.service.calendar.BusinessDateProvider;
import com.demo.grportal.model.PlanRecord;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/** Reject malformed packaged data before publishing an immutable catalog. */
@Component
public class SeedLoader {
    private final ObjectMapper mapper;
    /** Isolate strict seed parsing from application response serialization. */
    public SeedLoader(ObjectMapper mapper) {
        this.mapper = mapper.copy().enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
            .enable(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES)
            .disable(DeserializationFeature.ADJUST_DATES_TO_CONTEXT_TIME_ZONE);
    }
    /** Hold agent identity without exposing an additional mutable store. */
    public record Agent(String agentId, String name) {}
    /** Parse the canonical packaged collection. */
    public record Baseline(List<PlanRecord> plans, List<Agent> agents, List<ContractRecord> contracts, OffsetDateTime seedInstant, List<ActivityRecord> history,
        List<ActivityRecord.OutstandingLoan> outstandingLoans) {}
    /** Parse the approved additional book. */
    public record Population(List<ContractRecord> contracts) {}
    /** Publish collections only after every reference and amount passes validation. */
    public record Catalog(List<PlanRecord> plans, List<Agent> agents, List<ContractRecord> contracts, OffsetDateTime seedInstant,
        List<ActivityRecord> history, List<ActivityRecord.OutstandingLoan> outstandingLoans) {}
    /** Load actual classpath files, failing safely if unavailable. */
    public Catalog load() {
        try (var canonical = new ClassPathResource("stub-data/contracts.json").getInputStream();
             var population = new ClassPathResource("stub-data/population.json").getInputStream()) {
            return load(canonical, population);
        } catch (IOException ignored) { throw invalid(); }
    }
    /** Validate supplied seed streams without retaining parser errors or sensitive values.
     * Args: canonical and population contain complete JSON collections.
     * Returns: immutable validated catalog.
     * Raises: IllegalStateException for invalid JSON, references or balances.
     */
    public Catalog load(InputStream canonical, InputStream population) {
        try {
            var base = mapper.readValue(canonical, Baseline.class);
            var extra = mapper.readValue(population, Population.class);
            var plans = List.copyOf(base.plans());
            var agents = List.copyOf(base.agents());
            var contracts = Stream.concat(base.contracts().stream(), extra.contracts().stream()).toList();
            Set<String> planIds = new HashSet<>(), agentIds = new HashSet<>(), numbers = new HashSet<>();
            for (var p : plans) {
                require(p.planId().matches("P-[1-7]00") && planIds.add(p.planId()));
                require(text(p.name()) && text(p.tpaName()) && Set.of("STANDARD", "ENHANCED").contains(p.loanType()));
                require(Set.of("Y", "N", "E", "P").contains(p.erisaIndicator()) && p.maxLoans() > 0);
                money(p.minimumLoanAmount()); money(p.defaultInterestRate());
            }
            for (var a : agents) require(a.agentId().matches("AGT-\\d{4}") && text(a.name()) && agentIds.add(a.agentId()));
            for (var c : contracts) {
                require(c.contractNumber().matches("GR\\d{7}") && numbers.add(c.contractNumber()));
                require(text(c.ownerName()) && text(c.annuitantName()) && c.ssnLastFour().matches("\\d{4}"));
                require(Set.of("403(b)", "457(b)").contains(c.product()) && Set.of("ACTIVE", "INACTIVE").contains(c.status()));
                require(c.planId() == null ? c.product().equals("457(b)") : planIds.contains(c.planId()));
                require(agentIds.contains(c.agentId()) && c.effectiveMaxLoans() > 0);
                var a = c.ownerAddress();
                require(text(a.address1()) && a.address2() != null && text(a.city())
                    && a.state().matches("[A-Z]{2}") && a.zip().matches("\\d{5}(?:-\\d{4})?"));
                money(c.vestedBalance()); money(c.outstandingLoanBalance()); money(c.highestBalanceLast12Months());
                require(c.outstandingLoanCount() >= 0 && c.outstandingLoanCount() <= c.effectiveMaxLoans());
                require((c.outstandingLoanCount() == 0) == (c.outstandingLoanBalance().signum() == 0));
                require(c.highestBalanceLast12Months().compareTo(c.outstandingLoanBalance()) >= 0);
                require(c.outstandingLoanBalance().compareTo(c.vestedBalance()) <= 0);
                require(!c.loanInDefault() || c.outstandingLoanCount() > 0);
            }
            validateHistory(base, contracts);
            return new Catalog(plans, agents, List.copyOf(contracts), base.seedInstant(), List.copyOf(base.history()), List.copyOf(base.outstandingLoans()));
        } catch (IOException | RuntimeException ignored) { throw invalid(); }
    }
    /** Reject incomplete historical evidence and contradictory open balances before publication. */
    private static void validateHistory(Baseline base, List<ContractRecord> contracts) {
        require(base.seedInstant().equals(OffsetDateTime.parse("2026-11-25T15:00:00-05:00")) && base.history().size() == 48);
        var byNumber = contracts.stream().collect(java.util.stream.Collectors.toMap(ContractRecord::contractNumber, c -> c));
        Set<String> refs = new HashSet<>(), ids = new HashSet<>();
        for (var h : base.history()) {
            require(byNumber.containsKey(h.contractNumber()) && !h.contractNumber().equals("GR1000001") && refs.add(h.loanRef()));
            require(h.loanRef().matches("GRL-" + h.businessDate().toString().replace("-", "") + "-\\d{6}"));
            require(BusinessDateProvider.isBusinessDay(h.businessDate()) && !h.businessDate().isBefore(LocalDate.parse("2026-09-01"))
                && !h.businessDate().isAfter(LocalDate.parse("2026-11-25")));
            require(h.submittedAt().toLocalDate().equals(h.businessDate()) && !h.submittedAt().isAfter(base.seedInstant()));
            require(h.type() == 0 || h.type() == 2); money(h.amount());
            require(Set.of(5000,7500,10000,12000,15000,25000,50000).contains(h.amount().intValueExact()));
            require(Set.of("DISB_TRIGGERED", "HELD_BLACKOUT", "DISB_FAILED", "REJECTED", "LOAN_CREATED").contains(h.status()));
            boolean issued = Set.of("DISB_TRIGGERED", "DISB_FAILED", "LOAN_CREATED").contains(h.status());
            require(issued == (h.loanId() != null) && issued == (h.createdAt() != null));
            if (issued) require(h.loanId().matches("LN\\d{7}") && ids.add(h.loanId()));
            require(h.successfulDisbursement() == h.status().equals("DISB_TRIGGERED"));
            if (Set.of("DISB_TRIGGERED", "DISB_FAILED").contains(h.status())) require((h.loanId() + "-DISB").equals(h.idempotencyKey()));
            else require(h.idempotencyKey() == null);
            if (Set.of("DISB_FAILED", "REJECTED").contains(h.status())) require(text(h.reason()));
            if (h.status().equals("LOAN_CREATED")) require(h.createdAt().toInstant().equals(base.seedInstant().toInstant().minusSeconds(2400)));
            var s = h.setupRecord();
            var trade = LocalDate.parse(s.tradeDate(), java.time.format.DateTimeFormatter.ofPattern("MMddyyyy"));
            require(BusinessDateProvider.isBusinessDay(trade));
            require(h.status().equals("HELD_BLACKOUT") ? trade.equals(LocalDate.parse("2026-10-02")) && s.holdIndicator().equals("Y") : s.holdIndicator().equals("N"));
            require(s.fundId().equals("***") && s.fundFlag() == (h.type() == 0 ? 1 : 0));
            require(h.type() == 0 ? h.amount().compareTo(s.amount()) == 0 : s.amount() == null);
            require(s.upFrontInterest() == 1 && s.otherPayee() == 0 && s.specialCheckHandling().equals("N") && s.sendAgentNotification().equals("N"));
            require(Set.of("Y", "N").contains(s.payrollDeduction()) && Set.of("Y", "N").contains(s.autoTransfer())
                && Set.of("P", "H").contains(s.checkStatus()) && s.confirmationHandling().equals("0"));
            require(s.termYears() == 5 && s.numberOfPayments() == (s.loanType().equals("E") ? 60 : 20)
                && s.paymentFrequency().equals(s.loanType().equals("E") ? "M" : "Q") && s.repayOption() == (s.loanType().equals("E") ? 1 : 2));
            var contract = byNumber.get(h.contractNumber());
            var plan = base.plans().stream().filter(p -> p.planId().equals(contract.planId())).findFirst().orElseThrow();
            require(s.loanType().equals(plan.loanType().equals("ENHANCED") ? "E" : "S") && s.interestRate().compareTo(plan.defaultInterestRate()) == 0);
            require(plan.erisaIndicator().equals("Y") ? "Y".equals(s.spousalApprovalReceived()) : s.spousalApprovalReceived() == null);
            require(plan.employerApprovalRequired() ? "Y".equals(s.employerApprovalReceived()) : s.employerApprovalReceived() == null);
            require(s.otherDeduction().equals("N") && s.otherDeductionAmount() == null);
            money(s.interestRate());
            require(!h.audit().isEmpty() && h.audit().get(0).event().equals("LOAN_SUBMITTED"));
            require(h.audit().get(h.audit().size()-1).after().equals(h.status()));
            require(h.audit().stream().filter(a -> a.event().equals("STATUS_TRANSITION")).count() == (Set.of("DISB_TRIGGERED","DISB_FAILED").contains(h.status()) ? 2 : 1));
            if (plan.erisaIndicator().equals("Y")) require(h.audit().stream().anyMatch(a -> a.event().equals("SPOUSAL_APPROVAL_CAPTURED") && "Y".equals(a.after())));
            if (plan.employerApprovalRequired()) require(h.audit().stream().anyMatch(a -> a.event().equals("EMPLOYER_APPROVAL_CAPTURED") && "Y".equals(a.after())));
            String currentStatus = "SUBMITTED";
            OffsetDateTime previous = h.submittedAt();
            for (var a : h.audit()) {
                require(a.loanRef().equals(h.loanRef()) && text(a.userId()) && text(a.event()) && text(a.correlationId())
                    && !a.timestamp().isBefore(previous) && !a.timestamp().isAfter(base.seedInstant()));
                require(a.timestamp().getOffset().equals(a.timestamp().toInstant().atZone(BusinessDateProvider.ZONE).getOffset()));
                require(Set.of("LOAN_SUBMITTED","SPOUSAL_APPROVAL_CAPTURED","EMPLOYER_APPROVAL_CAPTURED","STATUS_TRANSITION").contains(a.event()));
                if (a.event().equals("STATUS_TRANSITION")) {
                    require(currentStatus.equals(a.before()));
                    require(currentStatus.equals("SUBMITTED") ? Set.of("LOAN_CREATED","HELD_BLACKOUT","REJECTED").contains(a.after()) :
                        currentStatus.equals("LOAN_CREATED") && Set.of("DISB_TRIGGERED","DISB_FAILED").contains(a.after()));
                    currentStatus = a.after();
                }
                previous = a.timestamp();
            }
        }
        String[] statuses = {"DISB_TRIGGERED", "HELD_BLACKOUT", "DISB_FAILED", "REJECTED", "LOAN_CREATED"};
        int[] counts = {32,6,4,4,2};
        for (int i=0;i<statuses.length;i++) { final String status=statuses[i]; require(base.history().stream().filter(h -> h.status().equals(status)).count() == counts[i]); }
        require(base.history().stream().filter(h -> h.type() == 0).count() == 34);
        require(base.history().stream().filter(h -> h.businessDate().equals(LocalDate.parse("2026-11-25"))).count() >= 6);
        Set<String> openIds = new HashSet<>();
        for (var o : base.outstandingLoans()) {
            require(byNumber.containsKey(o.contractNumber()) && openIds.add(o.loanId()) && BusinessDateProvider.isBusinessDay(o.issuedDate()));
            money(o.originalAmount()); money(o.balance()); require(o.balance().signum() > 0 && o.balance().compareTo(o.originalAmount()) <= 0);
            require(Set.of("OPEN", "DEFAULT").contains(o.status()));
        }
        for (var c : contracts) {
            var open = base.outstandingLoans().stream().filter(o -> o.contractNumber().equals(c.contractNumber())).toList();
            require(open.size() == c.outstandingLoanCount());
            require(open.stream().map(ActivityRecord.OutstandingLoan::balance).reduce(BigDecimal.ZERO, BigDecimal::add).compareTo(c.outstandingLoanBalance()) == 0);
            require(open.stream().anyMatch(o -> o.status().equals("DEFAULT")) == c.loanInDefault());
        }
    }
    /** Require nonblank meaningful fixture text. */
    private static boolean text(String value) { return value != null && !value.isBlank(); }
    /** Reject missing, negative or sub-cent amounts. */
    private static void money(BigDecimal value) { require(value != null && value.signum() >= 0 && value.scale() <= 2); }
    /** Fail closed without echoing the failed data. */
    private static void require(boolean valid) { if (!valid) throw invalid(); }
    /** Return only a fixed startup diagnostic, without the parser cause. */
    private static IllegalStateException invalid() { return new IllegalStateException("Invalid packaged catalog."); }
}
