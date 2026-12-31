package net.minecraft.core.registries;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

public final class BuiltInRegistries {
    public static final BlockRegistry BLOCK = new BlockRegistry();
    private BuiltInRegistries() {}
    public static final class BlockRegistry {
        private final Map<String, Block> blocks = new HashMap<>();
        public Optional<Block> getOptional(ResourceLocation key) { return Optional.ofNullable(blocks.get(key.toString())); }
        public void register(ResourceLocation key, Block block) { blocks.put(key.toString(), block); }
    }
}
