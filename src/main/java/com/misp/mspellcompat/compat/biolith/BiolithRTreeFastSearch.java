/*
 * Adapted from Biolith's allocation-reduced R-tree search implementation.
 * Original copyright: 2022 TerraformersMC, gniftygnome.
 * Modified for MSpell Compatibility Suite and Biolith 3.0.14 on 2026-12-29.
 * This file is licensed under LGPL-3.0-or-later; see LICENSE-BIOLITH-RTree-Search.txt.
 */

package com.misp.mspellcompat.compat.biolith;

import com.misp.mspellcompat.mixin.biolith.MixinBiolithClimateRTreeNodeDistance;
import com.mojang.logging.LogUtils;
import com.terraformersmc.biolith.api.biome.BiolithFittestNodes;
import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Climate;
import org.slf4j.Logger;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Objects;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

public final class BiolithRTreeFastSearch {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int MAX_DEPTH = 64;
    private static final String DEFAULT_METRIC_PREFIX =
            "com.terraformersmc.biolith.impl.compat.VanillaCompat$$Lambda";
    private static final AtomicBoolean ACTIVATION_REPORTED = new AtomicBoolean();
    private static final AtomicBoolean FALLBACK_REPORTED = new AtomicBoolean();
    private static final Access ACCESS;
    private static final Throwable ACCESS_FAILURE;
    private static final Map<Object, GpuTreeSnapshot> GPU_TREE_SNAPSHOTS =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static final AtomicBoolean GPU_SEARCH_REPORTED = new AtomicBoolean();
    private static final AtomicBoolean GPU_SEARCH_FALLBACK_REPORTED = new AtomicBoolean();
    private static final AtomicBoolean MAIN_THREAD_FALLBACK_REPORTED = new AtomicBoolean();
    private static final AtomicBoolean GPU_HOOK_REPORTED = new AtomicBoolean();
    private static final AtomicBoolean GPU_PARITY_FAILURE_REPORTED = new AtomicBoolean();
    private static final AtomicLong GPU_HOOK_CALLS = new AtomicLong();
    private static final AtomicLong GPU_CANDIDATE_RESULTS = new AtomicLong();
    private static final AtomicLong GPU_ACCEPTED_RESULTS = new AtomicLong();
    private static final AtomicLong GPU_CPU_FALLBACKS = new AtomicLong();
    private static final AtomicLong GPU_PARITY_CHECKS = new AtomicLong();
    private static final AtomicLong GPU_PARITY_FAILURES = new AtomicLong();
    private static final AtomicLong GPU_HOOK_FAILURES = new AtomicLong();
    private static final AtomicLong LAST_GPU_STATUS_LOG_NANOS = new AtomicLong();
    private static final Map<Object, Boolean> GPU_REJECTED_TREES =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static final ThreadLocal<GpuSelectionContext> LAST_GPU_SELECTION = new ThreadLocal<>();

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

    private BiolithRTreeFastSearch() {
    }

    public static SearchState newState() {
        return new SearchState();
    }

    public static BiolithFittestNodes<?> search(
            Object tree,
            Climate.TargetPoint point,
            Object metric,
            SearchState state
    ) throws Throwable {
        boolean diagnosticsEnabled = BiolithSearchDiagnostics.isEnabled();
        long startedAt = diagnosticsEnabled ? System.nanoTime() : 0L;
        if (state != null) {
            state.distanceEvaluations = 0L;
            state.collectDistanceMetrics = diagnosticsEnabled;
        }
        BiolithFittestNodes<?> result = null;
        try {
            if (isGpuSearchOptedIn()) {
                LAST_GPU_SELECTION.remove();
                result = searchWithGpu(tree, point, metric, state);
                if (result != null) {
                    return result;
                }
            }
            result = searchInternal(tree, point, metric, state);
            return result;
        } finally {
            if (diagnosticsEnabled) {
                long elapsed = System.nanoTime() - startedAt;
                BiolithSearchDiagnostics.recordFastSearch(elapsed,
                        state == null ? 0L : state.distanceEvaluations, result != null);
            }
        }
    }

