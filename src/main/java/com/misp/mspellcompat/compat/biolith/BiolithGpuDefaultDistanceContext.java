package com.misp.mspellcompat.compat.biolith;

import java.util.concurrent.atomic.LongAdder;

/**
 * Low-allocation scalar handoff for Biolith's original R-tree traversal.
 *
 * CPU-only queries still enter/leave a scope, but do not allocate a Frame and do not increment
 * a global miss counter for every stock Node.distance call. Only a verified GPU context at the
 * current nested query depth may provide a distance scalar.
 */
public final class BiolithGpuDefaultDistanceContext {
    private static final long MISS = Long.MIN_VALUE;
    private static final ThreadLocal<State> ACTIVE = new ThreadLocal<>();
    private static final LongAdder INSTALLED_CONTEXTS = new LongAdder();
    private static final LongAdder DISTANCE_HITS = new LongAdder();
    private static final LongAdder CONTEXT_MISSES = new LongAdder();

    private BiolithGpuDefaultDistanceContext() {}

    private static State state(boolean create) {
        State state = ACTIVE.get();
        if (state == null && create) {
            state = new State();
            ACTIVE.set(state);
        }
        return state;
    }

    /** Opens a lightweight nested query scope; this allocates only once per worker thread. */
    public static void beginQuery() {
        state(true).depth++;
    }

    static void install(BiolithGpuDefaultDistanceAdapter.GpuTreeSnapshot snapshot,
                        long[] targetValues, long[] distances) {
        if (snapshot == null || targetValues == null || distances == null
                || targetValues.length != 7 || distances.length != snapshot.distanceNodeCount()) {
            throw new IllegalArgumentException("Invalid Biolith GPU distance context");
        }
        State state = state(true);
        // Keep compatibility with direct test/lifecycle callers that install outside a wrapper.
        if (state.depth == 0) state.depth = 1;
        state.context = new Context(snapshot, targetValues.clone(), distances, state.depth, state.context);
        INSTALLED_CONTEXTS.increment();
    }

    /**
     * Returns MISS when no verified GPU context is active for this exact query depth. In the
     * overwhelmingly common CPU-fallback case this is a cheap ThreadLocal read and does not
     * contend on an AtomicLong.
     */
    public static long lookup(Object node, long[] target) {
        State state = state(false);
        if (state == null || state.depth == 0) return MISS;
        Context context = state.context;
        if (context == null || context.depth != state.depth) return MISS;
        if (node == null || target == null || target.length != 7 || !sameTarget(target, context.targetValues)) {
            CONTEXT_MISSES.increment();
            return MISS;
        }
        int index = context.snapshot.distanceNodeIndex(node);
        if (index < 0 || index >= context.distances.length) {
            CONTEXT_MISSES.increment();
            return MISS;
        }
        DISTANCE_HITS.increment();
        return context.distances[index];
    }

    public static void endQuery() {
        State state = state(false);
        if (state == null || state.depth == 0) return;
        int endingDepth = state.depth;
        Context context = state.context;
        if (context != null && context.depth == endingDepth) {
            state.context = context.previous;
        }
        state.depth--;
        // Retain the tiny State object on worker threads for reuse. clear() removes it at teardown.
    }

    /** Clears this thread's state when a lifecycle explicitly requests cleanup. */
    public static void clear() {
        ACTIVE.remove();
    }

    public static String statusSummary() {
        State state = state(false);
        return "contexts=" + INSTALLED_CONTEXTS.sum()
                + ",distanceHits=" + DISTANCE_HITS.sum()
                + ",contextMisses=" + CONTEXT_MISSES.sum()
                + ",activeThreadScopes=" + (state == null ? 0 : state.depth);
    }

    private static boolean sameTarget(long[] actual, long[] expected) {
        for (int i = 0; i < 7; i++) if (actual[i] != expected[i]) return false;
        return true;
    }

    private static final class State {
        private int depth;
        private Context context;
    }

    private record Context(BiolithGpuDefaultDistanceAdapter.GpuTreeSnapshot snapshot,
                           long[] targetValues, long[] distances, int depth, Context previous) {}
}
