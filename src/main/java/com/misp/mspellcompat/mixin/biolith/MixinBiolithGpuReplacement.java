package com.misp.mspellcompat.mixin.biolith;

import com.misp.mspellcompat.compat.biolith.BiolithGpuReplacement;
import com.terraformersmc.biolith.api.biome.BiolithFittestNodes;
import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Climate;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Opt-in GPU offload for Biolith's two replacement/sub-biome phases.
 * If the OpenCL path is unavailable, the original getReplacement implementation proceeds.
 */
@Pseudo
@Mixin(targets = "com.terraformersmc.biolith.impl.biome.DimensionBiomePlacement", remap = false)
public abstract class MixinBiolithGpuReplacement {
    @Inject(method = "getReplacement", at = @At("HEAD"), cancellable = true,
            remap = false, require = 0)
    private void mspell$selectReplacementOnGpu(
            int x, int y, int z, Climate.TargetPoint noisePoint,
            BiolithFittestNodes<?> fittestNodes,
            CallbackInfoReturnable<Holder<Biome>> cir) {
        if (!BiolithGpuReplacement.isOptedIn()) return;
        Holder<Biome> selected = BiolithGpuReplacement.trySelect(this, x, y, z, noisePoint, fittestNodes);
        if (selected != null) cir.setReturnValue(selected);
    }
}
