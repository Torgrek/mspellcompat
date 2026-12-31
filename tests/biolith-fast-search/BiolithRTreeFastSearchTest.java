import com.misp.mspellcompat.compat.biolith.BiolithRTreeFastSearch;
import com.misp.mspellcompat.compat.biolith.BiolithSearchDiagnostics;
import com.misp.mspellcompat.compat.biolith.BiolithTargetPointArrayCache;
import com.terraformersmc.biolith.api.biome.BiolithFittestNodes;
import com.terraformersmc.biolith.impl.compat.VanillaCompat;
import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Climate;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

public final class BiolithRTreeFastSearchTest {
    private static final int DIMENSIONS = 7;

    private BiolithRTreeFastSearchTest() {
    }

    public static void main(String[] args) throws Throwable {
        BiolithSearchDiagnostics.configure(true);
        Random random = new Random(0xB10_117L);
        List<Climate.RTree.Leaf<Holder<String>>> leaves = new ArrayList<>();
        Object[] biomeKeys = {"biome:a", "biome:b", "biome:c", "biome:d", "biome:e"};

        for (int i = 0; i < 180; i++) {
            long[] point = new long[DIMENSIONS];
            for (int dimension = 0; dimension < DIMENSIONS; dimension++) {
                point[dimension] = random.nextInt(20_001) - 10_000;
            }
            Object key = biomeKeys[i % biomeKeys.length];
            Holder<String> holder = new Holder.Reference<>(key, "biome-value-" + i);
            leaves.add(new Climate.RTree.Leaf<>(point, holder));
        }

        Climate.RTree<Holder<String>> tree = new Climate.RTree<>(buildTree(leaves));
        BiolithRTreeFastSearch.SearchState state = BiolithRTreeFastSearch.newState();

        for (int iteration = 0; iteration < 1_000; iteration++) {
            Climate.TargetPoint point = new Climate.TargetPoint(
                    random.nextInt(20_001) - 10_000,
                    random.nextInt(20_001) - 10_000,
                    random.nextInt(20_001) - 10_000,
                    random.nextInt(20_001) - 10_000,
                    random.nextInt(20_001) - 10_000,
                    random.nextInt(20_001) - 10_000);

            BiolithFittestNodes<?> expected = reference(tree, point);
            BiolithFittestNodes<?> actual = BiolithRTreeFastSearch.search(
                    tree, point, VanillaCompat.METRIC, state);
            check(actual != null, "fast search unexpectedly declined iteration " + iteration);
            check(actual.ultimate() == expected.ultimate(), "ultimate leaf differs at iteration " + iteration);
            check(actual.ultimateDistance() == expected.ultimateDistance(),
                    "ultimate distance differs at iteration " + iteration);
            check(actual.penultimate() == expected.penultimate(), "penultimate leaf differs at iteration " + iteration);
            check(actual.penultimateDistance() == expected.penultimateDistance(),
                    "penultimate distance differs at iteration " + iteration);
        }

        // Exercise the same direct GPU hook used by alpha13.28. This test substitutes a
        // deterministic host-side kernel implementation and verifies every returned nearest-two
        // result against the CPU reference before the Mixin would accept it.
        System.setProperty("mspellcompat.experimental.biolithGpuBiomeSelection", "true");
        System.setProperty("mspellcompat.experimental.biolithGpuDistanceVerify", "true");
        for (int iteration = 0; iteration < 300; iteration++) {
            Climate.TargetPoint point = new Climate.TargetPoint(
                    random.nextInt(20_001) - 10_000,
                    random.nextInt(20_001) - 10_000,
                    random.nextInt(20_001) - 10_000,
                    random.nextInt(20_001) - 10_000,
                    random.nextInt(20_001) - 10_000,
                    random.nextInt(20_001) - 10_000);
            BiolithFittestNodes<?> expected = reference(tree, point);
            BiolithFittestNodes<?> gpuCandidate = BiolithRTreeFastSearch.tryGpuSearch(
                    tree, point, VanillaCompat.METRIC, BiolithRTreeFastSearch.newState());
            check(gpuCandidate != null, "GPU query hook returned no candidate in deterministic parity test " + iteration);
            check(BiolithRTreeFastSearch.verifyGpuResultAgainstCpuReference(
                            tree, point, VanillaCompat.METRIC, gpuCandidate),
                    "GPU query did not pass CPU differential check at iteration " + iteration);
            BiolithRTreeFastSearch.recordGpuResultAccepted();
            check(gpuCandidate.ultimate() == expected.ultimate(), "GPU hook ultimate leaf differs at iteration " + iteration);
            check(gpuCandidate.ultimateDistance() == expected.ultimateDistance(), "GPU hook ultimate distance differs at iteration " + iteration);
            check(gpuCandidate.penultimate() == expected.penultimate(), "GPU hook second leaf differs at iteration " + iteration);
            check(gpuCandidate.penultimateDistance() == expected.penultimateDistance(), "GPU hook second distance differs at iteration " + iteration);
        }
        String gpuSummary = BiolithRTreeFastSearch.gpuRuntimeSummary();
        check(gpuSummary.contains("hookCalls=300") && gpuSummary.contains("gpuCandidateResults=300")
                        && gpuSummary.contains("gpuAcceptedResults=300") && gpuSummary.contains("parityChecks=300")
                        && gpuSummary.contains("parityFailures=0"),
                "GPU hook counters did not record successful verified results: " + gpuSummary);
        System.clearProperty("mspellcompat.experimental.biolithGpuBiomeSelection");
        System.clearProperty("mspellcompat.experimental.biolithGpuDistanceVerify");

        Climate.RTree.Leaf<Holder<String>> singleLeaf = leaves.get(0);
        Climate.RTree<Holder<String>> singleTree = new Climate.RTree<>(singleLeaf);
        BiolithFittestNodes<?> singleResult = BiolithRTreeFastSearch.search(
                singleTree,
                new Climate.TargetPoint(0, 0, 0, 0, 0, 0),
                VanillaCompat.METRIC,
                BiolithRTreeFastSearch.newState());
        check(singleResult != null && singleResult.ultimate() == singleLeaf,
                "single-leaf tree did not return its only biome");
        check(singleResult.penultimate() == null && singleResult.penultimateDistance() == Long.MAX_VALUE,
                "single-leaf result must not fabricate a second biome");

        Climate.DistanceMetric<Holder<String>> unsupportedMetric = (node, values) -> node.distance(values);
        BiolithFittestNodes<?> unsupported = BiolithRTreeFastSearch.search(
                tree, new Climate.TargetPoint(1, 2, 3, 4, 5, 6), unsupportedMetric,
                BiolithRTreeFastSearch.newState());
        check(unsupported == null, "unrecognized metric must fall back to Biolith's original search");

        long[] target = BiolithTargetPointArrayCache.toParameterArray(
                new Climate.TargetPoint(11, 22, 33, 44, 55, 66));
        check(target.length == DIMENSIONS && target[6] == 0L,
                "fast search must preserve the seven-dimensional target layout");
        String metrics = BiolithSearchDiagnostics.drainSummary();
        check(metrics != null && metrics.contains("fastSearchCalls=1002"),
                "diagnostics must count randomized, single-leaf and fallback calls");
        check(metrics.contains("fastSearchSuccesses=1001") && metrics.contains("fastSearchFallbacks=1"),
                "diagnostics must distinguish successful search and safe fallback");
        BiolithSearchDiagnostics.configure(false);
        System.out.println("BiolithRTreeFastSearchTest: randomized parity, top-two selection, single-leaf, safe fallback and optional diagnostics passed");
    }

