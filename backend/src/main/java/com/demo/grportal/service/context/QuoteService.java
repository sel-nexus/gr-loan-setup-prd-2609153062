package com.demo.grportal.service.context;

import com.demo.grportal.model.ContractRecord;
import com.demo.grportal.model.PlanRecord;
import java.math.BigDecimal;
import java.math.RoundingMode;
import org.springframework.stereotype.Service;

/** Calculate the authoritative decimal inquiry quote for reuse by later loan context. */
@Service
public class QuoteService {
    /** Carry stored balances and the calculated maximum; absent products have no quote. */
    public record Quote(BigDecimal vestedBalance, BigDecimal maximumAvailable, BigDecimal minimumLoanAmount,
        int outstandingLoanCount, BigDecimal outstandingLoanBalance, BigDecimal highestBalanceLast12Months) {}
    /** Apply the cap reduction and approved maximum-count zero exception without mutating inputs. */
    public Quote quote(ContractRecord c, PlanRecord p) {
        if (!"403(b)".equals(c.product()) || p == null) return null;
        var cap = new BigDecimal("50000").subtract(c.highestBalanceLast12Months().subtract(c.outstandingLoanBalance()));
        var half = c.vestedBalance().multiply(new BigDecimal("0.5")).max(new BigDecimal("10000"));
        var available = cap.min(half).min(c.vestedBalance()).max(BigDecimal.ZERO);
        if (c.outstandingLoanCount() >= c.effectiveMaxLoans()) available = BigDecimal.ZERO;
        return new Quote(c.vestedBalance(), available.setScale(2, RoundingMode.DOWN), p.minimumLoanAmount(),
            c.outstandingLoanCount(), c.outstandingLoanBalance(), c.highestBalanceLast12Months());
    }
}
