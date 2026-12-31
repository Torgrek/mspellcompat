package com.misp.mspellcompat.compat.biolith;

import com.misp.mspellcompat.compat.biolith.BiolithGpuDefaultDistanceAdapter.GpuTreeSnapshot;
import com.mojang.logging.LogUtils;
import net.minecraft.world.level.biome.Climate;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;

/**
 * Section-scoped bridge to Biolith's original R-tree search.
 *
 * Minecraft fills one LevelChunkSection with 4x4x4 = 64 quart-biome positions. This scope gathers
 * unique climate targets and submits one bounded section matrix per R-tree. The first request may
 * wait once for a very small, fixed time slice; later queries only poll the same future. Biolith
 * itself still performs tree traversal, pruning, tie handling and biome selection. If the matrix is
 * not ready, the original CPU Node.distance runs immediately.
 */
public final class BiolithGpuChunkSectionBatch {
    private static final String ENABLE_PROPERTY = "mspellcompat.experimental.biolithGpuBiomeSelection";
    private static final int WIDTH = 4;
    private static final int POINT_COUNT = WIDTH * WIDTH * WIDTH;
    private static final long FIRST_RESULT_WAIT_NANOS = TimeUnit.MICROSECONDS.toNanos(4_000);
    private static final long LIVE_STATUS_INTERVAL_NANOS = TimeUnit.SECONDS.toNanos(30);
    private static final long MISS = Long.MIN_VALUE;
    private static final ThreadLocal<Session> ACTIVE = new ThreadLocal<>();
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final AtomicLong LAST_LIVE_STATUS_NANOS = new AtomicLong();

    private static final AtomicLong SECTIONS_SEEN = new AtomicLong();
    private static final AtomicLong SECTIONS_WITH_GPU = new AtomicLong();
    private static final AtomicLong SECTIONS_CPU_FALLBACK = new AtomicLong();
    private static final AtomicLong TREE_BATCH_ATTEMPTS = new AtomicLong();
    private static final AtomicLong TREE_BATCH_SUCCESSES = new AtomicLong();
    private static final AtomicLong TARGET_POINTS_CONSUMED = new AtomicLong();
    private static final AtomicLong DISTANCE_HITS = new AtomicLong();
    private static final AtomicLong SAMPLER_CACHE_HITS = new AtomicLong();
    private static final AtomicLong CPU_FALLBACK_SEARCHES = new AtomicLong();
    private static final AtomicLong FIRST_RESULT_WAITS = new AtomicLong();
    private static final AtomicLong FIRST_RESULT_WAIT_TIMEOUTS = new AtomicLong();
    private static final AtomicLong FIRST_RESULT_WAIT_NANOS_TOTAL = new AtomicLong();
    private static final AtomicLong FIRST_RESULT_WAIT_NANOS_MAX = new AtomicLong();
    private static final AtomicLong CANCELLED_PENDING_BATCHES = new AtomicLong();

    private BiolithGpuChunkSectionBatch() { }

    /** Called at LevelChunkSection.fillBiomesFromNoise HEAD. */
    public static void begin(Climate.Sampler sampler, int quartX, int quartY, int quartZ) {
        ACTIVE.remove();
        if (!Boolean.getBoolean(ENABLE_PROPERTY) || sampler == null || isMinecraftMainThread()) {
            return;
        }
        ACTIVE.set(new Session(sampler, quartX, quartY, quartZ));
        SECTIONS_SEEN.incrementAndGet();
    }

    /** Called at LevelChunkSection.fillBiomesFromNoise RETURN. */
    public static void finish() {
        Session session = ACTIVE.get();
        if (session == null) return;
        if (session.distanceHitCount > 0) {
            SECTIONS_WITH_GPU.incrementAndGet();
        } else if (session.attemptedTreesCount > 0) {
            SECTIONS_CPU_FALLBACK.incrementAndGet();
        }
        session.cancelPendingBatches();
        ACTIVE.remove();
        maybeLogLiveStatus();
    }

