package com.demo.grportal.service.context;

import com.demo.grportal.repo.ContractRepository;
import com.demo.grportal.service.catalog.ContractQueryService;
import com.demo.grportal.service.calendar.BusinessDateProvider;
import java.math.BigDecimal;
import java.time.LocalDate;
import org.springframework.stereotype.Service;

/** Compose one authoritative loan-open snapshot without changing catalog or loan state. */
@Service
public class LoanContextService {
    private final ContractRepository repository;
    private final ContractQueryService queries;
    private final QuoteService quotes;
    private final EligibilityService eligibility;
    private final BusinessDateProvider dates;

    /** Inject the shared catalog, masking, policy, quote and sole time source. */
    public LoanContextService(ContractRepository repository, ContractQueryService queries, QuoteService quotes,
            EligibilityService eligibility, BusinessDateProvider dates) {
        this.repository = repository; this.queries = queries; this.quotes = quotes;
        this.eligibility = eligibility; this.dates = dates;
    }
    /** Carry only the banner identity, never the stored identifier. */
    public record Contract(String contractNumber, String product, String ownerName, String annuitantName,
            String tpaName, String ownerSsnMasked) {}
    /** Carry read-only policy defaults; absent plans stay absent. */
    public record PlanRules(String loanType, BigDecimal defaultInterestRate, String erisaIndicator,
            boolean employerApprovalRequired) {}
    /** Flatten the owner postal contract without substituting a valid address. */
    public record Owner(String name, String address1, String address2, String city, String state, String zip,
            boolean validAddress) {}
    /** Carry the exact context contract and the request's troubleshooting identity. */
    public record Context(Contract contract, EligibilityService.Eligibility eligibility, QuoteService.Quote quote,
            PlanRules planRules, Owner owner, BusinessDateProvider.Blackout blackout, LocalDate businessDate,
            String correlationId) {}

    /** Resolve validated identity and reuse policy and date calculations once per snapshot.
     * Args: number is an exact catalog identifier; correlationId identifies the request.
     * Returns: A safe immutable snapshot, including null quote and rules for unsupported products.
     * Raises: InvalidQuery for malformed identity; NotFound for an absent contract.
     */
    public Context context(String number, String correlationId) {
        var summary = queries.exact(number);
        var c = repository.find(summary.contractNumber()).orElseThrow(ContractQueryService.NotFound::new);
        var p = repository.plan(c.planId()).orElse(null);
        var address = c.ownerAddress();
        var date = dates.current();
        return new Context(new Contract(c.contractNumber(), c.product(), c.ownerName(), c.annuitantName(),
            summary.tpaName(), summary.ownerSsnMasked()), eligibility.eligibility(c, p), quotes.quote(c, p),
            p == null ? null : new PlanRules(p.loanType(), p.defaultInterestRate(), p.erisaIndicator(), p.employerApprovalRequired()),
            new Owner(c.ownerName(), address.address1(), address.address2(), address.city(), address.state(),
                address.zip(), address.validAddress()), date.blackout(), date.businessDate(), correlationId);
    }
}
