package com.misp.mspellcompat.compat.c2me;

import java.util.BitSet;

public final class FastNoiseBiomeBufferLayoutTest {
    public static void main(String[] args) {
        verifyBatch(1, 3);
        verifyBatch(2, 4);
        verifyBatch(4, 8);
        System.out.println("Fast Noise biome buffer layout tests passed");
    }

    private static void verifyBatch(int batchSize, int sectionCount) {
        FastNoiseBiomeBufferLayout layout = new FastNoiseBiomeBufferLayout(batchSize);
        int required = layout.requiredBufferLength(sectionCount);
        BitSet visited = new BitSet(required);
        int writes = 0;

        for (int section = 0; section < sectionCount; section++) {
            for (int chunkZ = 0; chunkZ < batchSize; chunkZ++) {
                for (int chunkX = 0; chunkX < batchSize; chunkX++) {
                    for (int y = 0; y < 4; y++) {
                        for (int z = 0; z < 4; z++) {
                            for (int x = 0; x < 4; x++) {
                                int index = layout.index(chunkX, chunkZ, section, y, z, x);
                                require(index >= 0 && index < required,
                                        "index out of range: " + index + " / " + required);
                                require(!visited.get(index), "overlapping biome buffer index: " + index);
                                visited.set(index);
                                writes++;
                            }
                        }
                    }
                }
            }
        }

        require(writes == required, "wrong number of writes: " + writes + " / " + required);
        require(visited.cardinality() == required, "buffer layout contains gaps");
        layout.requireBufferCapacity(required, sectionCount);

        boolean rejected = false;
        try {
            layout.requireBufferCapacity(required - 1, sectionCount);
        } catch (IllegalArgumentException expected) {
            rejected = true;
        }
        require(rejected, "undersized buffer was accepted");
    }

    private static void require(boolean value, String message) {
        if (!value) {
            throw new AssertionError(message);
        }
    }
}