    /**
     * GPU offload for Biolith's expensive nearest-two R-tree query. The original C2ME guard is
     * deliberately untouched: this accelerates Biolith's own query while preserving its normal
     * replacement/sub-biome code and the stock C2ME incompatibility policy.
     *
     * A missing OpenCL runtime, unsupported tree shape, failed kernel or timed-out device query
     * returns null; the original allocation-reduced CPU implementation then runs unchanged.
     */
    private static BiolithFittestNodes<?> searchWithGpu(
            Object tree,
            Climate.TargetPoint point,
            Object metric,
            SearchState state
    ) throws Throwable {
        // Never block Minecraft's main game threads on a synchronous OpenCL round-trip. Some mods
        // (notably Waves 1.6) populate large biome caches synchronously during PlayerLoggedInEvent;
        // dispatching one GPU request per cache coordinate can stall the integrated server for tens
        // of seconds. Background world-generation workers can still use the batched GPU path.
        if (isMinecraftMainThread()) {
            if (MAIN_THREAD_FALLBACK_REPORTED.compareAndSet(false, true)) {
                LOGGER.warn("[MSpellCompat] Skipping synchronous Biolith OpenCL queries on the Minecraft server/render thread; "
                        + "using the original CPU search there to avoid blocking login and world ticking. "
                        + "Background world-generation workers may still use the GPU path.");
            }
            return null;
        }
        if (ACCESS == null || tree == null || point == null || metric == null || state == null) {
            return null;
        }
        if (!metric.getClass().getName().startsWith(DEFAULT_METRIC_PREFIX)) {
            return null;
        }

        GpuTreeSnapshot snapshot = gpuSnapshot(tree);
        if (snapshot == null || snapshot.leafNodes.length == 0) {
            return null;
        }

        long[] target = BiolithTargetPointArrayCache.toParameterArray(point);
        BiolithGpuRTreeOpenCL.Result gpuResult = BiolithGpuRTreeOpenCL.search(snapshot, target);
        if (gpuResult == null || gpuResult.bestLeafIndex < 0
                || gpuResult.bestLeafIndex >= snapshot.leafNodes.length) {
            if (GPU_SEARCH_FALLBACK_REPORTED.compareAndSet(false, true)) {
                LOGGER.warn("[MSpellCompat] Biolith GPU R-tree search unavailable for this query; "
                        + "the original CPU search remains active");
            }
            return null;
        }

        Object best = snapshot.leafNodes[gpuResult.bestLeafIndex];
        Object bestKey = snapshot.biomeKeys[snapshot.leafBiomeIds[gpuResult.bestLeafIndex]];
        Object second = null;
        Object secondKey = null;
        long secondDistance = Long.MAX_VALUE;
        if (gpuResult.secondLeafIndex >= 0
                && gpuResult.secondLeafIndex < snapshot.leafNodes.length) {
            second = snapshot.leafNodes[gpuResult.secondLeafIndex];
            secondKey = snapshot.biomeKeys[snapshot.leafBiomeIds[gpuResult.secondLeafIndex]];
            secondDistance = gpuResult.secondDistance;
        }

        state.remember(metric, best, bestKey, second, secondKey);
        state.distanceEvaluations = snapshot.leafNodes.length;
        if (Boolean.getBoolean("mspellcompat.experimental.biolithGpuReplacement")) {
            GpuSelectionContext context = new GpuSelectionContext(
                    snapshot, target, point, metric, best, second,
                    gpuResult.bestLeafIndex, gpuResult.secondLeafIndex, gpuResult.bestDistance, secondDistance);
            LAST_GPU_SELECTION.set(context);
        } else {
            LAST_GPU_SELECTION.remove();
        }

        if (GPU_SEARCH_REPORTED.compareAndSet(false, true)) {
            LOGGER.info("[MSpellCompat] Biolith nearest-two R-tree selection is executing in OpenCL on {}; original Biolith replacement/sub-biome logic remains enabled on CPU",
                    backendDeviceName());
        }
        return second == null
                ? (BiolithFittestNodes<?>) ACCESS.twoNodeResult.invokeExact(best, gpuResult.bestDistance)
                : (BiolithFittestNodes<?>) ACCESS.fourNodeResult.invokeExact(
                        best, gpuResult.bestDistance, second, secondDistance);
    }

    private static String backendDeviceName() {
        String summary = BiolithGpuRTreeOpenCL.statusSummary();
        int device = summary.indexOf("device=");
        if (device < 0) return "OpenCL device";
        int end = summary.indexOf(',', device);
        return end < 0 ? summary.substring(device + 7) : summary.substring(device + 7, end);
    }

    private static boolean isMinecraftMainThread() {
        String name = Thread.currentThread().getName();
        return "Server thread".equals(name) || "Render thread".equals(name);
    }

