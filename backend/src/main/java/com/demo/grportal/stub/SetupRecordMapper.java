package com.demo.grportal.stub;

import com.demo.grportal.api.loan.LoanSubmitRequest;
import com.demo.grportal.model.SetupRecord;
import com.demo.grportal.service.calendar.BusinessDateProvider;
import com.demo.grportal.service.context.LoanContextService;
import com.demo.grportal.service.loan.*;
import java.math.BigDecimal;
import java.time.format.DateTimeFormatter;
import org.springframework.stereotype.Component;

/** Build a canonical snapshot from explicit inputs and authoritative policy only. */
@Component
public class SetupRecordMapper {
    private final RepaymentService repayment;
    private final LoanValidationService validation;
    /** Inject good-order validation and repayment, without setup or submission side effects. */
    public SetupRecordMapper(RepaymentService repayment, LoanValidationService validation) { this.repayment=repayment; this.validation=validation; }
    /** Map only complete good-order requests using server-owned owner and plan policy.
     * Raises: IllegalArgumentException for invalid inputs, address, controls or approvals.
     */
    public SetupRecord map(LoanSubmitRequest r, LoanContextService.Context c, BusinessDateProvider.DateState state) {
        if (!validation.validate(r,c,state).isEmpty() || c.planRules()==null) throw new IllegalArgumentException("Invalid loan request.");
        var terms=repayment.derive(c.planRules().loanType(),r.loanUse(),r.years());
        var owner=c.owner();
        return new SetupRecord(r.contractNumber(),r.tradeDate().format(DateTimeFormatter.ofPattern("MMddyyyy")),"***",
            r.type()==0 ? 1 : 0,r.type()==0 ? r.loanAmount() : null,r.interestRate(),yn(r.payrollDeduction()),yn(r.autoTransfer()),
            terms.loanType(),terms.termYears(),terms.paymentFrequency(),terms.repayOption(),terms.numberOfPayments(),1,r.confirmationHandling(),
            0,owner.name(),owner.address1(),owner.address2(),owner.city(),owner.state(),owner.zip(),
            r.otherDeduction().apply() ? r.otherDeduction().amount() : BigDecimal.ZERO,"PRINT".equals(r.checkStatus()) ? "P" : "H",
            c.planRules().employerApprovalRequired() ? yn(r.employerApprovalReceived()) : null,
            "N","N",yn(state.blackout().active()));
    }
    /** Translate an explicit boolean election to the mainframe flag. */
    private String yn(boolean value) { return value ? "Y" : "N"; }
}
