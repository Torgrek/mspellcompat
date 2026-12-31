package com.misp.mspellcompat.compat.c2me;

import com.misp.mspellcompat.mixin.c2me.MixinLevelChunkSectionBiomeAccessor;
import net.minecraft.core.Holder;
import net.minecraft.util.StaticCache2D;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.nio.IntBuffer;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Supplies the biome-buffer copy overload expected by C2ME OpenCL 0.4.0-alpha.0.124.
 * The palette helper is reused reflectively when Fast Noise provides it; the public
 * PalettedContainer API is retained as a compatibility fallback.
 */
public final class FastNoiseBiomeCopyBridge {
    private static final MethodHandle FAST_NOISE_PALETTE_PACK = findFastNoisePalettePack();
    private static final AtomicBoolean GPU_BIOME_COPY_LOGGED = new AtomicBoolean();

    private FastNoiseBiomeCopyBridge() {
    }

    public static void copyData(
            StaticCache2D<ProtoChunk> chunks,
            Holder<Biome>[] biomeMappings,
            IntBuffer biomeOutBufferData,
            ChunkPos startingPos,
            int batchSize
    ) {
        if (batchSize <= 0) {
            throw new IllegalArgumentException("batchSize must be positive");
        }
        if (GPU_BIOME_COPY_LOGGED.compareAndSet(false, true)) {
            System.getLogger(FastNoiseBiomeCopyBridge.class.getName()).log(
                    System.Logger.Level.INFO,
                    "[MSpellCompat] C2ME Fast Noise GPU biome-output copy bridge executed; biome acceleration is running"
            );
        }

        FastNoiseBiomeBufferLayout layout = new FastNoiseBiomeBufferLayout(batchSize);
        int horizontalBiomeSize = layout.horizontalBiomeSize();
        int biomePlaneSize = layout.biomePlaneSize();
        @SuppressWarnings("unchecked")
        Holder<Biome>[] reusablePalette = (Holder<Biome>[]) new Holder<?>[64];
        byte[] reusablePaletteIndices = new byte[64];

        for (int chunkOffZ = 0; chunkOffZ < batchSize; chunkOffZ++) {
            for (int chunkOffX = 0; chunkOffX < batchSize; chunkOffX++) {
                ProtoChunk chunk = chunks.get(startingPos.x + chunkOffX, startingPos.z + chunkOffZ);
                if (chunk.getPersistedStatus().isOrAfter(ChunkStatus.BIOMES)) {
                    continue;
                }

                LevelChunkSection[] sections = chunk.getSections();
                layout.requireBufferCapacity(biomeOutBufferData.limit(), sections.length);
                int chunkBaseOffset = chunkOffZ * 4 * horizontalBiomeSize + chunkOffX * 4;

                for (int sectionY = 0; sectionY < sections.length; sectionY++) {
                    LevelChunkSection section = sections[sectionY];
                    int sectionBaseOffset = (sectionY * biomePlaneSize << 2) + chunkBaseOffset;
                    int paletteSize = buildSectionPalette(
                            biomeOutBufferData,
                            biomeMappings,
                            horizontalBiomeSize,
                            biomePlaneSize,
                            sectionBaseOffset,
                            reusablePalette,
                            reusablePaletteIndices
                    );
                    writeSectionPalette(section, reusablePalette, paletteSize, reusablePaletteIndices);
                }

                chunk.setPersistedStatus(ChunkStatus.BIOMES);
            }
        }
    }

    private static int buildSectionPalette(
            IntBuffer rawData,
            Holder<Biome>[] biomeMappings,
            int horizontalBiomeSize,
            int biomePlaneSize,
            int sectionBaseOffset,
            Holder<Biome>[] palette,
            byte[] paletteIndices
    ) {
        int size = 0;
        int outputIndex = 0;
        int lastRawIndex = Integer.MIN_VALUE;
        int lastPaletteIndex = -1;

        for (int biomeY = 0; biomeY < 4; biomeY++) {
            int yOffset = sectionBaseOffset + biomeY * biomePlaneSize;
            for (int biomeZ = 0; biomeZ < 4; biomeZ++) {
                int zOffset = yOffset + biomeZ * horizontalBiomeSize;
                for (int biomeX = 0; biomeX < 4; biomeX++) {
                    int rawIndex = rawData.get(zOffset + biomeX);
                    if (rawIndex < 0 || rawIndex >= biomeMappings.length) {
                        throw new IndexOutOfBoundsException(
                                "Fast Noise biome mapping index " + rawIndex
                                        + " is outside [0, " + biomeMappings.length + ")");
                    }

                    int paletteIndex;
                    if (rawIndex == lastRawIndex) {
                        paletteIndex = lastPaletteIndex;
                    } else {
                        Holder<Biome> biome = biomeMappings[rawIndex];
                        if (biome == null) {
                            throw new IllegalStateException("Fast Noise biome mapping " + rawIndex + " is null");
                        }

                        paletteIndex = -1;
                        for (int i = 0; i < size; i++) {
                            if (palette[i] == biome) {
                                paletteIndex = i;
                                break;
                            }
                        }
                        if (paletteIndex == -1) {
                            paletteIndex = size++;
                            palette[paletteIndex] = biome;
                        }
                    }

                    paletteIndices[outputIndex++] = (byte) paletteIndex;
                    lastRawIndex = rawIndex;
                    lastPaletteIndex = paletteIndex;
                }
            }
        }
        return size;
    }

    @SuppressWarnings("unchecked")
    private static void writeSectionPalette(
            LevelChunkSection section,
            Holder<Biome>[] palette,
            int paletteSize,
            byte[] paletteIndices
    ) {
        if (FAST_NOISE_PALETTE_PACK != null
                && section.getBiomes() instanceof PalettedContainer<?> rawContainer) {
            try {
                FAST_NOISE_PALETTE_PACK.invokeExact(
                        (PalettedContainer<Holder<Biome>>) rawContainer,
                        palette,
                        paletteSize,
                        paletteIndices
                );
                return;
            } catch (RuntimeException | Error failure) {
                throw failure;
            } catch (Throwable failure) {
                throw new IllegalStateException("Fast Noise palette pack helper failed", failure);
            }
        }

        PalettedContainer<Holder<Biome>> container = section.getBiomes().recreate();
        container.acquire();
        try {
            for (int index = 0; index < 64; index++) {
                int paletteIndex = Byte.toUnsignedInt(paletteIndices[index]);
                container.set(index & 3, index >>> 4, (index >>> 2) & 3, palette[paletteIndex]);
            }
        } finally {
            container.release();
        }
        ((MixinLevelChunkSectionBiomeAccessor) (Object) section).mspell$setBiomes(container);
    }

    private static MethodHandle findFastNoisePalettePack() {
        try {
            ClassLoader loader = FastNoiseBiomeCopyBridge.class.getClassLoader();
            Class<?> helper = Class.forName(
                    "org.codeberg.zenxarch.fastnoise.noise.FastNoisePaletteHelper",
                    false,
                    loader
            );
            return MethodHandles.publicLookup().findStatic(
                    helper,
                    "pack",
                    MethodType.methodType(
                            void.class,
                            PalettedContainer.class,
                            Holder[].class,
                            int.class,
                            byte[].class
                    )
            );
        } catch (ClassNotFoundException | NoSuchMethodException | IllegalAccessException ignored) {
            return null;
        }
    }
}
