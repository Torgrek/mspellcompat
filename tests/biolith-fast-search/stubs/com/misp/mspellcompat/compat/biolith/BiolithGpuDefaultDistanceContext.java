package com.misp.mspellcompat.compat.biolith;

public final class BiolithGpuDefaultDistanceContext {
    private BiolithGpuDefaultDistanceContext() {}
    public static void clear() {}
    public static void install(BiolithRTreeFastSearch.GpuTreeSnapshot snapshot,
                               long[] targetValues, long[] distances) {}
    public static String statusSummary() { return "stub"; }
}
