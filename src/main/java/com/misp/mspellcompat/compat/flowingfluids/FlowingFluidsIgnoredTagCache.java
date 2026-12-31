package com.misp.mspellcompat.compat.flowingfluids;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.material.Fluid;
import net.neoforged.neoforge.event.TagsUpdatedEvent;

import java.util.concurrent.ConcurrentHashMap;

public final class FlowingFluidsIgnoredTagCache {
    private static final TagKey<Fluid> IGNORED_FLUIDS = TagKey.create(
            Registries.FLUID,
            ResourceLocation.fromNamespaceAndPath("flowing_fluids", "ignored")
    );

    private static volatile ConcurrentHashMap<Fluid, Boolean> cache = new ConcurrentHashMap<>();

    private FlowingFluidsIgnoredTagCache() {
    }

    public static Boolean isIgnored(Fluid fluid) {
        if (fluid == null) return null;

        ConcurrentHashMap<Fluid, Boolean> currentCache = cache;
        try {
            Boolean result = currentCache.computeIfAbsent(
                    fluid,
                    key -> key.defaultFluidState().is(IGNORED_FLUIDS)
            );
            return currentCache == cache ? result : null;
        } catch (IllegalStateException tagsNotBound) {
            return null;
        }
    }

    public static void onTagsUpdated(TagsUpdatedEvent event) {
        cache = new ConcurrentHashMap<>();
    }
}
