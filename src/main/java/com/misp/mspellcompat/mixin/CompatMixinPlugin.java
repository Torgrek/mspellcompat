package com.misp.mspellcompat.mixin;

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
    private static final String TREE_PHYSICS_OPERATION_GUARD_MIXIN =
            "com.misp.mspellcompat.mixin.treephysics.MixinTreePhysicsFloodFillGuard";

    @Override
    public void onLoad(String mixinPackage) {
    }

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        if (TREE_PHYSICS_DAMAGE_MIXIN.equals(mixinClassName)
                || TREE_PHYSICS_OPERATION_GUARD_MIXIN.equals(mixinClassName)) {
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

    private static Integer compareFlowingFluidsVersionTo2() {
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

        int comparison = Integer.compare(major, 2);
        if (comparison == 0) {
            comparison = Integer.compare(minor, 0);
        }
        if (comparison == 0) {
            comparison = Integer.compare(patch, 0);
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
