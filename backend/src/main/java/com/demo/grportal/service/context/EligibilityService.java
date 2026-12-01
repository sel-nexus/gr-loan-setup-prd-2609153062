package com.demo.grportal.service.context;

import com.demo.grportal.model.ContractRecord;
import com.demo.grportal.model.PlanRecord;
import org.springframework.stereotype.Service;

/** Explain inquiry setup eligibility using reusable authoritative policy. */
@Service
public class EligibilityService {
    /** Carry one actionable reason, independent of address validation at submission. */
    public record Eligibility(boolean eligible, String reason) {}
    /** Preserve the approved default-loan precedence and contract-specific effective count limit. */
    public Eligibility eligibility(ContractRecord c, PlanRecord p) {
        String reason = null;
        if (!"ACTIVE".equals(c.status())) reason = "contract is not active";
        else if (!"403(b)".equals(c.product())) reason = "product is not 403(b)";
        else if (p == null || !p.permitsLoans()) reason = "plan does not permit loans";
        else if (c.loanInDefault()) reason = "a loan is in default";
        else if (c.outstandingLoanCount() >= c.effectiveMaxLoans()) reason = "maximum outstanding loans reached";
        return new Eligibility(reason == null, reason);
    }
}
