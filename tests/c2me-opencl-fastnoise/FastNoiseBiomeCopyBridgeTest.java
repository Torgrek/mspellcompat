package com.misp.mspellcompat.compat.c2me;

import net.minecraft.core.Holder;
import net.minecraft.util.StaticCache2D;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import java.nio.IntBuffer;

public final class FastNoiseBiomeCopyBridgeTest {
    private static final class TestHolder implements Holder<Biome> {
        final int id;
        TestHolder(int id) { this.id = id; }
    }

    public static void main(String[] args) {
        int batch = 2;
        int sectionCount = 3;
        FastNoiseBiomeBufferLayout layout = new FastNoiseBiomeBufferLayout(batch);
        int required = layout.requiredBufferLength(sectionCount);
        IntBuffer buffer = IntBuffer.allocate(required);
        @SuppressWarnings("unchecked") Holder<Biome>[] mappings = (Holder<Biome>[]) new Holder<?>[12];
        for (int i = 0; i < mappings.length; i++) mappings[i] = new TestHolder(i);

        for (int section = 0; section < sectionCount; section++) {
            for (int chunkZ = 0; chunkZ < batch; chunkZ++) {
                for (int chunkX = 0; chunkX < batch; chunkX++) {
                    for (int y = 0; y < 4; y++) {
                        for (int z = 0; z < 4; z++) {
                            for (int x = 0; x < 4; x++) {
                                int horizontal = 4 * batch;
                                int plane = horizontal * horizontal;
                                int expected = (section * plane << 2)
                                        + (chunkZ * 4 * horizontal) + chunkX * 4
                                        + y * plane + z * horizontal + x;
                                int index = layout.index(chunkX, chunkZ, section, y, z, x);
                                if (index != expected) throw new AssertionError("layout differs from Fast Noise formula");
                                buffer.put(index, (x + z + y + chunkX + chunkZ + section) % mappings.length);
                            }
                        }
                    }
                }
            }
        }

        StaticCache2D<ProtoChunk> chunks = new StaticCache2D<>();
        for (int z = 0; z < batch; z++) {
            for (int x = 0; x < batch; x++) chunks.put(20 + x, -30 + z, new ProtoChunk(sectionCount));
        }
        ProtoChunk skipped = chunks.get(21, -30);
        skipped.setPersistedStatus(ChunkStatus.FULL);
        Holder<Biome> sentinel = mappings[11];
        for (LevelChunkSection section : skipped.getSections()) {
            ((PalettedContainer<Holder<Biome>>) section.getBiomes()).set(0, 0, 0, sentinel);
        }

        FastNoiseBiomeCopyBridge.copyData(chunks, mappings, buffer, new ChunkPos(20, -30), batch);

        for (int section = 0; section < sectionCount; section++) {
            for (int chunkZ = 0; chunkZ < batch; chunkZ++) {
                for (int chunkX = 0; chunkX < batch; chunkX++) {
                    ProtoChunk chunk = chunks.get(20 + chunkX, -30 + chunkZ);
                    if (chunkX == 1 && chunkZ == 0) {
                        if (chunk.getPersistedStatus() != ChunkStatus.FULL) throw new AssertionError("completed chunk status was changed");
                        PalettedContainer<Holder<Biome>> skippedPalette = (PalettedContainer<Holder<Biome>>) chunk.getSections()[section].getBiomes();
                        if (skippedPalette.get(0, 0, 0) != sentinel) throw new AssertionError("completed chunk biome data was overwritten");
                        continue;
                    }
                    if (chunk.getPersistedStatus() != ChunkStatus.BIOMES) throw new AssertionError("chunk did not advance to BIOMES");
                    LevelChunkSection target = chunk.getSections()[section];
                    PalettedContainer<Holder<Biome>> palette = (PalettedContainer<Holder<Biome>>) target.getBiomes();
                    for (int y = 0; y < 4; y++) {
                        for (int z = 0; z < 4; z++) {
                            for (int x = 0; x < 4; x++) {
                                int idx = layout.index(chunkX, chunkZ, section, y, z, x);
                                Holder<Biome> expected = mappings[buffer.get(idx)];
                                if (palette.get(x, y, z) != expected) throw new AssertionError("biome copy mismatch");
                            }
                        }
                    }
                }
            }
        }
        if (skipped.getPersistedStatus() != ChunkStatus.FULL) throw new AssertionError("completed chunk status was changed");
        System.out.println("Fast Noise biome copy bridge tests passed");
    }
}
