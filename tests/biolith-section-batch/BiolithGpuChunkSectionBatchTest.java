package com.misp.mspellcompat.compat.biolith;

import com.terraformersmc.biolith.impl.compat.VanillaCompat$$Lambda;
import net.minecraft.world.level.biome.Climate;

public final class BiolithGpuChunkSectionBatchTest {
    private static Climate.Parameter[] range(long min, long max) {
        Climate.Parameter[] result = new Climate.Parameter[7];
        for (int i = 0; i < result.length; i++) result[i] = new Climate.Parameter(min, max);
        return result;
    }

    private static Climate.RTree tree() {
        Climate.RTree.Leaf left = new Climate.RTree.Leaf(range(-1000, 1000));
        Climate.RTree.Leaf right = new Climate.RTree.Leaf(range(1001, 2000));
        Climate.RTree.SubTree root = new Climate.RTree.SubTree(range(-2000, 3000), left, right);
        return new Climate.RTree(root);
    }

    private static long[] target(Climate.TargetPoint point) {
        return BiolithTargetPointArrayCache.toParameterArray(point).clone();
    }

    public static void main(String[] args) throws Throwable {
        Thread.currentThread().setName("C2ME worker test");
        System.setProperty("mspellcompat.experimental.biolithGpuBiomeSelection", "true");
        System.setProperty("mspellcompat.experimental.biolithGpuDistanceVerify", "true");
        VanillaCompat$$Lambda metric = new VanillaCompat$$Lambda();
        Climate.RTree tree = tree();
        Climate.RTree.Node root = (Climate.RTree.Node) treeRoot(tree);
        Climate.Sampler sampler = new Climate.Sampler();

        // The first R-tree query triggers one matrix containing every unique 4x4x4 section target.
        BiolithGpuChunkSectionBatch.begin(sampler, 8, 16, 24);
        Climate.TargetPoint first = sampler.sample(8, 16, 24);
        BiolithGpuChunkSectionBatch.captureSamplerTarget(sampler, 8, 16, 24, first);
        BiolithGpuChunkSectionBatch.prepareTreeSearch(tree, first, metric);
        long firstDistance = BiolithGpuChunkSectionBatch.lookupDistance(root, target(first));
        if (firstDistance == Long.MIN_VALUE) throw new AssertionError("GPU distance was not installed for the active stock search");
        long stock = root.mspell$distance(target(first));
        if (firstDistance != stock) throw new AssertionError("GPU distance must match original Node.distance");
        if (BiolithGpuNodeDistanceOpenCL.batchCalls != 1 || BiolithGpuNodeDistanceOpenCL.lastTargetCount != 64)
            throw new AssertionError("expected one full 64-target GPU matrix, calls=" + BiolithGpuNodeDistanceOpenCL.batchCalls
                    + ", targets=" + BiolithGpuNodeDistanceOpenCL.lastTargetCount);

        // Each of the remaining 63 positions reuses the already computed matrix, with no new GPU request.
        for (int dx = 0; dx < 4; dx++) {
            for (int dy = 0; dy < 4; dy++) {
                for (int dz = 0; dz < 4; dz++) {
                    Climate.TargetPoint point = BiolithGpuChunkSectionBatch.cachedSamplerTarget(
                            sampler, 8 + dx, 16 + dy, 24 + dz);
                    if (point == null) throw new AssertionError("section sampler target was not retained");
                    BiolithGpuChunkSectionBatch.prepareTreeSearch(tree, point, metric);
                    long actual = BiolithGpuChunkSectionBatch.lookupDistance(root, target(point));
                    if (actual == Long.MIN_VALUE || actual != root.mspell$distance(target(point))) {
                        throw new AssertionError("stock distance parity failed at section offset " + dx + "," + dy + "," + dz);
                    }
                    BiolithGpuChunkSectionBatch.finishTreeSearch();
                }
            }
        }
        if (BiolithGpuNodeDistanceOpenCL.batchCalls != 1)
            throw new AssertionError("a section/tree must submit only one full GPU matrix, calls="
                    + BiolithGpuNodeDistanceOpenCL.batchCalls);
        BiolithGpuChunkSectionBatch.finish();
        if (!BiolithGpuDefaultDistanceAdapter.paritySummary().contains("checks=1"))
            throw new AssertionError("the first successful tree matrix must be verified exactly once: "
                    + BiolithGpuDefaultDistanceAdapter.paritySummary());

        // A delayed GPU batch gets at most one bounded wait per section, then falls back to CPU;
        // a later query may consume the result if it completes before the section ends.
        BiolithGpuNodeDistanceOpenCL.delayNext = true;
        BiolithGpuChunkSectionBatch.begin(sampler, 40, 48, 56);
        Climate.TargetPoint delayedPoint = sampler.sample(40, 48, 56);
        BiolithGpuChunkSectionBatch.captureSamplerTarget(sampler, 40, 48, 56, delayedPoint);
        long startNanos = System.nanoTime();
        BiolithGpuChunkSectionBatch.prepareTreeSearch(tree, delayedPoint, metric);
        long elapsedMillis = java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
        if (elapsedMillis > 500) throw new AssertionError("section adapter blocked while waiting for GPU: " + elapsedMillis + " ms");
        if (BiolithGpuChunkSectionBatch.lookupDistance(root, target(delayedPoint)) != Long.MIN_VALUE)
            throw new AssertionError("a not-yet-completed GPU batch must use stock CPU distance");
        if (BiolithGpuNodeDistanceOpenCL.lastFuture == null || BiolithGpuNodeDistanceOpenCL.lastFuture.isDone())
            throw new AssertionError("delayed GPU future should still be pending");
        if (BiolithGpuChunkSectionBatch.statusSummary().contains("firstResultWaitTimeouts=0"))
            throw new AssertionError("bounded first-result wait timeout should be recorded");
        BiolithGpuNodeDistanceOpenCL.completeDelayed();
        BiolithGpuChunkSectionBatch.prepareTreeSearch(tree, delayedPoint, metric);
        long delayedDistance = BiolithGpuChunkSectionBatch.lookupDistance(root, target(delayedPoint));
        if (delayedDistance == Long.MIN_VALUE || delayedDistance != root.mspell$distance(target(delayedPoint)))
            throw new AssertionError("completed async GPU matrix did not match stock distance");
        BiolithGpuChunkSectionBatch.finishTreeSearch();
        BiolithGpuChunkSectionBatch.finish();
        if (!BiolithGpuDefaultDistanceAdapter.paritySummary().contains("checks=1"))
            throw new AssertionError("verified tree snapshots must not repeat full CPU parity work: "
                    + BiolithGpuDefaultDistanceAdapter.paritySummary());

        // Ending a section while a batch is pending cancels the orphaned request instead of
        // allowing queued work to accumulate after the caller has moved on.
        BiolithGpuNodeDistanceOpenCL.delayNext = true;
        BiolithGpuChunkSectionBatch.begin(sampler, 72, 80, 88);
        Climate.TargetPoint abandonedPoint = sampler.sample(72, 80, 88);
        BiolithGpuChunkSectionBatch.captureSamplerTarget(sampler, 72, 80, 88, abandonedPoint);
        BiolithGpuChunkSectionBatch.prepareTreeSearch(tree, abandonedPoint, metric);
        var abandonedFuture = BiolithGpuNodeDistanceOpenCL.lastFuture;
        if (abandonedFuture == null || abandonedFuture.isDone())
            throw new AssertionError("the abandoned batch must initially be pending");
        BiolithGpuChunkSectionBatch.finish();
        if (!abandonedFuture.isCancelled())
            throw new AssertionError("unfinished section batch must be cancelled when the section closes");
        BiolithGpuNodeDistanceOpenCL.completeDelayed();

        // Identical climate vectors are deduplicated before dispatch.
        Climate.Sampler constantSampler = new Climate.Sampler(true);
        BiolithGpuChunkSectionBatch.begin(constantSampler, 0, 0, 0);
        Climate.TargetPoint constant = constantSampler.sample(0, 0, 0);
        BiolithGpuChunkSectionBatch.captureSamplerTarget(constantSampler, 0, 0, 0, constant);
        BiolithGpuChunkSectionBatch.prepareTreeSearch(tree, constant, metric);
        if (BiolithGpuNodeDistanceOpenCL.lastTargetCount != 1)
            throw new AssertionError("duplicate target vectors must be deduplicated to one GPU row");
        BiolithGpuChunkSectionBatch.finishTreeSearch();
        BiolithGpuChunkSectionBatch.finish();

        // A failed GPU batch must be a strict CPU fallback, and must not be retried 64 times per section.
        BiolithGpuNodeDistanceOpenCL.returnNull = true;
        int before = BiolithGpuNodeDistanceOpenCL.batchCalls;
        BiolithGpuChunkSectionBatch.begin(sampler, 32, 48, 64);
        Climate.TargetPoint fallbackPoint = sampler.sample(32, 48, 64);
        BiolithGpuChunkSectionBatch.captureSamplerTarget(sampler, 32, 48, 64, fallbackPoint);
        BiolithGpuChunkSectionBatch.prepareTreeSearch(tree, fallbackPoint, metric);
        if (BiolithGpuChunkSectionBatch.lookupDistance(root, target(fallbackPoint)) != Long.MIN_VALUE)
            throw new AssertionError("failed GPU batch must not substitute a distance");
        for (int i = 0; i < 10; i++) {
            BiolithGpuChunkSectionBatch.finishTreeSearch();
            BiolithGpuChunkSectionBatch.prepareTreeSearch(tree, fallbackPoint, metric);
            BiolithGpuChunkSectionBatch.lookupDistance(root, target(fallbackPoint));
        }
        if (BiolithGpuNodeDistanceOpenCL.batchCalls != before + 1)
            throw new AssertionError("failed section batch was retried multiple times within one section");
        BiolithGpuChunkSectionBatch.finishTreeSearch();
        BiolithGpuChunkSectionBatch.finish();
        BiolithGpuNodeDistanceOpenCL.returnNull = false;

        // A non-vanilla metric must never use the precomputed matrix.
        BiolithGpuChunkSectionBatch.begin(sampler, 0, 0, 0);
        Climate.TargetPoint nonDefault = sampler.sample(0, 0, 0);
        BiolithGpuChunkSectionBatch.prepareTreeSearch(tree, nonDefault, new Object());
        if (BiolithGpuChunkSectionBatch.lookupDistance(root, target(nonDefault)) != Long.MIN_VALUE)
            throw new AssertionError("unsupported metric must use stock CPU distance");
        BiolithGpuChunkSectionBatch.finish();

        System.out.println("Biolith section-batch adapter: one full section matrix, bounded one-time wait, stock distance parity, deduplication, live counters, and fail-closed fallback passed");
    }

    private static Object treeRoot(Climate.RTree tree) throws Exception {
        var field = Climate.RTree.class.getDeclaredField("root");
        field.setAccessible(true);
        return field.get(tree);
    }
}