    public static boolean isGpuSearchOptedIn() {
        return Boolean.getBoolean("mspellcompat.experimental.biolithGpuBiomeSelection");
    }

    /**
     * Tries the GPU nearest-two kernel for the real Biolith searchTreeGet call. Returning null is
     * intentional: the Mixin then leaves CallbackInfoReturnable untouched and Biolith executes its
     * own original CPU traversal. This method never substitutes our CPU clone for Biolith's method.
     */
    public static BiolithFittestNodes<?> tryGpuSearch(
            Object tree, Climate.TargetPoint point, Object metric, SearchState state) throws Throwable {
        GPU_HOOK_CALLS.incrementAndGet();
        maybeLogGpuSearchStatus();
        if (!isGpuSearchOptedIn() || tree == null || GPU_REJECTED_TREES.containsKey(tree)) {
            GPU_CPU_FALLBACKS.incrementAndGet();
            return null;
        }
        LAST_GPU_SELECTION.remove();
        if (state != null) {
            state.distanceEvaluations = 0L;
            state.collectDistanceMetrics = BiolithSearchDiagnostics.isEnabled();
        }
        BiolithFittestNodes<?> result = searchWithGpu(tree, point, metric, state);
        if (result == null) {
            GPU_CPU_FALLBACKS.incrementAndGet();
            return null;
        }
        GPU_CANDIDATE_RESULTS.incrementAndGet();
        if (GPU_HOOK_REPORTED.compareAndSet(false, true)) {
            LOGGER.info("[MSpellCompat] Biolith searchTreeGet hook reached the GPU query path; successful results will be returned to Biolith's original replacement/sub-biome logic");
        }
        maybeLogGpuSearchStatus();
        return result;
    }

    /**
     * Differentially checks the GPU nearest-two selection against the allocation-reduced CPU
     * reference derived from Biolith 3.0.14's traversal. On any difference the tree is rejected for
     * the remainder of this run and the caller must fall through to Biolith's original method.
     */
    public static boolean verifyGpuResultAgainstCpuReference(
            Object tree, Climate.TargetPoint point, Object metric, BiolithFittestNodes<?> gpuResult) {
        GPU_PARITY_CHECKS.incrementAndGet();
        boolean matches = false;
        try {
            BiolithFittestNodes<?> cpuResult = searchInternal(tree, point, metric, newState());
            matches = cpuResult != null && gpuResult != null
                    && cpuResult.ultimate() == gpuResult.ultimate()
                    && cpuResult.ultimateDistance() == gpuResult.ultimateDistance()
                    && cpuResult.penultimate() == gpuResult.penultimate()
                    && cpuResult.penultimateDistance() == gpuResult.penultimateDistance();
        } catch (Throwable failure) {
            if (GPU_PARITY_FAILURE_REPORTED.compareAndSet(false, true)) {
                LOGGER.error("[MSpellCompat] Biolith GPU/CPU parity verification failed to compute the CPU reference; this R-tree is falling back to stock Biolith", failure);
            }
        }
        if (!matches) {
            GPU_PARITY_FAILURES.incrementAndGet();
            GPU_CPU_FALLBACKS.incrementAndGet();
            GPU_REJECTED_TREES.put(tree, Boolean.TRUE);
            LAST_GPU_SELECTION.remove();
            if (GPU_PARITY_FAILURE_REPORTED.compareAndSet(false, true)) {
                LOGGER.error("[MSpellCompat] Biolith GPU nearest-two result differs from the CPU reference; GPU is disabled for this R-tree and the original Biolith search will run");
            }
            maybeLogGpuSearchStatus();
            return false;
        }
        return true;
    }

    public static void recordGpuResultAccepted() {
        GPU_ACCEPTED_RESULTS.incrementAndGet();
        maybeLogGpuSearchStatus();
    }

    public static void recordGpuHookFailure(Object tree, Throwable failure) {
        GPU_HOOK_FAILURES.incrementAndGet();
        GPU_CPU_FALLBACKS.incrementAndGet();
        if (tree != null) GPU_REJECTED_TREES.put(tree, Boolean.TRUE);
        LAST_GPU_SELECTION.remove();
        reportFallback(failure);
        maybeLogGpuSearchStatus();
    }

