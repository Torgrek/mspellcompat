package com.misp.mspellcompat.compat.c2me;

import net.neoforged.fml.loading.LoadingModList;

public final class BiolithC2MEBatchOptInTest {
    public static void main(String[] args) {
        final String nativeFlag = "mspellcompat.experimental.biolithC2meBatch";
        final String legacyFlag = "mspellcompat.experimental.biolithGpuBiomeSelection";
        LoadingModList mods = LoadingModList.get();
        mods.clear();
        mods.put("biolith", "3.0.14");
        mods.put("c2me_opts_accel_opencl", "0.4.0-alpha.0.124+1.21.1");

        System.clearProperty(nativeFlag);
        System.clearProperty(legacyFlag);
        check(!BiolithC2MEBatchOptIn.isEnabledForPinnedPair(), "no flag must disable native batch");

        System.setProperty(legacyFlag, "true");
        check(BiolithC2MEBatchOptIn.isEnabledForPinnedPair(), "legacy flag must alias native batch on pinned pair");
        check(BiolithC2MEBatchOptIn.isLegacyAliasActive(), "legacy alias diagnostic must be true");

        System.setProperty(nativeFlag, "true");
        check(BiolithC2MEBatchOptIn.isEnabledForPinnedPair(), "explicit native flag must remain supported");
        check(!BiolithC2MEBatchOptIn.isLegacyAliasActive(), "explicit native flag must supersede alias diagnostic");

        System.clearProperty(nativeFlag);
        mods.put("c2me_opts_accel_opencl", "0.4.0-alpha.0.125+1.21.1");
        check(!BiolithC2MEBatchOptIn.isEnabledForPinnedPair(), "unknown C2ME version must fail closed");
        mods.put("c2me_opts_accel_opencl", "0.4.0-alpha.0.124+1.21.1");
        mods.put("biolith", "3.0.15");
        check(!BiolithC2MEBatchOptIn.isEnabledForPinnedPair(), "unknown Biolith version must fail closed");

        System.clearProperty(legacyFlag);
        System.out.println("BiolithC2MEBatchOptInTest: explicit flag, legacy alias, and pinned-version fail-closed checks passed");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
