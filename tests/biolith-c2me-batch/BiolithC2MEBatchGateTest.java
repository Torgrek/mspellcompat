package com.misp.mspellcompat.compat.c2me;

import com.misp.mspellcompat.compat.biolith.BiolithGpuSafety;
import net.minecraft.core.Holder;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.biome.MultiNoiseBiomeSource;
import java.util.List;

public final class BiolithC2MEBatchGateTest {
    private static void check(boolean value, String message) { if (!value) throw new AssertionError(message); }
    private static Holder<Biome> h(String key) { return new Holder<>(new ResourceKey<>(key)); }
    private static void run() {
        var forest = h("minecraft:forest");
        var plains = h("minecraft:plains");
        var source = MultiNoiseBiomeSource.of(forest, plains, forest);

        BiolithGpuSafety.testReason = null;
        var safe = BiolithC2MEBatchGate.evaluate(source, List.of(forest, plains));
        check(safe.applicable(), "MultiNoise source must be assessed");
        check(safe.allowNativeBiomeKernel(), "matching finalized map should use C2ME's native batch kernel");
        check(safe.parameterEntries() == 3 && safe.sourceBiomeKeys() == 2 && safe.compiledBiomeKeys() == 2,
                "tree metadata should represent entries and unique mapped biome keys");

        var missing = BiolithC2MEBatchGate.evaluate(source, List.of(forest));
        check(!missing.allowNativeBiomeKernel() && missing.reason().contains("do not match"),
                "mapping-key mismatch must fail closed to CPU");

        var extra = BiolithC2MEBatchGate.evaluate(source, List.of(forest, plains, h("mod:unexpected")));
        check(!extra.allowNativeBiomeKernel() && extra.reason().contains("do not match"),
                "unexpected C2ME biome mapping must fail closed");

        BiolithGpuSafety.testReason = "active replacement request";
        var overlay = BiolithC2MEBatchGate.evaluate(source, List.of(forest, plains));
        check(!overlay.allowNativeBiomeKernel() && overlay.reason().contains("replacement"),
                "replacement/sub-biome overlay must use vanilla Biolith fallback");

        BiolithGpuSafety.testReason = null;
        var absentMappings = BiolithC2MEBatchGate.evaluate(source, null);
        check(!absentMappings.allowNativeBiomeKernel() && absentMappings.reason().contains("mapping collection"),
                "missing mapping list must fail closed");

        var nonMultiNoise = BiolithC2MEBatchGate.evaluate(new net.minecraft.world.level.biome.BiomeSource() {}, null);
        check(!nonMultiNoise.applicable(), "non-MultiNoise sources are left to C2ME's original route");
    }
    public static void main(String[] args) { run(); System.out.println("BiolithC2MEBatchGateTest: safe source allow-list and fail-closed CPU fallback passed"); }
}
