package com.demo.grportal.api.loan;

import com.fasterxml.jackson.core.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;

/** Carry explicit analyst inputs; never substitute missing business values. */
@JsonDeserialize(using = LoanSubmitRequest.Reader.class)
public record LoanSubmitRequest(UUID clientRequestId, String contractNumber, LocalDate tradeDate, Integer type,
        BigDecimal loanAmount, BigDecimal loanAmountConfirm, BigDecimal interestRate, String interestOverrideReason,
        Boolean payrollDeduction, Boolean autoTransfer, String loanUse, Integer years, String confirmationHandling,
        OtherDeduction otherDeduction, String checkStatus, Boolean spousalApprovalReceived, Boolean employerApprovalReceived) {
    /** Carry the independent deduction election without a server-side default amount. */
    public record OtherDeduction(Boolean apply, BigDecimal amount) {}
    /** Keep request identity and financial data out of incidental logging. */
    @Override public String toString() { return "LoanSubmitRequest[redacted]"; }
    /** Reject unknown keys and JSON coercions locally, without changing other APIs. */
    public static class Reader extends JsonDeserializer<LoanSubmitRequest> {
        private static final Set<String> KEYS = Set.of("clientRequestId", "contractNumber", "tradeDate", "type",
            "loanAmount", "loanAmountConfirm", "interestRate", "interestOverrideReason", "payrollDeduction", "autoTransfer",
            "loanUse", "years", "confirmationHandling", "otherDeduction", "checkStatus", "spousalApprovalReceived", "employerApprovalReceived");
        /** Read typed tokens directly so decimal precision and duplicate fields survive parsing.
         * Raises: JsonMappingException for malformed shape, coercion or forbidden fields.
         */
        @Override public LoanSubmitRequest deserialize(JsonParser parser, DeserializationContext context) throws IOException {
            try {
                Map<String, Object> values = object(parser, KEYS);
                Integer type = integer(values, "type");
                if (Integer.valueOf(2).equals(type) && (values.containsKey("loanAmount") || values.containsKey("loanAmountConfirm"))) throw new IllegalArgumentException();
                String id = text(values, "clientRequestId");
                if (id != null && !id.matches("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")) throw new IllegalArgumentException();
                String date = text(values, "tradeDate");
                if (date != null && !date.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) throw new IllegalArgumentException();
                Object deduction = values.get("otherDeduction");
                @SuppressWarnings("unchecked") Map<String,Object> d = deduction == null ? null : (Map<String,Object>) deduction;
                return new LoanSubmitRequest(id == null ? null : UUID.fromString(id), text(values,"contractNumber"),
                    date == null ? null : LocalDate.parse(date), type, decimal(values,"loanAmount"), decimal(values,"loanAmountConfirm"),
                    decimal(values,"interestRate"), text(values,"interestOverrideReason"), bool(values,"payrollDeduction"), bool(values,"autoTransfer"),
                    text(values,"loanUse"), integer(values,"years"), text(values,"confirmationHandling"),
                    d == null ? null : new OtherDeduction(bool(d,"apply"),decimal(d,"amount")), text(values,"checkStatus"),
                    bool(values,"spousalApprovalReceived"), bool(values,"employerApprovalReceived"));
            } catch (RuntimeException error) { throw JsonMappingException.from(parser, "Invalid request."); }
        }
        /** Parse a bounded allowlisted object and reject duplicate, array and nested policy inputs. */
        private Map<String,Object> object(JsonParser p, Set<String> keys) throws IOException {
            if (p.currentToken() != JsonToken.START_OBJECT) throw new IllegalArgumentException();
            Map<String,Object> values = new HashMap<>();
            while (p.nextToken() != JsonToken.END_OBJECT) {
                if (p.currentToken() != JsonToken.FIELD_NAME) throw new IllegalArgumentException();
                String key = p.currentName();
                if (!keys.contains(key) || values.containsKey(key)) throw new IllegalArgumentException();
                JsonToken token = p.nextToken();
                Object value = switch (token) {
                    case VALUE_NULL -> null;
                    case VALUE_STRING -> { String s = p.getText(); if (s.length() > 80) throw new IllegalArgumentException(); yield s; }
                    case VALUE_TRUE -> true;
                    case VALUE_FALSE -> false;
                    case VALUE_NUMBER_INT, VALUE_NUMBER_FLOAT -> { if (p.getTextLength() > 32) throw new IllegalArgumentException(); yield p.getDecimalValue(); }
                    case START_OBJECT -> { if (!key.equals("otherDeduction")) throw new IllegalArgumentException(); yield object(p, Set.of("apply","amount")); }
                    default -> throw new IllegalArgumentException();
                };
                values.put(key,value);
            }
            return values;
        }
        /** Require text rather than coercing numeric or boolean tokens. */
        private String text(Map<String,Object> m, String k) { return (String)m.get(k); }
        /** Require an actual JSON boolean and preserve absent values. */
        private Boolean bool(Map<String,Object> m, String k) { return (Boolean)m.get(k); }
        /** Require a decimal token without rounding or converting strings. */
        private BigDecimal decimal(Map<String,Object> m, String k) { return (BigDecimal)m.get(k); }
        /** Reject fractional and out-of-range integers rather than truncating them. */
        private Integer integer(Map<String,Object> m, String k) {
            BigDecimal value = decimal(m,k);
            if (value != null && value.scale() > 0) throw new IllegalArgumentException();
            return value == null ? null : value.intValueExact();
        }
    }
}
