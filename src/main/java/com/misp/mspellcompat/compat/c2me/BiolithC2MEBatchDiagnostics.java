package com.misp.mspellcompat.compat.c2me;

import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Collection;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;

/** Low-frequency diagnostics for the native C2ME biome batch path (no OpenCL queue is created here). */
public final class BiolithC2MEBatchDiagnostics {
    private static final System.Logger LOGGER = System.getLogger(BiolithC2MEBatchDiagnostics.class.getName());
    private static final LongAdder CONFIG_GUARD_BYPASSES = new LongAdder();
    private static final LongAdder SOURCE_CODEGENS = new LongAdder();
    private static final LongAdder SOURCE_GPU_ELIGIBLE = new LongAdder();
    private static final LongAdder SOURCE_CPU_GATED = new LongAdder();
    private static final LongAdder SOURCE_NOT_APPLICABLE = new LongAdder();
    private static final LongAdder BATCH_EXECUTIONS = new LongAdder();
    private static final LongAdder BATCH_COMPLETED = new LongAdder();
    private static final LongAdder BATCH_FAILED = new LongAdder();
    private static final LongAdder SAMPLED_MAPPED_BATCHES = new LongAdder();
    private static final LongAdder SAMPLED_CPU_FALLBACK_BATCHES = new LongAdder();
    private static final LongAdder SAMPLED_UNKNOWN_BATCHES = new LongAdder();
    private static final AtomicLong BATCH_SEQUENCE = new AtomicLong();
    private static final AtomicLong LAST_LIVE_LOG_NANOS = new AtomicLong(System.nanoTime());
    private static final AtomicBoolean REFLECTION_WARNING = new AtomicBoolean();
    private static final Set<String> LOGGED_SOURCE_DECISIONS = ConcurrentHashMap.newKeySet();

    private BiolithC2MEBatchDiagnostics() {}

    public static void recordConfigGuardBypass() {
        CONFIG_GUARD_BYPASSES.increment();
        LOGGER.log(System.Logger.Level.INFO,
                "[MSpellCompat] C2ME OpenCL Biolith guard bypass requested for the native batched path; "
                        + "each compiled MultiNoise source is checked independently before GPU biome output is used.");
    }

    public static void recordSourceDecision(Object source, BiolithC2MEBatchGate.Decision decision) {
        if (decision == null) return;
        if (!decision.applicable()) {
            SOURCE_NOT_APPLICABLE.increment();
            return;
        }
        SOURCE_CODEGENS.increment();
        if (decision.allowNativeBiomeKernel()) SOURCE_GPU_ELIGIBLE.increment();
        else SOURCE_CPU_GATED.increment();

        String identity = (source == null ? "null" : source.getClass().getName()) + "|"
                + decision.allowNativeBiomeKernel() + "|" + decision.reason() + "|"
                + decision.parameterEntries() + "|" + decision.sourceBiomeKeys() + "|" + decision.compiledBiomeKeys();
        if (LOGGED_SOURCE_DECISIONS.add(identity)) {
            LOGGER.log(decision.allowNativeBiomeKernel() ? System.Logger.Level.INFO : System.Logger.Level.WARNING,
                    "[MSpellCompat] C2ME native Biolith biome tree decision: "
                            + (decision.allowNativeBiomeKernel() ? "GPU_BATCH_ALLOWED" : "CPU_BIOLITH_FALLBACK")
                            + ", source=" + (source == null ? "null" : source.getClass().getName())
                            + ", parameterEntries=" + decision.parameterEntries()
                            + ", sourceBiomeKeys=" + decision.sourceBiomeKeys()
                            + ", compiledBiomeKeys=" + decision.compiledBiomeKeys()
                            + ", reason=" + decision.reason());
        }
    }

    /** Called at execute0 entry; this is a start counter, not proof of GPU completion. */
    public static void recordBatchExecution(Object context) {
        BATCH_EXECUTIONS.increment();
    }

    /** Called from the returned batch future without blocking C2ME's worker. */
    public static void recordBatchCompletion(Object context, Throwable failure) {
        if (failure == null) {
            BATCH_COMPLETED.increment();
            long sequence = BATCH_SEQUENCE.incrementAndGet();
            if ((sequence & 127L) == 0L) {
                sampleBiomeMapping(context);
            }
            maybeLogLiveSummary(sequence);
        } else {
            BATCH_FAILED.increment();
        }
    }

