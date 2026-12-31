package com.misp.mspellcompat.compat.biolith;

import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;

/**
 * Serializes MSpellCompat's OpenCL submissions and provides a circuit breaker for bounded Biolith
 * requests. The cooldown fast path is deliberately lock-free because worldgen can invoke this
 * method millions of times while the circuit is open.
 *
 * C2ME's own OpenCL queue remains separate.
 */
public final class BiolithGpuDispatch {
    private static final long TIMEOUT_WINDOW_NANOS = TimeUnit.SECONDS.toNanos(2);
    private static final long SUSPENSION_NANOS = TimeUnit.SECONDS.toNanos(3);
    private static final long HALF_OPEN_RETRY_DELAY_NANOS = TimeUnit.MILLISECONDS.toNanos(250);
    private static final int TIMEOUTS_TO_SUSPEND = 8;

    private static final Object CIRCUIT_LOCK = new Object();
    private static final AtomicLong TOTAL_TIMEOUTS = new AtomicLong();
    private static final AtomicLong QUEUE_REJECTIONS = new AtomicLong();
    private static final LongAdder SUSPENDED_FALLBACKS = new LongAdder();
    private static final AtomicLong CIRCUIT_TRIPS = new AtomicLong();
    private static final AtomicBoolean HALF_OPEN_PROBE_IN_FLIGHT = new AtomicBoolean();
    private static final ThreadLocal<Boolean> HALF_OPEN_PROBE_CALLER = new ThreadLocal<>();

    private static final ScheduledExecutorService EXECUTOR = Executors.newSingleThreadScheduledExecutor(
            new ThreadFactory() {
                @Override
                public Thread newThread(Runnable task) {
                    Thread thread = new Thread(task, "MSpellCompat-Biolith-OpenCL-Dispatch");
                    thread.setDaemon(true);
                    thread.setPriority(Math.max(Thread.MIN_PRIORITY, Thread.NORM_PRIORITY - 1));
                    return thread;
                }
            });

    private static long timeoutWindowStarted = System.nanoTime();
    private static int recentTimeouts;
    private static volatile long suspendedUntilNanos;

    private BiolithGpuDispatch() {}

    public static ScheduledFuture<?> schedule(Runnable task, long delay, TimeUnit unit) {
        return EXECUTOR.schedule(task, delay, unit);
    }

    /**
     * Fast-paths the overwhelmingly common enabled case and the CPU cooldown case without taking
     * CIRCUIT_LOCK. Once the cooldown expires, exactly one caller becomes a half-open probe; all
     * concurrent callers remain on CPU until that probe succeeds.
     */
    public static boolean shouldAttemptGpu() {
        long suspendedUntil = suspendedUntilNanos;
        if (suspendedUntil == 0L) {
            // During the tiny transition after a successful probe clears the deadline but before
            // it releases the probe flag, keep other workers on CPU rather than opening a herd.
            if (HALF_OPEN_PROBE_IN_FLIGHT.get()) {
                SUSPENDED_FALLBACKS.increment();
                return false;
            }
            return true;
        }

        long now = System.nanoTime();
        if (now < suspendedUntil) {
            SUSPENDED_FALLBACKS.increment();
            return false;
        }

        if (!HALF_OPEN_PROBE_IN_FLIGHT.compareAndSet(false, true)) {
            SUSPENDED_FALLBACKS.increment();
            return false;
        }

        HALF_OPEN_PROBE_CALLER.set(Boolean.TRUE);
        return true;
    }

    /** Called only after an admitted query actually obtains a usable GPU result. */
    public static void recordQuerySuccess() {
        if (!Boolean.TRUE.equals(HALF_OPEN_PROBE_CALLER.get())) return;
        HALF_OPEN_PROBE_CALLER.remove();
        if (!HALF_OPEN_PROBE_IN_FLIGHT.get()) return;

        long now = System.nanoTime();
        boolean resumed = false;
        synchronized (CIRCUIT_LOCK) {
            if (suspendedUntilNanos != 0L && now >= suspendedUntilNanos) {
                suspendedUntilNanos = 0L;
                timeoutWindowStarted = now;
                recentTimeouts = 0;
                resumed = true;
            }
        }
        HALF_OPEN_PROBE_IN_FLIGHT.set(false);
        if (resumed) {
            System.getLogger(BiolithGpuDispatch.class.getName()).log(
                    System.Logger.Level.INFO,
                    "[MSpellCompat] Biolith OpenCL half-open probe succeeded; GPU dispatch resumed");
        }
    }

