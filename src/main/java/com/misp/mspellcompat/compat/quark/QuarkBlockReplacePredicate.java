package com.misp.mspellcompat.compat.quark;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiPredicate;

/** Replaces Quark's deeply nested BiPredicate.or chain with an identity lookup. */
public final class QuarkBlockReplacePredicate {
    private static final AtomicBoolean ACTIVATION_REPORTED = new AtomicBoolean();

    private QuarkBlockReplacePredicate() {
    }

    public static BiPredicate<Level, Block> fromConfig(List<String> configuredEntries) {
        List<Rule> resolved = new ArrayList<>(configuredEntries.size());
        for (String entry : configuredEntries) {
            String blockName = entry;
            String dimension = null;
            if (blockName.contains("|")) {
                String[] parts = blockName.split("\\|");
                blockName = parts[0];
                dimension = parts[1];
            }

            String requiredDimension = dimension;
            BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse(blockName)).ifPresent(block -> {
                if (block != Blocks.AIR) {
                    resolved.add(new Rule(block, requiredDimension));
                }
            });
        }
        BiPredicate<Level, Block> predicate = fromRules(resolved);
        if (ACTIVATION_REPORTED.compareAndSet(false, true)) {
            System.getLogger(QuarkBlockReplacePredicate.class.getName()).log(
                    System.Logger.Level.INFO,
                    "Activated Quark Big Stone block-identity lookup"
            );
        }
        return predicate;
    }

    static BiPredicate<Level, Block> fromRules(List<Rule> rules) {
        IdentityHashMap<Block, MutableRule> collected = new IdentityHashMap<>();
        for (Rule rule : rules) {
            if (rule.block() == Blocks.AIR) {
                continue;
            }
            MutableRule merged = collected.computeIfAbsent(rule.block(), ignored -> new MutableRule());
            if (rule.dimension() == null) {
                merged.anyDimension = true;
            } else {
                merged.dimensions.add(rule.dimension());
            }
        }

        IdentityHashMap<Block, RuleSet> indexed = new IdentityHashMap<>();
        for (Map.Entry<Block, MutableRule> entry : collected.entrySet()) {
            MutableRule value = entry.getValue();
            indexed.put(entry.getKey(), new RuleSet(
                    value.anyDimension,
                    Collections.unmodifiableSet(new HashSet<>(value.dimensions))
            ));
        }
        Map<Block, RuleSet> rulesByBlock = Collections.unmodifiableMap(indexed);

        return (level, block) -> {
            RuleSet ruleSet = rulesByBlock.get(block);
            if (ruleSet == null) {
                return false;
            }
            if (ruleSet.anyDimension()) {
                return true;
            }
            if (level == null) {
                return false;
            }
            return ruleSet.dimensions().contains(level.dimension().location().toString());
        };
    }

    record Rule(Block block, String dimension) {
    }

    private static final class MutableRule {
        private boolean anyDimension;
        private final Set<String> dimensions = new HashSet<>();
    }

    private record RuleSet(boolean anyDimension, Set<String> dimensions) {
    }
}
