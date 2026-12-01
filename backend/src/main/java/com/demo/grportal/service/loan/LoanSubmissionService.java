package com.demo.grportal.service.loan;

import com.demo.grportal.api.ApiError;
import com.demo.grportal.api.loan.LoanSubmitRequest;
import com.demo.grportal.model.LoanAggregate;
import com.demo.grportal.repo.InMemoryLoanRepository;
import com.demo.grportal.service.calendar.BusinessDateProvider;
import com.demo.grportal.service.catalog.ContractQueryService;
import com.demo.grportal.service.context.LoanContextService;
import com.demo.grportal.stub.*;
import java.time.Duration;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import static com.demo.grportal.model.LoanAggregate.Status.*;

/** Revalidate current policy, reserve once, and retain immutable setup outcomes for every retry. */
@Service
public class LoanSubmissionService {
    private final InMemoryLoanRepository repository;
    private final LoanContextService contexts;
    private final BusinessDateProvider dates;
    private final LoanValidationService validation;
    private final SetupRecordMapper mapper;
    private final SetupStub stub;
    private final Duration window;
    private final com.demo.grportal.service.disbursement.DisbursementService disbursement;
    /** Inject only real process-local policy and state; background trigger scheduling remains outside setup work. */
    public LoanSubmissionService(InMemoryLoanRepository repository,LoanContextService contexts,BusinessDateProvider dates,
            LoanValidationService validation,SetupRecordMapper mapper,SetupStub stub,
            @Value("${loan.duplicate-window-minutes:10}") long minutes,
            com.demo.grportal.service.disbursement.DisbursementService disbursement) {
        this.repository=repository;this.contexts=contexts;this.dates=dates;this.validation=validation;
        this.disbursement=disbursement;this.mapper=mapper;this.stub=stub;this.window=Duration.ofMinutes(minutes);
    }
    /** Resolve same UUID before validation; wait for its original response outside registry locks. */
    public synchronized LoanAggregate.Outcome submit(LoanSubmitRequest r,String actor,String correlation) {
        var existing=repository.byRequest(r.clientRequestId());
        if(existing.isPresent()) return existing.get().original();
        if(r.contractNumber()==null || !r.contractNumber().matches("[A-Za-z0-9]{9}") || r.clientRequestId()==null)
            return failure(400,"MSG-14","Required request identity is missing or invalid.",correlation);
        LoanContextService.Context context;
        try { context=contexts.context(r.contractNumber(),correlation); }
        catch(ContractQueryService.NotFound error) { return failure(404,"CONTRACT_NOT_FOUND","Contract not found.",correlation); }
        catch(ContractQueryService.InvalidQuery error) { return failure(400,"INVALID_REQUEST","Invalid request.",correlation); }
        var state=dates.current();
        var errors=validation.validate(r,context,state);
        if(!errors.isEmpty()) return new LoanAggregate.Outcome(400,new LoanAggregate.Receipt(null,null,null,null,null,null,null,correlation,errors));
        var setup=mapper.map(r,context,state);
        var amount=(r.type()==2?context.quote().maximumAvailable():r.loanAmount()).setScale(2);
        String key=context.contract().contractNumber()+":"+r.type()+":"+amount.toPlainString();
        var reservation=repository.reserve(r.clientRequestId(),key,state.now(),window,(ref,generation)-> {
            var loan=new LoanAggregate(ref,r.clientRequestId(),generation,setup,state.now(),actor,correlation,
                r.tradeDate(),state.blackout().releaseDate(),amount,r.type());
            if(r.interestOverrideReason()!=null) loan.evidence("INTEREST_OVERRIDE",context.planRules().defaultInterestRate().toPlainString(),r.interestRate().toPlainString(),r.interestOverrideReason(),state.now());
            if(Boolean.TRUE.equals(r.spousalApprovalReceived())) loan.evidence("SPOUSAL_APPROVAL",null,"true",null,state.now());
            if(Boolean.TRUE.equals(r.employerApprovalReceived())) loan.evidence("EMPLOYER_APPROVAL",null,"true",null,state.now());
            return loan;
        });
        if(reservation.duplicateRef()!=null) return failure(409,"MSG-19","A matching loan request was submitted in the last 10 minutes ("+reservation.duplicateRef()+"). This duplicate was not submitted.",correlation);
        var loan=reservation.loan();
        if(!reservation.owner()) return loan.original();
        int http=202;
        List<ApiError.Message> messages=List.of();
        try {
            if(state.blackout().active()) {
                if(!repository.mutate(loan,l->l.transition(SUBMITTED,HELD_BLACKOUT,null,dates.current().now())))
                    throw new ResetDuringSetup();
            } else {
                var result=stub.setup(setup);
                var next=result.loanId()==null?REJECTED:LOAN_CREATED;
                if(!repository.mutate(loan,l->l.transition(SUBMITTED,next,result.loanId(),dates.current().now())))
                    throw new ResetDuringSetup();
                if(next==REJECTED) {http=422;messages=List.of(new ApiError.Message("SETUP_REJECTED",null,"The recordkeeping platform rejected this request: "+result.reason()));}
            }
        } catch(SetupStub.SetupTimeout error) {
            http=504;messages=List.of(new ApiError.Message("SETUP_TIMEOUT",null,"Loan setup timed out. No loan was created."));
            repository.mutate(loan,l->l.transition(SUBMITTED,REJECTED,null,dates.current().now()));
        } catch(ResetDuringSetup error) {
            http=409;messages=List.of(new ApiError.Message("DEMO_RESET",null,"Demo state was reset. This request was not completed."));
        } catch(RuntimeException error) {
            http=500;messages=List.of(new ApiError.Message("INTERNAL_ERROR",null,"Unable to complete request."));
            repository.mutate(loan,l->l.transition(SUBMITTED,REJECTED,null,dates.current().now()));
        }
        var outcome=new LoanAggregate.Outcome(http,loan.snapshot(correlation,messages));
        loan.complete(outcome);
        if(outcome.body().status()==LOAN_CREATED) disbursement.enqueue(loan);
        return outcome;
    }
    /** Return PII-free current status, leaving original submit evidence unchanged. */
    public Optional<LoanAggregate.Receipt> status(String ref,String correlation) {
        return repository.findByRef(ref).map(l->l.snapshot(correlation,List.of()));
    }
    /** Build fixed errors without reflecting untrusted input. */
    private LoanAggregate.Outcome failure(int http,String code,String text,String correlation) {
        return new LoanAggregate.Outcome(http,new LoanAggregate.Receipt(null,null,null,null,null,null,null,correlation,List.of(new ApiError.Message(code,null,text))));
    }
    /** Signal invalidated generation after setup returned. */
    private static class ResetDuringSetup extends RuntimeException {}
}
