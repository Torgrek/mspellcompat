package com.misp.mspellcompat.mixin.biolith;

import com.misp.mspellcompat.compat.biolith.BiolithSearchResultCache;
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
 * Stores results from Biolith's original search when the optimized fast path
 * declines a query. The fast-path Mixin is the only HEAD lookup hook; keeping
 * another HEAD lookup here doubled misses for every uncached query.
 */
@Pseudo
@Mixin(targets = "net.minecraft.world.level.biome.Climate$RTree", priority = 1200)
public abstract class MixinBiolithClimateRTreeSearchCache {
    private static final String SEARCH_METHOD =
            "biolith$searchTreeGet(Lnet/minecraft/world/level/biome/Climate$TargetPoint;"
                    + "Lnet/minecraft/world/level/biome/Climate$DistanceMetric;)"
                    + "Lcom/terraformersmc/biolith/api/biome/BiolithFittestNodes;";

    @Dynamic("Added to Climate.RTree by Biolith")
    @Inject(method = SEARCH_METHOD, at = @At("RETURN"),
            remap = false, require = 0)
    private void mspell$storeOriginalSearchResult(
            Climate.TargetPoint point,
            @Coerce Object metric,
            CallbackInfoReturnable<BiolithFittestNodes<?>> cir) {
        BiolithSearchResultCache.store(this, point, metric, cir.getReturnValue());
    }
}
