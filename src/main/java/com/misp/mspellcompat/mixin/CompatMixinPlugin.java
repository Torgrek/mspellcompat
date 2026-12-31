package com.misp.mspellcompat.mixin;

import com.misp.mspellcompat.compat.c2me.BiolithC2MEBatchOptIn;
import net.neoforged.fml.loading.LoadingModList;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class CompatMixinPlugin implements IMixinConfigPlugin {
    private static final String LOCAL_WEATHER_LEGACY_MIXIN =
            "com.misp.mspellcompat.mixin.flowingfluids.MixinFlowingFluidsLocalWeather";
    private static final String LOCAL_WEATHER_V2_MIXIN =
            "com.misp.mspellcompat.mixin.flowingfluids.MixinFlowingFluidsLocalWeatherV2";
    private static final String FLOWING_FLUIDS_IGNORED_TAG_CACHE_MIXIN =
            "com.misp.mspellcompat.mixin.flowingfluids.MixinFlowingFluidsIgnoredTagCache";
    private static final String BIOLITH_SEARCH_CACHE_MIXIN =
            "com.misp.mspellcompat.mixin.biolith.MixinBiolithClimateRTreeSearchCache";
    private static final String BIOLITH_GPU_SEARCH_MIXIN =
            "com.misp.mspellcompat.mixin.biolith.MixinBiolithClimateRTreeFastSearch";
    private static final String BIOLITH_GPU_DISTANCE_WRAPPER_MIXIN =
            "com.misp.mspellcompat.mixin.biolith.MixinBiolithClimateRTreeGpuWrapper";
    private static final String BIOLITH_GPU_NODE_DISTANCE_MIXIN =
            "com.misp.mspellcompat.mixin.biolith.MixinBiolithClimateRTreeNodeGpuDistance";
    private static final String BIOLITH_NODE_DISTANCE_MIXIN =
            "com.misp.mspellcompat.mixin.biolith.MixinBiolithClimateRTreeNodeDistance";
    private static final String BIOLITH_SECTION_BATCH_MIXIN =
            "com.misp.mspellcompat.mixin.biolith.MixinLevelChunkSectionBiolithGpuBatch";
    private static final String BIOLITH_SAMPLER_BATCH_CACHE_MIXIN =
            "com.misp.mspellcompat.mixin.biolith.MixinClimateSamplerBiolithGpuBatchCache";
    private static final String LITHOSTITCHED_PARAMETER_MAP_MATCHES_MIXIN =
            "com.misp.mspellcompat.mixin.lithostitched.MixinLithostitchedParameterMapPrimitiveMatches";
    private static final String RAIN_SURFACE_WATER_MIXIN =
            "com.misp.mspellcompat.mixin.flowingfluids.MixinSimpleCloudsRainSurfaceWater";
    private static final String LSO_FINITE_WATER_MIXIN =
            "com.misp.mspellcompat.mixin.lso.MixinLsoFiniteWaterDrinking";
    private static final String LSO_BLOCK_FINITE_WATER_MIXIN =
            "com.misp.mspellcompat.mixin.lso.MixinLsoFiniteWaterBlockDrinking";
    private static final String LSO_CANTEEN_MIXIN =
            "com.misp.mspellcompat.mixin.lso.MixinLsoCanteenFiniteWater";
    private static final String LSO_SNOW_MELTING_MIXIN =
            "com.misp.mspellcompat.mixin.lso.MixinSnowLayerTemperatureMelt";
    private static final String BURNT_FLUID_STATE_MIXIN =
            "com.misp.mspellcompat.mixin.burnt.MixinBurntAdjacentFluidWater";
    private static final String BURNT_FLOWING_FLUID_TICK_MIXIN =
            "com.misp.mspellcompat.mixin.burnt.MixinBurntFlowingFluidTick";
    private static final String BURNT_LIQUID_BLOCK_PLACEMENT_MIXIN =
            "com.misp.mspellcompat.mixin.burnt.MixinBurntLiquidBlockPlacement";
    private static final String BURNT_SIMPLE_CLOUDS_RAIN_MIXIN =
            "com.misp.mspellcompat.mixin.burnt.MixinBurntSimpleCloudsRain";
    private static final String SABLE_FLUID_TICK_MIXIN =
            "com.misp.mspellcompat.mixin.sable.MixinSablePlotFluidTick";
    private static final String MB_FF_TANK_SLOT_EVENTS_MIXIN =
            "com.misp.mspellcompat.mixin.modularbackpacks.MixinModularBackpacksTankSlotEvents";
    private static final String MB_FF_NATIVE_TICK_GUARD_MIXIN =
            "com.misp.mspellcompat.mixin.modularbackpacks.MixinModularBackpacksNativeTickGuard";
    private static final String TREE_PHYSICS_DAMAGE_MIXIN =
            "com.misp.mspellcompat.mixin.treephysics.MixinLevelTreePhysicsDamage";
    private static final String FASTNOISE_BIOME_COPY_MIXIN =
            "com.misp.mspellcompat.mixin.c2me.MixinC2MEFastNoiseBiomeCopyBinding";
    private static final String FASTNOISE_BIOME_SECTION_ACCESSOR_MIXIN =
            "com.misp.mspellcompat.mixin.c2me.MixinLevelChunkSectionBiomeAccessor";
    private static final String C2ME_BIOLITH_SOURCE_SAFETY_MIXIN =
            "com.misp.mspellcompat.mixin.c2me.MixinC2MEBiolithSourceSafety";
    private static final String C2ME_BIOLITH_BATCH_EXECUTION_MIXIN =
            "com.misp.mspellcompat.mixin.c2me.MixinC2MEBiolithBatchExecution";
    private static final String MULTINOISE_BIOME_SOURCE_ACCESSOR_MIXIN =
            "com.misp.mspellcompat.mixin.c2me.MixinMultiNoiseBiomeSourceAccessor";

    @Override
    public void onLoad(String mixinPackage) {
    }

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        if (C2ME_BIOLITH_SOURCE_SAFETY_MIXIN.equals(mixinClassName)
                || C2ME_BIOLITH_BATCH_EXECUTION_MIXIN.equals(mixinClassName)
                || MULTINOISE_BIOME_SOURCE_ACCESSOR_MIXIN.equals(mixinClassName)) {
            return isBiolithC2MEBatchEnabled();
        }
        if (FASTNOISE_BIOME_COPY_MIXIN.equals(mixinClassName)
                || FASTNOISE_BIOME_SECTION_ACCESSOR_MIXIN.equals(mixinClassName)) {
            return isFastNoiseC2MEBiomeCopyCompatible();
        }
        if (TREE_PHYSICS_DAMAGE_MIXIN.equals(mixinClassName)) {
            return isModLoaded("treephysics");
        }
        if (MB_FF_TANK_SLOT_EVENTS_MIXIN.equals(mixinClassName)
                || MB_FF_NATIVE_TICK_GUARD_MIXIN.equals(mixinClassName)) {
            return isModLoaded("modular_backpacks") && isModLoaded("flowing_fluids");
        }
        if (LOCAL_WEATHER_LEGACY_MIXIN.equals(mixinClassName)) {
            return isModLoaded("flowing_fluids")
                    && isModLoaded("simpleclouds")
                    && isFlowingFluidsVersionBefore2();
        }
        if (LOCAL_WEATHER_V2_MIXIN.equals(mixinClassName)) {
            return isModLoaded("flowing_fluids")
                    && isModLoaded("simpleclouds")
                    && isFlowingFluidsVersionAtLeast2();
        }
        if (FLOWING_FLUIDS_IGNORED_TAG_CACHE_MIXIN.equals(mixinClassName)) {
            return isModLoaded("flowing_fluids") && isFlowingFluidsVersionAtLeast203();
        }
        if (BIOLITH_GPU_SEARCH_MIXIN.equals(mixinClassName)) {
            // The experimental full selector is intentionally not applied. The active path only
            // supplies distance scalars to Biolith's original R-tree traversal.
            return false;
        }
        if (BIOLITH_GPU_DISTANCE_WRAPPER_MIXIN.equals(mixinClassName)
                || BIOLITH_GPU_NODE_DISTANCE_MIXIN.equals(mixinClassName)) {
            return isBiolithGpuSearchEnabled();
        }
        if (BIOLITH_SECTION_BATCH_MIXIN.equals(mixinClassName)
                || BIOLITH_SAMPLER_BATCH_CACHE_MIXIN.equals(mixinClassName)) {
            // The section/sampler hook is not reached on the C2ME biome-copy path in this profile.
            return false;
        }
        if (BIOLITH_NODE_DISTANCE_MIXIN.equals(mixinClassName)) {
            // Needed only for a CPU reference pass while verifying the actual GPU query result.
            return isBiolithGpuSearchEnabled()
                    && Boolean.getBoolean("mspellcompat.experimental.biolithGpuDistanceVerify");
        }
        if (LITHOSTITCHED_PARAMETER_MAP_MATCHES_MIXIN.equals(mixinClassName)) {
            return isModLoaded("lithostitched") && isModVersionExactly("lithostitched", 1, 8, 1);
        }
        if (RAIN_SURFACE_WATER_MIXIN.equals(mixinClassName)) {
            return isModLoaded("flowing_fluids") && isModLoaded("simpleclouds");
        }
        if (LSO_FINITE_WATER_MIXIN.equals(mixinClassName)
                || LSO_BLOCK_FINITE_WATER_MIXIN.equals(mixinClassName)
                || LSO_CANTEEN_MIXIN.equals(mixinClassName)
                || LSO_SNOW_MELTING_MIXIN.equals(mixinClassName)) {
            return isModLoaded("legendarysurvivaloverhaul")
                    && isModLoaded("flowing_fluids");
        }
        if (BURNT_FLUID_STATE_MIXIN.equals(mixinClassName)
                || BURNT_FLOWING_FLUID_TICK_MIXIN.equals(mixinClassName)
                || BURNT_LIQUID_BLOCK_PLACEMENT_MIXIN.equals(mixinClassName)) {
            return isModLoaded("burnt") && isModLoaded("flowing_fluids");
        }
        if (BURNT_SIMPLE_CLOUDS_RAIN_MIXIN.equals(mixinClassName)) {
            return isModLoaded("burnt") && isModLoaded("simpleclouds");
        }
        if (SABLE_FLUID_TICK_MIXIN.equals(mixinClassName)) {
            return isModLoaded("sable") && isModLoaded("flowing_fluids");
        }
        return true;
    }


    private static boolean isBiolithGpuSearchEnabled() {
        // Never run the old per-query MSpellCompat queue when the native C2ME batch path is requested.
        return Boolean.getBoolean("mspellcompat.experimental.biolithGpuBiomeSelection")
                && !BiolithC2MEBatchOptIn.isEnabledForPinnedPair()
                && isModLoaded("biolith");
    }

    private static boolean isBiolithC2MEBatchEnabled() {
        return BiolithC2MEBatchOptIn.isEnabledForPinnedPair()
                && isModLoaded("biolith")
                && isModVersionExactly("biolith", 3, 0, 14)
                && isModVersionWithPrefix("c2me_opts_accel_opencl", "0.4.0-alpha.0.124");
    }

    private static boolean isFastNoiseC2MEBiomeCopyCompatible() {
        return isModVersionWithPrefix("zfastnoise", "1.0.13+1.21.1")
                && isModVersionWithPrefix("c2me_opts_accel_opencl", "0.4.0-alpha.0.124");
    }

    private static boolean isModVersionWithPrefix(String modId, String expectedPrefix) {
        var modFile = LoadingModList.get().getModFileById(modId);
        if (modFile == null) {
            return false;
        }

        String version = modFile.getMods().stream()
                .filter(mod -> modId.equals(mod.getModId()))
                .map(mod -> mod.getVersion().toString())
                .findFirst()
                .orElse(null);
        if (version == null) {
            return false;
        }

        String normalized = version.trim();
        return normalized.equals(expectedPrefix)
                || normalized.startsWith(expectedPrefix + "+")
                || normalized.startsWith(expectedPrefix + "-");
    }

    private static boolean isModLoaded(String modId) {
        return LoadingModList.get().getModFileById(modId) != null;
    }

    private static final Pattern MOD_VERSION_PATTERN = Pattern.compile(
            "^\\s*[vV]?(\\d+)\\.(\\d+)(?:\\.(\\d+))?(?:-([^+]+))?(?:\\+.*)?\\s*$"
    );

    private static boolean isFlowingFluidsVersionBefore2() {
        Integer comparison = compareFlowingFluidsVersionTo2();
        return comparison != null && comparison < 0;
    }

    private static boolean isFlowingFluidsVersionAtLeast2() {
        Integer comparison = compareFlowingFluidsVersionTo2();
        return comparison != null && comparison >= 0;
    }

    private static boolean isFlowingFluidsVersionAtLeast203() {
        Integer comparison = compareFlowingFluidsVersionTo(2, 0, 3);
        return comparison != null && comparison >= 0;
    }

    private static boolean isModVersionExactly(String modId, int targetMajor, int targetMinor, int targetPatch) {
        return isModVersionAtLeast(modId, targetMajor, targetMinor, targetPatch)
                && !isModVersionAtLeast(modId, targetMajor, targetMinor, targetPatch + 1);
    }

    private static boolean isModVersionAtLeast(String modId, int targetMajor, int targetMinor, int targetPatch) {
        var modFile = LoadingModList.get().getModFileById(modId);
        if (modFile == null) {
            return false;
        }

        String version = modFile.getMods().stream()
                .filter(mod -> modId.equals(mod.getModId()))
                .map(mod -> mod.getVersion().toString())
                .findFirst()
                .orElse(null);
        if (version == null) {
            return false;
        }

        Matcher matcher = MOD_VERSION_PATTERN.matcher(version.trim());
        if (!matcher.matches()) {
            return false;
        }

        int comparison = Integer.compare(Integer.parseInt(matcher.group(1)), targetMajor);
        if (comparison == 0) {
            comparison = Integer.compare(Integer.parseInt(matcher.group(2)), targetMinor);
        }
        if (comparison == 0) {
            int patch = matcher.group(3) == null ? 0 : Integer.parseInt(matcher.group(3));
            comparison = Integer.compare(patch, targetPatch);
        }
        if (comparison == 0 && matcher.group(4) != null) {
            return false;
        }
        return comparison >= 0;
    }

    private static Integer compareFlowingFluidsVersionTo2() {
        return compareFlowingFluidsVersionTo(2, 0, 0);
    }

    private static Integer compareFlowingFluidsVersionTo(int targetMajor, int targetMinor, int targetPatch) {
        var modFile = LoadingModList.get().getModFileById("flowing_fluids");
        if (modFile == null) {
            return null;
        }

        String version = modFile.getMods().stream()
                .filter(mod -> "flowing_fluids".equals(mod.getModId()))
                .map(mod -> mod.getVersion().toString())
                .findFirst()
                .orElse(null);
        if (version == null) {
            return null;
        }

        Matcher matcher = MOD_VERSION_PATTERN.matcher(version.trim());
        if (!matcher.matches()) {
            return null;
        }

        int major = Integer.parseInt(matcher.group(1));
        int minor = Integer.parseInt(matcher.group(2));
        int patch = matcher.group(3) == null ? 0 : Integer.parseInt(matcher.group(3));

        int comparison = Integer.compare(major, targetMajor);
        if (comparison == 0) {
            comparison = Integer.compare(minor, targetMinor);
        }
        if (comparison == 0) {
            comparison = Integer.compare(patch, targetPatch);
        }

        if (comparison == 0 && matcher.group(4) != null) {
            return -1;
        }
        return comparison;
    }

    @Override
    public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {
    }

    @Override
    public List<String> getMixins() {
        return null;
    }

    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName,
                         IMixinInfo mixinInfo) {
    }

    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName,
                          IMixinInfo mixinInfo) {
    }
}