    public static String gpuRuntimeSummary() {
        return "hookCalls=" + GPU_HOOK_CALLS.get()
                + ",gpuCandidateResults=" + GPU_CANDIDATE_RESULTS.get()
                + ",gpuAcceptedResults=" + GPU_ACCEPTED_RESULTS.get()
                + ",cpuFallbacks=" + GPU_CPU_FALLBACKS.get()
                + ",parityChecks=" + GPU_PARITY_CHECKS.get()
                + ",parityFailures=" + GPU_PARITY_FAILURES.get()
                + ",hookFailures=" + GPU_HOOK_FAILURES.get()
                + ",rejectedTrees=" + GPU_REJECTED_TREES.size();
    }

    private static void maybeLogGpuSearchStatus() {
        long now = System.nanoTime();
        long previous = LAST_GPU_STATUS_LOG_NANOS.get();
        if (now - previous < java.util.concurrent.TimeUnit.SECONDS.toNanos(30)
                || !LAST_GPU_STATUS_LOG_NANOS.compareAndSet(previous, now)) return;
        LOGGER.info("[MSpellCompat] Live Biolith GPU R-tree search status: {}; backend={}; dispatch={}",
                gpuRuntimeSummary(), BiolithGpuRTreeOpenCL.statusSummary(), BiolithGpuDispatch.statusSummary());
    }

    /**
     * Gets or builds a stable flattened leaf list in the exact depth-first order used by the CPU
     * traversal. The GPU kernel scans those leaves in the same order and applies Biolith's strict
     * distance/tie comparisons, so duplicate biome keys remain distinct only for distance search.
     */
    private static GpuTreeSnapshot gpuSnapshot(Object tree) throws Throwable {
        synchronized (GPU_TREE_SNAPSHOTS) {
            GpuTreeSnapshot existing = GPU_TREE_SNAPSHOTS.get(tree);
            if (existing != null) {
                return existing;
            }
            GpuTreeSnapshot created = buildGpuSnapshot(tree);
            if (created != null) {
                GPU_TREE_SNAPSHOTS.put(tree, created);
            }
            return created;
        }
    }

    private static GpuTreeSnapshot buildGpuSnapshot(Object tree) throws Throwable {
        Access access = ACCESS;
        if (access == null) {
            return null;
        }
        Object root = (Object) access.rootGetter.invokeExact(tree);
        if (root == null) {
            return null;
        }

        ArrayDeque<Object> stack = new ArrayDeque<>();
        List<Object> allNodes = new ArrayList<>();
        List<long[]> allMinima = new ArrayList<>();
        List<long[]> allMaxima = new ArrayList<>();
        List<Object> leafNodes = new ArrayList<>();
        List<Object> keysByLeaf = new ArrayList<>();
        List<long[]> leafMinima = new ArrayList<>();
        List<long[]> leafMaxima = new ArrayList<>();
        stack.push(root);
        while (!stack.isEmpty()) {
            Object node = stack.pop();
            Object parameterSpaceObject = (Object) access.parameterSpaceGetter.invokeExact(node);
            if (!(parameterSpaceObject instanceof Climate.Parameter[] parameterSpace)
                    || parameterSpace.length != 7) {
                return null;
            }
            long[] min = new long[7];
            long[] max = new long[7];
            for (int axis = 0; axis < parameterSpace.length; axis++) {
                Climate.Parameter parameter = parameterSpace[axis];
                if (parameter == null) {
                    return null;
                }
                min[axis] = parameter.min();
                max[axis] = parameter.max();
            }

            // Keep every R-tree node in the exact traversal order. The GPU computes only the
            // pure distance values; Biolith's own traversal remains responsible for all pruning,
            // tie handling and final selection.
            allNodes.add(node);
            allMinima.add(min);
            allMaxima.add(max);
            if (allNodes.size() > MAX_GPU_SNAPSHOT_NODES) {
                return null;
            }

            if (access.leafType.isInstance(node)) {
                Object key = biomeKey(access, node);
                if (key == null) {
                    return null;
                }
                leafNodes.add(node);
                keysByLeaf.add(key);
                leafMinima.add(min);
                leafMaxima.add(max);
            } else if (access.subTreeType.isInstance(node)) {
                Object[] branch = children(access, node);
                if (branch == null || branch.length == 0) {
                    return null;
                }
                // Stack is LIFO: reverse-push to preserve the original child traversal order.
                for (int i = branch.length - 1; i >= 0; i--) {
                    stack.push(branch[i]);
                }
            } else {
                return null;
            }
            if (allNodes.size() + stack.size() > MAX_GPU_SNAPSHOT_NODES) {
                return null;
            }
        }

        Map<Object, Integer> idsByKey = new HashMap<>();
        List<Object> uniqueKeys = new ArrayList<>();
        List<Holder<?>> uniqueHolders = new ArrayList<>();
        int[] leafBiomeIds = new int[leafNodes.size()];
        long[] leafBounds = new long[leafNodes.size() * 14];
        for (int leafIndex = 0; leafIndex < leafNodes.size(); leafIndex++) {
            Object key = keysByLeaf.get(leafIndex);
            Integer biomeId = idsByKey.get(key);
            if (biomeId == null) {
                biomeId = uniqueKeys.size();
                idsByKey.put(key, biomeId);
                uniqueKeys.add(key);
                Object value = (Object) access.valueGetter.invokeExact(leafNodes.get(leafIndex));
                if (!(value instanceof Holder<?> holder)) {
                    return null;
                }
                uniqueHolders.add(holder);
            }
            leafBiomeIds[leafIndex] = biomeId;
            long[] min = leafMinima.get(leafIndex);
            long[] max = leafMaxima.get(leafIndex);
            writeBounds(leafBounds, leafIndex, min, max);
        }

        long[] distanceBounds = new long[allNodes.size() * 14];
        Map<Object, Integer> distanceNodeIds = new java.util.IdentityHashMap<>();
        for (int nodeIndex = 0; nodeIndex < allNodes.size(); nodeIndex++) {
            distanceNodeIds.put(allNodes.get(nodeIndex), nodeIndex);
            writeBounds(distanceBounds, nodeIndex, allMinima.get(nodeIndex), allMaxima.get(nodeIndex));
        }

        return new GpuTreeSnapshot(
                allNodes.toArray(), distanceBounds, distanceNodeIds,
                leafNodes.toArray(), uniqueKeys.toArray(), uniqueHolders.toArray(Holder[]::new),
                leafBiomeIds, leafBounds, uniqueKeys.size(), idsByKey);
    }

