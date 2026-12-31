package com.misp.mspellcompat.compat.biolith;

import com.terraformersmc.biolith.impl.compat.VanillaCompat$$Lambda;
import net.minecraft.world.level.biome.Climate;

public final class BiolithGpuDefaultDistanceAdapterTest {
    private static Climate.Parameter[] range(long min, long max) {
        Climate.Parameter[] result = new Climate.Parameter[7];
        for (int i = 0; i < result.length; i++) result[i] = new Climate.Parameter(min, max);
        return result;
    }
    private record Fixture(Climate.RTree tree, Climate.RTree.SubTree root,
                           Climate.RTree.Leaf left, Climate.RTree.Leaf right) {}
    private static Fixture tree(long offset) {
        Climate.RTree.Leaf left = new Climate.RTree.Leaf(range(-10 + offset, 10 + offset));
        Climate.RTree.Leaf right = new Climate.RTree.Leaf(range(20 + offset, 30 + offset));
        Climate.RTree.SubTree root = new Climate.RTree.SubTree(range(-20 + offset, 40 + offset), left, right);
        return new Fixture(new Climate.RTree(root), root, left, right);
    }
    private static long[][] calculate(BiolithGpuDefaultDistanceAdapter.GpuTreeSnapshot snapshot, long[][] targets) {
        long[][] out = new long[targets.length][snapshot.distanceNodeCount()];
        for (int q = 0; q < targets.length; q++) {
            for (int n = 0; n < out[q].length; n++) {
                long sum = 0;
                for (int axis = 0; axis < 7; axis++) {
                    long min = snapshot.distanceBounds[n * 14 + axis * 2];
                    long max = snapshot.distanceBounds[n * 14 + axis * 2 + 1];
                    long value = targets[q][axis];
                    long delta = value < min ? min - value : value > max ? value - max : 0;
                    sum += delta * delta;
                }
                out[q][n] = sum;
            }
        }
        return out;
    }
    public static void main(String[] args) throws Throwable {
        Thread.currentThread().setName("WorldGen worker test");
        System.setProperty("mspellcompat.experimental.biolithGpuBiomeSelection", "true");
        System.setProperty("mspellcompat.experimental.biolithGpuDistanceVerify", "true");
        VanillaCompat$$Lambda metric = new VanillaCompat$$Lambda();
        Climate.TargetPoint zero = new Climate.TargetPoint(new long[7]);

        Fixture first = tree(0);
        var snapshot = BiolithGpuDefaultDistanceAdapter.snapshotForTree(first.tree());
        if (snapshot == null || snapshot.distanceNodeCount() != 3)
            throw new AssertionError("tree snapshot must contain root and both leaves");
        if (!BiolithGpuDefaultDistanceAdapter.isDefaultMetric(metric))
            throw new AssertionError("vanilla Biolith metric was not recognized");

        BiolithGpuDefaultDistanceContext.beginQuery();
        if (!BiolithGpuDefaultDistanceAdapter.prepare(first.tree(), zero, metric))
            throw new AssertionError("completed valid GPU distance row should be accepted");
        long[] target = BiolithTargetPointArrayCache.toParameterArray(zero).clone();
        long expected = calculate(snapshot, new long[][]{target})[0][snapshot.distanceNodeIndex(first.left())];
        if (BiolithGpuDefaultDistanceContext.lookup(first.left(), target) != expected)
            throw new AssertionError("active stock R-tree Node.distance should receive the GPU scalar");
        if (BiolithGpuDefaultDistanceAdapter.querySummary().contains("successes=0"))
            throw new AssertionError("accepted GPU row must be counted as success");
        if (!BiolithGpuDefaultDistanceAdapter.paritySummary().contains("checks=1,failures=0"))
            throw new AssertionError("first GPU row must be verified against all stock node distances");

        // A nested query with no context must not see the outer query's GPU values; popping it restores the outer context.
        BiolithGpuDefaultDistanceContext.beginQuery();
        if (BiolithGpuDefaultDistanceContext.lookup(first.left(), target) != Long.MIN_VALUE)
            throw new AssertionError("nested empty scope leaked the parent GPU distances");
        if (!BiolithGpuDefaultDistanceContext.statusSummary().contains("contextMisses=0"))
            throw new AssertionError("CPU-only nested scopes must not increment the global miss counter");
        BiolithGpuDefaultDistanceContext.endQuery();
        if (BiolithGpuDefaultDistanceContext.lookup(first.left(), target) != expected)
            throw new AssertionError("ending a nested search must restore its parent distance row");
        BiolithGpuDefaultDistanceContext.endQuery();

        // Simulate the high-volume CPU fallback path seen in the runtime log. Empty scopes must
        // reuse per-thread state and must not perform an atomic counter update for every node miss.
        for (int i = 0; i < 100_000; i++) {
            BiolithGpuDefaultDistanceContext.beginQuery();
            if (BiolithGpuDefaultDistanceContext.lookup(first.left(), target) != Long.MIN_VALUE)
                throw new AssertionError("empty CPU fallback scope must never supply GPU data");
            BiolithGpuDefaultDistanceContext.endQuery();
        }
        if (!BiolithGpuDefaultDistanceContext.statusSummary().contains("contextMisses=0"))
            throw new AssertionError("100,000 CPU fallback scopes must not generate global context misses");

        Fixture second = tree(100);
        var secondSnapshot = BiolithGpuDefaultDistanceAdapter.snapshotForTree(second.tree());
        com.misp.mspellcompat.compat.biolith.BiolithGpuNodeDistanceOpenCL.corruptOutput = true;
        BiolithGpuDefaultDistanceContext.beginQuery();
        if (BiolithGpuDefaultDistanceAdapter.prepare(second.tree(), zero, metric))
            throw new AssertionError("corrupt GPU row must fall through to stock Biolith");
        BiolithGpuDefaultDistanceContext.endQuery();
        com.misp.mspellcompat.compat.biolith.BiolithGpuNodeDistanceOpenCL.corruptOutput = false;
        if (!BiolithGpuDefaultDistanceAdapter.isTreeSnapshotRejected(secondSnapshot))
            throw new AssertionError("a parity failure must reject later GPU rows for that snapshot");
        if (!BiolithGpuDefaultDistanceAdapter.paritySummary().contains("failures=1"))
            throw new AssertionError("parity mismatch was not recorded");

        // A pending GPU request has a hard deadline and can never stall a worldgen worker indefinitely.
        com.misp.mspellcompat.compat.biolith.BiolithGpuNodeDistanceOpenCL.delayNext = true;
        BiolithGpuDefaultDistanceContext.beginQuery();
        if (BiolithGpuDefaultDistanceAdapter.prepare(first.tree(), zero, metric))
            throw new AssertionError("a result arriving after the deadline must fall back to CPU");
        BiolithGpuDefaultDistanceContext.endQuery();
        if (com.misp.mspellcompat.compat.biolith.BiolithGpuNodeDistanceOpenCL.lastFuture == null
                || !com.misp.mspellcompat.compat.biolith.BiolithGpuNodeDistanceOpenCL.lastFuture.isCancelled())
            throw new AssertionError("timed-out GPU request should be cancelled before dispatch if still queued");
        if (!BiolithGpuDefaultDistanceAdapter.querySummary().contains("waitTimeouts=1"))
            throw new AssertionError("GPU wait timeout must be counted");
        if (com.misp.mspellcompat.compat.biolith.BiolithGpuNodeDistanceOpenCL.boundedWaiters != 0)
            throw new AssertionError("bounded waiter count leaked after timeout");

        com.misp.mspellcompat.compat.biolith.BiolithGpuNodeDistanceOpenCL.returnNull = true;
        BiolithGpuDefaultDistanceContext.beginQuery();
        if (BiolithGpuDefaultDistanceAdapter.prepare(first.tree(), zero, metric))
            throw new AssertionError("missing backend result must fall back to stock CPU method");
        if (BiolithGpuDefaultDistanceContext.lookup(first.left(), target) != Long.MIN_VALUE)
            throw new AssertionError("CPU fallback scope must not inherit stale GPU values");
        BiolithGpuDefaultDistanceContext.endQuery();
        com.misp.mspellcompat.compat.biolith.BiolithGpuNodeDistanceOpenCL.returnNull = false;

        System.clearProperty("mspellcompat.experimental.biolithGpuBiomeSelection");
        BiolithGpuDefaultDistanceContext.beginQuery();
        if (BiolithGpuDefaultDistanceAdapter.prepare(first.tree(), zero, metric))
            throw new AssertionError("GPU adapter must respect opt-in flag");
        BiolithGpuDefaultDistanceContext.endQuery();
        System.out.println("Biolith live R-tree hook, scalar handoff, parity, nested context, bounded timeout, and fail-closed fallback: passed");
    }
}
