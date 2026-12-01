package com.demo.grportal.service.catalog;

import com.demo.grportal.model.ContractRecord;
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
            .enable(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES);
    }
    /** Hold agent identity without exposing an additional mutable store. */
    public record Agent(String agentId, String name) {}
    /** Parse the canonical packaged collection. */
    public record Baseline(List<PlanRecord> plans, List<Agent> agents, List<ContractRecord> contracts) {}
    /** Parse the approved additional book. */
    public record Population(List<ContractRecord> contracts) {}
    /** Publish collections only after every reference and amount passes validation. */
    public record Catalog(List<PlanRecord> plans, List<Agent> agents, List<ContractRecord> contracts) {}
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
            return new Catalog(plans, agents, List.copyOf(contracts));
        } catch (IOException | RuntimeException ignored) { throw invalid(); }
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