    private static final int MAX_GPU_SNAPSHOT_NODES = 131_072;

    private static void writeBounds(long[] bounds, int nodeIndex, long[] min, long[] max) {
        int base = nodeIndex * 14;
        for (int axis = 0; axis < 7; axis++) {
            bounds[base + axis * 2] = min[axis];
            bounds[base + axis * 2 + 1] = max[axis];
        }
    }

    /** Immutable snapshot of a Biolith R-tree, including all nodes and leaf metadata. */
    public static final class GpuTreeSnapshot {
        public final Object[] distanceNodes;
        public final long[] distanceBounds;
        private final Map<Object, Integer> distanceNodeIds;
        public final Object[] leafNodes;
        public final Object[] biomeKeys;
        public final Holder<?>[] biomeHolders;
        public final int[] leafBiomeIds;
        public final long[] bounds;
        public final int biomeCount;
        public final Map<Object, Integer> biomeIds;

        private GpuTreeSnapshot(Object[] distanceNodes, long[] distanceBounds,
                                Map<Object, Integer> distanceNodeIds,
                                Object[] leafNodes, Object[] biomeKeys, Holder<?>[] biomeHolders,
                                int[] leafBiomeIds, long[] bounds, int biomeCount,
                                Map<Object, Integer> biomeIds) {
            this.distanceNodes = distanceNodes;
            this.distanceBounds = distanceBounds;
            this.distanceNodeIds = java.util.Collections.unmodifiableMap(
                    new java.util.IdentityHashMap<>(distanceNodeIds));
            this.leafNodes = leafNodes;
            this.biomeKeys = biomeKeys;
            this.biomeHolders = biomeHolders;
            this.leafBiomeIds = leafBiomeIds;
            this.bounds = bounds;
            this.biomeCount = biomeCount;
            this.biomeIds = Map.copyOf(biomeIds);
        }

        public int distanceNodeCount() {
            return distanceNodes.length;
        }

        public int distanceNodeIndex(Object node) {
            Integer index = distanceNodeIds.get(node);
            return index == null ? -1 : index;
        }
    }

    /** The result context used by the follow-up GPU replacement/sub-biome stage. */
    public static final class GpuSelectionContext {
        public final GpuTreeSnapshot snapshot;
        public final long[] target;
        public final Climate.TargetPoint point;
        public final Object metric;
        public final Object bestLeaf;
        public final Object secondLeaf;
        public final int bestLeafIndex;
        public final int secondLeafIndex;
        public final long bestDistance;
        public final long secondDistance;

