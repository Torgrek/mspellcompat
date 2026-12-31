package com.misp.mspellcompat.mixin.c2me;

import com.misp.mspellcompat.compat.c2me.FastNoiseBiomeCopyBridge;
import net.minecraft.core.Holder;
import net.minecraft.util.StaticCache2D;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.Biome;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.nio.IntBuffer;

/** Redirects C2ME's incompatible Fast Noise biome lookup to the local bridge. */
@Pseudo
@Mixin(
        targets = "com.ishland.c2me.opts.accel.opencl.common.integration.zfastnoise.ZFastNoiseBindings",
        remap = false
)
public abstract class MixinC2MEFastNoiseBiomeCopyBinding {
    private static final String FAST_NOISE_COPY_CLASS =
            "org.codeberg.zenxarch.fastnoise.ocl.FastCopyBufferDataIntoChunks";

    @Redirect(
            method = "<clinit>",
            at = @At(
                    value = "INVOKE",
                    target = "Ljava/lang/invoke/MethodHandles$Lookup;findStatic(Ljava/lang/Class;Ljava/lang/String;Ljava/lang/invoke/MethodType;)Ljava/lang/invoke/MethodHandle;",
                    ordinal = 1
            ),
            remap = false,
            require = 1
    )
    private static MethodHandle mspell$redirectBiomeCopyLookup(
            MethodHandles.Lookup lookup,
            Class<?> owner,
            String name,
            MethodType type
    ) throws NoSuchMethodException, IllegalAccessException {
        MethodType expected = MethodType.methodType(
                void.class,
                StaticCache2D.class,
                Holder[].class,
                IntBuffer.class,
                ChunkPos.class,
                int.class
        );
        if (FAST_NOISE_COPY_CLASS.equals(owner.getName())
                && "copyData".equals(name)
                && expected.equals(type)) {
            MethodHandle bridge = MethodHandles.publicLookup().findStatic(
                    FastNoiseBiomeCopyBridge.class,
                    "copyData",
                    expected
            );
            System.getLogger(MixinC2MEFastNoiseBiomeCopyBinding.class.getName()).log(
                    System.Logger.Level.INFO,
                    "Redirected C2ME Fast Noise biome-copy binding to the MSpellCompat bridge"
            );
            return bridge;
        }
        return lookup.findStatic(owner, name, type);
    }
}
