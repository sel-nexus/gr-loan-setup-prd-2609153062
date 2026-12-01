package com.demo.grportal.api.loan;

import com.demo.grportal.api.ApiError;
import com.demo.grportal.config.CorrelationFilter;
import com.demo.grportal.service.audit.AuditService;
import com.demo.grportal.service.disbursement.DisbursementService;
import jakarta.servlet.http.HttpServletRequest;
import java.security.Principal;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/** Delegate authorized audit and replay without exposing setup records or participant data. */
@RestController
@RequestMapping("/api/loans")
public class SupportController {
    private final AuditService audit;
    private final DisbursementService disbursement;
    /** Inject evidence and the same bounded trigger used by automatic creation. */
    public SupportController(AuditService audit,DisbursementService disbursement) { this.audit=audit;this.disbursement=disbursement; }
    /** Authorize before lookup and retain every required audit row field. */
    @GetMapping("/{loanRef}/audit") @PreAuthorize("hasAnyRole('LOAN_SETUP','LOAN_SUPPORT')")
    public ResponseEntity<?> audit(@PathVariable String loanRef,HttpServletRequest request) {
        var result=audit.audit(loanRef);
        return result.isPresent()?ResponseEntity.ok(result.get()):ResponseEntity.status(404).body(ApiError.of(request,"LOAN_NOT_FOUND","Loan not found."));
    }
    /** Reject unexpected bodies; return the actual replay result with support correlation. */
    @PostMapping("/{loanRef}/disbursement/replay") @PreAuthorize("hasRole('LOAN_SUPPORT')")
    public ResponseEntity<?> replay(@PathVariable String loanRef,@RequestBody(required=false) Map<String,Object> body,
            Principal actor,HttpServletRequest request) {
        if(body!=null && !body.isEmpty()) return ResponseEntity.badRequest().body(ApiError.of(request,"INVALID_REQUEST","Invalid request."));
        var result=disbursement.replay(loanRef,actor.getName(),(String)request.getAttribute(CorrelationFilter.ATTRIBUTE));
        if(result==null) return ResponseEntity.status(404).body(ApiError.of(request,"LOAN_NOT_FOUND","Loan not found."));
        if(result.httpStatus()==409) return ResponseEntity.status(409).body(ApiError.of(request,"REPLAY_CONFLICT","Replay allowed only for DISB_FAILED loans."));
        return ResponseEntity.status(result.httpStatus()).body(result.body());
    }
}