    /** Cached target lookup for the exact sampler and quart coordinate in this section. */
    public static Climate.TargetPoint cachedSamplerTarget(Climate.Sampler sampler, int x, int y, int z) {
        Session session = ACTIVE.get();
        if (session == null || session.sampler != sampler) return null;
        Climate.TargetPoint point = session.pointAt(x, y, z);
        if (point != null) SAMPLER_CACHE_HITS.incrementAndGet();
        return point;
    }

    /** Captures the stock Climate.Sampler result without changing it. */
    public static void captureSamplerTarget(Climate.Sampler sampler, int x, int y, int z,
                                            Climate.TargetPoint point) {
        Session session = ACTIVE.get();
        if (session != null && session.sampler == sampler && point != null) {
            session.capture(x, y, z, point);
        }
    }

    /** Called immediately before Biolith's original searchTreeGet method. */
    public static void prepareTreeSearch(Object tree, Climate.TargetPoint point, Object metric) {
        Session session = ACTIVE.get();
        if (session == null) return;
        session.prepareTreeSearch(tree, point, metric);
    }

    /** Clears only the active per-search scalar context; section targets survive for later queries. */
    public static void finishTreeSearch() {
        Session session = ACTIVE.get();
        if (session != null) session.clearActiveSearch();
    }

    /**
     * Returns a precomputed scalar only when the current Biolith search, target vector and node all
     * match. MISS means the mixin must allow the original Node.distance implementation to run.
     */
    public static long lookupDistance(Object node, long[] target) {
        Session session = ACTIVE.get();
        if (session == null) return MISS;
        long value = session.lookupDistance(node, target);
        if (value != MISS) {
            DISTANCE_HITS.incrementAndGet();
            session.distanceHitCount++;
        }
        return value;
    }

    public static String statusSummary() {
        return "sectionsSeen=" + SECTIONS_SEEN.get()
                + ",sectionsWithGpu=" + SECTIONS_WITH_GPU.get()
                + ",sectionsCpuFallback=" + SECTIONS_CPU_FALLBACK.get()
                + ",treeBatchAttempts=" + TREE_BATCH_ATTEMPTS.get()
                + ",treeBatchSuccesses=" + TREE_BATCH_SUCCESSES.get()
                + ",targetPointsConsumed=" + TARGET_POINTS_CONSUMED.get()
                + ",distanceHits=" + DISTANCE_HITS.get()
                + ",cpuFallbackSearches=" + CPU_FALLBACK_SEARCHES.get()
                + ",samplerCacheHits=" + SAMPLER_CACHE_HITS.get()
                + ",firstResultWaits=" + FIRST_RESULT_WAITS.get()
                + ",firstResultWaitTimeouts=" + FIRST_RESULT_WAIT_TIMEOUTS.get()
                + ",firstResultWaitTotalMicros=" + TimeUnit.NANOSECONDS.toMicros(FIRST_RESULT_WAIT_NANOS_TOTAL.get())
                + ",firstResultWaitMaxMicros=" + TimeUnit.NANOSECONDS.toMicros(FIRST_RESULT_WAIT_NANOS_MAX.get())
                + ",cancelledPendingBatches=" + CANCELLED_PENDING_BATCHES.get();
    }

    private static void maybeLogLiveStatus() {
        if (!Boolean.getBoolean(ENABLE_PROPERTY)) return;
        long now = System.nanoTime();
        long previous = LAST_LIVE_STATUS_NANOS.get();
        if (now - previous < LIVE_STATUS_INTERVAL_NANOS
                || !LAST_LIVE_STATUS_NANOS.compareAndSet(previous, now)) return;
        LOGGER.info("[MSpellCompat] Live Biolith section-batch status: adapter={} ; defaultDistanceAdapter={} ; sectionBatches={} ; cpuGpuParity={} ; sharedDispatch={}",
                BiolithGpuNodeDistanceOpenCL.statusSummary(),
                BiolithGpuDefaultDistanceAdapter.snapshotSummary(),
                statusSummary(),
                BiolithGpuDefaultDistanceAdapter.paritySummary(),
                BiolithGpuDispatch.statusSummary());
    }

