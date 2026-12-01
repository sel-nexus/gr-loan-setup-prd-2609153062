package com.demo.grportal.api.loan;

import com.demo.grportal.api.ApiError;
import com.demo.grportal.config.CorrelationFilter;
import com.demo.grportal.service.loan.LoanSubmissionService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import java.security.Principal;

/** Delegate protected setup and safe status reads without exposing internal aggregate or setup data. */
@RestController
@RequestMapping("/api/loans")
public class LoanController {
    private final LoanSubmissionService service;
    /** Inject the authoritative submission boundary. */
    public LoanController(LoanSubmissionService service) { this.service=service; }
    /** Return original HTTP, body and correlation for every repeat UUID. */
    @PostMapping @PreAuthorize("hasRole('LOAN_SETUP')")
    public ResponseEntity<?> submit(@RequestBody LoanSubmitRequest body,Principal actor,HttpServletRequest request,jakarta.servlet.http.HttpServletResponse response) {
        var result=service.submit(body,actor.getName(),(String)request.getAttribute(CorrelationFilter.ATTRIBUTE));
        response.setHeader(CorrelationFilter.HEADER,result.body().correlationId());
        if(result.httpStatus()>=400 && result.body().loanRef()==null)
            return ResponseEntity.status(result.httpStatus())
                .body(new ApiError(result.body().correlationId(),result.body().messages()));
        return ResponseEntity.status(result.httpStatus()).body(result.body());
    }
    /** Authorize before lookup and return a fixed PII-free not-found error. */
    @GetMapping("/{loanRef}") @PreAuthorize("hasAnyRole('LOAN_SETUP','LOAN_SUPPORT')")
    public ResponseEntity<?> status(@PathVariable String loanRef,HttpServletRequest request) {
        var result=service.status(loanRef,(String)request.getAttribute(CorrelationFilter.ATTRIBUTE));
        return result.isPresent()?ResponseEntity.ok(result.get()):ResponseEntity.status(404).body(ApiError.of(request,"LOAN_NOT_FOUND","Loan not found."));
    }
}
