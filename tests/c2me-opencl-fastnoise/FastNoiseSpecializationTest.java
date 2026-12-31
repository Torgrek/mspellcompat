package com.misp.mspellcompat.compat.c2me;

import java.nio.file.Files;
import java.nio.file.Path;

public final class FastNoiseSpecializationTest {
    private static final int NOISE_TYPE_COUNT = 6;
    private static final int FRACTAL_TYPE_COUNT = 4;
    private static final int ROTATION_TYPE_COUNT = 3;
    private static final int CONFIGURATION_COUNT = NOISE_TYPE_COUNT * FRACTAL_TYPE_COUNT;
    private static final int OPENCL_VARIANT_COUNT = CONFIGURATION_COUNT * ROTATION_TYPE_COUNT;

    private FastNoiseSpecializationTest() {
    }

    public static void main(String[] args) throws Exception {
        verifySpecializationKey();
        verifyGeneratedWrappers();
        verifySourceBudget();
        String openCl = buildOpenClTestSource();

        if (args.length == 2 && args[0].equals("--write-opencl")) {
            Files.writeString(Path.of(args[1]), openCl);
        }

        System.out.println("FastNoiseSpecializationTest: all 14 key fields, "
                + CONFIGURATION_COUNT + " noise/fractal configurations and "
                + OPENCL_VARIANT_COUNT + " algorithm/fractal/rotation OpenCL variants passed");
    }

    private static void verifySpecializationKey() {
        OpenCLFastNoiseCompat.FastNoiseSpec base = spec(
                1337, 0.01f, 0, 1, 1, 5, 0.5f, 2.0f,
                0.5f, 0.25f, 2.0f, 1, 1, 1.0f);
        OpenCLFastNoiseCompat.FastNoiseSpec equal = spec(
                1337, 0.01f, 0, 1, 1, 5, 0.5f, 2.0f,
                0.5f, 0.25f, 2.0f, 1, 1, 1.0f);

        require(base.equals(equal), "identical node settings must share a specialization");
        requireDifferent(base, with(base, 0, 1338), "seed");
        requireDifferent(base, with(base, 1, 0.02f), "frequency");
        requireDifferent(base, with(base, 2, 1), "noise type");
        requireDifferent(base, with(base, 3, 2), "rotation type");
        requireDifferent(base, with(base, 4, 2), "fractal type");
        requireDifferent(base, with(base, 5, 6), "octaves");
        requireDifferent(base, with(base, 6, 0.75f), "fractal bounding");
        requireDifferent(base, with(base, 7, 3.0f), "lacunarity");
        requireDifferent(base, with(base, 8, 0.75f), "gain");
        requireDifferent(base, with(base, 9, 0.5f), "weighted strength");
        requireDifferent(base, with(base, 10, 3.0f), "ping-pong strength");
        requireDifferent(base, with(base, 11, 2), "cellular distance function");
        requireDifferent(base, with(base, 12, 2), "cellular return type");
        requireDifferent(base, with(base, 13, 0.45f), "cellular jitter modifier");
    }

    private static void verifySourceBudget() {
        require(OpenCLFastNoiseCompat.isWithinSpecializationBudget(0, 0),
                "empty specialization must fit the source budget");
        require(OpenCLFastNoiseCompat.isWithinSpecializationBudget(512 * 1024 - 1, 1),
                "specialization ending exactly at the source budget must fit");
        require(!OpenCLFastNoiseCompat.isWithinSpecializationBudget(512 * 1024, 1),
                "specialization exceeding the source budget must use generic fallback");
        require(!OpenCLFastNoiseCompat.isWithinSpecializationBudget(-1, 1),
                "negative current source size must be rejected");
        require(!OpenCLFastNoiseCompat.isWithinSpecializationBudget(1, -1),
                "negative additional source size must be rejected");
    }

