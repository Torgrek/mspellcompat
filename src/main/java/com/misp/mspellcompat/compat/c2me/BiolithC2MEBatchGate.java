package com.misp.mspellcompat.compat.c2me;

import com.misp.mspellcompat.compat.biolith.BiolithGpuSafety;
import com.misp.mspellcompat.mixin.c2me.MixinMultiNoiseBiomeSourceAccessor;
import net.minecraft.core.Holder;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.biome.MultiNoiseBiomeSource;
import com.mojang.datafixers.util.Pair;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Fail-closed gate for the native C2ME batched biome selector.
 *
 * This does not implement a second biome selector and does not create an OpenCL context. C2ME
 * owns the kernel, command queue and batch execution. Biolith parameter trees are eligible only
 * when its CPU-only replacement/sub-biome overlays cannot affect the tree and C2ME's compiled
 * biome mapping contains exactly the same biome keys as the source's finalized parameter list.
 */
public final class BiolithC2MEBatchGate {
    private BiolithC2MEBatchGate() {}

    public record Decision(boolean applicable, boolean allowNativeBiomeKernel, String reason,
                           int parameterEntries, int sourceBiomeKeys, int compiledBiomeKeys) {}

    public static Decision evaluate(Object sourceObject, Object compiledMappings) {
        if (!(sourceObject instanceof MultiNoiseBiomeSource source)) {
            return new Decision(false, false, "source is not a MultiNoiseBiomeSource", 0, 0, 0);
        }

        try {
            Climate.ParameterList<Holder<Biome>> parameters =
                    ((MixinMultiNoiseBiomeSourceAccessor) (Object) source).mspell$getParameters();
            if (parameters == null) {
                return rejected("Biolith returned a null finalized parameter list", 0, 0, compiledMappingCount(compiledMappings));
            }

            Set<ResourceKey<Biome>> sourceKeys = new HashSet<>();
            int entryCount = 0;
            for (Pair<Climate.ParameterPoint, Holder<Biome>> entry : parameters.values()) {
                entryCount++;
                ResourceKey<Biome> key = entry.getSecond().unwrapKey().orElse(null);
                if (key == null) {
                    return rejected("source parameter entry has no biome registry key", entryCount, sourceKeys.size(), compiledMappingCount(compiledMappings));
                }
                sourceKeys.add(key);
            }

            String overlayReason = BiolithGpuSafety.gpuFallbackReason(parameters);
            if (overlayReason != null) {
                return rejected(overlayReason, entryCount, sourceKeys.size(), compiledMappingCount(compiledMappings));
            }

            if (!(compiledMappings instanceof Collection<?> mappings)) {
                return rejected("C2ME did not produce a biome mapping collection", entryCount, sourceKeys.size(), 0);
            }

            Set<ResourceKey<?>> compiledKeys = new HashSet<>();
            for (Object mapping : mappings) {
                ResourceKey<?> key = biomeKey(mapping);
                if (key == null) {
                    return rejected("C2ME biome mapping contains an unsupported value type: "
                            + (mapping == null ? "null" : mapping.getClass().getName()),
                            entryCount, sourceKeys.size(), mappings.size());
                }
                compiledKeys.add(key);
            }

            if (!compiledKeys.equals(sourceKeys)) {
                Set<ResourceKey<?>> missing = new HashSet<>(sourceKeys);
                missing.removeAll(compiledKeys);
                Set<ResourceKey<?>> extra = new HashSet<>(compiledKeys);
                extra.removeAll(sourceKeys);
                return rejected("compiled C2ME biome keys do not match Biolith's finalized parameter list"
                                + " (missing=" + sample(missing) + ", extra=" + sample(extra) + ")",
                        entryCount, sourceKeys.size(), compiledKeys.size());
            }

            return new Decision(true, true, "safe finalized Biolith parameter list; no intersecting replacement/sub-biome overlay; biome keys match",
                    entryCount, sourceKeys.size(), compiledKeys.size());
        } catch (Throwable failure) {
            return rejected("safety inspection failed: " + failure.getClass().getSimpleName()
                    + (failure.getMessage() == null ? "" : ": " + failure.getMessage()), 0, 0,
                    compiledMappingCount(compiledMappings));
        }
    }

    private static Decision rejected(String reason, int entries, int sourceKeys, int compiledKeys) {
        return new Decision(true, false, reason, entries, sourceKeys, compiledKeys);
    }

    private static int compiledMappingCount(Object mappings) {
        return mappings instanceof Collection<?> collection ? collection.size() : 0;
    }

    private static ResourceKey<?> biomeKey(Object value) {
        if (value instanceof Holder<?> holder) {
            return holder.unwrapKey().orElse(null);
        }
        if (value instanceof ResourceKey<?> key) {
            return key;
        }
        return null;
    }

    private static String sample(Set<?> keys) {
        return keys.stream().limit(4).map(String::valueOf).toList().toString();
    }
}
