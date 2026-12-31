package com.misp.mspellcompat.mixin.c2me;

import com.misp.mspellcompat.compat.c2me.BiolithC2MEBatchDiagnostics;
import com.misp.mspellcompat.compat.c2me.BiolithC2MEBatchOptIn;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.concurrent.CompletableFuture;

/** Samples C2ME's real batch execution, rather than treating codegen/init logs as GPU execution. */
@Pseudo
@Mixin(
        targets = "com.ishland.c2me.opts.accel.opencl.common.gen.CLServerBatchedBiomeNoiseContext",
        remap = false
)
public abstract class MixinC2MEBiolithBatchExecution {
    @Inject(method = "execute0", at = @At("HEAD"), remap = false, require = 1)
    private void mspell$recordNativeBatchExecution(CallbackInfo ci) {
        if (BiolithC2MEBatchOptIn.isEnabledForPinnedPair()) {
            BiolithC2MEBatchDiagnostics.recordBatchExecution(this);
        }
    }

    @Inject(method = "execute0", at = @At("RETURN"), remap = false, require = 1)
    private void mspell$recordNativeBatchCompletion(
            CallbackInfoReturnable<CompletableFuture<Void>> cir
    ) {
        if (!BiolithC2MEBatchOptIn.isEnabledForPinnedPair()) return;
        CompletableFuture<Void> future = cir.getReturnValue();
        if (future == null) {
            BiolithC2MEBatchDiagnostics.recordBatchCompletion(this,
                    new IllegalStateException("C2ME execute0 returned null future"));
            return;
        }
        future.whenComplete((ignored, failure) ->
                BiolithC2MEBatchDiagnostics.recordBatchCompletion(this, failure));
    }
}
