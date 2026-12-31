package com.misp.mspellcompat.compat.c2me;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Runtime-only direct code-generation bridge for Lithostitched's FastNoise AST node.
 * No C2ME/OpenCL classes are linked at compile time, so the patch remains optional
 * when those mods are absent.
 */
public final class OpenCLFastNoiseCompat {
    private static final String NODE_CLASS =
            "com.ishland.c2me.opts.dfc.common.ast.integration.lithostitched.misc.GenericFastNoiseNode";
    private static final String AST_NODE_CLASS = "com.ishland.c2me.opts.dfc.common.ast.AstNode";
    private static final String OPENCL_FUNCTION_CONTEXT_CLASS =
            "com.ishland.c2me.opts.dfc.common.gen.opencl.OpenCLCGenFunctionContext";
    private static final String OPENCL_GLOBAL_CONTEXT_CLASS =
            "com.ishland.c2me.opts.dfc.common.gen.opencl.OpenCLCGenContext";
    private static final String OPENCL_VALUES_F64_CLASS =
            "com.ishland.c2me.opts.dfc.common.gen.meta.ValuesMethodDefF64";

    private static final int MAX_SPECIALIZED_FUNCTIONS_PER_CONTEXT = 4096;
    private static final int MAX_SPECIALIZED_SOURCE_CHARS_PER_CONTEXT = 512 * 1024;
    private static final AtomicBoolean EMITTER_INVOKED = new AtomicBoolean(false);
    private static final AtomicLong SPECIALIZED_FUNCTION_IDS = new AtomicLong();
    private static final Map<Object, HelperRegistry> HELPER_REGISTRIES = new WeakHashMap<>();
    private static volatile String helperSource;

    private OpenCLFastNoiseCompat() {
    }

    /**
     * Directly handles Lithostitched's custom AST node before C2ME asks its exact-match
     * CodeGenRegistry for an emitter. Returning null means the node is not ours and
     * normal C2ME dispatch must continue unchanged.
     */
    public static String tryEmitDirect(Object node, Object context, String storeTo) throws Throwable {
        if (node == null || !NODE_CLASS.equals(node.getClass().getName())) {
            return null;
        }

        ClassLoader nodeLoader = node.getClass().getClassLoader();
        if (EMITTER_INVOKED.compareAndSet(false, true)) {
            System.getLogger(OpenCLFastNoiseCompat.class.getName()).log(
                    System.Logger.Level.INFO,
                    "[MSpellCompat] Direct Lithostitched FastNoise OpenCL dispatch invoked; nodeLoader="
                            + describeLoader(nodeLoader)
                            + ", contextLoader=" + describeLoader(context.getClass().getClassLoader())
            );
        }
        return emit(node, context, storeTo, nodeLoader);
    }

    private static String emit(Object node, Object context, String storeTo, ClassLoader c2meLoader)
            throws Throwable {
        Object state = readField(node, "state");
        int noiseType = readInt(state, "noise_type");

        // Do not silently substitute another algorithm for an unsupported noise type.
        if (noiseType < 0 || noiseType > 5) {
            throw new UnsupportedOperationException(
                    "MSpellCompat OpenCL FastNoise bridge supports OpenSimplex2/OpenSimplex2S/Cellular/Perlin/ValueCubic/Value only; noise_type="
                            + noiseType
            );
        }

        int cellularDistanceFunction = noiseType == 2
                ? readIntAny(state, "cellular_distance_func", "cellular_distance_function",
                        "cellularDistanceFunction", "distance_function", "distanceFunction")
                : 1;
        int cellularReturnType = noiseType == 2
                ? readIntAny(state, "cellular_return_type", "cellularReturnType", "return_type", "returnType")
                : 1;
        float cellularJitterMod = noiseType == 2
                ? readFloatAny(state, "cellular_jitter_mod", "cellular_jitter_modifier", "cellularJitterModifier",
                        "cellular_jitter", "cellularJitter", "jitter")
                : 1.0f;

        Class<?> astNodeClass = Class.forName(AST_NODE_CLASS, false, c2meLoader);
        Class<?> functionContextClass = Class.forName(OPENCL_FUNCTION_CONTEXT_CLASS, false, c2meLoader);
        Class<?> valuesF64Class = Class.forName(OPENCL_VALUES_F64_CLASS, false, c2meLoader);

        Object inputX = readField(node, "inputX");
        Object inputY = readField(node, "inputY");
        Object inputZ = readField(node, "inputZ");
        Object xDef = functionContextClass.getMethod("newVarF64", astNodeClass).invoke(context, inputX);
        Object yDef = functionContextClass.getMethod("newVarF64", astNodeClass).invoke(context, inputY);
        Object zDef = functionContextClass.getMethod("newVarF64", astNodeClass).invoke(context, inputZ);
        Method getDelegateVar = functionContextClass.getMethod("getDelegateVar", valuesF64Class);
        String x = (String) getDelegateVar.invoke(context, xDef);
        String y = (String) getDelegateVar.invoke(context, yDef);
        String z = (String) getDelegateVar.invoke(context, zDef);

        int fractalType = readInt(state, "fractal_type");
        int octaves = readInt(state, "octaves");
        float gain = readFloat(state, "gain");
        float fractalBounding = fractalType >= 1 && fractalType <= 3
                ? fractalBounding(gain, octaves)
                : 1.0f;

        FastNoiseSpec spec = new FastNoiseSpec(
                readInt(state, "seed"),
                readFloat(state, "frequency"),
                noiseType,
                readInt(state, "rotation_type_3d"),
                fractalType,
                octaves,
                fractalBounding,
                readFloat(state, "lacunarity"),
                gain,
                readFloat(state, "weighted_strength"),
                readFloat(state, "ping_pong_strength"),
                cellularDistanceFunction,
                cellularReturnType,
                cellularJitterMod
        );
        Object globalContext = functionContextClass.getMethod("getGlobalContext").invoke(context);
        String specializedFunction = getOrCreateSpecializedFunction(globalContext, spec, c2meLoader);
        if (specializedFunction == null) {
            return emitGenericCall(storeTo, x, y, z, spec);
        }
        return storeTo + " = (double)" + specializedFunction + "(" +
                x + ", " + y + ", " + z + ");\n";
    }

