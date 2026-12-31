package com.misp.mspellcompat.compat.biolith;

import com.misp.mspellcompat.mixin.biolith.MixinBiolithClimateRTreeNodeDistance;
import com.mojang.logging.LogUtils;
import net.minecraft.world.level.biome.Climate;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;
import org.slf4j.Logger;

/**
 * Thin GPU adapter for Biolith 3.0.14's default R-tree search.
 *
 * It snapshots only the node bounds needed by Node.distance(target). It does not choose biomes,
 * traverse/prune the R-tree, resolve ties, or evaluate replacement/sub-biome rules. Those remain
 * entirely in Biolith's original Java implementation.
 */
public final class BiolithGpuDefaultDistanceAdapter {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int PARAMETER_COUNT = 7;
    private static final int MAX_SNAPSHOT_NODES = 131_072;
    private static final String DEFAULT_METRIC_PREFIX =
            "com.terraformersmc.biolith.impl.compat.VanillaCompat$$Lambda";
    private static final String ENABLE_PROPERTY = "mspellcompat.experimental.biolithGpuBiomeSelection";
    private static final String VERIFY_PROPERTY = "mspellcompat.experimental.biolithGpuDistanceVerify";
    private static final Access ACCESS;
    private static final Throwable ACCESS_FAILURE;
    private static final Map<Object, GpuTreeSnapshot> SNAPSHOTS =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static final Object PARITY_LOCK = new Object();
    private static final Set<GpuTreeSnapshot> VERIFIED =
            Collections.newSetFromMap(new WeakHashMap<>());
    private static final Set<GpuTreeSnapshot> VERIFYING =
            Collections.newSetFromMap(new WeakHashMap<>());
    private static final Set<GpuTreeSnapshot> REJECTED =
            Collections.newSetFromMap(new WeakHashMap<>());
    private static final AtomicLong PARITY_CHECKS = new AtomicLong();
    private static final AtomicLong PARITY_FAILURES = new AtomicLong();
    private static final AtomicLong SNAPSHOT_BUILDS = new AtomicLong();
    private static final AtomicLong SNAPSHOT_FALLBACKS = new AtomicLong();
    private static final java.util.concurrent.atomic.AtomicBoolean FALLBACK_LOGGED =
            new java.util.concurrent.atomic.AtomicBoolean();
    // These are updated from many C2ME workers per biome sample. LongAdder avoids making
    // instrumentation itself a global cache-line bottleneck during high-volume worldgen.
    private static final LongAdder QUERY_ATTEMPTS = new LongAdder();
    private static final LongAdder QUERY_SUCCESSES = new LongAdder();
    private static final LongAdder QUERY_CPU_FALLBACKS = new LongAdder();
    private static final LongAdder QUERY_WAIT_TIMEOUTS = new LongAdder();
    private static final LongAdder QUERY_METRIC_REJECTIONS = new LongAdder();
    private static final LongAdder QUERY_MAIN_THREAD_SKIPS = new LongAdder();
    private static final AtomicLong LAST_LIVE_STATUS_NANOS = new AtomicLong();
    private static final java.util.concurrent.atomic.AtomicBoolean LIVE_STATUS_LOGGED =
            new java.util.concurrent.atomic.AtomicBoolean();
    private static volatile String LAST_FALLBACK_REASON = "none";
    private static volatile String LAST_METRIC_CLASS = "unknown";
    private static final long QUERY_WAIT_NANOS = TimeUnit.MILLISECONDS.toNanos(8);
    private static final long LIVE_STATUS_INTERVAL_NANOS = TimeUnit.SECONDS.toNanos(30);

    static {
        Access access = null;
        Throwable failure = null;
        try {
            access = Access.create();
        } catch (ReflectiveOperationException | LinkageError | RuntimeException exception) {
            failure = exception;
        }
        ACCESS = access;
        ACCESS_FAILURE = failure;
    }

    private BiolithGpuDefaultDistanceAdapter() { }

    public static boolean isGpuOptedIn() {
        return Boolean.getBoolean(ENABLE_PROPERTY);
    }

    public static void reportFallback(Throwable failure) {
        if (FALLBACK_LOGGED.compareAndSet(false, true)) {
            if (failure == null) {
                LOGGER.warn("[MSpellCompat] Biolith GPU distance adapter declined a query; the original Node.distance method remains active");
            } else {
                LOGGER.warn("[MSpellCompat] Biolith GPU distance adapter failed; the original Node.distance method remains active", failure);
            }
        }
    }