    /** Releases a half-open probe that failed for a non-timeout reason, with a short retry delay. */
    public static void recordQueryFallback() {
        if (!Boolean.TRUE.equals(HALF_OPEN_PROBE_CALLER.get())) return;
        HALF_OPEN_PROBE_CALLER.remove();
        if (!HALF_OPEN_PROBE_IN_FLIGHT.get()) return;

        long now = System.nanoTime();
        synchronized (CIRCUIT_LOCK) {
            if (suspendedUntilNanos != 0L && now >= suspendedUntilNanos) {
                suspendedUntilNanos = now + HALF_OPEN_RETRY_DELAY_NANOS;
            }
        }
        HALF_OPEN_PROBE_IN_FLIGHT.set(false);
    }

    /** Records a query timeout and opens the circuit after repeated initialized-backend timeouts. */
    public static void recordTimeout(String stage, boolean backendInitialized) {
        TOTAL_TIMEOUTS.incrementAndGet();
        boolean callerWasProbe = Boolean.TRUE.equals(HALF_OPEN_PROBE_CALLER.get());
        if (callerWasProbe) HALF_OPEN_PROBE_CALLER.remove();
        boolean wasProbe = callerWasProbe && HALF_OPEN_PROBE_IN_FLIGHT.get();
        if (callerWasProbe && !wasProbe) return;

        if (!backendInitialized) {
            if (wasProbe) recordProbeFailureCooldown();
            return;
        }

        long now = System.nanoTime();
        boolean tripped = false;
        synchronized (CIRCUIT_LOCK) {
            if (wasProbe) {
                suspendedUntilNanos = now + SUSPENSION_NANOS;
                timeoutWindowStarted = now;
                recentTimeouts = 0;
                CIRCUIT_TRIPS.incrementAndGet();
                tripped = true;
            } else {
                if (suspendedUntilNanos != 0L && now < suspendedUntilNanos) return;
                if (now - timeoutWindowStarted > TIMEOUT_WINDOW_NANOS) {
                    timeoutWindowStarted = now;
                    recentTimeouts = 0;
                }
                recentTimeouts++;
                if (recentTimeouts >= TIMEOUTS_TO_SUSPEND) {
                    suspendedUntilNanos = now + SUSPENSION_NANOS;
                    recentTimeouts = 0;
                    CIRCUIT_TRIPS.incrementAndGet();
                    tripped = true;
                }
            }
        }

        if (tripped) {
            HALF_OPEN_PROBE_IN_FLIGHT.set(false);
            System.getLogger(BiolithGpuDispatch.class.getName()).log(
                    System.Logger.Level.WARNING,
                    "[MSpellCompat] Temporarily routing Biolith {0} requests to the original CPU implementation for {1} ms after repeated OpenCL request timeouts; GPU dispatch will retry automatically",
                    stage,
                    TimeUnit.NANOSECONDS.toMillis(SUSPENSION_NANOS));
        }
    }

    private static void recordProbeFailureCooldown() {
        long now = System.nanoTime();
        synchronized (CIRCUIT_LOCK) {
            suspendedUntilNanos = now + HALF_OPEN_RETRY_DELAY_NANOS;
        }
        HALF_OPEN_PROBE_IN_FLIGHT.set(false);
    }

    /** True when a previously queued batch must be completed through the CPU fallback. */
    public static boolean isCoolingDown() {
        long suspendedUntil = suspendedUntilNanos;
        return suspendedUntil != 0L && System.nanoTime() < suspendedUntil;
    }

    /** Counts queued requests that were explicitly rejected while the circuit was open. */
    public static void recordCooldownFallbacks(int count) {
        if (count > 0) SUSPENDED_FALLBACKS.add(count);
    }

    public static void recordQueueRejection() {
        QUEUE_REJECTIONS.incrementAndGet();
    }

    public static String statusSummary() {
        long suspendedUntil = suspendedUntilNanos;
        long remaining = Math.max(0L, suspendedUntil - System.nanoTime());
        return "requestTimeouts=" + TOTAL_TIMEOUTS.get()
                + ",queueRejections=" + QUEUE_REJECTIONS.get()
                + ",circuitTrips=" + CIRCUIT_TRIPS.get()
                + ",halfOpenProbe=" + HALF_OPEN_PROBE_IN_FLIGHT.get()
                + ",cpuFallbackDuringCooldown=" + SUSPENDED_FALLBACKS.sum()
                + ",cooldownRemainingMs=" + TimeUnit.NANOSECONDS.toMillis(remaining);
    }
}
