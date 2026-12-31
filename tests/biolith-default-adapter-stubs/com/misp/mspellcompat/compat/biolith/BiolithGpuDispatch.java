package com.misp.mspellcompat.compat.biolith;

public final class BiolithGpuDispatch {
    public static boolean allowGpu = true;
    public static int timeouts;
    public static boolean shouldAttemptGpu() { return allowGpu; }
    public static void recordTimeout(String stage, boolean backendInitialized) { timeouts++; }
    public static void recordQuerySuccess() {}
    public static void recordQueryFallback() {}
    public static String statusSummary() { return "test-dispatch,timeouts=" + timeouts; }
}