        private GpuSelectionContext(GpuTreeSnapshot snapshot, long[] target, Climate.TargetPoint point,
                                    Object metric, Object bestLeaf, Object secondLeaf, int bestLeafIndex, int secondLeafIndex,
                                    long bestDistance, long secondDistance) {
            this.snapshot = snapshot;
            this.target = target.clone();
            this.point = point;
            this.metric = metric;
            this.bestLeaf = bestLeaf;
            this.secondLeaf = secondLeaf;
            this.bestLeafIndex = bestLeafIndex;
            this.secondLeafIndex = secondLeafIndex;
            this.bestDistance = bestDistance;
            this.secondDistance = secondDistance;
        }
    }

    public static GpuSelectionContext consumeGpuSelection(
            Climate.TargetPoint point, BiolithFittestNodes<?> fittestNodes) {
        GpuSelectionContext context = LAST_GPU_SELECTION.get();
        LAST_GPU_SELECTION.remove();
        if (context == null || point == null || fittestNodes == null) {
            return null;
        }
        if (context.bestLeaf != fittestNodes.ultimate()
                || context.secondLeaf != fittestNodes.penultimate()
                || !Arrays.equals(context.target, BiolithTargetPointArrayCache.toParameterArray(point))) {
            return null;
        }
        return context;
    }

    private static BiolithFittestNodes<?> searchInternal(
            Object tree,
            Climate.TargetPoint point,
            Object metric,
            SearchState state
    ) throws Throwable {
        Access access = ACCESS;
        if (access == null) {
            reportFallback(ACCESS_FAILURE);
            return null;
        }
        if (tree == null || point == null || metric == null || state == null) {
            return null;
        }
        String metricClass = metric.getClass().getName();
        if (!metricClass.startsWith(DEFAULT_METRIC_PREFIX)) {
            reportSkipped("unsupported distance metric " + metricClass);
            return null;
        }

        Object root = (Object) access.rootGetter.invokeExact(tree);
        if (root == null) {
            reportSkipped("the Biolith R-tree has no root node");
            return null;
        }

        long[] candidate = BiolithTargetPointArrayCache.toParameterArray(point);
        Object best = state.metric == metric ? state.previousBest : null;
        Object second = state.metric == metric ? state.previousSecond : null;
        Object bestKey = state.metric == metric ? state.previousBestKey : null;
        Object secondKey = state.metric == metric ? state.previousSecondKey : null;
        long bestDistance = best == null ? Long.MAX_VALUE : distance(state, best, candidate);
        long secondDistance = second == null ? Long.MAX_VALUE : distance(state, second, candidate);

        if (bestDistance > secondDistance) {
            Object nodeSwap = best;
            best = second;
            second = nodeSwap;
            Object keySwap = bestKey;
            bestKey = secondKey;
            secondKey = keySwap;
            long distanceSwap = bestDistance;
            bestDistance = secondDistance;
            secondDistance = distanceSwap;
        }

        if (access.leafType.isInstance(root)) {
            Object key = biomeKey(access, root);
            if (key == null) {
                reportSkipped("the root leaf does not expose a biome registry key");
                return null;
            }
            long rootDistance = distance(state, root, candidate);
            state.remember(metric, root, key, null, null);
            reportActivated();
            return (BiolithFittestNodes<?>) access.twoNodeResult.invokeExact(root, rootDistance);
        }
        if (!access.subTreeType.isInstance(root)) {
            reportSkipped("unexpected Biolith R-tree root type " + root.getClass().getName());
            return null;
        }

        Object[] rootChildren = children(access, root);
        if (rootChildren == null || rootChildren.length == 0) {
            reportSkipped("the Biolith root subtree has no children");
            return null;
        }
        state.children[0] = rootChildren;
        state.next[0] = 0;
        int depth = 0;

        while (state.next[depth] < state.children[depth].length) {
            Object node = state.children[depth][state.next[depth]++];
            long nodeDistance = distance(state, node, candidate);

            while (access.subTreeType.isInstance(node) && secondDistance > nodeDistance) {
                if (depth + 1 >= MAX_DEPTH) {
                    reportSkipped("the Biolith R-tree exceeds the supported depth of " + MAX_DEPTH);
                    return null;
                }
                Object[] branchChildren = children(access, node);
                if (branchChildren == null || branchChildren.length == 0) {
                    reportSkipped("a Biolith R-tree subtree has no children");
                    return null;
                }
                state.children[++depth] = branchChildren;
                node = branchChildren[0];
                state.next[depth] = 1;
                nodeDistance = distance(state, node, candidate);
            }

            if (access.leafType.isInstance(node) && secondDistance > nodeDistance) {
                Object leafKey = biomeKey(access, node);
                if (leafKey == null) {
                    reportSkipped("a Biolith R-tree leaf does not expose a biome registry key");
                    return null;
                }

                if (bestDistance > nodeDistance) {
                    if (!Objects.equals(leafKey, bestKey)) {
                        secondDistance = bestDistance;
                        second = best;
                        secondKey = bestKey;
                    }
                    bestDistance = nodeDistance;
                    best = node;
                    bestKey = leafKey;
                } else if (!Objects.equals(leafKey, bestKey)) {
                    secondDistance = nodeDistance;
                    second = node;
                    secondKey = leafKey;
                }
            } else if (!access.leafType.isInstance(node) && !access.subTreeType.isInstance(node)) {
                reportSkipped("unexpected Biolith R-tree node type " + node.getClass().getName());
                return null;
            }

            while (depth > 0 && state.next[depth] >= state.children[depth].length) {
                state.children[depth] = null;
                depth--;
            }
        }

        if (best == null || bestKey == null) {
            reportSkipped("the Biolith R-tree traversal found no registered biome leaf");
            return null;
        }

        state.remember(metric, best, bestKey, second, secondKey);
        reportActivated();
        if (second == null) {
            return (BiolithFittestNodes<?>) access.twoNodeResult.invokeExact(best, bestDistance);
        }
        return (BiolithFittestNodes<?>) access.fourNodeResult.invokeExact(
                best, bestDistance, second, secondDistance);
    }

