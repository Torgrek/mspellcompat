package com.misp.mspellcompat.mixin.biolith;

import com.misp.mspellcompat.compat.biolith.BiolithGpuChunkSectionBatch;
import net.minecraft.world.level.biome.Climate;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Reuses exact Climate.Sampler results gathered for the current 4x4x4 section batch. */
@Mixin(Climate.Sampler.class)
public abstract class MixinClimateSamplerBiolithGpuBatchCache {
    private static final String SAMPLE_METHOD =
            "sample(III)Lnet/minecraft/world/level/biome/Climate$TargetPoint;";

    @Inject(method = SAMPLE_METHOD, at = @At("HEAD"), cancellable = true, require = 0)
    private void mspell$reuseSectionClimateTarget(int x, int y, int z,
                                                   CallbackInfoReturnable<Climate.TargetPoint> cir) {
        Climate.TargetPoint cached = BiolithGpuChunkSectionBatch.cachedSamplerTarget(
                (Climate.Sampler) (Object) this, x, y, z);
        if (cached != null) cir.setReturnValue(cached);
    }

    @Inject(method = SAMPLE_METHOD, at = @At("RETURN"), require = 0)
    private void mspell$captureSectionClimateTarget(int x, int y, int z,
                                                     CallbackInfoReturnable<Climate.TargetPoint> cir) {
        BiolithGpuChunkSectionBatch.captureSamplerTarget((Climate.Sampler) (Object) this,
                x, y, z, cir.getReturnValue());
    }
}
