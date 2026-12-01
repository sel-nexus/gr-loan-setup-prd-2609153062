package com.demo.grportal.model;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

/** Preserve reproducible historical setup and transition evidence, separate from live loan state. */
public record ActivityRecord(String loanRef, String loanId, String contractNumber, LocalDate businessDate,
        OffsetDateTime submittedAt, OffsetDateTime createdAt, int type, BigDecimal amount, String status,
        String reason, String idempotencyKey, boolean successfulDisbursement, SetupSnapshot setupRecord,
        List<AuditRow> audit) {
    /** Freeze evidence when parsing the packaged baseline. */
    public ActivityRecord { audit = List.copyOf(audit); }
    /** Retain the complete accepted setup mapping without adding a submission API. */
    public record SetupSnapshot(String tradeDate, String payrollDeduction, String autoTransfer,
        String loanType, int termYears, String paymentFrequency, int repayOption, int numberOfPayments,
        BigDecimal interestRate, String confirmationHandling, String fundId, int fundFlag, BigDecimal amount,
        int upFrontInterest, int otherPayee, String specialCheckHandling, String sendAgentNotification,
        String otherDeduction, BigDecimal otherDeductionAmount, String checkStatus,
        String spousalApprovalReceived, String employerApprovalReceived, String holdIndicator) {}
    /** Retain allowlisted audit values without postal or sensitive identity fields. */
    public record AuditRow(OffsetDateTime timestamp, String userId, String loanRef, String event,
        String before, String after, String correlationId) {}
    /** Retain actual open-loan identity and balances rather than inventing rows in the browser. */
    public record OutstandingLoan(String loanId, String contractNumber, LocalDate issuedDate,
        BigDecimal originalAmount, BigDecimal balance, String status) {}
}
