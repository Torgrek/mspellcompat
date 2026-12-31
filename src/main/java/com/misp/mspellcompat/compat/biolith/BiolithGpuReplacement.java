package com.misp.mspellcompat.compat.biolith;

import com.misp.mspellcompat.compat.biolith.BiolithRTreeFastSearch.GpuSelectionContext;
import com.misp.mspellcompat.compat.biolith.BiolithRTreeFastSearch.GpuTreeSnapshot;
import com.terraformersmc.biolith.api.biome.BiolithFittestNodes;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Climate;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Serializes Biolith 3.0.14's finalized replacement/sub-biome rules for the independent
 * MSpellCompat OpenCL path. C2ME's native compatibility checks/configuration are not changed.
 * Any unsupported criterion, missing registry entry, stale snapshot, or failed GPU query returns
 * null so the original Biolith getReplacement implementation runs unchanged on the CPU.
 */
public final class BiolithGpuReplacement {
    private static final Map<Object, Snapshot> SNAPSHOTS = Collections.synchronizedMap(new WeakHashMap<>());
    private static final AtomicBoolean GPU_REPLACEMENT_REPORTED = new AtomicBoolean();
    private static final AtomicBoolean CPU_FALLBACK_REPORTED = new AtomicBoolean();

    private BiolithGpuReplacement() {}

    public static boolean isOptedIn() {
        return Boolean.getBoolean("mspellcompat.experimental.biolithGpuBiomeSelection");
    }

    /** Returns a biome holder only when the full query was evaluated by OpenCL. */
    public static Holder<Biome> trySelect(Object placement, int x, int y, int z,
                                          Climate.TargetPoint noisePoint, BiolithFittestNodes<?> fittestNodes) {
        if (!isOptedIn() || placement == null || noisePoint == null || fittestNodes == null) return null;
        try {
            GpuSelectionContext context = BiolithRTreeFastSearch.consumeGpuSelection(noisePoint, fittestNodes);
            if (context == null || context.bestLeafIndex < 0
                    || context.bestLeafIndex >= context.snapshot.leafNodes.length) return null;
            Snapshot snapshot = snapshotFor(placement, context.snapshot);
            if (snapshot == null) return null;

            int baseId = snapshot.idForKey(context.snapshot.biomeKeys[
                    context.snapshot.leafBiomeIds[context.bestLeafIndex]]);
            int secondId = context.secondLeafIndex < 0 || context.secondLeafIndex >= context.snapshot.leafNodes.length
                    ? -1 : snapshot.idForKey(context.snapshot.biomeKeys[
                    context.snapshot.leafBiomeIds[context.secondLeafIndex]]);
            if (baseId < 0 || (context.secondLeafIndex >= 0 && secondId < 0)) return null;

            long[] query = new long[BiolithGpuReplacementOpenCL.QUERY_STRIDE];
            query[0] = x;
            query[1] = y;
            query[2] = z;
            System.arraycopy(context.target, 0, query, 3, 7);
            query[10] = baseId;
            query[11] = secondId;
            query[12] = context.bestLeafIndex;
            query[13] = context.secondLeafIndex;
            query[14] = context.bestDistance;
            query[15] = context.secondDistance;
            query[16] = context.secondLeafIndex >= 0 ? 1 : 0;

            int selected = BiolithGpuReplacementOpenCL.select(snapshot, context.snapshot, query);
            if (selected < 0 || selected >= snapshot.holders.length) return null;
            if (GPU_REPLACEMENT_REPORTED.compareAndSet(false, true)) {
                System.getLogger(BiolithGpuReplacement.class.getName()).log(System.Logger.Level.INFO,
                        "[MSpellCompat] Full Biolith replacement/sub-biome selection is executing in OpenCL on "
                                + BiolithGpuReplacementOpenCL.deviceName() + "; automatic per-query CPU fallback remains enabled");
            }
            @SuppressWarnings("unchecked") Holder<Biome> holder = (Holder<Biome>) snapshot.holders[selected];
            return holder;
        } catch (Throwable failure) {
            if (CPU_FALLBACK_REPORTED.compareAndSet(false, true)) {
                System.getLogger(BiolithGpuReplacement.class.getName()).log(System.Logger.Level.WARNING,
                        "[MSpellCompat] Full Biolith GPU selection could not serialize/evaluate this placement; "
                                + "the original Biolith CPU implementation remains active", failure);
            }
            return null;
        }
    }