    /**
     * Prepare one matrix row at the live Biolith searchTreeGet entry. The stock R-tree method is
     * never cancelled: when the GPU row is ready and (optionally) verified, Node.distance reads
     * those scalars through the query-local context; on every miss the original method runs.
     */
    public static boolean prepare(Object tree, Climate.TargetPoint point, Object metric) {
        QUERY_ATTEMPTS.increment();
        if (!isGpuOptedIn()) return fallback("feature-disabled");
        if (isMinecraftMainThread()) {
            QUERY_MAIN_THREAD_SKIPS.increment();
            return fallback("minecraft-main-thread");
        }
        if (tree == null || point == null) return fallback("null-tree-or-target");
        updateLastMetricClass(metric == null ? "null" : metric.getClass().getName());
        if (!isDefaultMetric(metric)) {
            QUERY_METRIC_REJECTIONS.increment();
            return fallback("non-default-metric");
        }
        if (!BiolithGpuDispatch.shouldAttemptGpu()) return fallback("dispatch-cooldown");

        CompletableFuture<long[][]> future = null;
        try {
            GpuTreeSnapshot treeSnapshot = snapshotForTree(tree);
            if (treeSnapshot == null || treeSnapshot.distanceNodeCount() == 0) {
                SNAPSHOT_FALLBACKS.incrementAndGet();
                return fallback("snapshot-unavailable");
            }
            if (isTreeSnapshotRejected(treeSnapshot)) return fallback("parity-rejected-tree");

            long[] target = BiolithTargetPointArrayCache.toParameterArray(point).clone();
            long[][] targets = new long[][]{target};
            future = BiolithGpuNodeDistanceOpenCL.requestDistancesBatch(treeSnapshot, targets);
            if (future == null) return fallback("backend-returned-no-future");

            long[][] matrix;
            boolean registeredWaiter = !future.isDone();
            if (registeredWaiter) BiolithGpuNodeDistanceOpenCL.beginBoundedWait();
            try {
                matrix = future.get(QUERY_WAIT_NANOS, TimeUnit.NANOSECONDS);
            } catch (TimeoutException timeout) {
                QUERY_WAIT_TIMEOUTS.increment();
                future.cancel(false);
                BiolithGpuDispatch.recordTimeout("default Node.distance query",
                        BiolithGpuNodeDistanceOpenCL.isBackendReady());
                return fallback("gpu-result-deadline");
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                future.cancel(false);
                return fallback("interrupted");
            } catch (ExecutionException failed) {
                Throwable cause = failed.getCause() == null ? failed : failed.getCause();
                reportFallback(cause);
                return fallback("gpu-future-exception:" + cause.getClass().getSimpleName());
            } finally {
                if (registeredWaiter) BiolithGpuNodeDistanceOpenCL.endBoundedWait();
            }

            if (matrix == null || matrix.length != 1 || matrix[0] == null
                    || matrix[0].length != treeSnapshot.distanceNodeCount()) {
                return fallback("gpu-matrix-invalid-or-unavailable");
            }
            if (Boolean.getBoolean(VERIFY_PROPERTY)
                    && !verifyBatchAgainstStockDistance(treeSnapshot, targets, matrix)) {
                return fallback("cpu-gpu-parity-unverified-or-failed");
            }

            BiolithGpuDefaultDistanceContext.install(treeSnapshot, target, matrix[0]);
            QUERY_SUCCESSES.increment();
            updateLastFallbackReason("none");
            BiolithGpuDispatch.recordQuerySuccess();
            return true;
        } catch (Throwable failure) {
            if (future != null && !future.isDone()) future.cancel(false);
            reportFallback(failure);
            return fallback("exception:" + failure.getClass().getSimpleName());
        }
    }

    private static boolean fallback(String reason) {
        QUERY_CPU_FALLBACKS.increment();
        updateLastFallbackReason(reason);
        // Usually a no-op; only releases a half-open probe on the caller thread.
        BiolithGpuDispatch.recordQueryFallback();
        return false;
    }

    private static boolean isMinecraftMainThread() {
        String name = Thread.currentThread().getName();
        return "Server thread".equals(name) || "Render thread".equals(name);
    }

    private static void updateLastFallbackReason(String reason) {
        if (!reason.equals(LAST_FALLBACK_REASON)) LAST_FALLBACK_REASON = reason;
    }

    private static void updateLastMetricClass(String metricClass) {
        if (!metricClass.equals(LAST_METRIC_CLASS)) LAST_METRIC_CLASS = metricClass;
    }

