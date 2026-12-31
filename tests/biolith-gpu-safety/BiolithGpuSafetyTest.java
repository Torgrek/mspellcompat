package com.misp.mspellcompat.compat.biolith;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class BiolithGpuSafetyTest {
    private BiolithGpuSafetyTest() {
    }

    public static void main(String[] args) throws Exception {
        check(!BiolithGpuSafety.hasActiveRequestMap(Map.of()), "empty map is safe");
        check(!BiolithGpuSafety.hasActiveRequestMap(Map.of("target", new RequestSet(List.of()))),
                "empty request set does not force CPU fallback");
        check(BiolithGpuSafety.hasActiveRequestMap(Map.of("target", new RequestSet(List.of("replacement")))),
                "active replacement request forces CPU fallback");

        Map<String, RequestSet> mixed = new LinkedHashMap<>();
        mixed.put("empty", new RequestSet(List.of()));
        mixed.put("active", new RequestSet(List.of("sub-biome")));
        check(BiolithGpuSafety.hasActiveRequestMap(mixed), "any active request set forces CPU fallback");

        check("active".equals(BiolithGpuSafety.firstActiveRequestKey(mixed, java.util.Set.of("active"))),
                "an active overlay intersecting the current tree is reported");
        check(BiolithGpuSafety.firstActiveRequestKey(mixed, java.util.Set.of("unrelated")) == null,
                "an active overlay unrelated to the current tree does not block GPU selection");
        check(BiolithGpuSafety.firstActiveRequestKey(mixed, java.util.Set.of("empty", "active")).equals("active"),
                "empty request sets do not mask a later active intersecting request");

        Map<String, MalformedRequestSet> unrelatedMalformed = Map.of("unrelated", new MalformedRequestSet());
        check(BiolithGpuSafety.firstActiveRequestKey(unrelatedMalformed, java.util.Set.of("current")) == null,
                "malformed request sets for unrelated biome keys do not disable the current tree");

        boolean malformedFailedClosed = false;
        try {
            BiolithGpuSafety.hasActiveRequestMap(Map.of("bad", new MalformedRequestSet()));
        } catch (NoSuchFieldException expected) {
            malformedFailedClosed = true;
        }
        check(malformedFailedClosed, "unknown internal request layout fails closed");
        System.out.println("BiolithGpuSafetyTest: overlap-aware request gating, empty/active sets, and fail-closed checks passed");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static final class RequestSet {
        private final List<String> requests;

        private RequestSet(List<String> requests) {
            this.requests = new ArrayList<>(requests);
        }
    }

    private static final class MalformedRequestSet {
        private final List<String> entries = List.of("wrong field name");
    }
}
