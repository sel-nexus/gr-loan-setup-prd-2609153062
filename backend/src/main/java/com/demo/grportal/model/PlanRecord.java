package com.demo.grportal.model;

import java.math.BigDecimal;

/** Preserve canonical plan limits independently of contract-specific effective limits. */
public record PlanRecord(String planId, String name, String tpaName, String loanType,
        BigDecimal defaultInterestRate, String erisaIndicator, boolean employerApprovalRequired,
        boolean permitsLoans, int maxLoans, BigDecimal minimumLoanAmount) {}