    public static String querySummary() {
        return "queryAttempts=" + QUERY_ATTEMPTS.sum()
                + ",successes=" + QUERY_SUCCESSES.sum()
                + ",cpuFallbacks=" + QUERY_CPU_FALLBACKS.sum()
                + ",waitTimeouts=" + QUERY_WAIT_TIMEOUTS.sum()
                + ",metricRejections=" + QUERY_METRIC_REJECTIONS.sum()
                + ",mainThreadSkips=" + QUERY_MAIN_THREAD_SKIPS.sum()
                + ",lastFallbackReason=" + LAST_FALLBACK_REASON
                + ",lastMetricClass=" + LAST_METRIC_CLASS;
    }

    public static void maybeLogLiveStatus() {
        if (!Boolean.getBoolean(ENABLE_PROPERTY)) return;
        long now = System.nanoTime();
        if (LIVE_STATUS_LOGGED.compareAndSet(false, true)) {
            LAST_LIVE_STATUS_NANOS.set(now);
            logLiveStatus();
            return;
        }
        long previous = LAST_LIVE_STATUS_NANOS.get();
        if (now - previous < LIVE_STATUS_INTERVAL_NANOS
                || !LAST_LIVE_STATUS_NANOS.compareAndSet(previous, now)) return;
        logLiveStatus();
    }

    private static void logLiveStatus() {
        LOGGER.info("[MSpellCompat] Live Biolith default-algorithm GPU distance status: queryAdapter={} ; backend={} ; nodeDistanceContext={} ; snapshots={} ; cpuGpuParity={} ; sharedDispatch={}",
                querySummary(), BiolithGpuNodeDistanceOpenCL.statusSummary(),
                BiolithGpuDefaultDistanceContext.statusSummary(), snapshotSummary(),
                paritySummary(), BiolithGpuDispatch.statusSummary());
    }

    public static boolean isDefaultMetric(Object metric) {
        return metric != null && metric.getClass().getName().startsWith(DEFAULT_METRIC_PREFIX);
    }

    /** Build or retrieve the immutable node-bound snapshot used by the default-distance adapter. */
    public static GpuTreeSnapshot snapshotForTree(Object tree) throws Throwable {
        if (tree == null || ACCESS == null) return null;
        return snapshot(tree);
    }

    public static void recordBatchFallback() {
        SNAPSHOT_FALLBACKS.incrementAndGet();
    }

    /** Avoid wasting future GPU batches after differential verification rejected this tree. */
    public static boolean isTreeSnapshotRejected(GpuTreeSnapshot snapshot) {
        if (snapshot == null || !Boolean.getBoolean(VERIFY_PROPERTY)) return false;
        synchronized (PARITY_LOCK) {
            return REJECTED.contains(snapshot);
        }
    }

    private static GpuTreeSnapshot snapshot(Object tree) throws Throwable {
        synchronized (SNAPSHOTS) {
            GpuTreeSnapshot current = SNAPSHOTS.get(tree);
            if (current != null) return current;
            GpuTreeSnapshot created = buildSnapshot(tree);
            if (created != null) {
                SNAPSHOTS.put(tree, created);
                SNAPSHOT_BUILDS.incrementAndGet();
            }
            return created;
        }
    }

    private static GpuTreeSnapshot buildSnapshot(Object tree) throws Throwable {
        Object root = (Object) ACCESS.rootGetter.invokeExact(tree);
        if (root == null) return null;

        ArrayDeque<Object> stack = new ArrayDeque<>();
        List<Object> nodes = new ArrayList<>();
        List<long[]> ranges = new ArrayList<>();
        stack.push(root);
        while (!stack.isEmpty()) {
            Object node = stack.pop();
            Object rawSpace = (Object) ACCESS.parameterSpaceGetter.invokeExact(node);
            if (!(rawSpace instanceof Climate.Parameter[] parameterSpace)
                    || parameterSpace.length != PARAMETER_COUNT) {
                return null;
            }
            long[] bounds = new long[PARAMETER_COUNT * 2];
            for (int axis = 0; axis < PARAMETER_COUNT; axis++) {
                Climate.Parameter parameter = parameterSpace[axis];
                if (parameter == null) return null;
                bounds[axis * 2] = parameter.min();
                bounds[axis * 2 + 1] = parameter.max();
            }
            nodes.add(node);
            ranges.add(bounds);
            if (nodes.size() > MAX_SNAPSHOT_NODES || nodes.size() + stack.size() > MAX_SNAPSHOT_NODES) {
                return null;
            }

            if (ACCESS.subTreeType.isInstance(node)) {
                Object rawChildren = (Object) ACCESS.childrenGetter.invokeExact(node);
                if (!(rawChildren instanceof Object[] children) || children.length == 0) return null;
                // Reverse-push for the same stable depth-first ordering as Biolith.
                for (int i = children.length - 1; i >= 0; i--) {
                    if (children[i] == null) return null;
                    stack.push(children[i]);
                }
            } else if (!ACCESS.leafType.isInstance(node)) {
                return null;
            }
        }

        long[] flatBounds = new long[Math.multiplyExact(nodes.size(), PARAMETER_COUNT * 2)];
        Map<Object, Integer> nodeIds = new IdentityHashMap<>();
        for (int nodeIndex = 0; nodeIndex < nodes.size(); nodeIndex++) {
            nodeIds.put(nodes.get(nodeIndex), nodeIndex);
            System.arraycopy(ranges.get(nodeIndex), 0, flatBounds,
                    nodeIndex * PARAMETER_COUNT * 2, PARAMETER_COUNT * 2);
        }
        return new GpuTreeSnapshot(nodes.toArray(), flatBounds, nodeIds);
    }

