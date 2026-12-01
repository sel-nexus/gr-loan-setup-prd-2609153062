package com.demo.grportal.model;

import com.demo.grportal.api.ApiError;
import java.math.BigDecimal;
import java.text.NumberFormat;
import java.util.Locale;

/** Keep controlled loan messages in one backend catalog. */
public enum MessageCode {
    MSG_03("Loan amounts do not match. Re-enter the amount."),
    MSG_04("Loan amount exceeds the maximum available of {max}."),
    MSG_05("Loan amount is below the plan minimum of {min}."),
    MSG_08("Enter an interest rate between 0.01% and 25.00%. A reason is required when overriding the default."),
    MSG_09("Enter a whole number of years from 1 to 5. Choose 10 Year Loan (residential) for a longer term."),
    MSG_10("Spousal approval is required for this plan."),
    MSG_11("Employer approval is required for this plan."),
    MSG_15("Owner address is not valid. This loan cannot be completed in the Portal. Process it through the standard mainframe procedure."),
    MSG_21("Other deduction must be 0.00 or more and less than the loan amount."),
    MSG_14("{Field} is required."),
    MSG_16("This contract is not eligible for a new loan: {reason}."),
    MSG_20("Trade date must be a business day within 60 days before or 30 days after the business date.");
    private final String template;
    /** Retain a fixed, non-reflective public template. */
    MessageCode(String template) { this.template = template; }
    /** Produce an exact field message with a caller-controlled substitution. */
    public ApiError.Message message(String field, String value) {
        return new ApiError.Message(name().replace('_','-'), field,
            template.replace("{Field}", value).replace("{max}",value).replace("{min}",value).replace("{reason}",value));
    }
    /** Format authoritative USD bounds consistently with the request UI. */
    public static String money(BigDecimal amount) { return NumberFormat.getCurrencyInstance(Locale.US).format(amount); }
}
