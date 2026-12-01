package com.demo.grportal.model;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.math.BigDecimal;

/** Carry a separate canonical setup snapshot, not browser policy or confirmation inputs. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record SetupRecord(String contractNumber, String tradeDate, String fundId, int fundFlag, BigDecimal amount,
    BigDecimal interestRate, String payrollDeduction, String autoTransfer, String loanType, int termYears,
    String paymentFrequency, int repayOption, int numberOfPayments, int upFrontInterest, String confirmationHandling,
    int otherPayee, String payeeName, String payeeAddress1, String payeeAddress2, String payeeCity, String payeeState,
    String payeeZip, BigDecimal otherDeductionAmount, String checkStatus, String employerApproval,
    String specialCheckHandling, String sendAgentNotification, String holdIndicator) {
    /** Avoid logging participant and financial details through record diagnostics. */
    @Override public String toString() { return "SetupRecord[redacted]"; }
}