    private static String getOrCreateSpecializedFunction(
            Object globalContext, FastNoiseSpec spec, ClassLoader loader) throws Throwable {
        HelperRegistry registry;
        synchronized (HELPER_REGISTRIES) {
            registry = HELPER_REGISTRIES.get(globalContext);
            if (registry == null) {
                Class<?> globalContextClass = Class.forName(OPENCL_GLOBAL_CONTEXT_CLASS, false, loader);
                globalContextClass.getMethod("appendRaw", String.class)
                        .invoke(globalContext, getHelperSource(loader));
                registry = new HelperRegistry();
                HELPER_REGISTRIES.put(globalContext, registry);
            }
        }

        synchronized (registry) {
            String existing = registry.specializedFunctions.get(spec);
            if (existing != null) {
                return existing;
            }
            if (registry.specializedFunctions.size() >= MAX_SPECIALIZED_FUNCTIONS_PER_CONTEXT) {
                return null;
            }

            String functionName = "mspell_fnl_node_" + SPECIALIZED_FUNCTION_IDS.getAndIncrement();
            String functionSource = buildSpecializedFunction(functionName, spec);
            if (!isWithinSpecializationBudget(registry.specializedSourceChars, functionSource.length())) {
                return null;
            }

            Class<?> globalContextClass = Class.forName(OPENCL_GLOBAL_CONTEXT_CLASS, false, loader);
            globalContextClass.getMethod("appendRaw", String.class)
                    .invoke(globalContext, functionSource);
            registry.specializedFunctions.put(spec, functionName);
            registry.specializedSourceChars += functionSource.length();
            return functionName;
        }
    }

    private static String emitGenericCall(String storeTo, String x, String y, String z, FastNoiseSpec spec) {
        return storeTo + " = (double)mspell_fnl_noise3d(" + x + ", " + y + ", " + z + ", " +
                spec.seed + ", " + floatLiteral(spec.frequency) + ", " + spec.noiseType + ", " +
                spec.rotationType + ", " + spec.fractalType + ", " + spec.octaves + ", " +
                floatLiteral(spec.fractalBounding) + ", " + floatLiteral(spec.lacunarity) + ", " +
                floatLiteral(spec.gain) + ", " + floatLiteral(spec.weightedStrength) + ", " +
                floatLiteral(spec.pingPongStrength) + ", " + spec.cellularDistanceFunction + ", " +
                spec.cellularReturnType + ", " + floatLiteral(spec.cellularJitterModifier) + ");\n";
    }

    private static final int MAX_UNROLLED_OCTAVES = 8;

