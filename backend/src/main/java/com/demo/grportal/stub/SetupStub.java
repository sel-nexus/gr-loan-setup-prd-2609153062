package com.demo.grportal.stub;

import com.demo.grportal.model.SetupRecord;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.stereotype.Component;

/** Execute deterministic in-process setup with no worker, network or late timeout completion. */
@Component
public class SetupStub {
    public enum Mode { SUCCESS, REJECT, TIMEOUT }
    /** Carry only a created identity or a safe fixed reason. */
    public record Result(String loanId,String reason) {}
    private volatile Mode mode=Mode.SUCCESS;
    private final AtomicInteger sequence=new AtomicInteger(7000000);
    /** Apply a mode to later calls; ongoing calls retain their selected outcome. */
    public void setMode(Mode value) { mode=java.util.Objects.requireNonNull(value); }
    /** Restore deterministic success without reusing already issued identities. */
    public void reset() { mode=Mode.SUCCESS; }
    /** Return a bounded local outcome; timeout has no sleeping task capable of issuing an ID later. */
    public Result setup(SetupRecord record) {
        Mode selected=mode;
        if(selected==Mode.TIMEOUT) throw new SetupTimeout();
        if(selected==Mode.REJECT) return new Result(null,"Request rejected by the demonstration recordkeeping platform.");
        if("Y".equals(record.holdIndicator())) throw new IllegalArgumentException("Held setup must not be invoked.");
        int id=sequence.incrementAndGet();
        if(id>9999999) throw new IllegalStateException("Loan identity capacity exceeded.");
        return new Result("LN"+String.format(Locale.ROOT,"%07d",id),null);
    }
    /** Signal a definitive local timeout without exposing implementation diagnostics. */
    public static class SetupTimeout extends RuntimeException {}
}
