package com.misp.mspellcompat.compat.biolith;

/** Deterministic host-side stand-in for the OpenCL kernel used by parity tests. */
public final class BiolithGpuRTreeOpenCL {
    public static final class Result {
        public final int bestLeafIndex, secondLeafIndex;
        public final long bestDistance, secondDistance;
        public Result(int bestLeafIndex, int secondLeafIndex, long bestDistance, long secondDistance) {
            this.bestLeafIndex = bestLeafIndex;
            this.secondLeafIndex = secondLeafIndex;
            this.bestDistance = bestDistance;
            this.secondDistance = secondDistance;
        }
    }

    public static Result search(BiolithRTreeFastSearch.GpuTreeSnapshot snapshot, long[] target) {
        if (snapshot == null || target == null || target.length != 7) return null;
        int bestIndex = -1, secondIndex = -1;
        int bestBiome = -1, secondBiome = -1;
        long bestDistance = Long.MAX_VALUE, secondDistance = Long.MAX_VALUE;
        for (int leaf = 0; leaf < snapshot.leafNodes.length; leaf++) {
            long distance = 0L;
            int base = leaf * 14;
            for (int axis = 0; axis < 7; axis++) {
                long min = snapshot.bounds[base + axis * 2];
                long max = snapshot.bounds[base + axis * 2 + 1];
                long delta = target[axis] < min ? min - target[axis]
                        : target[axis] > max ? target[axis] - max : 0L;
                distance += delta * delta;
            }
            int biome = snapshot.leafBiomeIds[leaf];
            if (secondDistance > distance) {
                if (bestDistance > distance) {
                    if (biome != bestBiome) {
                        secondDistance = bestDistance;
                        secondIndex = bestIndex;
                        secondBiome = bestBiome;
                    }
                    bestDistance = distance;
                    bestIndex = leaf;
                    bestBiome = biome;
                } else if (biome != bestBiome) {
                    secondDistance = distance;
                    secondIndex = leaf;
                    secondBiome = biome;
                }
            }
        }
        return new Result(bestIndex, secondIndex, bestDistance, secondDistance);
    }

    public static String statusSummary() { return "available=true,device=parity-test,batches=1,queries=1,queued=0"; }
}
