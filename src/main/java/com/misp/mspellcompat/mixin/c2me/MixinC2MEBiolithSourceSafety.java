package com.misp.mspellcompat.mixin.c2me;

import com.misp.mspellcompat.compat.c2me.BiolithC2MEBatchDiagnostics;
import com.misp.mspellcompat.compat.c2me.BiolithC2MEBatchOptIn;
import com.misp.mspellcompat.compat.c2me.BiolithC2MEBatchGate;
import net.minecraft.world.level.biome.BiomeSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

/**
 * Per-source fail-closed gate for C2ME's existing batched biome kernel. It never submits GPU work
 * itself. A source may keep C2ME's native biome mapping only when the finalized Biolith parameter
 * list is safe and the C2ME-compiled biome key set matches it. Otherwise a null mapping directs
 * C2ME to its normal BiomeSource.populateBiomes fallback while leaving C2ME's GPU noise path intact.
 */
@Pseudo
@Mixin(
        targets = "com.ishland.c2me.opts.accel.opencl.common.gen.OpenCLCGen$ContextImpl",
        remap = false
)
public abstract class MixinC2MEBiolithSourceSafety {
    @Shadow(remap = false)
    private List<?> biomeMappings;

    @Inject(method = "genBiomeTree", at = @At("RETURN"), remap = false, require = 1)
    private void mspell$gateC2meBiomeTree(
            @Coerce Object source,
            CallbackInfo ci
    ) {
        if (!BiolithC2MEBatchOptIn.isEnabledForPinnedPair()) return;

        BiolithC2MEBatchGate.Decision decision = BiolithC2MEBatchGate.evaluate(source, this.biomeMappings);
        if (!decision.applicable()) return;

        BiolithC2MEBatchDiagnostics.recordSourceDecision(source, decision);
        if (!decision.allowNativeBiomeKernel()) {
            this.biomeMappings = null;
        }
    }
}
