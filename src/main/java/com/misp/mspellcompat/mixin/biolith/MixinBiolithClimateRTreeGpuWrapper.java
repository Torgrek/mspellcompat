package com.misp.mspellcompat.mixin.biolith;

import com.misp.mspellcompat.compat.biolith.BiolithGpuDefaultDistanceAdapter;
import com.misp.mspellcompat.compat.biolith.BiolithGpuDefaultDistanceContext;
import com.terraformersmc.biolith.api.biome.BiolithFittestNodes;
import net.minecraft.world.level.biome.Climate;
import org.spongepowered.asm.mixin.Dynamic;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Hooks the live Biolith 3.0.14 R-tree query. The original searchTreeGet body still performs
 * all traversal, pruning, tie handling and node selection. This adapter may only supply distance
 * scalars from a verified GPU matrix for the exact tree/target currently being searched.
 */
@Pseudo
@Mixin(targets = "net.minecraft.world.level.biome.Climate$RTree", priority = 1300)
public abstract class MixinBiolithClimateRTreeGpuWrapper {
    private static final String SEARCH_METHOD =
            "biolith$searchTreeGet(Lnet/minecraft/world/level/biome/Climate$TargetPoint;"
                    + "Lnet/minecraft/world/level/biome/Climate$DistanceMetric;)"
                    + "Lcom/terraformersmc/biolith/api/biome/BiolithFittestNodes;";

    @Dynamic("Added to Climate.RTree by Biolith")
    @Inject(method = SEARCH_METHOD, at = @At("HEAD"), remap = false, require = 0)
    private void mspell$beginDefaultSearchDistanceContext(
            Climate.TargetPoint point,
            @Coerce Object metric,
            CallbackInfoReturnable<BiolithFittestNodes<?>> cir) {
        BiolithGpuDefaultDistanceContext.beginQuery();
        BiolithGpuDefaultDistanceAdapter.prepare(this, point, metric);
    }

    @Dynamic("Added to Climate.RTree by Biolith")
    @Inject(method = SEARCH_METHOD, at = @At("RETURN"), remap = false, require = 0)
    private void mspell$endDefaultSearchDistanceContext(
            Climate.TargetPoint point,
            @Coerce Object metric,
            CallbackInfoReturnable<BiolithFittestNodes<?>> cir) {
        BiolithGpuDefaultDistanceContext.endQuery();
        BiolithGpuDefaultDistanceAdapter.maybeLogLiveStatus();
    }
}