    private static Snapshot snapshotFor(Object placement, GpuTreeSnapshot tree) throws Throwable {
        synchronized (SNAPSHOTS) {
            Snapshot existing = SNAPSHOTS.get(placement);
            Object world = field(placement, "world");
            if (existing != null && existing.treeIdentity == tree && existing.world == world && !existing.closed) return existing;
            Snapshot rebuilt = Snapshot.build(placement, tree, world);
            if (rebuilt != null) SNAPSHOTS.put(placement, rebuilt);
            return rebuilt;
        }
    }

    static final class Snapshot {
        final Object treeIdentity;
        final Object world;
        final Holder<?>[] holders;
        final Map<Object, Integer> idsByKey;
        final long[] treeBounds;
        final int treeLeafCount;
        final int[] directOffsets, directDestinations;
        final double[] directEnds;
        final float[] directStarts, directFloatEnds;
        final int[] subOffsets, subDestinations, subProgramStarts, subProgramLengths;
        final int[] opcodes, opArgs, opAux;
        final float[] opMins, opMaxes;
        final int[] targetMatches;
        final long[] noiseLongs;
        final double[] noiseScales;
        final int biomeCount, targetCount, directCount, subRequestCount, opcodeCount;
        final int dimensionMode, worldBottom, worldTop, seaLevel;
        volatile boolean closed;

        private Snapshot(Object treeIdentity, Object world, Holder<?>[] holders, Map<Object, Integer> idsByKey,
                         long[] treeBounds, int treeLeafCount, int[] directOffsets, int[] directDestinations,
                         double[] directEnds, float[] directStarts, float[] directFloatEnds,
                         int[] subOffsets, int[] subDestinations, int[] subProgramStarts, int[] subProgramLengths,
                         int[] opcodes, int[] opArgs, int[] opAux, float[] opMins, float[] opMaxes,
                         int[] targetMatches, long[] noiseLongs, double[] noiseScales,
                         int dimensionMode, int worldBottom, int worldTop, int seaLevel) {
            this.treeIdentity = treeIdentity; this.world = world; this.holders = holders;
            this.idsByKey = Map.copyOf(idsByKey); this.treeBounds = treeBounds; this.treeLeafCount = treeLeafCount;
            this.directOffsets = directOffsets; this.directDestinations = directDestinations;
            this.directEnds = directEnds; this.directStarts = directStarts; this.directFloatEnds = directFloatEnds;
            this.subOffsets = subOffsets; this.subDestinations = subDestinations;
            this.subProgramStarts = subProgramStarts; this.subProgramLengths = subProgramLengths;
            this.opcodes = opcodes; this.opArgs = opArgs; this.opAux = opAux;
            this.opMins = opMins; this.opMaxes = opMaxes; this.targetMatches = targetMatches;
            this.noiseLongs = noiseLongs; this.noiseScales = noiseScales;
            this.biomeCount = holders.length; this.targetCount = targetMatches.length / Math.max(1, holders.length);
            this.directCount = directDestinations.length; this.subRequestCount = subDestinations.length;
            this.opcodeCount = opcodes.length; this.dimensionMode = dimensionMode;
            this.worldBottom = worldBottom; this.worldTop = worldTop; this.seaLevel = seaLevel;
        }

        int idForKey(Object key) { Integer id = idsByKey.get(key); return id == null ? -1 : id; }

