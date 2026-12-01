package com.demo.grportal.service.catalog;

import com.demo.grportal.model.ContractRecord;
import com.demo.grportal.repo.ContractRepository;
import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;
import org.springframework.stereotype.Service;

/** Filter the stable book and project only safe public summary fields. */
@Service
public class ContractQueryService {
    private final ContractRepository repository;
    /** Inject the actual memory-only repository. */
    public ContractQueryService(ContractRepository repository) { this.repository = repository; }
    /** Carry display identity without raw last-four or postal address fields. */
    public record Summary(String contractNumber, String ownerName, String annuitantName, String product,
            String planId, String planName, String tpaName, String status, BigDecimal vestedBalance,
            String ownerSsnMasked) {}
    /** Reject invalid user filters without reflecting input in errors. */
    public static class InvalidQuery extends RuntimeException {}
    /** Distinguish valid but absent exact identifiers. */
    public static class NotFound extends RuntimeException {}
    /** Match number, owner and plan case-insensitively, preserving stable order. */
    public List<Summary> search(String query) {
        var q = query == null ? "" : query.strip();
        if (q.length() > 100 || q.chars().anyMatch(Character::isISOControl)) throw new InvalidQuery();
        var needle = q.toLowerCase(Locale.ROOT);
        return repository.all().stream().map(this::summary).filter(c ->
            (c.contractNumber() + " " + c.ownerName() + " " + (c.planId() == null ? "" : c.planId())
                + " " + (c.planName() == null ? "" : c.planName())).toLowerCase(Locale.ROOT).contains(needle)).toList();
    }
    /** Validate exact identity before lookup, returning a safe not-found distinction. */
    public Summary exact(String number) {
        if (number == null || !number.matches("[A-Za-z0-9]{9}")) throw new InvalidQuery();
        return summary(repository.find(number.toUpperCase(Locale.ROOT)).orElseThrow(NotFound::new));
    }
    /** Mask the synthetic identifier at the API boundary and keep missing plans explicit. */
    private Summary summary(ContractRecord c) {
        var plan = repository.plan(c.planId()).orElse(null);
        return new Summary(c.contractNumber(), c.ownerName(), c.annuitantName(), c.product(), c.planId(),
            plan == null ? null : plan.name(), plan == null ? null : plan.tpaName(), c.status(),
            c.vestedBalance(), "***-**-" + c.ssnLastFour());
    }
}
