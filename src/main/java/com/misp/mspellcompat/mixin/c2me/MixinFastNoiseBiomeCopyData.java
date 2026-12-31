package com.misp.mspellcompat.mixin.c2me;

import com.misp.mspellcompat.compat.c2me.FastNoiseBiomeCopyBridge;
import net.minecraft.core.Holder;
import net.minecraft.util.StaticCache2D;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.chunk.ProtoChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;

import java.nio.IntBuffer;

/** Adds the biome-copy overload looked up by C2ME OpenCL 0.4.0-alpha.0.124. */
@Pseudo
@Mixin(targets = "org.codeberg.zenxarch.fastnoise.ocl.FastCopyBufferDataIntoChunks", remap = false)
public abstract class MixinFastNoiseBiomeCopyData {
    public static void copyData(
            StaticCache2D<ProtoChunk> chunks,
            Holder<Biome>[] biomeMappings,
            IntBuffer biomeOutBufferData,
            ChunkPos startingPos,
            int batchSize
    ) {
        FastNoiseBiomeCopyBridge.copyData(
                chunks,
                biomeMappings,
                biomeOutBufferData,
                startingPos,
                batchSize
        );
    }
}