    private static void addMax(AtomicLong target, long value) {
        long current;
        do {
            current = target.get();
            if (value <= current) return;
        } while (!target.compareAndSet(current, value));
    }

    private static boolean isMinecraftMainThread() {
        String name = Thread.currentThread().getName();
        return "Server thread".equals(name) || "Render thread".equals(name);
    }

    private static final class Session {
        private final Climate.Sampler sampler;
        private final int baseX;
        private final int baseY;
        private final int baseZ;
        private final Climate.TargetPoint[] points = new Climate.TargetPoint[POINT_COUNT];
        private final IdentityHashMap<Object, TreeResult> successfulTrees = new IdentityHashMap<>();
        private final IdentityHashMap<Object, PendingTreeBatch> pendingTrees = new IdentityHashMap<>();
        private final Set<Object> attemptedTrees = Collections.newSetFromMap(new IdentityHashMap<>());
        private final Set<Object> waitedTrees = Collections.newSetFromMap(new IdentityHashMap<>());

        private Map<TargetKey, Integer> targetIndices;
        private long[][] targetRows;
        private TreeResult activeTree;
        private int activeTargetIndex = -1;
        private long[] activeTargetValues;
        private int successfulTreeCount;
        private int attemptedTreesCount;
        private int distanceHitCount;
        private boolean firstResultWaitUsed;

        private Session(Climate.Sampler sampler, int baseX, int baseY, int baseZ) {
            this.sampler = sampler;
            this.baseX = baseX;
            this.baseY = baseY;
            this.baseZ = baseZ;
        }

        private Climate.TargetPoint pointAt(int x, int y, int z) {
            int index = pointIndex(x, y, z);
            return index < 0 ? null : points[index];
        }

        private void capture(int x, int y, int z, Climate.TargetPoint point) {
            int index = pointIndex(x, y, z);
            if (index >= 0 && points[index] == null) points[index] = point;
        }

        private int pointIndex(int x, int y, int z) {
            int dx = x - baseX;
            int dy = y - baseY;
            int dz = z - baseZ;
            if (dx < 0 || dx >= WIDTH || dy < 0 || dy >= WIDTH || dz < 0 || dz >= WIDTH) {
                return -1;
            }
            return (dx * WIDTH + dy) * WIDTH + dz;
        }

        private void prepareTreeSearch(Object tree, Climate.TargetPoint point, Object metric) {
            clearActiveSearch();
            if (tree == null || point == null || !BiolithGpuDefaultDistanceAdapter.isDefaultMetric(metric)) {
                CPU_FALLBACK_SEARCHES.incrementAndGet();
                return;
            }

            Integer targetIndex = findTargetIndex(point);
            if (targetIndex == null) {
                CPU_FALLBACK_SEARCHES.incrementAndGet();
                return;
            }

            TreeResult result = successfulTrees.get(tree);
            if (result == null) {
                PendingTreeBatch pending = pendingTrees.get(tree);
                if (pending == null && attemptedTrees.add(tree)) {
                    attemptedTreesCount++;
                    TREE_BATCH_ATTEMPTS.incrementAndGet();
                    pending = submitTreeBatch(tree, targetRows);
                    pendingTrees.put(tree, pending);
                }

                if (pending != null) {
                    awaitFirstResultOnce(tree, pending);
                    if (pending.future.isDone()) {
                        pendingTrees.remove(tree);
                        result = finishCompletedBatch(pending);
                        if (result != null) {
                            successfulTrees.put(tree, result);
                            successfulTreeCount++;
                            TREE_BATCH_SUCCESSES.incrementAndGet();
                        }
                    }
                }
            }

            if (result == null) {
                CPU_FALLBACK_SEARCHES.incrementAndGet();
                return;
            }
            if (targetIndex < 0 || targetIndex >= result.distances.length) {
                CPU_FALLBACK_SEARCHES.incrementAndGet();
                return;
            }
            activeTree = result;
            activeTargetIndex = targetIndex;
            activeTargetValues = BiolithTargetPointArrayCache.toParameterArray(point).clone();
        }

