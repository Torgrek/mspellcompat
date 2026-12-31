package com.misp.mspellcompat.compat.c2me;

/** Computes the exact [section][quartY][batchQuartZ][batchQuartX] layout used by Fast Noise. */
public final class FastNoiseBiomeBufferLayout {
    private final int batchSize;
    private final int horizontalBiomeSize;
    private final int biomePlaneSize;

    public FastNoiseBiomeBufferLayout(int batchSize) {
        if (batchSize <= 0) {
            throw new IllegalArgumentException("batchSize must be positive");
        }
        this.batchSize = batchSize;
        this.horizontalBiomeSize = Math.multiplyExact(4, batchSize);
        this.biomePlaneSize = Math.multiplyExact(horizontalBiomeSize, horizontalBiomeSize);
    }

    public int horizontalBiomeSize() {
        return horizontalBiomeSize;
    }

    public int biomePlaneSize() {
        return biomePlaneSize;
    }

    public int index(
            int chunkOffX,
            int chunkOffZ,
            int sectionY,
            int biomeY,
            int biomeZ,
            int biomeX
    ) {
        if (chunkOffX < 0 || chunkOffX >= batchSize
                || chunkOffZ < 0 || chunkOffZ >= batchSize
                || sectionY < 0
                || biomeY < 0 || biomeY >= 4
                || biomeZ < 0 || biomeZ >= 4
                || biomeX < 0 || biomeX >= 4) {
            throw new IndexOutOfBoundsException("Biome buffer coordinate outside batch/section bounds");
        }

        int baseOffset = (chunkOffZ * 4 * horizontalBiomeSize) + chunkOffX * 4;
        int sectionOffset = (sectionY * biomePlaneSize << 2) + baseOffset;
        int yOffset = biomeY * biomePlaneSize + sectionOffset;
        int zOffset = biomeZ * horizontalBiomeSize + yOffset;
        return zOffset + biomeX;
    }

    public int requiredBufferLength(int sectionCount) {
        if (sectionCount < 0) {
            throw new IllegalArgumentException("sectionCount cannot be negative");
        }
        return Math.multiplyExact(Math.multiplyExact(sectionCount, 4), biomePlaneSize);
    }

    public void requireBufferCapacity(int limit, int sectionCount) {
        int required = requiredBufferLength(sectionCount);
        if (limit < required) {
            throw new IllegalArgumentException(
                    "Fast Noise biome buffer is too small: limit=" + limit + ", required=" + required);
        }
    }
}
