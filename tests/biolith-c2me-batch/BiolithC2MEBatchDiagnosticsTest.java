package com.misp.mspellcompat.compat.c2me;

import java.util.List;

public final class BiolithC2MEBatchDiagnosticsTest {
    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    public static void main(String[] args) {
        check(BiolithC2MEBatchDiagnostics.hasNonEmptyMappings(new Object[] {"biome-a"}),
                "C2ME GeneratedCLSource mapping arrays must be treated as mapped GPU batches");
        check(!BiolithC2MEBatchDiagnostics.hasNonEmptyMappings(new Object[0]),
                "empty mapping array must be treated as CPU fallback");
        check(BiolithC2MEBatchDiagnostics.hasNonEmptyMappings(List.of("biome-a")),
                "collection mapping representations remain supported");
        check(!BiolithC2MEBatchDiagnostics.hasNonEmptyMappings(List.of()),
                "empty collection mapping must be treated as CPU fallback");
        check(!BiolithC2MEBatchDiagnostics.hasNonEmptyMappings(null),
                "null mapping must be treated as CPU fallback");
        check(!BiolithC2MEBatchDiagnostics.hasNonEmptyMappings("unexpected"),
                "unknown mapping representation must not be reported as GPU-mapped");
        System.out.println("BiolithC2MEBatchDiagnosticsTest: GeneratedCLSource array mapping detection passed");
    }
}