        static Snapshot build(Object placement, GpuTreeSnapshot tree, Object worldObject) throws Throwable {
            if (!(worldObject instanceof ServerLevel world)) return null;
            String className = placement.getClass().getSimpleName();
            int mode = className.equals("OverworldBiomePlacement") ? 0
                    : className.equals("NetherBiomePlacement") ? 1
                    : className.equals("EndBiomePlacement") ? 2 : -1;
            if (mode < 0 || tree == null || tree.leafNodes.length == 0) return null;

            Object replacementNoise = field(placement, "replacementNoise");
            Object seedObject = invoke(replacementNoise, "getSeed");
            if (!(seedObject instanceof Number seedNumber)) return null;
            long seed = seedNumber.longValue();
            Object seedletObject = field(placement, "seedlets");
            if (!(seedletObject instanceof int[] seedlets) || seedlets.length != 8) return null;
            Object scaleObject = field(placement, "scale");
            if (!(scaleObject instanceof double[] scales) || scales.length < (mode == 1 ? 5 : 4)) return null;

            Object directObject = field(placement, "replacementRequests");
            Object subObject = field(placement, "subBiomeRequests");
            if (!(directObject instanceof Map<?, ?> directMap) || !(subObject instanceof Map<?, ?> subMap)) return null;

            Registry<Biome> registry = world.registryAccess().registryOrThrow(Registries.BIOME);
            Catalog catalog = new Catalog(registry, tree);
            // Every possible original R-tree biome must have a stable GPU ID, including biomes
            // that have no direct replacement or sub-biome request of their own.
            for (Object biomeKey : tree.biomeKeys) if (catalog.addKey(biomeKey, null) < 0) return null;
            List<DirectGroup> directGroups = new ArrayList<>();
            List<SubGroup> subGroups = new ArrayList<>();
            List<TargetSpec> targetSpecs = new ArrayList<>();
            Map<TargetSpec, Integer> targetIds = new HashMap<>();

            for (Map.Entry<?, ?> entry : directMap.entrySet()) {
                Object targetKey = entry.getKey();
                int targetId = catalog.addKey(targetKey, null);
                if (targetId < 0) return null;
                Object requestsObject = field(entry.getValue(), "requests");
                if (!(requestsObject instanceof List<?> requests)) return null;
                List<DirectRule> rules = new ArrayList<>();
                for (Object request : requests) {
                    Object destinationKey = invoke(request, "biome");
                    Object holderObject = invoke(request, "biomeEntry");
                    int destination = -1;
                    if (holderObject instanceof Holder<?> holder) {
                        destination = catalog.addHolder(holder);
                    } else if (!isVanillaPlaceholder(destinationKey)) {
                        return null;
                    }
                    Object startObject = invoke(request, "start");
                    Object endObject = invoke(request, "end");
                    if (!(startObject instanceof Number start) || !(endObject instanceof Number end)) return null;
                    Object range = invoke(request, "range");
                    Object rangeStart = invoke(range, "minInclusive");
                    Object rangeEnd = invoke(range, "maxInclusive");
                    if (!(rangeStart instanceof Number fs) || !(rangeEnd instanceof Number fe)) return null;
                    rules.add(new DirectRule(destination, end.doubleValue(), fs.floatValue(), fe.floatValue()));
                }
                directGroups.add(new DirectGroup(targetId, rules));
            }

            for (Map.Entry<?, ?> entry : subMap.entrySet()) {
                Object targetKey = entry.getKey();
                int targetId = catalog.addKey(targetKey, null);
                if (targetId < 0) return null;
                Object requestsObject = field(entry.getValue(), "requests");
                if (!(requestsObject instanceof List<?> requests)) return null;
                List<SubRule> rules = new ArrayList<>();
                for (Object request : requests) {
                    Object destinationKey = invoke(request, "biome");
                    Object holderObject = invoke(request, "biomeEntry");
                    if (!(holderObject instanceof Holder<?> holder)) return null;
                    int destination = catalog.addHolder(holder);
                    if (destination < 0) return null;
                    Object criterion = invoke(request, "criterion");
                    collectCriterion(criterion, catalog, targetSpecs, targetIds);
                    rules.add(new SubRule(destination, criterion));
                }
                subGroups.add(new SubGroup(targetId, rules));
            }

            // Add all target key holders collected recursively before assigning the final matrix dimensions.
            for (TargetSpec spec : targetSpecs) if (spec.key != null && !isVanillaPlaceholder(spec.key)) {
                if (catalog.addKey(spec.key, null) < 0) return null;
            }
            catalog.finish();
            int biomeCount = catalog.holders.size();

            int[] directOffsets = new int[biomeCount + 1];
            List<Integer> directDest = new ArrayList<>();
            List<Double> directEnd = new ArrayList<>();
            List<Float> directStart = new ArrayList<>(), directFloatEnd = new ArrayList<>();
            Map<Integer, List<DirectRule>> directById = new HashMap<>();
            for (DirectGroup group : directGroups) directById.put(group.targetId, group.rules);
            for (int id = 0; id < biomeCount; id++) {
                directOffsets[id] = directDest.size();
                for (DirectRule rule : directById.getOrDefault(id, List.of())) {
                    directDest.add(rule.destination); directEnd.add(rule.end);
                    directStart.add(rule.start); directFloatEnd.add(rule.floatEnd);
                }
            }
            directOffsets[biomeCount] = directDest.size();

            int[] subOffsets = new int[biomeCount + 1];
            List<Integer> subDest = new ArrayList<>(), programStarts = new ArrayList<>(), programLengths = new ArrayList<>();
            List<Integer> opcodes = new ArrayList<>(), opArgs = new ArrayList<>(), opAux = new ArrayList<>();
            List<Float> opMins = new ArrayList<>(), opMaxes = new ArrayList<>();
            Map<Integer, List<SubRule>> subById = new HashMap<>();
            for (SubGroup group : subGroups) subById.put(group.targetId, group.rules);
            CriterionCompiler compiler = new CriterionCompiler(catalog, targetIds, opcodes, opArgs, opAux, opMins, opMaxes);
            for (int id = 0; id < biomeCount; id++) {
                subOffsets[id] = subDest.size();
                for (SubRule rule : subById.getOrDefault(id, List.of())) {
                    int start = opcodes.size();
                    if (!compiler.compile(rule.criterion)) return null;
                    int length = opcodes.size() - start;
                    if (length <= 0 || length > 128) return null;
                    subDest.add(rule.destination); programStarts.add(start); programLengths.add(length);
                }
            }
            subOffsets[biomeCount] = subDest.size();

            int[] targetMatches = new int[targetSpecs.size() * biomeCount];
            for (int t = 0; t < targetSpecs.size(); t++) {
                TargetSpec spec = targetSpecs.get(t);
                for (int b = 0; b < biomeCount; b++) {
                    Holder<?> holder = catalog.holders.get(b);
                    boolean matches = spec.key != null && spec.key.equals(catalog.keys.get(b));
                    if (!matches && spec.tag != null) {
                        try { matches = holderIs(holder, spec.tag); }
                        catch (Throwable ignored) { return null; }
                    }
                    targetMatches[t * biomeCount + b] = matches ? 1 : 0;
                }
            }

            long[] noiseLongs = new long[13];
            noiseLongs[0] = seed;
            for (int i = 0; i < 8; i++) noiseLongs[i + 1] = seedlets[i];
            noiseLongs[9] = mode;
            noiseLongs[10] = world.getMinBuildHeight();
            noiseLongs[11] = world.getMaxBuildHeight();
            noiseLongs[12] = world.getSeaLevel();
            return new Snapshot(tree, world, catalog.holders.toArray(Holder[]::new), catalog.idsByKey,
                    tree.bounds, tree.leafNodes.length, directOffsets, toIntArray(directDest), toDoubleArray(directEnd),
                    toFloatArray(directStart), toFloatArray(directFloatEnd), subOffsets, toIntArray(subDest),
                    toIntArray(programStarts), toIntArray(programLengths), toIntArray(opcodes), toIntArray(opArgs),
                    toIntArray(opAux), toFloatArray(opMins), toFloatArray(opMaxes), targetMatches, noiseLongs,
                    Arrays.copyOf(scales, mode == 1 ? 5 : 4), mode, world.getMinBuildHeight(), world.getMaxBuildHeight(), world.getSeaLevel());
        }

