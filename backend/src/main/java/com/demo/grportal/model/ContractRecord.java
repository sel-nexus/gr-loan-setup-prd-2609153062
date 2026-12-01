package com.demo.grportal.model;

import java.math.BigDecimal;

/** Preserve immutable synthetic identity and balances inside the catalog boundary. */
public record ContractRecord(String contractNumber, String ownerName, String annuitantName,
        String ssnLastFour, String product, String status, String planId, String agentId,
        Address ownerAddress, BigDecimal vestedBalance, int outstandingLoanCount,
        BigDecimal outstandingLoanBalance, BigDecimal highestBalanceLast12Months,
        boolean loanInDefault, int effectiveMaxLoans) {
    /** Hold complete postal fields without applying a fallback address. */
    public record Address(String address1, String address2, String city, String state, String zip,
            boolean validAddress) {}
}
