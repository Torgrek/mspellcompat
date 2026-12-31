package com.misp.mspellcompat.tests.lithostitched;

import com.misp.mspellcompat.compat.lithostitched.ParameterConstraint;
import com.mojang.datafixers.util.Either;
import net.minecraft.util.InclusiveRange;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.resources.ResourceKey;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

public final class PrimitiveParameterConstraintTest {
    private enum ClimateParameter {
        TEMPERATURE, HUMIDITY, CONTINENTALNESS, EROSION, DEPTH, WEIRDNESS
    }

    public static void main(String[] args) {
        testAllClimateParameters();
        testDensityFunctionSnapshot();
        testMatcherPreservesRegionAndDensityCache();
        testUnknownShapeFallsBack();
        testRangeSemanticsAgainstInclusiveRange();
        System.out.println("Lithostitched primitive parameter tests passed");
    }

    private static void testAllClimateParameters() {
        Climate.TargetPoint point = new Climate.TargetPoint(11_000L, -22_000L, 33_000L, -44_000L, 55_000L, -66_000L);
        long[] raw = {11_000L, -22_000L, 33_000L, -44_000L, 55_000L, -66_000L};
        ClimateParameter[] parameters = ClimateParameter.values();
        Map<Object, InclusiveRange<Double>> source = new LinkedHashMap<>();
        for (ClimateParameter parameter : parameters) {
            source.put(Either.left(parameter), new InclusiveRange<>(-100.0d, 100.0d));
        }
        ParameterConstraint[] constraints = ParameterConstraint.snapshot(source);
        require(constraints != null && constraints.length == 6, "six climate constraints preserved");
        for (int i = 0; i < parameters.length; i++) {
            require(constraints[i].climateParameter() >= 0, "climate enum is classified as a primitive climate id");
            double expected = ((double) rawFor(parameters[i], raw)) / 10000.0d;
            require(Double.doubleToLongBits(constraints[i].climateValue(point)) == Double.doubleToLongBits(expected),
                    "primitive climate conversion matches the 1.8.1 getter for " + parameters[i]);
        }
    }

    private static long rawFor(ClimateParameter parameter, long[] raw) {
        return switch (parameter) {
            case TEMPERATURE -> raw[0];
            case HUMIDITY -> raw[1];
            case CONTINENTALNESS -> raw[2];
            case EROSION -> raw[3];
            case DEPTH -> raw[4];
            case WEIRDNESS -> raw[5];
        };
    }

    private static void testDensityFunctionSnapshot() {
        DensityFunction function = context -> 0.375d;
        Map<Object, InclusiveRange<Double>> source = new LinkedHashMap<>();
        source.put(Either.right(function), new InclusiveRange<>(0.25d, 0.5d));
        ParameterConstraint[] constraints = ParameterConstraint.snapshot(source);
        require(constraints != null && constraints.length == 1, "density constraint snapshot created");
        require(constraints[0].climateParameter() == ParameterConstraint.DENSITY_FUNCTION,
                "density function uses density sentinel");
        require(constraints[0].densityFunction() == function, "density function identity retained");
        require(constraints[0].contains(function.compute(null)), "density result matches range");
    }

    private static void testMatcherPreservesRegionAndDensityCache() {
        AtomicInteger computeCalls = new AtomicInteger();
        DensityFunction function = context -> {
            computeCalls.incrementAndGet();
            return 0.25d;
        };
        Map<Object, InclusiveRange<Double>> source = new LinkedHashMap<>();
        source.put(Either.left(ClimateParameter.TEMPERATURE), new InclusiveRange<>(1.0d, 1.0d));
        source.put(Either.right(function), new InclusiveRange<>(0.0d, 0.5d));
        ParameterConstraint[] constraints = ParameterConstraint.snapshot(source);
        ResourceKey<Object> region = new ResourceKey<>();
        HashMap<DensityFunction, Double> cache = new HashMap<>();
        Climate.TargetPoint point = new Climate.TargetPoint(10_000L, 0L, 0L, 0L, 0L, 0L);

        require(ParameterConstraint.matches(constraints, Optional.of(region), region, null, point, cache),
                "climate and density conditions both match");
        require(ParameterConstraint.matches(constraints, Optional.of(region), region, null, point, cache),
                "repeat query remains matching");
        require(computeCalls.get() == 1, "density function cache is preserved across queries");
        require(!ParameterConstraint.matches(constraints, Optional.of(region), new ResourceKey<>(), null, point, cache),
                "region restriction is applied before parameter checks");
        Climate.TargetPoint outside = new Climate.TargetPoint(20_000L, 0L, 0L, 0L, 0L, 0L);
        require(!ParameterConstraint.matches(constraints, Optional.empty(), region, null, outside, cache),
                "out-of-range climate value rejects the injection");
    }

    private static void testUnknownShapeFallsBack() {
        Map<Object, InclusiveRange<Double>> source = new LinkedHashMap<>();
        source.put("unknown-key-shape", new InclusiveRange<>(0.0d, 1.0d));
        require(ParameterConstraint.snapshot(source) == null,
                "unknown parameter shape disables the optimization and leaves original matching available");
    }

    private static void testRangeSemanticsAgainstInclusiveRange() {
        Double[] bounds = {null, Double.NEGATIVE_INFINITY, -1.0d, -0.0d, 0.0d, 1.0d,
                Double.POSITIVE_INFINITY, Double.NaN};
        double[] values = {Double.NEGATIVE_INFINITY, -1.0d, -0.0d, 0.0d, 1.0d,
                Double.POSITIVE_INFINITY, Double.NaN};
        for (Double min : bounds) {
            for (Double max : bounds) {
                InclusiveRange<Double> range = new InclusiveRange<>(min, max);
                ParameterConstraint constraint = new ParameterConstraint(
                        ParameterConstraint.DENSITY_FUNCTION, null,
                        min != null, min == null ? 0.0d : min,
                        max != null, max == null ? 0.0d : max);
                for (double value : values) {
                    boolean expected = range.isValueInRange(value);
                    boolean actual = constraint.contains(value);
                    require(expected == actual, "range semantics differ for " + min + " .. " + max + " at " + value);
                }
            }
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
