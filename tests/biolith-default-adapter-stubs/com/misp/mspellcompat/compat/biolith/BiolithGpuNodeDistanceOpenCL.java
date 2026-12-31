package com.misp.mspellcompat.compat.biolith;

import java.util.concurrent.CompletableFuture;

public final class BiolithGpuNodeDistanceOpenCL {
    public static boolean returnNull;
    public static boolean corruptOutput;
    public static boolean delayNext;
    public static int batchCalls;
    public static int lastTargetCount;
    public static CompletableFuture<long[][]> lastFuture;
    private static long[][] delayedResult;
    public static int boundedWaiters;
    public static int maxBoundedWaiters;
    public static boolean backendReady = true;

    public static String statusSummary() {
        return "available=true,gpuKernels=" + batchCalls + ",boundedWaiters=" + boundedWaiters;
    }
    public static boolean isBackendReady() { return backendReady; }
    public static void beginBoundedWait() { boundedWaiters++; maxBoundedWaiters = Math.max(maxBoundedWaiters, boundedWaiters); }
    public static void endBoundedWait() { boundedWaiters = Math.max(0, boundedWaiters - 1); }

    public static CompletableFuture<long[][]> requestDistancesBatch(
            BiolithGpuDefaultDistanceAdapter.GpuTreeSnapshot snapshot, long[][] targets) {
        batchCalls++;
        lastTargetCount = targets.length;
        if (returnNull) return CompletableFuture.completedFuture(null);
        long[][] result = new long[targets.length][snapshot.distanceNodeCount()];
        for (int q = 0; q < targets.length; q++) {
            for (int i = 0; i < result[q].length; i++) {
                long distance = 0;
                for (int axis = 0; axis < 7; axis++) {
                    long min = snapshot.distanceBounds[i * 14 + axis * 2];
                    long max = snapshot.distanceBounds[i * 14 + axis * 2 + 1];
                    long value = targets[q][axis];
                    long delta = value < min ? min - value : value > max ? value - max : 0;
                    distance += delta * delta;
                }
                result[q][i] = distance;
            }
        }
        if (corruptOutput && result.length > 0 && result[0].length > 0) result[0][0]++;
        if (delayNext) {
            delayNext = false;
            delayedResult = result;
            lastFuture = new CompletableFuture<>();
            return lastFuture;
        }
        lastFuture = CompletableFuture.completedFuture(result);
        return lastFuture;
    }

    public static void completeDelayed() {
        if (lastFuture == null || delayedResult == null) throw new AssertionError("no delayed batch is pending");
        lastFuture.complete(delayedResult);
        delayedResult = null;
    }
}
