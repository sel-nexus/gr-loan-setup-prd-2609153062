package com.demo.grportal.service.loan;

import org.springframework.stereotype.Service;

/** Derive repayment solely from the authoritative plan and validated term. */
@Service
public class RepaymentService {
    /** Carry the immutable setup repayment values. */
    public record Repayment(String loanType, int termYears, String paymentFrequency, int repayOption, int numberOfPayments) {}
    /** Validate the term selection, including the residential-only ten-year option.
     * Raises: IllegalArgumentException for unknown options, hidden years or nonpermitted years.
     */
    public int termYears(String use, Integer years) {
        if ("OTHER".equals(use) && years != null && years >= 1 && years <= 5) return years;
        if (years == null && "FIVE_YEAR".equals(use)) return 5;
        if (years == null && "TEN_YEAR_RESIDENTIAL".equals(use)) return 10;
        throw new IllegalArgumentException("Invalid loan term.");
    }
    /** Map the plan code and payment count without guessing an absent plan.
     * Raises: IllegalArgumentException for an unsupported plan or term.
     */
    public Repayment derive(String plan, String use, Integer years) {
        int term = termYears(use,years);
        if ("ENHANCED".equals(plan)) return new Repayment("E",term,"M",1,term*12);
        if ("STANDARD".equals(plan)) return new Repayment("S",term,"Q",2,term*4);
        throw new IllegalArgumentException("Invalid loan plan.");
    }
}
