package com.demo.grportal.api;

import java.util.List;
import jakarta.servlet.http.HttpServletRequest;
import com.demo.grportal.config.CorrelationFilter;

/** Carry controlled public errors without echoing submitted values. */
public record ApiError(String correlationId, List<Message> messages) {
    /** Describe a safe actionable error and its optional field. */
    public record Message(String code, String field, String text) {}

    /** Build one controlled error using the request correlation identity. */
    public static ApiError of(HttpServletRequest request, String code, String text) {
        return new ApiError((String) request.getAttribute(CorrelationFilter.ATTRIBUTE),
                List.of(new Message(code, null, text)));
    }
}
