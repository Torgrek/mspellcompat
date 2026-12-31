package com.misp.mspellcompat.mixin.flowingfluids;

import com.misp.mspellcompat.compat.flowingfluids.FlowingFluidsIgnoredTagCache;
import net.minecraft.world.level.material.Fluid;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets = "traben.flowing_fluids.config.FFConfig", remap = false)
public abstract class MixinFlowingFluidsIgnoredTagCache {
    @Inject(
            method = "isTaggedIgnored(Lnet/minecraft/world/level/material/Fluid;)Z",
            at = @At("HEAD"),
            cancellable = true,
            require = 0,
            remap = false
    )
    private static void mspell$useIgnoredFluidTagCache(
            Fluid fluid,
            CallbackInfoReturnable<Boolean> cir
    ) {
        Boolean cached = FlowingFluidsIgnoredTagCache.isIgnored(fluid);
        if (cached != null) {
            cir.setReturnValue(cached);
        }
    }
}