    static String buildSpecializedFunction(String functionName, FastNoiseSpec spec) {
        if (spec.fractalType >= 1 && spec.fractalType <= 3
                && spec.octaves > MAX_UNROLLED_OCTAVES) {
            return buildGenericSpecializedWrapper(functionName, spec);
        }

        StringBuilder source = new StringBuilder(1024);
        source.append("\nstatic inline float ").append(functionName)
                .append("(double x, double y, double z) {\n")
                .append("    int seed = ").append(spec.seed).append(";\n");

        boolean floatCoordinates = spec.noiseType >= 3;
        if (floatCoordinates) {
            source.append("    float xf = (float)x * ").append(floatLiteral(spec.frequency)).append(";\n")
                    .append("    float yf = (float)y * ").append(floatLiteral(spec.frequency)).append(";\n")
                    .append("    float zf = (float)z * ").append(floatLiteral(spec.frequency)).append(";\n");
            appendFloatCoordinateTransform(source, spec);
        } else {
            source.append("    x *= (double)").append(floatLiteral(spec.frequency)).append(";\n")
                    .append("    y *= (double)").append(floatLiteral(spec.frequency)).append(";\n")
                    .append("    z *= (double)").append(floatLiteral(spec.frequency)).append(";\n");
            appendDoubleCoordinateTransform(source, spec);
        }

        if (spec.fractalType < 1 || spec.fractalType > 3) {
            source.append("    return ").append(noiseCall("seed", spec, floatCoordinates)).append(";\n");
            return source.append("}\n").toString();
        }

        if (spec.octaves <= 0) {
            return source.append("    return 0.0f;\n}\n").toString();
        }

        source.append("    float amp = ").append(floatLiteral(spec.fractalBounding)).append(";\n")
                .append("    float sum = 0.0f;\n");

        for (int octave = 0; octave < spec.octaves; octave++) {
            source.append("    float noise").append(octave).append(" = ")
                    .append(noiseCall("seed", spec, floatCoordinates)).append(";\n");
            appendFractalAccumulation(source, spec, octave);
            if (floatCoordinates) {
                source.append("    xf *= ").append(floatLiteral(spec.lacunarity)).append(";\n")
                        .append("    yf *= ").append(floatLiteral(spec.lacunarity)).append(";\n")
                        .append("    zf *= ").append(floatLiteral(spec.lacunarity)).append(";\n");
            } else {
                source.append("    x *= (double)").append(floatLiteral(spec.lacunarity)).append(";\n")
                        .append("    y *= (double)").append(floatLiteral(spec.lacunarity)).append(";\n")
                        .append("    z *= (double)").append(floatLiteral(spec.lacunarity)).append(";\n");
            }
            source.append("    amp *= ").append(floatLiteral(spec.gain)).append(";\n")
                    .append("    seed = mspell_fnl_iadd(seed, 1);\n");
        }

        source.append("    return sum;\n}\n");
        return source.toString();
    }

    private static String buildGenericSpecializedWrapper(String functionName, FastNoiseSpec spec) {
        return "\nstatic inline float " + functionName + "(double x, double y, double z) {\n" +
                "    return mspell_fnl_noise3d(x, y, z, " + spec.seed + ", " +
                floatLiteral(spec.frequency) + ", " + spec.noiseType + ", " + spec.rotationType + ", " +
                spec.fractalType + ", " + spec.octaves + ", " +
                floatLiteral(spec.fractalBounding) + ", " + floatLiteral(spec.lacunarity) + ", " +
                floatLiteral(spec.gain) + ", " + floatLiteral(spec.weightedStrength) + ", " +
                floatLiteral(spec.pingPongStrength) + ", " + spec.cellularDistanceFunction + ", " +
                spec.cellularReturnType + ", " + floatLiteral(spec.cellularJitterModifier) + ");\n" +
                "}\n";
    }

    private static void appendDoubleCoordinateTransform(StringBuilder source, FastNoiseSpec spec) {
        if (spec.rotationType == 1) {
            source.append("    double xy = x + y;\n")
                    .append("    double s2 = xy * -0.211324865405187;\n")
                    .append("    z *= 0.577350269189626;\n")
                    .append("    x += s2 - z;\n")
                    .append("    y = y + s2 - z;\n")
                    .append("    z += xy * 0.577350269189626;\n");
        } else if (spec.rotationType == 2) {
            source.append("    double xz = x + z;\n")
                    .append("    double s2 = xz * -0.211324865405187;\n")
                    .append("    y *= 0.577350269189626;\n")
                    .append("    x += s2 - y;\n")
                    .append("    z += s2 - y;\n")
                    .append("    y += xz * 0.577350269189626;\n");
        } else if (spec.noiseType == 0 || spec.noiseType == 1) {
            source.append("    double r = (x + y + z) * (2.0 / 3.0);\n")
                    .append("    x = r - x;\n")
                    .append("    y = r - y;\n")
                    .append("    z = r - z;\n");
        }
    }

