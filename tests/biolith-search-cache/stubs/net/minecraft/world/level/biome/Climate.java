package net.minecraft.world.level.biome;

public final class Climate {
    private Climate() { }

    public record TargetPoint(long temperature, long humidity, long continentalness,
                              long erosion, long depth, long weirdness) { }
}
