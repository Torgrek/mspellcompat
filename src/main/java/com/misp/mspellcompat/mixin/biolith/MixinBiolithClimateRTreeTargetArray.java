package com.misp.mspellcompat.mixin.biolith;

import com.misp.mspellcompat.compat.biolith.BiolithTargetPointArrayCache;
import net.minecraft.world.level.biome.Climate;
import org.spongepowered.asm.mixin.Dynamic;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Pseudo
@Mixin(targets = "net.minecraft.world.level.biome.Climate$RTree", priority = 1100)
public abstract class MixinBiolithClimateRTreeTargetArray {
    @Dynamic("Added to Climate.RTree by Biolith")
    @Redirect(
            method = "biolith$searchTreeGet",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/level/biome/Climate$TargetPoint;toParameterArray()[J"
            ),
            require = 0
    )
    private long[] mspell$reuseTargetPointArray(Climate.TargetPoint point) {
        return BiolithTargetPointArrayCache.toParameterArray(point);
    }
}
