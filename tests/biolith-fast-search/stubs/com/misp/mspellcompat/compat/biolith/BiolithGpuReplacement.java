package com.misp.mspellcompat.compat.biolith;
import com.terraformersmc.biolith.api.biome.BiolithFittestNodes;
import net.minecraft.world.level.biome.Climate;
public final class BiolithGpuReplacement {
    public static boolean isOptedIn() { return false; }
    public static BiolithRTreeFastSearch.GpuSelectionContext consumeGpuSelection(Climate.TargetPoint p, BiolithFittestNodes<?> n) { return null; }
}