        private static void collectCriterion(Object criterion, Catalog catalog, List<TargetSpec> specs,
                                             Map<TargetSpec, Integer> ids) throws Throwable {
            if (criterion == null) throw new IllegalArgumentException("Null Biolith criterion");
            String name = criterion.getClass().getSimpleName();
            switch (name) {
                case "OriginalCriterion", "NeighborCriterion", "AlternateCriterion" -> {
                    Object target = invoke(criterion, "biomeTarget");
                    TargetSpec spec = targetSpec(target);
                    if (!ids.containsKey(spec)) { ids.put(spec, specs.size()); specs.add(spec); }
                    if (spec.key != null && !isVanillaPlaceholder(spec.key)) catalog.addKey(spec.key, null);
                    if (name.equals("AlternateCriterion")) {
                        Object alternate = invoke(criterion, "alternate");
                        if (catalog.addKey(alternate, null) < 0) throw new IllegalArgumentException("Unresolved alternate biome " + alternate);
                    }
                }
                case "ValueCriterion", "DeviationCriterion", "RatioCriterion" -> { }
                case "AllOfCriterion", "AnyOfCriterion" -> {
                    Object children = invoke(criterion, "criteria");
                    if (!(children instanceof List<?> list)) throw new IllegalArgumentException("Invalid criteria list");
                    for (Object child : list) collectCriterion(child, catalog, specs, ids);
                }
                case "NotCriterion" -> collectCriterion(invoke(criterion, "criterion"), catalog, specs, ids);
                default -> throw new IllegalArgumentException("Unsupported Biolith criterion: " + criterion.getClass().getName());
            }
        }

