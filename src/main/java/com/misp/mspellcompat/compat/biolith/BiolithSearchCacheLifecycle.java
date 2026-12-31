package com.misp.mspellcompat.compat.biolith;

import com.mojang.logging.LogUtils;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import org.slf4j.Logger;

public final class BiolithSearchCacheLifecycle {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static volatile long epoch;

    private BiolithSearchCacheLifecycle() {}

    public static long currentEpoch() { return epoch; }

    public static void onServerStopped(ServerStoppedEvent event) {
        String summary = BiolithSearchDiagnostics.drainSummary();
        if (summary != null) LOGGER.info(summary);
        if (Boolean.getBoolean("mspellcompat.experimental.biolithGpuBiomeSelection")) {
            LOGGER.info("[MSpellCompat] Biolith default-algorithm GPU distance summary: queryAdapter="
                    + BiolithGpuDefaultDistanceAdapter.querySummary()
                    + " ; backend=" + BiolithGpuNodeDistanceOpenCL.statusSummary()
                    + " ; defaultDistanceContext=" + BiolithGpuDefaultDistanceContext.statusSummary()
                    + " ; snapshots=" + BiolithGpuDefaultDistanceAdapter.snapshotSummary()
                    + " ; cpuGpuParity=" + BiolithGpuDefaultDistanceAdapter.paritySummary()
                    + " ; sharedDispatch=" + BiolithGpuDispatch.statusSummary());
        }
        epoch++;
    }
}
