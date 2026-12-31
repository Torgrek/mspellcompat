package com.misp.mspellcompat.compat.biolith;

import net.minecraft.world.level.biome.Climate;

public final class BiolithTargetPointArrayCacheTest {
    private BiolithTargetPointArrayCacheTest() {
    }

    public static void main(String[] args) throws Exception {
        Climate.TargetPoint point = new Climate.TargetPoint(11L, 22L, 33L, 44L, 55L, 66L);
        long[] first = BiolithTargetPointArrayCache.toParameterArray(point);

        if (first.length != 7) {
            throw new AssertionError("Expected seven R-tree dimensions, got " + first.length);
        }
        long[] expected = {11L, 22L, 33L, 44L, 55L, 66L, 0L};
        for (int i = 0; i < expected.length; i++) {
            if (first[i] != expected[i]) {
                throw new AssertionError("Dimension " + i + ": expected " + expected[i] + ", got " + first[i]);
            }
        }

        Climate.TargetPoint secondPoint = new Climate.TargetPoint(-1L, -2L, -3L, -4L, -5L, -6L);
        long[] second = BiolithTargetPointArrayCache.toParameterArray(secondPoint);
        if (first != second) {
            throw new AssertionError("Expected same-thread buffer reuse");
        }
        long[] secondExpected = {-1L, -2L, -3L, -4L, -5L, -6L, 0L};
        for (int i = 0; i < secondExpected.length; i++) {
            if (second[i] != secondExpected[i]) {
                throw new AssertionError("Reused dimension " + i + " was not rewritten correctly");
            }
        }

        final long[][] otherThread = new long[1][];
        Thread thread = new Thread(() -> otherThread[0] = BiolithTargetPointArrayCache.toParameterArray(point));
        thread.start();
        thread.join();
        if (otherThread[0] == null || otherThread[0] == second || otherThread[0].length != 7) {
            throw new AssertionError("Thread-local array was not isolated");
        }
        for (int i = 0; i < expected.length; i++) {
            if (otherThread[0][i] != expected[i]) {
                throw new AssertionError("Other thread dimension " + i + " differs");
            }
        }

        System.out.println("BiolithTargetPointArrayCacheTest: 7D layout, six climate values, zero offset, reuse and thread isolation passed");
    }
}