    public static void reportFallback(Throwable failure) {
        if (FALLBACK_REPORTED.compareAndSet(false, true)) {
            if (failure == null) {
                LOGGER.warn("[MSpellCompat] Biolith fast R-tree search declined the current query; original Biolith search remains active");
            } else {
                LOGGER.warn("[MSpellCompat] Biolith fast R-tree search unavailable; original Biolith search remains active", failure);
            }
        }
    }

    private static void reportSkipped(String reason) {
        if (FALLBACK_REPORTED.compareAndSet(false, true)) {
            LOGGER.warn("[MSpellCompat] Biolith fast R-tree search skipped: " + reason
                    + "; original Biolith search remains active");
        }
    }

    private static void reportActivated() {
        if (ACTIVATION_REPORTED.compareAndSet(false, true)) {
            LOGGER.info("[MSpellCompat] Activated allocation-reduced Biolith R-tree search for Biolith 3.0.14");
        }
    }

    private static long distance(SearchState state, Object node, long[] candidate) {
        if (state.collectDistanceMetrics) {
            state.distanceEvaluations++;
        }
        return ((MixinBiolithClimateRTreeNodeDistance) node).mspell$distance(candidate);
    }

    private static Object[] children(Access access, Object subTree) throws Throwable {
        Object value = (Object) access.childrenGetter.invokeExact(subTree);
        return value instanceof Object[] nodes ? nodes : null;
    }

    private static Object biomeKey(Access access, Object leaf) throws Throwable {
        Object value = (Object) access.valueGetter.invokeExact(leaf);
        if (!(value instanceof Holder<?> holder)) {
            return null;
        }
        if (value instanceof Holder.Reference<?> reference) {
            return reference.key();
        }
        return holder.unwrapKey().orElse(null);
    }

    public static final class SearchState {
        private final Object[][] children = new Object[MAX_DEPTH][];
        private final int[] next = new int[MAX_DEPTH];
        private Object metric;
        private Object previousBest;
        private Object previousSecond;
        private Object previousBestKey;
        private Object previousSecondKey;
        private long distanceEvaluations;
        private boolean collectDistanceMetrics;

        private void remember(Object currentMetric, Object best, Object bestKey,
                              Object second, Object secondKey) {
            metric = currentMetric;
            previousBest = best;
            previousSecond = second;
            previousBestKey = bestKey;
            previousSecondKey = secondKey;
        }
    }

    private static final class Access {
        private final Class<?> subTreeType;
        private final Class<?> leafType;
        private final MethodHandle rootGetter;
        private final MethodHandle childrenGetter;
        private final MethodHandle valueGetter;
        private final MethodHandle parameterSpaceGetter;
        private final MethodHandle twoNodeResult;
        private final MethodHandle fourNodeResult;

