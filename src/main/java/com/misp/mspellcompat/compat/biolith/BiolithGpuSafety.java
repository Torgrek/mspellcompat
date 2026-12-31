package com.misp.mspellcompat.compat.biolith;

import net.minecraft.core.Holder;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Climate;
import com.mojang.datafixers.util.Pair;

import java.lang.reflect.Field;
import java.util.Collection;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Conservative per-parameter-list safety gate for C2ME's native MultiNoise biome-tree path.
 *
 * Biolith's finalized parameter list includes placement and out-of-range replacement/sub-biome
 * destination entries. Its replacement/sub-biome overlays are not part of C2ME's GPU tree kernel,
 * so a tree is kept on CPU when an active overlay targets any biome represented by that tree.
 * Requests for biome keys absent from the current tree cannot affect that tree and do not by
 * themselves disable GPU selection for unrelated dimensions/worldgen sources.
 * Reflection is intentional: this keeps Biolith optional at compile time.
 */
public final class BiolithGpuSafety {
    private static final String BIOLITH_COMPAT =
            "com.terraformersmc.biolith.impl.compat.BiolithCompat";
    private static final String BIOLITH_COORDINATOR =
            "com.terraformersmc.biolith.impl.biome.BiomeCoordinator";
    private static final AtomicBoolean INSPECTION_FAILURE_LOGGED = new AtomicBoolean();

    private BiolithGpuSafety() {
    }

    /**
     * @return null when C2ME may serialize this parameter tree; otherwise a reason to keep
     *         biome selection on the CPU.
     */
    public static String gpuFallbackReason(Climate.ParameterList<Holder<Biome>> entries) {
        try {
            if (entries == null) {
                return "the biome parameter list is null";
            }

            Set<ResourceKey<Biome>> treeBiomeKeys = collectBiomeKeys(entries);
            ClassLoader loader = BiolithGpuSafety.class.getClassLoader();
            Class<?> compatClass = Class.forName(BIOLITH_COMPAT, false, loader);
            if (readStaticBoolean(compatClass, "COMPAT_TERRABLENDER")) {
                return "TerraBlender compatibility is active";
            }

            Class<?> coordinatorClass = Class.forName(BIOLITH_COORDINATOR, false, loader);
            Object overworld = readStaticField(coordinatorClass, "OVERWORLD");
            Object nether = readStaticField(coordinatorClass, "NETHER");
            if (overworld == null || nether == null) {
                throw new IllegalStateException("Biolith dimension placement coordinator is not initialized");
            }

            String reason = activeRequestReason(
                    readInstanceField(overworld, "replacementRequests"),
                    treeBiomeKeys,
                    "Overworld replacement"
            );
            if (reason != null) return reason;

            reason = activeRequestReason(
                    readInstanceField(overworld, "subBiomeRequests"),
                    treeBiomeKeys,
                    "Overworld sub-biome"
            );
            if (reason != null) return reason;

            reason = activeRequestReason(
                    readInstanceField(nether, "replacementRequests"),
                    treeBiomeKeys,
                    "Nether replacement"
            );
            if (reason != null) return reason;

            reason = activeRequestReason(
                    readInstanceField(nether, "subBiomeRequests"),
                    treeBiomeKeys,
                    "Nether sub-biome"
            );
            if (reason != null) return reason;

            return null;
        } catch (Throwable failure) {
            if (INSPECTION_FAILURE_LOGGED.compareAndSet(false, true)) {
                System.getLogger(BiolithGpuSafety.class.getName()).log(
                        System.Logger.Level.WARNING,
                        "Biolith GPU biome selection was disabled because its safety state could not be inspected; "
                                + "CPU biome selection remains the fallback.",
                        failure
                );
            }
            return "Biolith safety-state inspection failed";
        }
    }

    private static Set<ResourceKey<Biome>> collectBiomeKeys(
            Climate.ParameterList<Holder<Biome>> entries
    ) {
        Set<ResourceKey<Biome>> keys = new HashSet<>();
        for (Pair<Climate.ParameterPoint, Holder<Biome>> entry : entries.values()) {
            Holder<Biome> holder = entry.getSecond();
            ResourceKey<Biome> key = holder.unwrapKey().orElse(null);
            if (key == null) {
                throw new IllegalStateException("Biome parameter list contains a holder without a registry key");
            }
            keys.add(key);
        }
        return keys;
    }

    private static String activeRequestReason(
            Object requestMapObject,
            Set<ResourceKey<Biome>> treeBiomeKeys,
            String requestType
    ) throws ReflectiveOperationException {
        if (!(requestMapObject instanceof Map<?, ?> requestMap)) {
            throw new IllegalStateException("Biolith " + requestType + " request state is not a map");
        }

        for (Map.Entry<?, ?> entry : requestMap.entrySet()) {
            if (!treeBiomeKeys.contains(entry.getKey())) {
                continue;
            }

            Object requests = readInstanceField(entry.getValue(), "requests");
            if (!(requests instanceof Collection<?> requestCollection)) {
                throw new IllegalStateException("Biolith request set has no requests collection");
            }
            if (!requestCollection.isEmpty()) {
                return requestType + " request affects the current parameter tree at " + entry.getKey();
            }
        }
        return null;
    }

    /** Pure helper used by tests to check active request sets without Minecraft classes. */
    static boolean hasActiveRequestMap(Object requestMapObject) throws ReflectiveOperationException {
        if (!(requestMapObject instanceof Map<?, ?> requestMap)) {
            throw new IllegalStateException("Biolith request state is not a map");
        }
        return firstActiveRequestKey(requestMapObject, requestMap.keySet()) != null;
    }

    /** Returns the first active target key that intersects the biome keys represented by a tree. */
    static Object firstActiveRequestKey(Object requestMapObject, Set<?> relevantKeys)
            throws ReflectiveOperationException {
        if (!(requestMapObject instanceof Map<?, ?> requestMap)) {
            throw new IllegalStateException("Biolith request state is not a map");
        }

        for (Map.Entry<?, ?> entry : requestMap.entrySet()) {
            if (!relevantKeys.contains(entry.getKey())) {
                continue;
            }
            Object requests = readInstanceField(entry.getValue(), "requests");
            if (!(requests instanceof Collection<?> requestCollection)) {
                throw new IllegalStateException("Biolith request set has no requests collection");
            }
            if (!requestCollection.isEmpty()) {
                return entry.getKey();
            }
        }
        return null;
    }

    private static boolean readStaticBoolean(Class<?> owner, String name) throws ReflectiveOperationException {
        Object value = readStaticField(owner, name);
        if (value instanceof Boolean result) {
            return result;
        }
        throw new IllegalStateException(owner.getName() + "." + name + " is not boolean");
    }

    private static Object readStaticField(Class<?> owner, String name) throws ReflectiveOperationException {
        Field field = findField(owner, name);
        field.setAccessible(true);
        return field.get(null);
    }

    private static Object readInstanceField(Object instance, String name) throws ReflectiveOperationException {
        if (instance == null) {
            throw new IllegalStateException("Biolith request set is null");
        }
        Field field = findField(instance.getClass(), name);
        field.setAccessible(true);
        return field.get(instance);
    }

    private static Field findField(Class<?> owner, String name) throws NoSuchFieldException {
        for (Class<?> current = owner; current != null; current = current.getSuperclass()) {
            try {
                return current.getDeclaredField(name);
            } catch (NoSuchFieldException ignored) {
                // Continue up the class hierarchy; Biolith keeps request maps in its base class.
            }
        }
        throw new NoSuchFieldException(owner.getName() + "." + name);
    }
}
