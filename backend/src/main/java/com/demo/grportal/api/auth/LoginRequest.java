package com.demo.grportal.api.auth;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Bound credential input without including secrets in diagnostic representations. */
public record LoginRequest(@NotBlank @Size(max = 80) String userId,
                           @NotBlank @Size(max = 128) String password) {
    /** Avoid accidental credential disclosure by logging or debugger summaries. */
    @Override
    public String toString() {
        return "LoginRequest[credentials redacted]";
    }
}
