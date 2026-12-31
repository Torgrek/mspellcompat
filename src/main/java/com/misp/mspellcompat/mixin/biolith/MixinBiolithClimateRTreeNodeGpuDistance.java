package com.misp.mspellcompat.mixin.biolith;

import com.misp.mspellcompat.compat.biolith.BiolithGpuDefaultDistanceContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Uses only a verified scalar for the active stock Biolith query; otherwise the original method runs. */
@Pseudo
@Mixin(targets = "net.minecraft.world.level.biome.Climate$RTree$Node")
public abstract class MixinBiolithClimateRTreeNodeGpuDistance {
    @Inject(method = "distance([J)J", at = @At("HEAD"), cancellable = true, require = 0)
    private void mspell$useDefaultAlgorithmGpuDistance(long[] target, CallbackInfoReturnable<Long> cir) {
        long distance = BiolithGpuDefaultDistanceContext.lookup(this, target);
        if (distance != Long.MIN_VALUE) cir.setReturnValue(distance);
    }
}