        private void awaitFirstResultOnce(Object tree, PendingTreeBatch pending) {
            if (pending.future.isDone() || firstResultWaitUsed || !waitedTrees.add(tree)) return;
            firstResultWaitUsed = true;
            FIRST_RESULT_WAITS.incrementAndGet();
            long started = System.nanoTime();
            try {
                pending.future.get(FIRST_RESULT_WAIT_NANOS, TimeUnit.NANOSECONDS);
            } catch (TimeoutException timeout) {
                FIRST_RESULT_WAIT_TIMEOUTS.incrementAndGet();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            } catch (ExecutionException | CancellationException ignored) {
                // The normal completed-future validation below turns any failed result into CPU fallback.
            } finally {
                long elapsed = System.nanoTime() - started;
                FIRST_RESULT_WAIT_NANOS_TOTAL.addAndGet(elapsed);
                addMax(FIRST_RESULT_WAIT_NANOS_MAX, elapsed);
            }
        }

        private PendingTreeBatch submitTreeBatch(Object tree, long[][] allTargets) {
            if (allTargets == null || allTargets.length == 0) {
                BiolithGpuDefaultDistanceAdapter.recordBatchFallback();
                return new PendingTreeBatch(null, null, CompletableFuture.completedFuture(null));
            }
            if (!materializeTargets()) {
                BiolithGpuDefaultDistanceAdapter.recordBatchFallback();
                return new PendingTreeBatch(null, allTargets, CompletableFuture.completedFuture(null));
            }

            try {
                GpuTreeSnapshot snapshot = BiolithGpuDefaultDistanceAdapter.snapshotForTree(tree);
                if (snapshot == null || snapshot.distanceNodeCount() <= 0) {
                    BiolithGpuDefaultDistanceAdapter.recordBatchFallback();
                    return new PendingTreeBatch(null, allTargets, CompletableFuture.completedFuture(null));
                }
                if (BiolithGpuDefaultDistanceAdapter.isTreeSnapshotRejected(snapshot)) {
                    BiolithGpuDefaultDistanceAdapter.recordBatchFallback();
                    return new PendingTreeBatch(null, allTargets, CompletableFuture.completedFuture(null));
                }
                CompletableFuture<long[][]> future = BiolithGpuNodeDistanceOpenCL.requestDistancesBatch(snapshot, allTargets);
                return new PendingTreeBatch(snapshot, allTargets, future);
            } catch (Throwable failure) {
                BiolithGpuDefaultDistanceAdapter.recordBatchFallback();
                BiolithGpuDefaultDistanceAdapter.reportFallback(failure);
                return new PendingTreeBatch(null, allTargets, CompletableFuture.completedFuture(null));
            }
        }

