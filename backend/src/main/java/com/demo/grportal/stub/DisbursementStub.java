package com.demo.grportal.stub;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;
import org.springframework.stereotype.Component;

/** Simulate bounded, cooperative in-process acceptance without writing from late calls. */
@Component
public class DisbursementStub {
    public enum Mode { SUCCESS, FAIL_ALWAYS, FAIL_THEN_SUCCEED, SLOW }
    /** Retain one synthetic acceptance per stable key, without party information. */
    public record Disbursement(String idempotencyKey,String loanId,BigDecimal amount,OffsetDateTime acceptedAt,long generation) {}
    /** Carry the cancellation epoch and deadline into the guarded commit. */
    public record Attempt(long epoch,long deadline) {}
    private final Map<String,Disbursement> records=new ConcurrentHashMap<>();
    private volatile Mode mode=Mode.SUCCESS;
    private volatile long latencyMs=3000;
    private long epoch;
    /** Capture mode and reset epoch before a cooperative attempt; never write here.
     * Raises: TimeoutException on expiry, CancellationException on invalidation.
     */
    public Attempt attempt(boolean replay,long timeoutMs,BooleanSupplier active) throws InterruptedException,TimeoutException {
        final Mode selected;final long latency,version;
        synchronized(this) {selected=mode;latency=latencyMs;version=epoch;}
        long deadline=System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(timeoutMs);
        long finish=System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(selected==Mode.SLOW?latency:0);
        while(true) {
            if(Thread.currentThread().isInterrupted() || !active.getAsBoolean() || !current(version)) throw new CancellationException();
            long now=System.nanoTime();
            if(now>=deadline) throw new TimeoutException();
            if(now>=finish) break;
            TimeUnit.NANOSECONDS.sleep(Math.min(TimeUnit.MILLISECONDS.toNanos(10),Math.min(finish-now,deadline-now)));
        }
        if(selected==Mode.FAIL_ALWAYS || (selected==Mode.FAIL_THEN_SUCCEED && !replay)) throw new IllegalStateException("Synthetic trigger failure.");
        return new Attempt(version,deadline);
    }
    /** Commit only under the repository reset guard and the captured stub epoch. */
    public synchronized boolean accept(Attempt attempt,String key,BigDecimal amount,OffsetDateTime now,long generation) {
        if(attempt.epoch()!=epoch || System.nanoTime()>=attempt.deadline() || Thread.currentThread().isInterrupted()) return false;
        records.computeIfAbsent(key,k->new Disbursement(k,k.substring(0,k.length()-5),amount,now,generation));return true;
    }
    /** Return whether an attempt still belongs to this stub generation. */
    private synchronized boolean current(long version) {return epoch==version;}
    /** Change later attempt behavior without rewriting existing acceptance. */
    public synchronized void setMode(Mode value,long latency) {
        if(value==null || latency<0) throw new IllegalArgumentException("Invalid trigger mode.");
        mode=value;latencyMs=latency;
    }
    /** Read immutable acceptance evidence, optionally filtered by issued identity. */
    public synchronized List<Disbursement> list(String loanId) {
        return records.values().stream().filter(r->loanId==null || r.loanId().equals(loanId)).sorted(Comparator.comparing(Disbursement::idempotencyKey)).toList();
    }
    /** Invalidate pending attempts and restore empty default runtime evidence. */
    public synchronized void reset() {epoch++;records.clear();mode=Mode.SUCCESS;latencyMs=3000;}
}
