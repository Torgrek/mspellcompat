import com.misp.mspellcompat.compat.biolith.BiolithSearchCacheLifecycle;
import com.misp.mspellcompat.compat.biolith.BiolithSearchDiagnostics;
import com.misp.mspellcompat.compat.biolith.BiolithSearchResultCache;
import com.terraformersmc.biolith.api.biome.BiolithFittestNodes;
import net.minecraft.world.level.biome.Climate;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

public final class BiolithSearchResultCacheTest {
    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    private static int hashSlot(Object tree, Object metric, Climate.TargetPoint point, int mask) {
        int hash = System.identityHashCode(tree);
        hash = 31 * hash + System.identityHashCode(metric);
        hash = 31 * hash + Long.hashCode(point.temperature());
        hash = 31 * hash + Long.hashCode(point.humidity());
        hash = 31 * hash + Long.hashCode(point.continentalness());
        hash = 31 * hash + Long.hashCode(point.erosion());
        hash = 31 * hash + Long.hashCode(point.depth());
        hash = 31 * hash + Long.hashCode(point.weirdness());
        return hash & mask;
    }

    public static void main(String[] args) throws Exception {
        BiolithSearchDiagnostics.configure(true);
        Object diagnosticTree = new Object();
        Object diagnosticMetric = new Object();
        Climate.TargetPoint diagnosticPoint = new Climate.TargetPoint(11, 12, 13, 14, 15, 16);
        BiolithSearchResultCache.lookup(diagnosticTree, diagnosticPoint, diagnosticMetric);
        BiolithSearchResultCache.store(diagnosticTree, diagnosticPoint, diagnosticMetric,
                new BiolithFittestNodes<>());
        BiolithSearchResultCache.lookup(diagnosticTree, diagnosticPoint, diagnosticMetric);
        String metrics = BiolithSearchDiagnostics.drainSummary();
        check(metrics != null && metrics.contains("cacheLookups=2"), "diagnostics must count cache lookups");
        check(metrics.contains("cacheHits=1") && metrics.contains("cacheMisses=1"),
                "diagnostics must distinguish cache hits and misses");
        check(metrics.contains("cacheStores=1"), "diagnostics must count cache stores");
        BiolithSearchDiagnostics.configure(false);
        Object tree = new Object();
        Object metric = new Object();
        Climate.TargetPoint point = new Climate.TargetPoint(1,2,3,4,5,6);
        BiolithFittestNodes<?> result = new BiolithFittestNodes<>();
        check(BiolithSearchResultCache.lookup(tree, point, metric) == null, "initial lookup must miss");
        BiolithSearchResultCache.store(tree, point, metric, result);
        check(BiolithSearchResultCache.lookup(tree, point, metric) == result, "identical key must hit");
        check(BiolithSearchResultCache.lookup(tree, new Climate.TargetPoint(1,2,3,4,5,7), metric) == null,
                "sixth climate coordinate must be part of key");
        check(BiolithSearchResultCache.lookup(new Object(), point, metric) == null, "tree identity must be part of key");
        check(BiolithSearchResultCache.lookup(tree, point, new Object()) == null, "metric identity must be part of key");

        // Find two exact target points colliding in the old 64-slot table but not in the
        // current 256-slot table. Both must remain cached after insertion.
        Map<Integer, Climate.TargetPoint> oldSlotCandidates = new HashMap<>();
        Climate.TargetPoint collisionA = null;
        Climate.TargetPoint collisionB = null;
        for (long i = 0; i < 10_000 && collisionA == null; i++) {
            Climate.TargetPoint candidate = new Climate.TargetPoint(
                    i * 17 + 3, i * 31 + 5, i * 47 + 7,
                    i * 61 + 11, i * 73 + 13, i * 89 + 17);
            int oldSlot = hashSlot(tree, metric, candidate, 63);
            Climate.TargetPoint previous = oldSlotCandidates.putIfAbsent(oldSlot, candidate);
            if (previous != null
                    && hashSlot(tree, metric, previous, 255) != hashSlot(tree, metric, candidate, 255)) {
                collisionA = previous;
                collisionB = candidate;
            }
        }
        check(collisionA != null && collisionB != null, "test must discover a differentiating collision pair");
        BiolithFittestNodes<?> resultA = new BiolithFittestNodes<>();
        BiolithFittestNodes<?> resultB = new BiolithFittestNodes<>();
        BiolithSearchResultCache.store(tree, collisionA, metric, resultA);
        BiolithSearchResultCache.store(tree, collisionB, metric, resultB);
        check(BiolithSearchResultCache.lookup(tree, collisionA, metric) == resultA,
                "first colliding climate query must remain cached");
        check(BiolithSearchResultCache.lookup(tree, collisionB, metric) == resultB,
                "second colliding climate query must remain cached");

        AtomicReference<Throwable> threadFailure = new AtomicReference<>();
        Thread other = new Thread(() -> {
            try {
                check(BiolithSearchResultCache.lookup(tree, point, metric) == null,
                        "cache must be thread-local");
            } catch (Throwable failure) {
                threadFailure.set(failure);
            }
        });
        other.start(); other.join();
        if (threadFailure.get() != null) {
            throw new AssertionError("thread isolation check failed", threadFailure.get());
        }
        BiolithSearchCacheLifecycle.onServerStopped(null);
        check(BiolithSearchResultCache.lookup(tree, point, metric) == null,
                "server-stop epoch must invalidate cache");
        System.out.println("BiolithSearchResultCacheTest: all checks passed");
    }
}
