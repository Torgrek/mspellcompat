package com.misp.mspellcompat.compat.lithostitched;

import com.mojang.datafixers.util.Either;
import net.minecraft.util.InclusiveRange;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.levelgen.DensityFunction;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public record ParameterConstraint(
        int climateParameter,
        DensityFunction densityFunction,
        boolean hasMinimum,
        double minimum,
        boolean hasMaximum,
        double maximum) {

    public static final int DENSITY_FUNCTION = -1;

    public static ParameterConstraint[] snapshot(Map<?, InclusiveRange<Double>> parameters) {
        ParameterConstraint[] result = new ParameterConstraint[parameters.size()];
        int index = 0;

        for (Map.Entry<?, InclusiveRange<Double>> entry : parameters.entrySet()) {
            if (!(entry.getKey() instanceof Either<?, ?> either)) {
                return null;
            }

            Object climateValue = either.left().orElse(null);
            int climateId;
            DensityFunction densityFunction = null;
            if (climateValue != null) {
                if (!(climateValue instanceof Enum<?> climateParameter)) {
                    return null;
                }
                climateId = climateId(climateParameter.name());
                if (climateId < 0) {
                    return null;
                }
            } else {
                Object densityValue = either.right().orElse(null);
                if (!(densityValue instanceof DensityFunction function)) {
                    return null;
                }
                climateId = DENSITY_FUNCTION;
                densityFunction = function;
            }

            InclusiveRange<Double> range = entry.getValue();
            if (range == null) {
                return null;
            }
            Double min = range.minInclusive();
            Double max = range.maxInclusive();
            result[index++] = new ParameterConstraint(
                    climateId,
                    densityFunction,
                    min != null,
                    min == null ? 0.0d : min.doubleValue(),
                    max != null,
                    max == null ? 0.0d : max.doubleValue());
        }
        return result;
    }

    public double climateValue(Climate.TargetPoint point) {
        long raw = switch (climateParameter) {
            case 0 -> point.temperature();
            case 1 -> point.humidity();
            case 2 -> point.continentalness();
            case 3 -> point.erosion();
            case 4 -> point.depth();
            case 5 -> point.weirdness();
            default -> throw new IllegalStateException("Not a climate parameter: " + climateParameter);
        };
        return ((double) raw) / 10000.0d;
    }

    private static int climateId(String name) {
        return switch (name) {
            case "TEMPERATURE" -> 0;
            case "HUMIDITY" -> 1;
            case "CONTINENTALNESS" -> 2;
            case "EROSION" -> 3;
            case "DEPTH" -> 4;
            case "WEIRDNESS" -> 5;
            default -> -1;
        };
    }

    public static boolean matches(
            ParameterConstraint[] constraints,
            Optional<?> configuredRegion,
            net.minecraft.resources.ResourceKey<?> requestedRegion,
            DensityFunction.FunctionContext context,
            Climate.TargetPoint targetPoint,
            HashMap<DensityFunction, Double> densityFunctionCache) {
        Objects.requireNonNull(requestedRegion);
        if (configuredRegion.isPresent() && !requestedRegion.equals(configuredRegion.get())) {
            return false;
        }

        for (ParameterConstraint constraint : constraints) {
            double value;
            if (constraint.climateParameter() != DENSITY_FUNCTION) {
                value = constraint.climateValue(targetPoint);
            } else {
                DensityFunction function = constraint.densityFunction();
                Double cached = densityFunctionCache.computeIfAbsent(function, key -> key.compute(context));
                value = cached.doubleValue();
            }
            if (!constraint.contains(value)) {
                return false;
            }
        }
        return true;
    }

    public boolean contains(double value) {
        return (!hasMinimum || Double.compare(value, minimum) >= 0)
                && (!hasMaximum || Double.compare(value, maximum) <= 0);
    }
}
