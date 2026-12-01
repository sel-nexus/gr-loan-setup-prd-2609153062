package com.demo.grportal.config;

import java.time.*;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;

/** Supply real UTC instants unless explicitly overridden, always in New York. */
public final class MutableClock extends Clock {
    public static final ZoneId ZONE = ZoneId.of("America/New_York");
    private final Clock delegate;
    private final AtomicReference<Instant> override = new AtomicReference<>();
    /** Delegate production time to the system UTC clock. */
    public MutableClock() { this(Clock.systemUTC()); }
    /** Inject a deterministic fallback for tests without changing the business zone. */
    public MutableClock(Clock delegate) { this.delegate = Objects.requireNonNull(delegate); }
    /** Report the authoritative business zone, never the host zone. */
    @Override public ZoneId getZone() { return ZONE; }
    /** Keep the business zone invariant even when a caller requests a different zone. */
    @Override public Clock withZone(ZoneId zone) { Objects.requireNonNull(zone); return this; }
    /** Read one override snapshot or delegate to advancing real time. */
    @Override public Instant instant() { var value = override.get(); return value == null ? delegate.instant() : value; }
    /** Replace the demo instant atomically; reject null rather than silently resetting. */
    public void setOverride(Instant instant) { override.set(Objects.requireNonNull(instant)); }
    /** Restore the original advancing time source. */
    public void clearOverride() { override.set(null); }
}
