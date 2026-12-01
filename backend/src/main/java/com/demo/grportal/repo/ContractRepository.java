package com.demo.grportal.repo;

import com.demo.grportal.model.ContractRecord;
import com.demo.grportal.model.PlanRecord;
import com.demo.grportal.service.catalog.SeedLoader;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Repository;

/** Serve thread-safe immutable seed records without persistence or external calls. */
@Repository
public class ContractRepository {
    private final Map<String, ContractRecord> contracts = new ConcurrentHashMap<>();
    private final Map<String, PlanRecord> plans = new ConcurrentHashMap<>();
    private final List<ContractRecord> ordered;
    private final SeedLoader.Catalog catalog;
    /** Publish the validated snapshot once at application startup. */
    public ContractRepository(SeedLoader loader) {
        catalog = loader.load();
        catalog.contracts().forEach(c -> contracts.put(c.contractNumber(), c));
        catalog.plans().forEach(p -> plans.put(p.planId(), p));
        ordered = contracts.values().stream().sorted(Comparator.comparing(ContractRecord::contractNumber)).toList();
    }
    /** Return immutable history and party evidence for inquiry composition. */
    public SeedLoader.Catalog catalog() { return catalog; }
    /** Return the stable contract-number ordered immutable book. */
    public List<ContractRecord> all() { return ordered; }
    /** Distinguish unknown identifiers from found records without mutating state. */
    public Optional<ContractRecord> find(String number) { return Optional.ofNullable(number == null ? null : contracts.get(number)); }
    /** Return no plan for a product whose fixture intentionally has none. */
    public Optional<PlanRecord> plan(String id) { return Optional.ofNullable(id == null ? null : plans.get(id)); }
}
