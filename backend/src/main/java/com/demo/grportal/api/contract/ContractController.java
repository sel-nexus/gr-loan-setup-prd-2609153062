package com.demo.grportal.api.contract;

import com.demo.grportal.api.ApiError;
import com.demo.grportal.config.CorrelationFilter;
import com.demo.grportal.service.catalog.ContractQueryService;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/** Expose protected safe catalog reads; defer inquiry composition to its own slice. */
@RestController
@RequestMapping("/api/contracts")
@PreAuthorize("hasRole('PORTAL_VIEW')")
public class ContractController {
    private final ContractQueryService queries;
    /** Inject catalog behavior, keeping HTTP handlers thin. */
    public ContractController(ContractQueryService queries) { this.queries = queries; }
    /** Carry a stable book and request correlation identity. */
    public record Book(String correlationId, List<ContractQueryService.Summary> contracts) {}
    /** Carry a safe exact summary and request correlation identity. */
    public record Exact(String correlationId, ContractQueryService.Summary contract) {}
    /** Return the actual filtered book. */
    @GetMapping
    public Book search(@RequestParam(defaultValue = "") String q, HttpServletRequest request) {
        return new Book((String) request.getAttribute(CorrelationFilter.ATTRIBUTE), queries.search(q));
    }
    /** Resolve an exact contract without disclosing internal seed fields. */
    @GetMapping("/{contractNumber}")
    public Exact exact(@PathVariable String contractNumber, HttpServletRequest request) {
        return new Exact((String) request.getAttribute(CorrelationFilter.ATTRIBUTE), queries.exact(contractNumber));
    }
    /** Map malformed filters and identifiers to a fixed safe validation response. */
    @ExceptionHandler(ContractQueryService.InvalidQuery.class)
    public ResponseEntity<ApiError> invalid(HttpServletRequest request) {
        return ResponseEntity.badRequest().body(ApiError.of(request, "INVALID_REQUEST", "Invalid request."));
    }
    /** Return genuine not-found without reflecting the identifier. */
    @ExceptionHandler(ContractQueryService.NotFound.class)
    public ResponseEntity<ApiError> missing(HttpServletRequest request) {
        return ResponseEntity.status(404).body(ApiError.of(request, "CONTRACT_NOT_FOUND", "Contract not found."));
    }
}