    private static Climate.RTree.Node<Holder<String>> buildTree(
            List<Climate.RTree.Leaf<Holder<String>>> leaves) {
        List<Climate.RTree.Node<Holder<String>>> level = new ArrayList<>(leaves);
        while (level.size() > 1) {
            List<Climate.RTree.Node<Holder<String>>> next = new ArrayList<>();
            for (int start = 0; start < level.size(); start += 6) {
                int end = Math.min(start + 6, level.size());
                @SuppressWarnings("unchecked")
                Climate.RTree.Node<Holder<String>>[] children = level.subList(start, end)
                        .toArray(Climate.RTree.Node[]::new);
                next.add(new Climate.RTree.SubTree<>(children));
            }
            level = next;
        }
        return level.get(0);
    }

    private static BiolithFittestNodes<?> reference(
            Climate.RTree<Holder<String>> tree, Climate.TargetPoint point) throws Exception {
        var rootField = Climate.RTree.class.getDeclaredField("root");
        rootField.setAccessible(true);
        Climate.RTree.Node<?> root = (Climate.RTree.Node<?>) rootField.get(tree);
        long[] target = BiolithTargetPointArrayCache.toParameterArray(point).clone();
        ReferenceState state = new ReferenceState();
        visit(root, target, state);
        if (state.best == null) {
            throw new AssertionError("reference tree contained no leaves");
        }
        if (state.second == null) {
            return new BiolithFittestNodes<>(castLeaf(state.best), state.bestDistance);
        }
        return new BiolithFittestNodes<>(castLeaf(state.best), state.bestDistance,
                castLeaf(state.second), state.secondDistance);
    }

    private static void visit(Climate.RTree.Node<?> node, long[] target, ReferenceState state)
            throws Exception {
        if (node instanceof Climate.RTree.Leaf<?> leaf) {
            Object key = ((Holder<?>) leaf.value()).unwrapKey().orElseThrow();
            long distance = node.distance(target);
            if (state.bestDistance > distance) {
                if (!key.equals(state.bestKey)) {
                    state.second = state.best;
                    state.secondDistance = state.bestDistance;
                }
                state.best = leaf;
                state.bestKey = key;
                state.bestDistance = distance;
            } else if (!key.equals(state.bestKey) && state.secondDistance > distance) {
                state.second = leaf;
                state.secondDistance = distance;
            }
            return;
        }

        var childrenField = node.getClass().getDeclaredField("children");
        childrenField.setAccessible(true);
        Object[] children = (Object[]) childrenField.get(node);
        for (Object child : children) {
            visit((Climate.RTree.Node<?>) child, target, state);
        }
    }

    @SuppressWarnings("unchecked")
    private static Climate.RTree.Leaf<Holder<String>> castLeaf(Object value) {
        return (Climate.RTree.Leaf<Holder<String>>) value;
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    private static final class ReferenceState {
        private Object best;
        private Object second;
        private Object bestKey;
        private long bestDistance = Long.MAX_VALUE;
        private long secondDistance = Long.MAX_VALUE;
    }
}
