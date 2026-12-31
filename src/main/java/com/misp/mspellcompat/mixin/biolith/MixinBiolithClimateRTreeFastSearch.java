/*
 * Opt-in GPU nearest-two query adapter for Biolith 3.0.14.
 * Biolith's original replacement/sub-biome logic continues after this method returns.
 */
package com.misp.mspellcompat.mixin.biolith;

import com.misp.mspellcompat.compat.biolith.BiolithRTreeFastSearch;
import com.terraformersmc.biolith.api.biome.BiolithFittestNodes;
import net.minecraft.world.level.biome.Climate;
import org.spongepowered.asm.mixin.Dynamic;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets = "net.minecraft.world.level.biome.Climate$RTree", priority = 1300)
public abstract class MixinBiolithClimateRTreeFastSearch {
    private static final String SEARCH_METHOD =
            "biolith$searchTreeGet(Lnet/minecraft/world/level/biome/Climate$TargetPoint;"
                    + "Lnet/minecraft/world/level/biome/Climate$DistanceMetric;)"
                    + "Lcom/terraformersmc/biolith/api/biome/BiolithFittestNodes;";
    @Unique
    private static final String VERIFY_PROPERTY = "mspellcompat.experimental.biolithGpuDistanceVerify";

    @Unique
    private final ThreadLocal<BiolithRTreeFastSearch.SearchState> mspell$searchState =
            ThreadLocal.withInitial(BiolithRTreeFastSearch::newState);

    @Dynamic("Added to Climate.RTree by Biolith")
    @Inject(method = SEARCH_METHOD, at = @At("HEAD"), cancellable = true,
            remap = false, require = 0)
    private void mspell$tryGpuNearestTwo(
            Climate.TargetPoint point,
            @Coerce Object metric,
            CallbackInfoReturnable<BiolithFittestNodes<?>> cir) {
        if (!BiolithRTreeFastSearch.isGpuSearchOptedIn()) return;
        try {
            BiolithFittestNodes<?> gpuResult = BiolithRTreeFastSearch.tryGpuSearch(
                    this, point, metric, mspell$searchState.get());
            if (gpuResult == null) return; // Do not cancel: Biolith's original method executes.

            if (Boolean.getBoolean(VERIFY_PROPERTY)
                    && !BiolithRTreeFastSearch.verifyGpuResultAgainstCpuReference(
                            this, point, metric, gpuResult)) {
                return; // A mismatch disables GPU for this tree and falls through to stock Biolith.
            }

            BiolithRTreeFastSearch.recordGpuResultAccepted();
            cir.setReturnValue(gpuResult);
        } catch (Throwable failure) {
            BiolithRTreeFastSearch.recordGpuHookFailure(this, failure);
            // Deliberately leave CallbackInfoReturnable untouched: original Biolith search is safe fallback.
        }
    }
}
