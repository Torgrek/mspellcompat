package com.terraformersmc.biolith.api.biome;

import net.minecraft.world.level.biome.Climate;

public record BiolithFittestNodes<T>(Climate.RTree.Leaf<T> ultimate, long ultimateDistance,
                                    Climate.RTree.Leaf<T> penultimate, long penultimateDistance) {
    public BiolithFittestNodes(Climate.RTree.Leaf<T> ultimate, long ultimateDistance) {
        this(ultimate, ultimateDistance, null, Long.MAX_VALUE);
    }
}