    /**
     * Differentially verifies the first completed target-by-node matrix for each immutable tree
     * snapshot. Once a snapshot has passed, every later batch still gets shape-checked by the caller
     * but does not repeat the expensive CPU comparison. Concurrent first-time batches do not wait
     * for the parity lock: only one performs verification; others conservatively fall back to CPU.
     */
    public static boolean verifyBatchAgainstStockDistance(
            GpuTreeSnapshot snapshot, long[][] targets, long[][] gpuDistances) {
        if (snapshot == null || targets == null || gpuDistances == null
                || targets.length == 0 || targets.length != gpuDistances.length) {
            rejectSnapshot(snapshot, "input dimensions mismatch");
            return false;
        }
        for (int targetIndex = 0; targetIndex < targets.length; targetIndex++) {
            long[] target = targets[targetIndex];
            long[] row = gpuDistances[targetIndex];
            if (target == null || target.length != PARAMETER_COUNT
                    || row == null || row.length != snapshot.distanceNodeCount()) {
                rejectSnapshot(snapshot, "matrix dimensions mismatch at target " + targetIndex);
                return false;
            }
        }
        if (!Boolean.getBoolean(VERIFY_PROPERTY)) return true;

        synchronized (PARITY_LOCK) {
            if (REJECTED.contains(snapshot)) return false;
            if (VERIFIED.contains(snapshot)) return true;
            if (!VERIFYING.add(snapshot)) {
                // Another worker is validating this immutable tree. Do not contend on the CPU
                // verification loop; this request uses the stock CPU path for now.
                return false;
            }
        }

        String mismatch = null;
        try {
            outer:
            for (int targetIndex = 0; targetIndex < targets.length; targetIndex++) {
                long[] target = targets[targetIndex];
                long[] row = gpuDistances[targetIndex];
                for (int nodeIndex = 0; nodeIndex < snapshot.distanceNodes.length; nodeIndex++) {
                    long cpu = ((MixinBiolithClimateRTreeNodeDistance)
                            snapshot.distanceNodes[nodeIndex]).mspell$distance(target);
                    if (cpu != row[nodeIndex]) {
                        mismatch = "target=" + targetIndex + ", node=" + nodeIndex
                                + ", GPU=" + row[nodeIndex] + ", CPU=" + cpu;
                        break outer;
                    }
                }
            }
        } catch (Throwable failure) {
            mismatch = "verification exception=" + failure.getClass().getSimpleName();
            LOGGER.warn("[MSpellCompat] Unable to verify the Biolith default-search distance row; original CPU distance remains active", failure);
        }

        synchronized (PARITY_LOCK) {
            VERIFYING.remove(snapshot);
            if (mismatch == null) {
                VERIFIED.add(snapshot);
                PARITY_CHECKS.incrementAndGet();
            } else {
                REJECTED.add(snapshot);
                PARITY_FAILURES.incrementAndGet();
            }
        }

        if (mismatch == null) {
            LOGGER.info("[MSpellCompat] Biolith default-search GPU distances match original Node.distance for all {} nodes and {} climate target(s); parity will not be recomputed for this tree snapshot",
                    snapshot.distanceNodeCount(), targets.length);
            return true;
        }
        LOGGER.error("[MSpellCompat] Biolith GPU/CPU distance mismatch: {}; GPU substitution disabled for this tree snapshot", mismatch);
        return false;
    }

    private static void rejectSnapshot(GpuTreeSnapshot snapshot, String reason) {
        synchronized (PARITY_LOCK) {
            if (snapshot != null) REJECTED.add(snapshot);
            PARITY_FAILURES.incrementAndGet();
        }
        LOGGER.error("[MSpellCompat] Biolith GPU default-search parity input rejected: {}; original CPU distance remains active", reason);
    }

