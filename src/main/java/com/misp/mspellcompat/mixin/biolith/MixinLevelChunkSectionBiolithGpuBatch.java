package com.misp.mspellcompat.mixin.biolith;

import com.misp.mspellcompat.compat.biolith.BiolithGpuChunkSectionBatch;
import net.minecraft.world.level.biome.BiomeResolver;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.chunk.LevelChunkSection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Starts one bounded GPU distance batch for Minecraft's natural 4x4x4 quart-biome section. */
@Mixin(LevelChunkSection.class)
public abstract class MixinLevelChunkSectionBiolithGpuBatch {
    private static final String FILL_METHOD =
            "fillBiomesFromNoise(Lnet/minecraft/world/level/biome/BiomeResolver;"
                    + "Lnet/minecraft/world/level/biome/Climate$Sampler;III)V";

    @Inject(method = FILL_METHOD, at = @At("HEAD"), require = 0)
    private void mspell$beginBiolithSectionBatch(BiomeResolver resolver, Climate.Sampler sampler,
                                                 int quartX, int quartY, int quartZ, CallbackInfo ci) {
        BiolithGpuChunkSectionBatch.begin(sampler, quartX, quartY, quartZ);
    }

    @Inject(method = FILL_METHOD, at = @At("RETURN"), require = 0)
    private void mspell$finishBiolithSectionBatch(BiomeResolver resolver, Climate.Sampler sampler,
                                                  int quartX, int quartY, int quartZ, CallbackInfo ci) {
        BiolithGpuChunkSectionBatch.finish();
    }
}
