package com.misp.mspellcompat.compat.biolith;

import com.terraformersmc.biolith.api.biome.BiolithFittestNodes;
import net.minecraft.world.level.biome.Climate;

import java.util.Arrays;

public final class BiolithSearchResultCache {
    // Exact-key cache for repeated climate queries. The previous 64-slot direct-mapped
    // table suffered frequent collisions when several R-tree queries shared similar hashes.
    // Expanding to 256 only changes retention; equality checks and epoch invalidation are unchanged.
    private static final int CAPACITY = 256;
    private static final int MASK = CAPACITY - 1;
    private static final ThreadLocal<Cache> CACHES = ThreadLocal.withInitial(Cache::new);

    private BiolithSearchResultCache() {
    }

    public static BiolithFittestNodes<?> lookup(Object tree, Climate.TargetPoint point, Object metric) {
        long temperature = point.temperature();
        long humidity = point.humidity();
        long continentalness = point.continentalness();
        long erosion = point.erosion();
        long depth = point.depth();
        long weirdness = point.weirdness();

        Cache cache = CACHES.get();
        cache.prepare(BiolithSearchCacheLifecycle.currentEpoch());
        int slot = slot(tree, metric, temperature, humidity, continentalness,
                erosion, depth, weirdness);
        return cache.get(slot, tree, metric, temperature, humidity,
                continentalness, erosion, depth, weirdness, BiolithSearchDiagnostics.isEnabled());
    }

    public static void store(Object tree, Climate.TargetPoint point, Object metric,
                             BiolithFittestNodes<?> result) {
        if (result == null) {
            return;
        }

        Cache cache = CACHES.get();
        long currentEpoch = BiolithSearchCacheLifecycle.currentEpoch();
        if (cache.epoch != currentEpoch) {
            return;
        }

        long temperature = point.temperature();
        long humidity = point.humidity();
        long continentalness = point.continentalness();
        long erosion = point.erosion();
        long depth = point.depth();
        long weirdness = point.weirdness();
        int slot = slot(tree, metric, temperature, humidity, continentalness,
                erosion, depth, weirdness);
        boolean collectMetrics = BiolithSearchDiagnostics.isEnabled();
        boolean slotReplacement = cache.put(slot, tree, metric, temperature, humidity, continentalness,
                erosion, depth, weirdness, result, collectMetrics);
        if (collectMetrics) {
            BiolithSearchDiagnostics.recordCacheStore(slotReplacement);
        }
    }

    private static int slot(Object tree, Object metric, long a, long b, long c,
                            long d, long e, long f) {
        int hash = System.identityHashCode(tree);
        hash = 31 * hash + System.identityHashCode(metric);
        hash = 31 * hash + Long.hashCode(a);
        hash = 31 * hash + Long.hashCode(b);
        hash = 31 * hash + Long.hashCode(c);
        hash = 31 * hash + Long.hashCode(d);
        hash = 31 * hash + Long.hashCode(e);
        hash = 31 * hash + Long.hashCode(f);
        return hash & MASK;
    }

    private static final class Cache {
        private final Object[] trees = new Object[CAPACITY];
        private final Object[] metrics = new Object[CAPACITY];
        private final BiolithFittestNodes<?>[] results = new BiolithFittestNodes<?>[CAPACITY];
        private final long[] coordinates = new long[CAPACITY * 6];
        private long epoch = Long.MIN_VALUE;

        private void prepare(long currentEpoch) {
            if (epoch == currentEpoch) {
                return;
            }
            Arrays.fill(trees, null);
            Arrays.fill(metrics, null);
            Arrays.fill(results, null);
            epoch = currentEpoch;
        }

        private BiolithFittestNodes<?> get(int slot, Object tree, Object metric,
                                           long a, long b, long c, long d, long e, long f,
                                           boolean collectMetrics) {
            boolean occupied = trees[slot] != null;
            if (trees[slot] != tree || metrics[slot] != metric) {
                if (collectMetrics) {
                    BiolithSearchDiagnostics.recordCacheLookup(false, occupied);
                }
                return null;
            }
            int offset = slot * 6;
            if (coordinates[offset] != a
                    || coordinates[offset + 1] != b
                    || coordinates[offset + 2] != c
                    || coordinates[offset + 3] != d
                    || coordinates[offset + 4] != e
                    || coordinates[offset + 5] != f) {
                if (collectMetrics) {
                    BiolithSearchDiagnostics.recordCacheLookup(false, occupied);
                }
                return null;
            }
            BiolithFittestNodes<?> result = results[slot];
            if (collectMetrics) {
                BiolithSearchDiagnostics.recordCacheLookup(result != null, false);
            }
            return result;
        }

        private boolean put(int slot, Object tree, Object metric,
                         long a, long b, long c, long d, long e, long f,
                         BiolithFittestNodes<?> result, boolean collectMetrics) {
            boolean slotReplacement = collectMetrics && trees[slot] != null
                    && !matches(slot, tree, metric, a, b, c, d, e, f);
            trees[slot] = tree;
            metrics[slot] = metric;
            int offset = slot * 6;
            coordinates[offset] = a;
            coordinates[offset + 1] = b;
            coordinates[offset + 2] = c;
            coordinates[offset + 3] = d;
            coordinates[offset + 4] = e;
            coordinates[offset + 5] = f;
            results[slot] = result;
            return slotReplacement;
        }

        private boolean matches(int slot, Object tree, Object metric,
                                long a, long b, long c, long d, long e, long f) {
            if (trees[slot] != tree || metrics[slot] != metric) {
                return false;
            }
            int offset = slot * 6;
            return coordinates[offset] == a
                    && coordinates[offset + 1] == b
                    && coordinates[offset + 2] == c
                    && coordinates[offset + 3] == d
                    && coordinates[offset + 4] == e
                    && coordinates[offset + 5] == f;
        }
    }
}
