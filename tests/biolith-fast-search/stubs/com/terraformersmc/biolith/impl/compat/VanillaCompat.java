package com.terraformersmc.biolith.impl.compat;

import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Climate;

public final class VanillaCompat {
    public static final Climate.DistanceMetric<Holder<String>> METRIC = Climate.RTree.Node::distance;

    private VanillaCompat() {
    }
}
