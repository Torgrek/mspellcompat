package com.misp.mspellcompat.mixin.c2me;

import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.biome.MultiNoiseBiomeSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Accesses the finalized parameter list through Minecraft's private parameters() method. */
@Mixin(MultiNoiseBiomeSource.class)
public interface MixinMultiNoiseBiomeSourceAccessor {
    @Invoker("parameters")
    Climate.ParameterList<Holder<Biome>> mspell$getParameters();
}