        private static boolean holderIs(Holder<?> holder, Object tag) throws Throwable {
            for (Method method : holder.getClass().getMethods()) {
                if ((method.getName().equals("is") || method.getName().equals("isIn"))
                        && method.getParameterCount() == 1 && method.getParameterTypes()[0].isInstance(tag)) {
                    return Boolean.TRUE.equals(method.invoke(holder, tag));
                }
            }
            // Some holder implementations expose the method on a superclass/interface.
            Method method = findMethod(holder.getClass(), "is", tag.getClass());
            if (method == null) method = findMethod(holder.getClass(), "isIn", tag.getClass());
            if (method == null) throw new NoSuchMethodException("Holder tag matcher unavailable");
            method.setAccessible(true);
            return Boolean.TRUE.equals(method.invoke(holder, tag));
        }

        private static TargetSpec targetSpec(Object target) throws Throwable {
            Object key = invoke(target, "biome");
            Object tag = invoke(target, "tag");
            return new TargetSpec(key, tag);
        }
    }

    private static final class Catalog {
        final Registry<Biome> registry;
        final GpuTreeSnapshot tree;
        final LinkedHashMap<Object, Holder<?>> values = new LinkedHashMap<>();
        final List<Object> keys = new ArrayList<>();
        final List<Holder<?>> holders = new ArrayList<>();
        final Map<Object, Integer> idsByKey = new LinkedHashMap<>();
        boolean finished;
        Catalog(Registry<Biome> registry, GpuTreeSnapshot tree) { this.registry = registry; this.tree = tree; }
        int addHolder(Holder<?> holder) throws Throwable {
            Optional<?> key = (Optional<?>) invoke(holder, "unwrapKey");
            if (key.isEmpty()) return -1;
            return addKey(key.get(), holder);
        }
        int addKey(Object key, Holder<?> holder) throws Throwable {
            if (key == null || isVanillaPlaceholder(key)) return -1;
            Integer existing = idsByKey.get(key);
            if (existing != null) {
                if (holder != null && holders.get(existing) == null) holders.set(existing, holder);
                return existing;
            }
            if (finished) return -1;
            if (holder == null) {
                Optional<? extends Holder<Biome>> found = registry.getHolder(castKey(key));
                if (found.isEmpty()) return -1;
                holder = found.get();
            }
            int id = holders.size();
            idsByKey.put(key, id); keys.add(key); holders.add(holder); values.put(key, holder);
            return id;
        }
        @SuppressWarnings("unchecked") private static ResourceKey<Biome> castKey(Object key) { return (ResourceKey<Biome>) key; }
        void finish() { finished = true; }
    }