    private static void verifyGeneratedWrappers() {
        OpenCLFastNoiseCompat.FastNoiseSpec base = spec(
                1337, 0.01f, 0, 1, 1, 5, 0.5f, 2.0f,
                0.5f, 0.25f, 2.0f, 1, 1, 1.0f);
        String source = OpenCLFastNoiseCompat.buildSpecializedFunction("mspell_test_node", base);
        require(source.contains("static inline float mspell_test_node(double x, double y, double z)"),
                "specialized entry point must accept only dynamic coordinates");
        require(source.contains("mspell_fnl_open_simplex2(seed, x, y, z)"),
                "specialized source must directly call the selected noise algorithm");
        require(source.contains("double xy = x + y;"),
                "specialized source must emit the selected coordinate transform");
        require(source.contains("float noise0 = mspell_fnl_open_simplex2(seed, x, y, z);"),
                "fractal octave must be emitted as a direct algorithm call");
        require(source.contains("0x1.0p-1f"), "specialized source must preserve exact hexadecimal float literals");
        require(!source.contains("mspell_fnl_noise3d("),
                "normal specializations must not retain the generic noise dispatcher");
        require(!source.contains("noiseType") && !source.contains("fractalType"),
                "noise and fractal selectors must be removed from specialized source");

        int testedConfigurations = 0;
        for (int noiseType = 0; noiseType < NOISE_TYPE_COUNT; noiseType++) {
            for (int fractalType = 0; fractalType < FRACTAL_TYPE_COUNT; fractalType++) {
                OpenCLFastNoiseCompat.FastNoiseSpec candidate = configuration(noiseType, fractalType);
                String generated = OpenCLFastNoiseCompat.buildSpecializedFunction(
                        "mspell_variant_" + testedConfigurations, candidate);
                require(generated.contains("static inline float mspell_variant_" + testedConfigurations
                                + "(double x, double y, double z)"),
                        "wrapper must expose only coordinates for configuration " + testedConfigurations);
                require(generated.contains(floatLiteral(candidate.frequency())),
                        "frequency must be baked for configuration " + testedConfigurations);
                require(!generated.contains("mspell_fnl_noise3d("),
                        "specialized code must not call the generic dispatcher for configuration " + testedConfigurations);
                require(generated.contains("mspell_fnl_"),
                        "specialized code must call a concrete noise implementation for configuration " + testedConfigurations);
                testedConfigurations++;
            }
        }
        require(testedConfigurations == CONFIGURATION_COUNT,
                "all noise/fractal combinations must be covered");

        OpenCLFastNoiseCompat.FastNoiseSpec highOctave = spec(
                1337, 0.01f, 0, 1, 1, 12, 0.25f, 2.0f,
                0.5f, 0.25f, 2.0f, 1, 1, 1.0f);
        String fallback = OpenCLFastNoiseCompat.buildSpecializedFunction("mspell_high_octave", highOctave);
        require(fallback.contains("mspell_fnl_noise3d("),
                "octave counts above the unroll limit must use the bounded generic fallback");

        for (int rotationType = 0; rotationType < 3; rotationType++) {
            for (int noiseType = 0; noiseType < NOISE_TYPE_COUNT; noiseType++) {
                OpenCLFastNoiseCompat.FastNoiseSpec candidate = spec(
                        91, 0.015f, noiseType, rotationType, 0, 4, 1.0f, 2.0f,
                        0.5f, 0.25f, 2.0f, noiseType == 2 ? 1 : 0,
                        noiseType == 2 ? 1 : 0, 0.45f);
                String generated = OpenCLFastNoiseCompat.buildSpecializedFunction(
                        "mspell_rotation_" + rotationType + "_" + noiseType, candidate);
                require(!generated.contains("mspell_fnl_noise3d("),
                        "non-fractal rotation specialization must remain direct");
                if (rotationType == 1) {
                    require(generated.contains("xy = "), "XY rotation branch must be emitted directly");
                } else if (rotationType == 2) {
                    require(generated.contains("xz = "), "XZ rotation branch must be emitted directly");
                }
            }
        }
    }