    public static String paritySummary() {
        synchronized (PARITY_LOCK) {
            return "enabled=" + Boolean.getBoolean(VERIFY_PROPERTY)
                    + ",verifiedTrees=" + VERIFIED.size()
                    + ",verifyingTrees=" + VERIFYING.size()
                    + ",checks=" + PARITY_CHECKS.get()
                    + ",failures=" + PARITY_FAILURES.get();
        }
    }

    public static String snapshotSummary() {
        return "snapshotsBuilt=" + SNAPSHOT_BUILDS.get()
                + ",snapshotFallbacks=" + SNAPSHOT_FALLBACKS.get()
                + ",cachedSnapshots=" + SNAPSHOTS.size()
                + ",reflectionAvailable=" + (ACCESS != null)
                + (ACCESS_FAILURE == null ? "" : ",reflectionFailure=" + ACCESS_FAILURE.getClass().getSimpleName());
    }

    public static final class GpuTreeSnapshot {
        public final Object[] distanceNodes;
        public final long[] distanceBounds;
        private final Map<Object, Integer> nodeIds;

        private GpuTreeSnapshot(Object[] nodes, long[] bounds, Map<Object, Integer> indices) {
            this.distanceNodes = nodes;
            this.distanceBounds = bounds;
            this.nodeIds = Collections.unmodifiableMap(new IdentityHashMap<>(indices));
        }

        public int distanceNodeCount() {
            return distanceNodes.length;
        }

        public int distanceNodeIndex(Object node) {
            Integer index = nodeIds.get(node);
            return index == null ? -1 : index;
        }
    }

    private static final class Access {
        private final Class<?> subTreeType;
        private final Class<?> leafType;
        private final MethodHandle rootGetter;
        private final MethodHandle childrenGetter;
        private final MethodHandle parameterSpaceGetter;

        private Access(Class<?> subTreeType, Class<?> leafType, MethodHandle rootGetter,
                       MethodHandle childrenGetter, MethodHandle parameterSpaceGetter) {
            this.subTreeType = subTreeType;
            this.leafType = leafType;
            this.rootGetter = rootGetter;
            this.childrenGetter = childrenGetter;
            this.parameterSpaceGetter = parameterSpaceGetter;
        }

        private static Access create() throws ReflectiveOperationException {
            ClassLoader loader = Climate.class.getClassLoader();
            Class<?> treeType = Class.forName("net.minecraft.world.level.biome.Climate$RTree", false, loader);
            Class<?> nodeType = Class.forName("net.minecraft.world.level.biome.Climate$RTree$Node", false, loader);
            Class<?> subTreeType = Class.forName("net.minecraft.world.level.biome.Climate$RTree$SubTree", false, loader);
            Class<?> leafType = Class.forName("net.minecraft.world.level.biome.Climate$RTree$Leaf", false, loader);
            if (!nodeType.isAssignableFrom(subTreeType) || !nodeType.isAssignableFrom(leafType)) {
                throw new IllegalStateException("Unexpected Biolith R-tree node hierarchy");
            }
            return new Access(subTreeType, leafType, fieldGetter(treeType, "root"),
                    fieldGetter(subTreeType, "children"), fieldGetter(nodeType, "parameterSpace"));
        }

        private static MethodHandle fieldGetter(Class<?> owner, String name)
                throws ReflectiveOperationException {
            Field field = owner.getDeclaredField(name);
            try {
                return MethodHandles.privateLookupIn(owner, MethodHandles.lookup())
                        .unreflectGetter(field)
                        .asType(MethodType.methodType(Object.class, Object.class));
            } catch (IllegalAccessException | RuntimeException inaccessible) {
                return unsafeFieldGetter(field);
            }
        }

        private static MethodHandle unsafeFieldGetter(Field field) throws ReflectiveOperationException {
            Class<?> unsafeType = Class.forName("sun.misc.Unsafe");
            Field singletonField = unsafeType.getDeclaredField("theUnsafe");
            singletonField.setAccessible(true);
            Object unsafe = singletonField.get(null);
            Method offsetMethod = unsafeType.getMethod("objectFieldOffset", Field.class);
            long offset = (long) offsetMethod.invoke(unsafe, field);
            Method getReference;
            try {
                getReference = unsafeType.getMethod("getReference", Object.class, long.class);
            } catch (NoSuchMethodException absent) {
                getReference = unsafeType.getMethod("getObject", Object.class, long.class);
            }
            MethodHandle getter = MethodHandles.publicLookup().unreflect(getReference).bindTo(unsafe);
            return MethodHandles.insertArguments(getter, 1, offset)
                    .asType(MethodType.methodType(Object.class, Object.class));
        }
    }
}