    private record DirectRule(int destination, double end, float start, float floatEnd) {}
    private record DirectGroup(int targetId, List<DirectRule> rules) {}
    private record SubRule(int destination, Object criterion) {}
    private record SubGroup(int targetId, List<SubRule> rules) {}
    private record TargetSpec(Object key, Object tag) {}

    private static final class CriterionCompiler {
        final Catalog catalog;
        final Map<TargetSpec, Integer> targetIds;
        final List<Integer> opcodes, args, aux;
        final List<Float> mins, maxes;
        CriterionCompiler(Catalog catalog, Map<TargetSpec, Integer> targetIds, List<Integer> opcodes,
                          List<Integer> args, List<Integer> aux, List<Float> mins, List<Float> maxes) {
            this.catalog = catalog; this.targetIds = targetIds; this.opcodes = opcodes;
            this.args = args; this.aux = aux; this.mins = mins; this.maxes = maxes;
        }
        boolean compile(Object criterion) throws Throwable {
            String name = criterion.getClass().getSimpleName();
            switch (name) {
                case "ValueCriterion", "DeviationCriterion" -> {
                    Object param = invoke(criterion, "parameter");
                    int ordinal = ((Enum<?>) param).ordinal();
                    if (ordinal < 0 || ordinal > 7
                            || (ordinal == 7 && name.equals("DeviationCriterion"))) return false;
                    int opcode = name.equals("ValueCriterion") ? BiolithGpuReplacementOpenCL.OP_VALUE : BiolithGpuReplacementOpenCL.OP_DEVIATION;
                    add(opcode, ordinal, 0, number(invoke(criterion, "min")).floatValue(), number(invoke(criterion, "max")).floatValue());
                    return true;
                }
                case "RatioCriterion" -> {
                    String target = ((Enum<?>) invoke(criterion, "target")).name();
                    int targetCode = target.equals("CENTER") ? 0 : target.equals("EDGE") ? 1 : -1;
                    if (targetCode < 0) return false;
                    add(BiolithGpuReplacementOpenCL.OP_RATIO, targetCode, 0,
                            number(invoke(criterion, "min")).floatValue(), number(invoke(criterion, "max")).floatValue());
                    return true;
                }
                case "OriginalCriterion", "NeighborCriterion" -> {
                    int target = targetIds.getOrDefault(Snapshot.targetSpec(invoke(criterion, "biomeTarget")), -1);
                    if (target < 0) return false;
                    add(name.equals("OriginalCriterion") ? BiolithGpuReplacementOpenCL.OP_ORIGINAL : BiolithGpuReplacementOpenCL.OP_NEIGHBOR,
                            target, 0, 0, 0);
                    return true;
                }
                case "AlternateCriterion" -> {
                    int target = targetIds.getOrDefault(Snapshot.targetSpec(invoke(criterion, "biomeTarget")), -1);
                    int alternate = catalog.idsByKey.getOrDefault(invoke(criterion, "alternate"), -1);
                    if (target < 0 || alternate < 0) return false;
                    add(BiolithGpuReplacementOpenCL.OP_ALTERNATE, target, alternate, 0, 0);
                    return true;
                }
                case "AllOfCriterion", "AnyOfCriterion" -> {
                    Object children = invoke(criterion, "criteria");
                    if (!(children instanceof List<?> list)) return false;
                    if (list.isEmpty()) { add(name.equals("AllOfCriterion") ? BiolithGpuReplacementOpenCL.OP_TRUE : BiolithGpuReplacementOpenCL.OP_FALSE, 0, 0, 0, 0); return true; }
                    for (Object child : list) if (!compile(child)) return false;
                    add(name.equals("AllOfCriterion") ? BiolithGpuReplacementOpenCL.OP_ALL : BiolithGpuReplacementOpenCL.OP_ANY,
                            list.size(), 0, 0, 0);
                    return true;
                }
                case "NotCriterion" -> {
                    if (!compile(invoke(criterion, "criterion"))) return false;
                    add(BiolithGpuReplacementOpenCL.OP_NOT, 0, 0, 0, 0); return true;
                }
                default -> { return false; }
            }
        }
        void add(int opcode, int arg, int auxValue, float min, float max) {
            opcodes.add(opcode); args.add(arg); aux.add(auxValue); mins.add(min); maxes.add(max);
        }
    }

