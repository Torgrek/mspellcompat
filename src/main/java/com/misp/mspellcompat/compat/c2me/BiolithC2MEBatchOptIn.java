package com.misp.mspellcompat.compat.c2me;

import net.neoforged.fml.loading.LoadingModList;

/**
 * Opt-in policy for the native C2ME Biolith batch path.
 *
 * The old biolithGpuBiomeSelection property is accepted as a migration alias only for the
 * exact tested Biolith/C2ME pair. On that pair, the native batched path replaces the old
 * per-query MSpellCompat OpenCL adapter so they cannot compete for GPU/CPU scheduling.
 * Unknown versions or unavailable mod-list state fail closed.
 */
public final class BiolithC2MEBatchOptIn {
    private static final String NATIVE_PROPERTY = "mspellcompat.experimental.biolithC2meBatch";
    private static final String LEGACY_PROPERTY = "mspellcompat.experimental.biolithGpuBiomeSelection";
    private static final String BIOLITH_VERSION = "3.0.14";
    private static final String C2ME_VERSION_PREFIX = "0.4.0-alpha.0.124";

    private BiolithC2MEBatchOptIn() {}

    /** True when a property requests the native path and the pinned mod pair is available. */
    public static boolean isEnabledForPinnedPair() {
        if (!Boolean.getBoolean(NATIVE_PROPERTY) && !Boolean.getBoolean(LEGACY_PROPERTY)) {
            return false;
        }
        try {
            return BIOLITH_VERSION.equals(findModVersion("biolith"))
                    && hasVersionPrefix("c2me_opts_accel_opencl", C2ME_VERSION_PREFIX);
        } catch (Throwable ignored) {
            // Fail closed during early loading if mod metadata cannot be inspected safely.
            return false;
        }
    }

    /** True when the previous property is being used as an alias instead of the native flag. */
    public static boolean isLegacyAliasActive() {
        return !Boolean.getBoolean(NATIVE_PROPERTY)
                && Boolean.getBoolean(LEGACY_PROPERTY)
                && isEnabledForPinnedPair();
    }

    private static String findModVersion(String modId) {
        var modFile = LoadingModList.get().getModFileById(modId);
        if (modFile == null) return null;
        return modFile.getMods().stream()
                .filter(mod -> modId.equals(mod.getModId()))
                .map(mod -> mod.getVersion().toString())
                .findFirst()
                .orElse(null);
    }

    private static boolean hasVersionPrefix(String modId, String expectedPrefix) {
        String version = findModVersion(modId);
        if (version == null) return false;
        String normalized = version.trim();
        return normalized.equals(expectedPrefix)
                || normalized.startsWith(expectedPrefix + "+")
                || normalized.startsWith(expectedPrefix + "-");
    }
}