        private Access(Class<?> subTreeType, Class<?> leafType, MethodHandle rootGetter,
                       MethodHandle childrenGetter, MethodHandle valueGetter,
                       MethodHandle parameterSpaceGetter,
                       MethodHandle twoNodeResult, MethodHandle fourNodeResult) {
            this.subTreeType = subTreeType;
            this.leafType = leafType;
            this.rootGetter = rootGetter;
            this.childrenGetter = childrenGetter;
            this.valueGetter = valueGetter;
            this.parameterSpaceGetter = parameterSpaceGetter;
            this.twoNodeResult = twoNodeResult;
            this.fourNodeResult = fourNodeResult;
        }

        private static Access create() throws ReflectiveOperationException {
            ClassLoader loader = Climate.class.getClassLoader();
            Class<?> treeType = Class.forName("net.minecraft.world.level.biome.Climate$RTree", false, loader);
            Class<?> nodeType = Class.forName("net.minecraft.world.level.biome.Climate$RTree$Node", false, loader);
            Class<?> subTreeType = Class.forName("net.minecraft.world.level.biome.Climate$RTree$SubTree", false, loader);
            Class<?> leafType = Class.forName("net.minecraft.world.level.biome.Climate$RTree$Leaf", false, loader);

            MethodHandle rootGetter = fieldGetter(treeType, "root");
            MethodHandle childrenGetter = fieldGetter(subTreeType, "children");
            MethodHandle valueGetter = fieldGetter(leafType, "value");
            // Minecraft 1.21.1 Node stores its 7-D climate bounds in Parameter[] parameterSpace;
            // min/max are accessors on each Climate.Parameter, not fields on the R-tree node.
            MethodHandle parameterSpaceGetter = fieldGetter(nodeType, "parameterSpace");

            MethodHandles.Lookup lookup = MethodHandles.lookup();
            Constructor<?> twoArgument = BiolithFittestNodes.class.getDeclaredConstructor(leafType, long.class);
            Constructor<?> fourArgument = BiolithFittestNodes.class.getDeclaredConstructor(
                    leafType, long.class, leafType, long.class);
            MethodHandle twoNodeResult = constructorHandle(twoArgument, lookup)
                    .asType(MethodType.methodType(BiolithFittestNodes.class, Object.class, long.class));
            MethodHandle fourNodeResult = constructorHandle(fourArgument, lookup)
                    .asType(MethodType.methodType(BiolithFittestNodes.class,
                            Object.class, long.class, Object.class, long.class));

            if (!nodeType.isAssignableFrom(leafType)
                    || !nodeType.isAssignableFrom(subTreeType)) {
                throw new IllegalStateException("Biolith R-tree node hierarchy is not compatible");
            }
            return new Access(subTreeType, leafType, rootGetter, childrenGetter,
                    valueGetter, parameterSpaceGetter, twoNodeResult, fourNodeResult);
        }

        private static MethodHandle fieldGetter(Class<?> owner, String fieldName)
                throws ReflectiveOperationException {
            Field field = owner.getDeclaredField(fieldName);
            MethodHandles.Lookup lookup = MethodHandles.lookup();
            try {
                return MethodHandles.privateLookupIn(owner, lookup)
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
            long offset;
            try {
                offset = (long) offsetMethod.invoke(unsafe, field);
            } catch (ReflectiveOperationException exception) {
                throw exception;
            }

            Method getReference;
            try {
                getReference = unsafeType.getMethod("getReference", Object.class, long.class);
            } catch (NoSuchMethodException noGetReference) {
                getReference = unsafeType.getMethod("getObject", Object.class, long.class);
            }
            MethodHandle getter;
            try {
                getter = MethodHandles.publicLookup().unreflect(getReference).bindTo(unsafe);
            } catch (IllegalAccessException inaccessible) {
                throw inaccessible;
            }
            return MethodHandles.insertArguments(getter, 1, offset)
                    .asType(MethodType.methodType(Object.class, Object.class));
        }

        private static MethodHandle constructorHandle(Constructor<?> constructor,
                                                      MethodHandles.Lookup lookup)
                throws IllegalAccessException {
            try {
                return MethodHandles.publicLookup().unreflectConstructor(constructor);
            } catch (IllegalAccessException inaccessible) {
                return MethodHandles.privateLookupIn(constructor.getDeclaringClass(), lookup)
                        .unreflectConstructor(constructor);
            }
        }
    }
}
