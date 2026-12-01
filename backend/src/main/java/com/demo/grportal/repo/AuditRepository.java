package com.demo.grportal.repo;

import com.demo.grportal.model.LoanAggregate;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Repository;

/** Read the aggregate's immutable evidence; never maintain a second audit store. */
@Repository
public class AuditRepository {
    private final InMemoryLoanRepository loans;
    /** Inject the sole lifecycle store, including its baseline read-through. */
    public AuditRepository(InMemoryLoanRepository loans) { this.loans=loans; }
    /** Distinguish unknown loans from existing loans with empty evidence. */
    public Optional<List<LoanAggregate.Event>> find(String ref) { return loans.findByRef(ref).map(LoanAggregate::events); }
}
