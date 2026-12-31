package com.misp.mspellcompat.mixin.c2me;

import com.misp.mspellcompat.compat.c2me.OpenCLFastNoiseCompat;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Direct dispatch for Lithostitched's custom AST node. This intentionally bypasses
 * CodeGenRegistry only for GenericFastNoiseNode; every other node uses C2ME's original path.
 */
@Pseudo
@Mixin(targets = "com.ishland.c2me.opts.accel.opencl.common.compiler.OpenCLCGenRegistry", remap = false)
public abstract class C2MEOpenCLFastNoiseRegistryMixin {
    @Inject(method = "doCLGen", at = @At("HEAD"), cancellable = true, remap = false, require = 1)
    private static void mspellcompat$dispatchLithostitchedFastNoise(
            @Coerce Object node,
            @Coerce Object context,
            String storeTo,
            CallbackInfoReturnable<String> cir
    ) throws Throwable {
        String generated = OpenCLFastNoiseCompat.tryEmitDirect(node, context, storeTo);
        if (generated != null) {
            cir.setReturnValue(generated);
        }
    }
}
