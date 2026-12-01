package com.demo.grportal.api.contract;

import com.demo.grportal.api.ApiError;
import com.demo.grportal.config.CorrelationFilter;
import com.demo.grportal.service.catalog.ContractQueryService;
import com.demo.grportal.service.catalog.ContractInquiryService;
import com.demo.grportal.service.context.LoanContextService;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/** Expose protected safe catalog reads; compose complete inquiry through its service. */
@RestController
@RequestMapping("/api/contracts")
@PreAuthorize("hasRole('PORTAL_VIEW')")
public class ContractController {
    private final ContractQueryService queries;
    private final ContractInquiryService inquiries;
    private final LoanContextService contexts;
    /** Inject catalog behavior, keeping HTTP handlers thin. */
    public ContractController(ContractQueryService queries, ContractInquiryService inquiries, LoanContextService contexts) {
        this.queries = queries; this.inquiries = inquiries; this.contexts = contexts;
    }
    /** Carry a stable book and request correlation identity. */
    public record Book(String correlationId, List<ContractQueryService.Summary> contracts) {}
    /** Carry a safe exact summary and request correlation identity. */
    public record Exact(String correlationId, ContractQueryService.Summary contract, ContractInquiryService.Owner owner,
        String annuitantName, SeedAgent servicingAgent, com.demo.grportal.service.context.QuoteService.Quote quote,
        com.demo.grportal.service.context.EligibilityService.Eligibility eligibility,
        List<com.demo.grportal.model.ActivityRecord.OutstandingLoan> outstandingLoans,
        List<ContractInquiryService.Row> history, java.time.OffsetDateTime seedInstant) {}
    /** Carry servicing identity at the read boundary. */
    public record SeedAgent(String agentId, String name) {}
    /** Return the actual filtered book. */
    @GetMapping
    public Book search(@RequestParam(defaultValue = "") String q, HttpServletRequest request) {
        return new Book((String) request.getAttribute(CorrelationFilter.ATTRIBUTE), queries.search(q));
    }
    /** Resolve an exact contract without disclosing internal seed fields. */
    @GetMapping("/{contractNumber}")
    public Exact exact(@PathVariable String contractNumber, HttpServletRequest request) {
        var i=inquiries.inquiry(contractNumber);
        return new Exact((String) request.getAttribute(CorrelationFilter.ATTRIBUTE),i.contract(),i.owner(),i.annuitantName(),
            new SeedAgent(i.servicingAgent().agentId(),i.servicingAgent().name()),i.quote(),i.eligibility(),i.outstandingLoans(),i.history(),i.seedInstant());
    }
    /** Authorize setup before resolving a protected loan snapshot. */
    @GetMapping("/{contractNumber}/loan-context")
    @PreAuthorize("hasRole('LOAN_SETUP')")
    public LoanContextService.Context loanContext(@PathVariable String contractNumber, HttpServletRequest request) {
        return contexts.context(contractNumber, (String) request.getAttribute(CorrelationFilter.ATTRIBUTE));
    }
    /** Map malformed filters and identifiers to a fixed safe validation response. */
    @ExceptionHandler(ContractQueryService.InvalidQuery.class)
    @PreAuthorize("hasAnyRole('PORTAL_VIEW', 'LOAN_SETUP')")
    public ResponseEntity<ApiError> invalid(HttpServletRequest request) {
        return ResponseEntity.badRequest().body(ApiError.of(request, "INVALID_REQUEST", "Invalid request."));
    }
    /** Return genuine not-found without reflecting the identifier. */
    @ExceptionHandler(ContractQueryService.NotFound.class)
    @PreAuthorize("hasAnyRole('PORTAL_VIEW', 'LOAN_SETUP')")
    public ResponseEntity<ApiError> missing(HttpServletRequest request) {
        return ResponseEntity.status(404).body(ApiError.of(request, "CONTRACT_NOT_FOUND", "Contract not found."));
    }
}