    private static void appendFloatCoordinateTransform(StringBuilder source, FastNoiseSpec spec) {
        if (spec.rotationType == 1) {
            source.append("    float xy = xf + yf;\n")
                    .append("    float s2 = xy * -0.211324865405187f;\n")
                    .append("    zf *= 0.577350269189626f;\n")
                    .append("    xf += s2 - zf;\n")
                    .append("    yf = yf + s2 - zf;\n")
                    .append("    zf += xy * 0.577350269189626f;\n");
        } else if (spec.rotationType == 2) {
            source.append("    float xz = xf + zf;\n")
                    .append("    float s2 = xz * -0.211324865405187f;\n")
                    .append("    yf *= 0.577350269189626f;\n")
                    .append("    xf += s2 - yf;\n")
                    .append("    zf += s2 - yf;\n")
                    .append("    yf += xz * 0.577350269189626f;\n");
        }
    }

    private static String noiseCall(String seed, FastNoiseSpec spec, boolean floatCoordinates) {
        String x = floatCoordinates ? "(double)xf" : "x";
        String y = floatCoordinates ? "(double)yf" : "y";
        String z = floatCoordinates ? "(double)zf" : "z";
        return switch (spec.noiseType) {
            case 0 -> "mspell_fnl_open_simplex2(" + seed + ", " + x + ", " + y + ", " + z + ")";
            case 1 -> "mspell_fnl_open_simplex2s(" + seed + ", " + x + ", " + y + ", " + z + ")";
            case 2 -> "mspell_fnl_cellular3d(" + seed + ", " + x + ", " + y + ", " + z + ", "
                    + spec.cellularDistanceFunction + ", " + spec.cellularReturnType + ", "
                    + floatLiteral(spec.cellularJitterModifier) + ")";
            case 3 -> "mspell_fnl_perlin3d(" + seed + ", xf, yf, zf)";
            case 4 -> "mspell_fnl_value_cubic3d(" + seed + ", xf, yf, zf)";
            case 5 -> "mspell_fnl_value3d(" + seed + ", xf, yf, zf)";
            default -> throw new IllegalArgumentException("Unsupported FastNoiseLite noise type: " + spec.noiseType);
        };
    }

    private static void appendFractalAccumulation(StringBuilder source, FastNoiseSpec spec, int octave) {
        String noise = "noise" + octave;
        switch (spec.fractalType) {
            case 1 -> source.append("    sum += ").append(noise).append(" * amp;\n")
                    .append("    amp *= 1.0f + ").append(floatLiteral(spec.weightedStrength))
                    .append(" * (((").append(noise).append(" + 1.0f) * 0.5f) - 1.0f);\n");
            case 2 -> source.append("    ").append(noise).append(" = fabs(").append(noise).append(");\n")
                    .append("    sum += (").append(noise).append(" * -2.0f + 1.0f) * amp;\n")
                    .append("    amp *= 1.0f - ").append(floatLiteral(spec.weightedStrength))
                    .append(" * ").append(noise).append(";\n");
            case 3 -> source.append("    ").append(noise).append(" = mspell_fnl_ping_pong((").append(noise)
                    .append(" + 1.0f) * ").append(floatLiteral(spec.pingPongStrength)).append(");\n")
                    .append("    sum += (").append(noise).append(" - 0.5f) * 2.0f * amp;\n")
                    .append("    amp *= 1.0f + ").append(floatLiteral(spec.weightedStrength))
                    .append(" * (").append(noise).append(" - 1.0f);\n");
            default -> throw new IllegalArgumentException("Unsupported FastNoiseLite fractal type: " + spec.fractalType);
        }
    }

    static boolean isWithinSpecializationBudget(int currentChars, int additionalChars) {
        return currentChars >= 0 && additionalChars >= 0
                && additionalChars <= MAX_SPECIALIZED_SOURCE_CHARS_PER_CONTEXT - currentChars;
    }

    private static final class HelperRegistry {
        private final Map<FastNoiseSpec, String> specializedFunctions = new HashMap<>();
        private int specializedSourceChars;
    }

    static record FastNoiseSpec(
            int seed,
            float frequency,
            int noiseType,
            int rotationType,
            int fractalType,
            int octaves,
            float fractalBounding,
            float lacunarity,
            float gain,
            float weightedStrength,
            float pingPongStrength,
            int cellularDistanceFunction,
            int cellularReturnType,
            float cellularJitterModifier) {
    }

