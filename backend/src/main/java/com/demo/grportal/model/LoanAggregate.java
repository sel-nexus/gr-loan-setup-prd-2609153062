package com.demo.grportal.model;

import com.demo.grportal.api.ApiError;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;

/** Guard ephemeral lifecycle and retain the first submission response independently of live status. */
public final class LoanAggregate {
    /** Enumerate only the supported public lifecycle. */
    public enum Status { SUBMITTED, LOAN_CREATED, HELD_BLACKOUT, REJECTED, DISB_TRIGGERED, DISB_FAILED }
    /** Retain immutable, PII-free HTTP evidence for retries. */
    public record Receipt(String loanRef, String loanId, Status status, LocalDate tradeDate, BigDecimal amount,
            Integer type, LocalDate releaseDate, String correlationId, List<ApiError.Message> messages) {
        public Receipt { messages=List.copyOf(messages); }
    }
    /** Preserve original HTTP status as well as body and correlation. */
    public record Outcome(int httpStatus, Receipt body) {}
    /** Record typed internal audit evidence without arbitrary request details. */
    public record Event(OffsetDateTime timestamp, String userId, String loanRef, String event, String before,
            String after, String reason, String correlationId) {}
    public final String loanRef;
    public final UUID clientRequestId;
    public final long generation;
    public final SetupRecord setupRecord;
    public final OffsetDateTime submittedAt;
    private final String actor, correlation;
    private final LocalDate tradeDate, releaseDate;
    private final BigDecimal amount;
    private final int type;
    private Status status=Status.SUBMITTED;
    private String loanId;
    private boolean triggerClaimed, replayClaimed;
    private int attempts;
    private OffsetDateTime updatedAt;
    private final List<Event> events=new ArrayList<>();
    private final CompletableFuture<Outcome> original=new CompletableFuture<>();
    /** Capture immutable setup, financial values and submit audit at reservation time. */
    public LoanAggregate(String ref, UUID id, long generation, SetupRecord setup, OffsetDateTime now,
            String actor, String correlation, LocalDate tradeDate, LocalDate releaseDate, BigDecimal amount, int type) {
        this.loanRef=ref;this.clientRequestId=id;this.generation=generation;this.setupRecord=setup;
        this.submittedAt=now;this.updatedAt=now;this.actor=actor;this.correlation=correlation;
        this.tradeDate=tradeDate;this.releaseDate=releaseDate;this.amount=amount;this.type=type;
        evidence("LOAN_SUBMITTED",null,Status.SUBMITTED.name(),null,now);
    }
    /** Append allowlisted approval/override evidence while submission is still being prepared. */
    public synchronized void evidence(String event,String before,String after,String reason,OffsetDateTime now) {
        if (!Set.of("LOAN_SUBMITTED","INTEREST_OVERRIDE","SPOUSAL_APPROVAL","EMPLOYER_APPROVAL","STATUS_TRANSITION").contains(event))
            throw new IllegalArgumentException("Unsupported audit event.");
        events.add(new Event(now,actor,loanRef,event,before,after,reason,correlation));
    }
    /** Apply legal expected-state transitions and append audit in the same monitor.
     * Returns: False when another operation already changed the expected state.
     * Raises: IllegalArgumentException for illegal lifecycle edges or missing creation identity.
     */
    public synchronized boolean transition(Status expected,Status next,String id,OffsetDateTime now) {
        return transition(expected,next,id,now,null);
    }
    /** Attach a controlled failure reason to an atomic lifecycle audit. */
    public synchronized boolean transition(Status expected,Status next,String id,OffsetDateTime now,String reason) {
        if(status!=expected) return false;
        boolean legal=switch(expected) {
            case SUBMITTED -> Set.of(Status.LOAN_CREATED,Status.HELD_BLACKOUT,Status.REJECTED).contains(next);
            case LOAN_CREATED -> next==Status.DISB_TRIGGERED || next==Status.DISB_FAILED;
            case DISB_FAILED -> next==Status.DISB_TRIGGERED || next==Status.DISB_FAILED;
            default -> false;
        };
        if(!legal || (next==Status.LOAN_CREATED && (id==null || !id.matches("LN[0-9]{7}"))))
            throw new IllegalArgumentException("Invalid lifecycle transition.");
        if(next==Status.LOAN_CREATED) loanId=id;
        status=next;updatedAt=now;evidence("STATUS_TRANSITION",expected.name(),next.name(),reason,now);return true;
    }
    /** Restore packaged history once into the same guarded truth used by replay and status. */
    public LoanAggregate(ActivityRecord history, long generation) {
        this.loanRef=history.loanRef();this.clientRequestId=UUID.nameUUIDFromBytes(loanRef.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        this.generation=generation;this.setupRecord=null;this.submittedAt=history.submittedAt();
        this.updatedAt=history.submittedAt();this.actor=history.audit().getFirst().userId();
        this.correlation=history.audit().getFirst().correlationId();this.tradeDate=LocalDate.parse(history.setupRecord().tradeDate(),java.time.format.DateTimeFormatter.ofPattern("MMddyyyy"));
        this.releaseDate=null;this.amount=history.amount();this.type=history.type();
        this.status=Status.valueOf(history.status());this.loanId=history.loanId();
        history.audit().forEach(row->events.add(new Event(row.timestamp(),row.userId(),loanRef,row.event(),row.before(),row.after(),null,row.correlationId())));
    }
    /** Claim a failed replay atomically; concurrent callers cannot both start work. */
    public synchronized boolean claimReplay(String userId,String correlationId,OffsetDateTime now) {
        if(status!=Status.DISB_FAILED || replayClaimed) return false;
        replayClaimed=true;
        events.add(new Event(now,userId,loanRef,"DISBURSEMENT_REPLAY",status.name(),status.name(),null,correlationId));
        return true;
    }
    /** Release the replay claim after its actual bounded outcome. */
    public synchronized void releaseReplay() { replayClaimed=false; }
    /** Attribute replay transitions to the support actor without rewriting submission evidence. */
    public synchronized boolean replayTransition(Status next,OffsetDateTime now,String reason,String userId,String correlationId) {
        if(status!=Status.DISB_FAILED || !replayClaimed) return false;
        if(next!=Status.DISB_TRIGGERED && next!=Status.DISB_FAILED) throw new IllegalArgumentException("Invalid replay transition.");
        status=next;updatedAt=now;
        events.add(new Event(now,userId,loanRef,"STATUS_TRANSITION",Status.DISB_FAILED.name(),next.name(),reason,correlationId));
        return true;
    }
    /** Claim automatic work once, only for a created loan. */
    public synchronized boolean claimTrigger() {
        if(status!=Status.LOAN_CREATED || triggerClaimed) return false;
        triggerClaimed=true;return true;
    }
    /** Retain actual attempt count for operational evidence. */
    public synchronized void attemptStarted() {attempts++;}
    /** Read the number of attempts started. */
    public synchronized int attempts() {return attempts;}
    /** Read current lifecycle without a transport snapshot. */
    public synchronized Status status() {return status;}
    /** Read safe submission correlation for worker diagnostics. */
    public String correlation() {return correlation;}
    /** Read a coherent public snapshot with no contract or party PII. */
    public synchronized Receipt snapshot(String responseCorrelation,List<ApiError.Message> messages) {
        return new Receipt(loanRef,loanId,status,tradeDate,amount,type,releaseDate,responseCorrelation,messages);
    }
    /** Return a stable disbursement key only after an ID was issued. */
    public synchronized String idempotencyKey() { return loanId==null ? null : loanId+"-DISB"; }
    /** Return immutable chronological audit evidence for the later support adapter. */
    public synchronized List<Event> events() { return List.copyOf(events); }
    /** Read the last guarded state change instant. */
    public synchronized OffsetDateTime updatedAt() { return updatedAt; }
    /** Complete original response once; later lifecycle changes cannot rewrite it. */
    public void complete(Outcome outcome) { original.complete(outcome); }
    /** Wait outside repository locks for the first caller's exact result. */
    public Outcome original() { return original.join(); }
}
