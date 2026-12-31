package net.minecraft.world.level;

import net.minecraft.resources.ResourceKey;

public class Level {
    private final ResourceKey<Level> dimension;
    public Level(String dimension) { this.dimension = new ResourceKey<>(dimension); }
    public ResourceKey<Level> dimension() { return dimension; }
}