    private static String getHelperSource(ClassLoader loader) throws IOException {
        String cached = helperSource;
        if (cached != null) {
            return cached;
        }
        synchronized (OpenCLFastNoiseCompat.class) {
            if (helperSource != null) {
                return helperSource;
            }
            try (InputStream input = OpenCLFastNoiseCompat.class.getClassLoader()
                    .getResourceAsStream("assets/mspellcompat/c2me/fastnoise_opencl.cl")) {
                if (input == null) {
                    throw new IOException("Missing assets/mspellcompat/c2me/fastnoise_opencl.cl");
                }
                helperSource = new String(input.readAllBytes(), StandardCharsets.UTF_8) + "\n";
                return helperSource;
            }
        }
    }

    private static Object readField(Object instance, String name) throws ReflectiveOperationException {
        Field field = instance.getClass().getField(name);
        return field.get(instance);
    }

    private static int readIntAny(Object state, String... names) throws ReflectiveOperationException {
        Object value = readMember(state, names);
        if (value instanceof Number number) {
            return number.intValue();
        }
        if (value instanceof Enum<?> enumValue) {
            return enumValue.ordinal();
        }
        if (value instanceof String stringValue) {
            String normalized = stringValue.replaceAll("([a-z])([A-Z])", "$1_$2")
                    .toLowerCase(java.util.Locale.ROOT).replace('-', '_').replace(' ', '_');
            String compact = normalized.replace("_", "");
            if (compact.contains("euclideansquared") || compact.contains("euclideansq")) return 1;
            if (compact.contains("manhattan")) return 2;
            if (compact.contains("hybrid")) return 3;
            if (compact.contains("euclidean")) return 0;
            if (compact.contains("cellvalue")) return 0;
            if (compact.equals("distance")) return 1;
            if (compact.contains("distance2add")) return 3;
            if (compact.contains("distance2sub")) return 4;
            if (compact.contains("distance2mul")) return 5;
            if (compact.contains("distance2div")) return 6;
            if (compact.contains("distance2")) return 2;
        }
        throw new IllegalArgumentException("Unsupported FastNoiseLite integer option type: "
                + value.getClass().getName() + " for " + String.join(",", names));
    }

    private static float readFloatAny(Object state, String... names) throws ReflectiveOperationException {
        Object value = readMember(state, names);
        if (value instanceof Number number) {
            return number.floatValue();
        }
        throw new IllegalArgumentException("Unsupported FastNoiseLite float option type: "
                + value.getClass().getName() + " for " + String.join(",", names));
    }

    private static Object readMember(Object instance, String... names) throws ReflectiveOperationException {
        NoSuchMethodException missingMethod = null;
        NoSuchFieldException missingField = null;
        for (String name : names) {
            try {
                return instance.getClass().getMethod(name).invoke(instance);
            } catch (NoSuchMethodException exception) {
                missingMethod = exception;
            }
            try {
                return instance.getClass().getField(name).get(instance);
            } catch (NoSuchFieldException exception) {
                missingField = exception;
            }
            try {
                java.lang.reflect.Field field = instance.getClass().getDeclaredField(name);
                field.setAccessible(true);
                return field.get(instance);
            } catch (NoSuchFieldException exception) {
                missingField = exception;
            }
        }
        NoSuchMethodException failure = new NoSuchMethodException(
                "No matching FastNoiseLite option on " + instance.getClass().getName()
                        + ": " + String.join(",", names));
        if (missingMethod != null) failure.addSuppressed(missingMethod);
        if (missingField != null) failure.addSuppressed(missingField);
        throw failure;
    }

    private static int readInt(Object state, String accessor) throws ReflectiveOperationException {
        return ((Number) state.getClass().getMethod(accessor).invoke(state)).intValue();
    }

    private static float readFloat(Object state, String accessor) throws ReflectiveOperationException {
        return ((Number) state.getClass().getMethod(accessor).invoke(state)).floatValue();
    }

    /** Mirrors FastNoiseLite's float arithmetic, evaluated once per emitted noise node. */
    private static float fractalBounding(float gain, int octaves) {
        float gainAbs = Math.abs(gain);
        float amp = gainAbs;
        float ampFractal = 1.0f;
        for (int i = 1; i < octaves; i++) {
            ampFractal += amp;
            amp *= gainAbs;
        }
        return 1.0f / ampFractal;
    }

    private static String describeLoader(ClassLoader loader) {
        if (loader == null) return "bootstrap";
        return loader.getClass().getName() + "@" + Integer.toHexString(System.identityHashCode(loader));
    }

    private static String floatLiteral(float value) {
        if (!Float.isFinite(value)) {
            throw new IllegalArgumentException("Non-finite FastNoiseLite configuration value: " + value);
        }
        return Float.toHexString(value) + "f";
    }
}
