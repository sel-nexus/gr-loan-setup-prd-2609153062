package com.demo.grportal.service.loan;

import com.demo.grportal.api.ApiError;
import com.demo.grportal.api.loan.LoanSubmitRequest;
import com.demo.grportal.model.MessageCode;
import com.demo.grportal.service.calendar.*;
import com.demo.grportal.service.context.LoanContextService;
import java.math.BigDecimal;
import java.util.*;
import org.springframework.stereotype.Service;
import static com.demo.grportal.model.MessageCode.*;

/** Validate a complete good-order request in screen order against fresh authoritative context and time. */
@Service
public class LoanValidationService {
    public static final Set<String> REASONS = Set.of("Plan amendment","Rate error","Management approval","Other");
    private final BusinessCalendarService calendar;
    private final RepaymentService repayment;
    /** Inject the existing shared calendar and deterministic term derivation. */
    public LoanValidationService(BusinessCalendarService calendar, RepaymentService repayment) { this.calendar=calendar; this.repayment=repayment; }
    /** Return ordered errors for every visible field and reject hidden-input tampering.
     * Args: context and state must be server-owned fresh snapshots, never client policy.
     * Returns: Immutable messages in screen order, including payee, controls and approvals.
     */
    public List<ApiError.Message> validate(LoanSubmitRequest r, LoanContextService.Context context, BusinessDateProvider.DateState state) {
        List<ApiError.Message> errors = new ArrayList<>();
        if (r.clientRequestId()==null) errors.add(MSG_14.message("clientRequestId","Client Request ID"));
        if (r.contractNumber()==null || !r.contractNumber().matches("[A-Za-z0-9]{9}") || !r.contractNumber().equals(context.contract().contractNumber()))
            errors.add(MSG_14.message("contractNumber","Contract Number"));
        if (!context.eligibility().eligible()) errors.add(MSG_16.message(null,context.eligibility().reason()));
        if (!calendar.isValidTradeDate(r.tradeDate(),state)) errors.add(MSG_20.message("tradeDate",""));
        if (!Integer.valueOf(0).equals(r.type()) && !Integer.valueOf(2).equals(r.type())) errors.add(MSG_14.message("type","Type"));
        if (Integer.valueOf(0).equals(r.type())) {
            BigDecimal amount = r.loanAmount();
            if (!decimal(amount)) errors.add(MSG_14.message("loanAmount","Loan Amount ($)"));
            else if (context.quote()!=null) {
                if (amount.compareTo(context.quote().maximumAvailable())>0) errors.add(MSG_04.message("loanAmount",MessageCode.money(context.quote().maximumAvailable())));
                else if (amount.compareTo(context.quote().minimumLoanAmount())<0) errors.add(MSG_05.message("loanAmount",MessageCode.money(context.quote().minimumLoanAmount())));
            }
            if (!decimal(r.loanAmountConfirm()) || amount==null || amount.compareTo(r.loanAmountConfirm())!=0) errors.add(MSG_03.message("loanAmountConfirm",""));
        } else if (Integer.valueOf(2).equals(r.type()) && (r.loanAmount()!=null || r.loanAmountConfirm()!=null)) {
            errors.add(MSG_14.message("type","Type 2 without amount fields"));
        }
        BigDecimal rate = r.interestRate();
        boolean changed = context.planRules()!=null && rate!=null && rate.compareTo(context.planRules().defaultInterestRate())!=0;
        if (!decimal(rate) || rate.compareTo(new BigDecimal("0.01"))<0 || rate.compareTo(new BigDecimal("25.00"))>0)
            errors.add(MSG_08.message("interestRate",""));
        if ((changed && !REASONS.contains(r.interestOverrideReason()==null ? "" : r.interestOverrideReason())) || (!changed && r.interestOverrideReason()!=null))
            errors.add(MSG_08.message("interestOverrideReason",""));
        if (r.payrollDeduction()==null) errors.add(MSG_14.message("payrollDeduction","Payroll Deduction"));
        if (r.autoTransfer()==null) errors.add(MSG_14.message("autoTransfer","Auto Transfer"));
        try { repayment.termYears(r.loanUse(),r.years()); }
        catch (IllegalArgumentException error) { errors.add(MSG_09.message("OTHER".equals(r.loanUse()) ? "years" : "loanUse","")); }
        if (!Set.of("0","1","2").contains(r.confirmationHandling()==null ? "" : r.confirmationHandling())) errors.add(MSG_14.message("confirmationHandling","Confirmation Handling"));
        if (context.owner()==null || !context.owner().validAddress()) errors.add(MSG_15.message("owner",""));
        var deduction=r.otherDeduction();
        if (deduction==null || deduction.apply()==null) errors.add(MSG_14.message("otherDeduction","Other Deduction Amount"));
        else if (!deduction.apply()) {
            if (deduction.amount()!=null) errors.add(MSG_21.message("otherDeductionAmount",""));
        } else {
            BigDecimal limit=Integer.valueOf(2).equals(r.type()) && context.quote()!=null ? context.quote().maximumAvailable() : r.loanAmount();
            if (!decimal(deduction.amount()) || deduction.amount().signum()<0 || limit==null || deduction.amount().compareTo(limit)>=0)
                errors.add(MSG_21.message("otherDeductionAmount",""));
        }
        if (!Set.of("PRINT","HOLD").contains(r.checkStatus()==null ? "" : r.checkStatus())) errors.add(MSG_14.message("checkStatus","Check Status"));
        boolean spousal=context.planRules()!=null && "Y".equals(context.planRules().erisaIndicator());
        boolean employer=context.planRules()!=null && context.planRules().employerApprovalRequired();
        if (spousal ? !Boolean.TRUE.equals(r.spousalApprovalReceived()) : r.spousalApprovalReceived()!=null)
            errors.add(MSG_10.message("spousalApprovalReceived",""));
        if (employer ? !Boolean.TRUE.equals(r.employerApprovalReceived()) : r.employerApprovalReceived()!=null)
            errors.add(MSG_11.message("employerApprovalReceived",""));
        return List.copyOf(errors);
    }
    /** Reject excess precision instead of rounding submitted decimals. */
    private boolean decimal(BigDecimal value) { return value!=null && value.scale()<=2 && value.precision()<=16; }
}
