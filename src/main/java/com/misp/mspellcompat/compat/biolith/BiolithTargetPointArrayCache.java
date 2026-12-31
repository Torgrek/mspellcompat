package com.misp.mspellcompat.compat.biolith;

import net.minecraft.world.level.biome.Climate;

public final class BiolithTargetPointArrayCache {
    private static final int PARAMETER_COUNT = 7;
    private static final int OFFSET_INDEX = 6;
    private static final long TARGET_OFFSET = 0L;
    private static final ThreadLocal<long[]> PARAMETER_BUFFER =
            ThreadLocal.withInitial(() -> new long[PARAMETER_COUNT]);

    private BiolithTargetPointArrayCache() {
    }

    public static long[] toParameterArray(Climate.TargetPoint point) {
        long[] values = PARAMETER_BUFFER.get();
        values[0] = point.temperature();
        values[1] = point.humidity();
        values[2] = point.continentalness();
        values[3] = point.erosion();
        values[4] = point.depth();
        values[5] = point.weirdness();
        values[OFFSET_INDEX] = TARGET_OFFSET;
        return values;
    }
}