    private static void maybeLogLiveSummary(long sequence) {
        if ((sequence & 1023L) == 0L) {
            long now = System.nanoTime();
            long previous = LAST_LIVE_LOG_NANOS.get();
            if (now - previous >= 30_000_000_000L && LAST_LIVE_LOG_NANOS.compareAndSet(previous, now)) {
                LOGGER.log(System.Logger.Level.INFO, statusSummary("live-sampled"));
            }
        }
    }

    private static void sampleBiomeMapping(Object context) {
        try {
            Object generated = readFieldByName(context, "generatedCLSource");
            if (generated == null) {
                SAMPLED_UNKNOWN_BATCHES.increment();
                warnReflectionOnce("Could not sample C2ME batch: generatedCLSource field was not found", null);
                return;
            }
            Method getter = findNoArgMethod(generated.getClass(), "getBiomeMappings");
            if (getter == null) {
                SAMPLED_UNKNOWN_BATCHES.increment();
                warnReflectionOnce("Could not sample C2ME batch: getBiomeMappings() was not found", null);
                return;
            }
            getter.setAccessible(true);
            Object mappings = getter.invoke(generated);
            if (hasNonEmptyMappings(mappings)) {
                SAMPLED_MAPPED_BATCHES.increment();
            } else {
                // C2ME's own documented branch for a null mapping invokes the original CPU biome source,
                // while noise/terrain acceleration remains in the same batched OpenCL context.
                SAMPLED_CPU_FALLBACK_BATCHES.increment();
            }
        } catch (Throwable failure) {
            SAMPLED_UNKNOWN_BATCHES.increment();
            warnReflectionOnce("Could not inspect C2ME's generated biome mapping for diagnostics", failure);
        }
    }

    /** C2ME 0.4.0-alpha.0.124 exposes GeneratedCLSource.getBiomeMappings() as an array. */
    static boolean hasNonEmptyMappings(Object mappings) {
        if (mappings instanceof Collection<?> collection) return !collection.isEmpty();
        return mappings != null && mappings.getClass().isArray() && Array.getLength(mappings) > 0;
    }

    private static Object readFieldByName(Object instance, String name) throws ReflectiveOperationException {
        for (Class<?> type = instance.getClass(); type != null; type = type.getSuperclass()) {
            try {
                Field field = type.getDeclaredField(name);
                field.setAccessible(true);
                return field.get(instance);
            } catch (NoSuchFieldException ignored) {
                // Continue through the context hierarchy.
            }
        }
        return null;
    }

    private static Method findNoArgMethod(Class<?> type, String name) {
        for (Class<?> current = type; current != null; current = current.getSuperclass()) {
            try {
                return current.getDeclaredMethod(name);
            } catch (NoSuchMethodException ignored) {
                // Continue through the generated source hierarchy.
            }
        }
        return null;
    }

    private static void warnReflectionOnce(String message, Throwable failure) {
        if (!REFLECTION_WARNING.compareAndSet(false, true)) return;
        if (failure == null) LOGGER.log(System.Logger.Level.WARNING, "[MSpellCompat] " + message);
        else LOGGER.log(System.Logger.Level.WARNING, "[MSpellCompat] " + message, failure);
    }

    public static String statusSummary(String reason) {
        return "[MSpellCompat] C2ME Biolith native batch summary (" + reason + "): "
                + "configGuardBypasses=" + CONFIG_GUARD_BYPASSES.sum()
                + ", sourceCodegens=" + SOURCE_CODEGENS.sum()
                + ", sourceGpuEligible=" + SOURCE_GPU_ELIGIBLE.sum()
                + ", sourceCpuGated=" + SOURCE_CPU_GATED.sum()
                + ", sourceNotApplicable=" + SOURCE_NOT_APPLICABLE.sum()
                + ", c2meBatchExecutionsStarted=" + BATCH_EXECUTIONS.sum()
                + ", c2meBatchExecutionsCompleted=" + BATCH_COMPLETED.sum()
                + ", c2meBatchExecutionsFailed=" + BATCH_FAILED.sum()
                + ", sampledMappedBatches=" + SAMPLED_MAPPED_BATCHES.sum()
                + ", sampledCpuFallbackBatches=" + SAMPLED_CPU_FALLBACK_BATCHES.sum()
                + ", sampledUnknownBatches=" + SAMPLED_UNKNOWN_BATCHES.sum();
    }

    public static void onServerStopped(ServerStoppedEvent ignoredEvent) {
        if (Boolean.getBoolean("mspellcompat.experimental.biolithC2meBatch")
                || Boolean.getBoolean("mspellcompat.experimental.biolithGpuBiomeSelection")) {
            LOGGER.log(System.Logger.Level.INFO, statusSummary("server-stopped"));
        }
    }
}