    private static boolean isVanillaPlaceholder(Object key) {
        return key != null && key.toString().contains("biolith:vanilla");
    }

    private static Number number(Object value) {
        if (!(value instanceof Number n)) throw new IllegalArgumentException("Expected numeric Biolith request field, got " + value);
        return n;
    }

    private static int[] toIntArray(List<Integer> values) { int[] result = new int[values.size()]; for (int i=0;i<result.length;i++) result[i]=values.get(i); return result; }
    private static float[] toFloatArray(List<Float> values) { float[] result = new float[values.size()]; for (int i=0;i<result.length;i++) result[i]=values.get(i); return result; }
    private static double[] toDoubleArray(List<Double> values) { double[] result = new double[values.size()]; for (int i=0;i<result.length;i++) result[i]=values.get(i); return result; }

    private static Object field(Object owner, String name) throws ReflectiveOperationException {
        if (owner == null) throw new NoSuchFieldException("null while resolving field " + name);
        for (Class<?> type = owner.getClass(); type != null; type = type.getSuperclass()) {
            try {
                Field field = type.getDeclaredField(name);
                field.setAccessible(true);
                return field.get(owner);
            } catch (NoSuchFieldException ignored) { }
        }
        throw new NoSuchFieldException(owner.getClass().getName() + "." + name);
    }

    private static Object invoke(Object owner, String name, Object... args) throws Throwable {
        if (owner == null) throw new NoSuchMethodException("null while resolving method " + name);
        Method found = null;
        for (Class<?> type = owner.getClass(); type != null && found == null; type = type.getSuperclass()) {
            for (Method method : type.getDeclaredMethods()) {
                if (!method.getName().equals(name) || method.getParameterCount() != args.length) continue;
                boolean compatible = true;
                for (int i=0;i<args.length;i++) if (args[i] != null && !box(method.getParameterTypes()[i]).isInstance(args[i])) { compatible=false; break; }
                if (compatible) { found = method; break; }
            }
        }
        if (found == null) {
            for (Method method : owner.getClass().getMethods()) {
                if (method.getName().equals(name) && method.getParameterCount()==args.length) { found = method; break; }
            }
        }
        if (found == null) throw new NoSuchMethodException(owner.getClass().getName() + "." + name);
        found.setAccessible(true);
        try { return found.invoke(owner, args); }
        catch (java.lang.reflect.InvocationTargetException e) { throw e.getCause() == null ? e : e.getCause(); }
    }

    private static Method findMethod(Class<?> type, String name, Class<?> parameter) {
        for (Class<?> t=type;t!=null;t=t.getSuperclass()) for (Method method:t.getDeclaredMethods())
            if (method.getName().equals(name) && method.getParameterCount()==1 && method.getParameterTypes()[0].isAssignableFrom(parameter)) return method;
        return null;
    }
    private static Class<?> box(Class<?> type) {
        if (!type.isPrimitive()) return type;
        if (type==int.class) return Integer.class; if(type==long.class) return Long.class;
        if(type==float.class) return Float.class; if(type==double.class) return Double.class;
        if(type==boolean.class) return Boolean.class; if(type==byte.class) return Byte.class;
        if(type==short.class) return Short.class; if(type==char.class) return Character.class;
        return type;
    }
}
