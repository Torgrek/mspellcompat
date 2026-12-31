package com.misp.mspellcompat.compat.quark;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

import java.util.List;
import java.util.function.BiPredicate;

public final class QuarkBlockReplacePredicateTest {
    public static void main(String[] args) {
        Block stone = new Block("stone");
        Block netherrack = new Block("netherrack");
        Block endStone = new Block("end_stone");
        Block granite = new Block("granite");
        BuiltInRegistries.BLOCK.register(ResourceLocation.parse("minecraft:stone"), stone);
        BuiltInRegistries.BLOCK.register(ResourceLocation.parse("minecraft:netherrack"), netherrack);
        BuiltInRegistries.BLOCK.register(ResourceLocation.parse("minecraft:end_stone"), endStone);
        BuiltInRegistries.BLOCK.register(ResourceLocation.parse("minecraft:granite"), granite);
        BuiltInRegistries.BLOCK.register(ResourceLocation.parse("minecraft:air"), Blocks.AIR);

        List<String> entries = List.of(
                "minecraft:stone",
                "minecraft:netherrack|minecraft:the_nether",
                "minecraft:netherrack|minecraft:the_end",
                "minecraft:end_stone|minecraft:the_end",
                "minecraft:granite|minecraft:overworld",
                "minecraft:stone|minecraft:the_nether",
                "minecraft:air",
                "mod:missing_block"
        );
        BiPredicate<Level, Block> predicate = QuarkBlockReplacePredicate.fromConfig(entries);
        BiPredicate<Level, Block> legacy = legacyPredicate(entries);

        Level overworld = new Level("minecraft:overworld");
        Level nether = new Level("minecraft:the_nether");
        Level end = new Level("minecraft:the_end");

        require(predicate.test(overworld, stone), "unrestricted entry applies in overworld");
        require(predicate.test(nether, stone), "unrestricted entry applies in the nether");
        require(predicate.test(nether, netherrack), "dimension-restricted netherrack applies in the nether");
        require(predicate.test(end, netherrack), "duplicate block rules union multiple allowed dimensions");
        require(!predicate.test(overworld, netherrack), "dimension-restricted netherrack rejects overworld");
        require(predicate.test(end, endStone), "dimension-restricted end stone applies in the end");
        require(!predicate.test(nether, endStone), "dimension-restricted end stone rejects the nether");
        require(predicate.test(overworld, granite), "explicit overworld restriction applies in overworld");
        require(!predicate.test(end, granite), "explicit overworld restriction rejects the end");
        require(predicate.test(nether, Blocks.AIR) == false, "air is never accepted");
        require(!predicate.test(overworld, new Block("unconfigured")), "unconfigured blocks reject");
        require(!predicate.test(null, netherrack), "dimension-restricted entry rejects a null level");

        List<Level> levels = List.of(overworld, nether, end);
        List<Block> blocks = List.of(stone, netherrack, endStone, granite, Blocks.AIR, new Block("other"));
        for (Level level : levels) {
            for (Block block : blocks) {
                require(predicate.test(level, block) == legacy.test(level, block),
                        "optimized predicate differs from Quark legacy OR chain for " + level.dimension().location() + " / " + block);
            }
        }
        require(!legacy.test(null, netherrack) && !predicate.test(null, netherrack),
                "dimension-restricted entry rejects a null level in both implementations");

        System.out.println("Quark block replacement predicate tests passed");
    }

    private static BiPredicate<Level, Block> legacyPredicate(List<String> configuredEntries) {
        BiPredicate<Level, Block> predicate = (level, block) -> false;
        for (String entry : configuredEntries) {
            String blockName = entry;
            String dimension = null;
            if (blockName.contains("|")) {
                String[] parts = blockName.split("\\|");
                blockName = parts[0];
                dimension = parts[1];
            }
            String requiredDimension = dimension;
            var resolved = BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse(blockName));
            if (resolved.isPresent() && resolved.get() != Blocks.AIR) {
                Block block = resolved.get();
                if (requiredDimension == null) {
                    predicate = predicate.or((level, candidate) -> block == candidate);
                } else {
                    String dim = requiredDimension;
                    predicate = predicate.or((level, candidate) -> {
                        if (block != candidate) return false;
                        if (level == null) return false;
                        return level.dimension().location().toString().equals(dim);
                    });
                }
            }
        }
        return predicate;
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
