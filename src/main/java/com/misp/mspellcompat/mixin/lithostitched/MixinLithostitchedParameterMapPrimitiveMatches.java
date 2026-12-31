package com.misp.mspellcompat.mixin.lithostitched;

import com.misp.mspellcompat.compat.lithostitched.ParameterConstraint;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.InclusiveRange;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.levelgen.DensityFunction;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

@Pseudo
@Mixin(targets = "dev.worldgen.lithostitched.impl.worldgen.biomeinjector.internal.ParameterMap", priority = 1200, remap = false)
public abstract class MixinLithostitchedParameterMapPrimitiveMatches {
    @Shadow
    private Map<?, InclusiveRange<Double>> parameters;

    @Shadow
    private Optional<?> region;

    @Unique
    private transient volatile ParameterConstraint[] mspell$constraints;

    @Unique
    private transient volatile boolean mspell$mapAllSeen;

    @Inject(method = "<init>(Ljava/util/Map;Ljava/util/Optional;)V", at = @At("RETURN"), remap = false, require = 0)
    private void mspell$buildParameterSnapshot(CallbackInfo ci) {
        mspell$constraints = ParameterConstraint.snapshot(parameters);
        mspell$mapAllSeen = false;
    }

    @Inject(method = "mapAll(Ldev/worldgen/lithostitched/api/worldgen/util/DensityFunctionWrapper;)V",
            at = @At("RETURN"), remap = false, require = 0)
    private void mspell$refreshParameterSnapshot(CallbackInfo ci) {
        ParameterConstraint[] snapshot = ParameterConstraint.snapshot(parameters);
        mspell$constraints = snapshot;
        mspell$mapAllSeen = snapshot != null;
    }

    @Inject(method = "matches(Lnet/minecraft/world/level/levelgen/DensityFunction$FunctionContext;"
            + "Lnet/minecraft/world/level/biome/Climate$TargetPoint;Ljava/util/HashMap;"
            + "Lnet/minecraft/resources/ResourceKey;)Z",
            at = @At("HEAD"), cancellable = true, remap = false, require = 0)
    private void mspell$matchesWithoutPerQueryBoxing(
            DensityFunction.FunctionContext context,
            Climate.TargetPoint targetPoint,
            HashMap<DensityFunction, Double> densityFunctionCache,
            ResourceKey<?> requestedRegion,
            CallbackInfoReturnable<Boolean> cir) {
        if (!mspell$mapAllSeen) {
            return;
        }
        ParameterConstraint[] constraints = mspell$constraints;
        if (constraints == null) {
            return;
        }

        cir.setReturnValue(ParameterConstraint.matches(
                constraints, region, requestedRegion, context, targetPoint, densityFunctionCache));
    }
}
