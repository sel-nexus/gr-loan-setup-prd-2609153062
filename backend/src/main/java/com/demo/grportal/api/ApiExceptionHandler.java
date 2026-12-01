package com.demo.grportal.api;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Map trust-boundary failures to fixed safe JSON without reflected credential values. */
@RestControllerAdvice
public class ApiExceptionHandler {
    /** Treat missing, oversized, malformed and unknown credential fields uniformly. */
    @ExceptionHandler({MethodArgumentNotValidException.class, HttpMessageNotReadableException.class})
    public ResponseEntity<ApiError> invalidRequest(Exception ignored, HttpServletRequest request) {
        return ResponseEntity.badRequest().body(ApiError.of(request, "INVALID_REQUEST", "Invalid request."));
    }
    /** Hide whether a supplied user identifier exists. */
    @ExceptionHandler(BadCredentialsException.class)
    public ResponseEntity<ApiError> invalidLogin(BadCredentialsException ignored, HttpServletRequest request) {
        return ResponseEntity.status(401).body(ApiError.of(request, "INVALID_LOGIN", "Invalid user ID or password."));
    }
    /** Preserve forbidden responses for method-level authorization failures. */
    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ApiError> forbidden(AccessDeniedException ignored, HttpServletRequest request) {
        return ResponseEntity.status(403).body(ApiError.of(request, "ACCESS_DENIED", "Access denied."));
    }
    /** Suppress unexpected implementation details at the final API error boundary. */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiError> unexpected(Exception ignored, HttpServletRequest request) {
        return ResponseEntity.internalServerError().body(ApiError.of(request, "INTERNAL_ERROR", "Unable to complete request."));
    }
}
