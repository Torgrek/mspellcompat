package com.misp.mspellcompat.mixin.c2me;

import net.minecraft.core.Holder;
import net.minecraft.util.StaticCache2D;
import net.minecraft.world.level.ChunkPos;
import org.codeberg.zenxarch.fastnoise.ocl.FastCopyBufferDataIntoChunks;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.IntBuffer;

public final class FastNoiseBiomeCopyBindingRedirectTest {
    public static void main(String[] args) throws Throwable {
        MethodType expected = MethodType.methodType(
                void.class,
                StaticCache2D.class,
                Holder[].class,
                IntBuffer.class,
                ChunkPos.class,
                int.class
        );
        Method redirect = MixinC2MEFastNoiseBiomeCopyBinding.class.getDeclaredMethod(
                "mspell$redirectBiomeCopyLookup",
                MethodHandles.Lookup.class,
                Class.class,
                String.class,
                MethodType.class
        );
        redirect.setAccessible(true);

        MethodHandle redirected = (MethodHandle) invoke(
                redirect, MethodHandles.lookup(), FastCopyBufferDataIntoChunks.class, "copyData", expected);
        if (!expected.equals(redirected.type())) {
            throw new AssertionError("redirected handle has an unexpected method type: " + redirected.type());
        }

        StaticCache2D<?> chunks = null;
        Holder<?>[] mapping = null;
        IntBuffer buffer = IntBuffer.allocate(1);
        ChunkPos pos = null;
        try {
            redirected.invokeExact(chunks, mapping, buffer, pos, 0);
            throw new AssertionError("expected the MSpellCompat bridge sentinel exception");
        } catch (IllegalArgumentException expectedBridge) {
            if (!"bridge selected".equals(expectedBridge.getMessage())) {
                throw expectedBridge;
            }
        }

        MethodHandle originalLookup = (MethodHandle) invoke(
                redirect,
                MethodHandles.lookup(),
                FastCopyBufferDataIntoChunks.class,
                "probe",
                MethodType.methodType(void.class)
        );
        if (!FastCopyBufferDataIntoChunks.class.equals(MethodHandles.lookup().revealDirect(originalLookup).getDeclaringClass())) {
            throw new AssertionError("non-biome lookups must fall through to the original target");
        }

        System.out.println("Fast Noise C2ME biome binding redirect tests passed");
    }

    private static Object invoke(Method method, Object... args) throws Throwable {
        try {
            return method.invoke(null, args);
        } catch (InvocationTargetException exception) {
            throw exception.getCause();
        }
    }
}