    private static String buildOpenClTestSource() {
        StringBuilder openCl = new StringBuilder("#include \"fastnoise_opencl.cl\"\n\n");
        int index = 0;
        for (int rotationType = 0; rotationType < ROTATION_TYPE_COUNT; rotationType++) {
            for (int noiseType = 0; noiseType < NOISE_TYPE_COUNT; noiseType++) {
                for (int fractalType = 0; fractalType < FRACTAL_TYPE_COUNT; fractalType++) {
                    OpenCLFastNoiseCompat.FastNoiseSpec candidate =
                            configuration(noiseType, fractalType, rotationType);
                    openCl.append(OpenCLFastNoiseCompat.buildSpecializedFunction(
                            "mspell_test_node_" + index, candidate)).append('\n');
                    index++;
                }
            }
        }

        openCl.append("kernel void mspell_specialized_test(global double *out) {\n")
                .append("    size_t i = get_global_id(0);\n")
                .append("    double x = (double)i * 0.125;\n");
        for (int wrapper = 0; wrapper < OPENCL_VARIANT_COUNT; wrapper++) {
            openCl.append("    out[i * ").append(OPENCL_VARIANT_COUNT).append(" + ")
                    .append(wrapper).append("] = (double)mspell_test_node_")
                    .append(wrapper).append("(x, 64.0, -23.0);\n");
        }
        return openCl.append("}\n").toString();
    }

    private static OpenCLFastNoiseCompat.FastNoiseSpec configuration(int noiseType, int fractalType) {
        return configuration(noiseType, fractalType, 1);
    }

    private static OpenCLFastNoiseCompat.FastNoiseSpec configuration(
            int noiseType, int fractalType, int rotationType) {
        float frequency = 0.0125f + noiseType * 0.0005f + fractalType * 0.00025f;
        float gain = 0.5f + fractalType * 0.0625f;
        float bounding = fractalType == 0 ? 1.0f : fractalBounding(gain, 4);
        return spec(
                0x12345678 + noiseType * 31 + fractalType + rotationType * 257,
                frequency,
                noiseType,
                rotationType,
                fractalType,
                4,
                bounding,
                2.0f,
                gain,
                0.25f,
                2.0f,
                noiseType == 2 ? 1 : 0,
                noiseType == 2 ? 1 : 0,
                noiseType == 2 ? 0.45f : 1.0f);
    }

    private static OpenCLFastNoiseCompat.FastNoiseSpec spec(
            int seed, float frequency, int noiseType, int rotationType,
            int fractalType, int octaves, float fractalBounding, float lacunarity,
            float gain, float weightedStrength, float pingPongStrength,
            int cellularDistanceFunction, int cellularReturnType, float cellularJitterModifier) {
        return new OpenCLFastNoiseCompat.FastNoiseSpec(
                seed, frequency, noiseType, rotationType, fractalType, octaves,
                fractalBounding, lacunarity, gain, weightedStrength, pingPongStrength,
                cellularDistanceFunction, cellularReturnType, cellularJitterModifier);
    }

    private static OpenCLFastNoiseCompat.FastNoiseSpec with(
            OpenCLFastNoiseCompat.FastNoiseSpec value, int field, Object replacement) {
        return new OpenCLFastNoiseCompat.FastNoiseSpec(
                field == 0 ? (int) replacement : value.seed(),
                field == 1 ? (float) replacement : value.frequency(),
                field == 2 ? (int) replacement : value.noiseType(),
                field == 3 ? (int) replacement : value.rotationType(),
                field == 4 ? (int) replacement : value.fractalType(),
                field == 5 ? (int) replacement : value.octaves(),
                field == 6 ? (float) replacement : value.fractalBounding(),
                field == 7 ? (float) replacement : value.lacunarity(),
                field == 8 ? (float) replacement : value.gain(),
                field == 9 ? (float) replacement : value.weightedStrength(),
                field == 10 ? (float) replacement : value.pingPongStrength(),
                field == 11 ? (int) replacement : value.cellularDistanceFunction(),
                field == 12 ? (int) replacement : value.cellularReturnType(),
                field == 13 ? (float) replacement : value.cellularJitterModifier());
    }

    private static float fractalBounding(float gain, int octaves) {
        float amplitude = gain;
        float sum = 1.0f;
        for (int i = 1; i < octaves; i++) {
            sum += amplitude;
            amplitude *= gain;
        }
        return 1.0f / sum;
    }

    private static String floatLiteral(float value) {
        return Float.toHexString(value) + "f";
    }

    private static void requireDifferent(
            OpenCLFastNoiseCompat.FastNoiseSpec left,
            OpenCLFastNoiseCompat.FastNoiseSpec right,
            String field) {
        require(!left.equals(right), field + " must be part of the specialization key");
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
