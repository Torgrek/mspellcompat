package com.misp.mspellcompat.compat.biolith;

import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;

/** Optional, low-overhead counters for diagnosing Biolith's CPU fallback path. */
public final class BiolithSearchDiagnostics {
    private static volatile boolean enabled;

    private static final LongAdder CACHE_LOOKUPS = new LongAdder();
    private static final LongAdder CACHE_HITS = new LongAdder();
    private static final LongAdder CACHE_MISSES = new LongAdder();
    private static final LongAdder CACHE_SLOT_CONFLICTS = new LongAdder();
    private static final LongAdder CACHE_STORES = new LongAdder();
    private static final LongAdder CACHE_SLOT_REPLACEMENTS = new LongAdder();

    private static final LongAdder FAST_SEARCH_CALLS = new LongAdder();
    private static final LongAdder FAST_SEARCH_SUCCESSES = new LongAdder();
    private static final LongAdder FAST_SEARCH_FALLBACKS = new LongAdder();
    private static final LongAdder FAST_SEARCH_TOTAL_NANOS = new LongAdder();
    private static final LongAdder FAST_SEARCH_DISTANCE_EVALUATIONS = new LongAdder();
    private static final AtomicLong FAST_SEARCH_MAX_NANOS = new AtomicLong();

    private BiolithSearchDiagnostics() {
    }

    public static boolean isEnabled() {
        return enabled;
    }

    /** Called when the common config is loaded or reloaded. A toggle starts a fresh measurement window. */
    public static synchronized void configure(boolean shouldEnable) {
        if (enabled == shouldEnable) {
            return;
        }
        enabled = false;
        resetCounters();
        enabled = shouldEnable;
    }

    public static void recordCacheLookup(boolean hit, boolean slotConflict) {
        if (!enabled) {
            return;
        }
        CACHE_LOOKUPS.increment();
        if (hit) {
            CACHE_HITS.increment();
        } else {
            CACHE_MISSES.increment();
        }
        if (slotConflict) {
            CACHE_SLOT_CONFLICTS.increment();
        }
    }

    public static void recordCacheStore(boolean slotReplacement) {
        if (!enabled) {
            return;
        }
        CACHE_STORES.increment();
        if (slotReplacement) {
            CACHE_SLOT_REPLACEMENTS.increment();
        }
    }

    public static void recordFastSearch(long durationNanos, long distanceEvaluations, boolean success) {
        if (!enabled) {
            return;
        }
        FAST_SEARCH_CALLS.increment();
        if (success) {
            FAST_SEARCH_SUCCESSES.increment();
        } else {
            FAST_SEARCH_FALLBACKS.increment();
        }
        FAST_SEARCH_TOTAL_NANOS.add(Math.max(0L, durationNanos));
        FAST_SEARCH_DISTANCE_EVALUATIONS.add(Math.max(0L, distanceEvaluations));
        FAST_SEARCH_MAX_NANOS.accumulateAndGet(Math.max(0L, durationNanos), Math::max);
    }

    /** Returns and resets the current summary, or null when diagnostics are disabled. */
    public static String drainSummary() {
        if (!enabled) {
            return null;
        }

        long lookups = CACHE_LOOKUPS.sumThenReset();
        long hits = CACHE_HITS.sumThenReset();
        long misses = CACHE_MISSES.sumThenReset();
        long conflicts = CACHE_SLOT_CONFLICTS.sumThenReset();
        long stores = CACHE_STORES.sumThenReset();
        long replacements = CACHE_SLOT_REPLACEMENTS.sumThenReset();

        long calls = FAST_SEARCH_CALLS.sumThenReset();
        long successes = FAST_SEARCH_SUCCESSES.sumThenReset();
        long fallbacks = FAST_SEARCH_FALLBACKS.sumThenReset();
        long totalNanos = FAST_SEARCH_TOTAL_NANOS.sumThenReset();
        long distanceEvaluations = FAST_SEARCH_DISTANCE_EVALUATIONS.sumThenReset();
        long maxNanos = FAST_SEARCH_MAX_NANOS.getAndSet(0L);

        double hitRate = lookups == 0 ? 0.0 : (100.0 * hits / lookups);
        double avgSearchUs = calls == 0 ? 0.0 : (totalNanos / 1000.0 / calls);
        double avgDistanceEvaluations = calls == 0 ? 0.0 : (double) distanceEvaluations / calls;

        return String.format(Locale.ROOT,
                "[MSpellCompat] Biolith diagnostics: cacheLookups=%d, cacheHits=%d, cacheMisses=%d, "
                        + "cacheHitRate=%.2f%%, cacheSlotConflicts=%d, cacheStores=%d, cacheSlotReplacements=%d; "
                        + "fastSearchCalls=%d, fastSearchSuccesses=%d, fastSearchFallbacks=%d, "
                        + "fastSearchTotalMs=%.3f, fastSearchAvgUs=%.3f, fastSearchMaxUs=%.3f, "
                        + "distanceEvaluations=%d, avgDistanceEvaluationsPerSearch=%.2f",
                lookups, hits, misses, hitRate, conflicts, stores, replacements,
                calls, successes, fallbacks, totalNanos / 1_000_000.0,
                avgSearchUs, maxNanos / 1000.0, distanceEvaluations, avgDistanceEvaluations);
    }

    private static void resetCounters() {
        CACHE_LOOKUPS.reset();
        CACHE_HITS.reset();
        CACHE_MISSES.reset();
        CACHE_SLOT_CONFLICTS.reset();
        CACHE_STORES.reset();
        CACHE_SLOT_REPLACEMENTS.reset();
        FAST_SEARCH_CALLS.reset();
        FAST_SEARCH_SUCCESSES.reset();
        FAST_SEARCH_FALLBACKS.reset();
        FAST_SEARCH_TOTAL_NANOS.reset();
        FAST_SEARCH_DISTANCE_EVALUATIONS.reset();
        FAST_SEARCH_MAX_NANOS.set(0L);
    }
}