        private TreeResult finishCompletedBatch(PendingTreeBatch pending) {
            if (pending.snapshot == null || pending.targets == null || pending.future.isCancelled()
                    || pending.future.isCompletedExceptionally()) {
                BiolithGpuDefaultDistanceAdapter.recordBatchFallback();
                return null;
            }

            try {
                long[][] distances = pending.future.getNow(null);
                if (distances == null || distances.length != pending.targets.length) {
                    BiolithGpuDefaultDistanceAdapter.recordBatchFallback();
                    return null;
                }
                for (long[] row : distances) {
                    if (row == null || row.length != pending.snapshot.distanceNodeCount()) {
                        BiolithGpuDefaultDistanceAdapter.recordBatchFallback();
                        return null;
                    }
                }
                if (!BiolithGpuDefaultDistanceAdapter.verifyBatchAgainstStockDistance(
                        pending.snapshot, pending.targets, distances)) {
                    BiolithGpuDefaultDistanceAdapter.recordBatchFallback();
                    return null;
                }
                TARGET_POINTS_CONSUMED.addAndGet(pending.targets.length);
                return new TreeResult(pending.snapshot, distances);
            } catch (CancellationException | java.util.concurrent.CompletionException failure) {
                BiolithGpuDefaultDistanceAdapter.recordBatchFallback();
                return null;
            } catch (Throwable failure) {
                BiolithGpuDefaultDistanceAdapter.recordBatchFallback();
                BiolithGpuDefaultDistanceAdapter.reportFallback(failure);
                return null;
            }
        }

        private void cancelPendingBatches() {
            for (PendingTreeBatch pending : pendingTrees.values()) {
                if (!pending.future.isDone() && pending.future.cancel(false)) {
                    CANCELLED_PENDING_BATCHES.incrementAndGet();
                }
            }
            pendingTrees.clear();
        }

        private boolean materializeTargets() {
            if (targetRows != null && targetIndices != null) return true;
            List<long[]> rows = new ArrayList<>(POINT_COUNT);
            Map<TargetKey, Integer> indices = new HashMap<>();
            for (int dx = 0; dx < WIDTH; dx++) {
                for (int dy = 0; dy < WIDTH; dy++) {
                    for (int dz = 0; dz < WIDTH; dz++) {
                        int index = (dx * WIDTH + dy) * WIDTH + dz;
                        Climate.TargetPoint point = points[index];
                        if (point == null) {
                            point = sampler.sample(baseX + dx, baseY + dy, baseZ + dz);
                            if (point != null) points[index] = point;
                        }
                        if (point == null) return false;
                        long[] values = BiolithTargetPointArrayCache.toParameterArray(point).clone();
                        TargetKey key = new TargetKey(values);
                        if (!indices.containsKey(key)) {
                            indices.put(key, rows.size());
                            rows.add(values);
                        }
                    }
                }
            }
            if (rows.isEmpty()) return false;
            targetRows = rows.toArray(long[][]::new);
            targetIndices = indices;
            return true;
        }

        private Integer findTargetIndex(Climate.TargetPoint point) {
            if (!materializeTargets()) return null;
            long[] values = BiolithTargetPointArrayCache.toParameterArray(point).clone();
            return targetIndices.get(new TargetKey(values));
        }

        private long lookupDistance(Object node, long[] target) {
            TreeResult result = activeTree;
            long[] expected = activeTargetValues;
            int row = activeTargetIndex;
            if (result == null || expected == null || target == null || target.length != 7
                    || row < 0 || row >= result.distances.length) {
                return MISS;
            }
            for (int axis = 0; axis < 7; axis++) {
                if (target[axis] != expected[axis]) return MISS;
            }
            int nodeIndex = result.snapshot.distanceNodeIndex(node);
            if (nodeIndex < 0 || nodeIndex >= result.distances[row].length) return MISS;
            return result.distances[row][nodeIndex];
        }

        private void clearActiveSearch() {
            activeTree = null;
            activeTargetIndex = -1;
            activeTargetValues = null;
        }
    }

    private record PendingTreeBatch(GpuTreeSnapshot snapshot, long[][] targets, CompletableFuture<long[][]> future) { }

    private record TreeResult(GpuTreeSnapshot snapshot, long[][] distances) { }

    private static final class TargetKey {
        private final long[] values;
        private final int hash;

        private TargetKey(long[] values) {
            this.values = values.clone();
            this.hash = Arrays.hashCode(this.values);
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof TargetKey that && Arrays.equals(values, that.values);
        }

        @Override
        public int hashCode() {
            return hash;
        }
    }
}
