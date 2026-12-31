#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT
mkdir -p "$TMP/stubs/com/mojang/datafixers/util" "$TMP/stubs/net/minecraft/core" "$TMP/stubs/net/minecraft/resources" "$TMP/stubs/net/minecraft/world/level/biome" "$TMP/classes"
cat > "$TMP/stubs/com/mojang/datafixers/util/Pair.java" <<'JAVA'
package com.mojang.datafixers.util;
public final class Pair<A, B> {
    private final A first; private final B second;
    public Pair(A first, B second) { this.first = first; this.second = second; }
    public A getFirst() { return first; }
    public B getSecond() { return second; }
}
JAVA
cat > "$TMP/stubs/net/minecraft/resources/ResourceKey.java" <<'JAVA'
package net.minecraft.resources;
public final class ResourceKey<T> {
    private final String id;
    public ResourceKey(String id) { this.id = id; }
    @Override public boolean equals(Object o) { return o instanceof ResourceKey<?> k && id.equals(k.id); }
    @Override public int hashCode() { return id.hashCode(); }
    @Override public String toString() { return id; }
}
JAVA
cat > "$TMP/stubs/net/minecraft/core/Holder.java" <<'JAVA'
package net.minecraft.core;
import java.util.Optional;
import net.minecraft.resources.ResourceKey;
public class Holder<T> {
    private final ResourceKey<T> key;
    public Holder(ResourceKey<T> key) { this.key = key; }
    public Optional<ResourceKey<T>> unwrapKey() { return Optional.ofNullable(key); }
}
JAVA
cat > "$TMP/stubs/net/minecraft/world/level/biome/Biome.java" <<'JAVA'
package net.minecraft.world.level.biome;
public final class Biome {}
JAVA
cat > "$TMP/stubs/net/minecraft/world/level/biome/Climate.java" <<'JAVA'
package net.minecraft.world.level.biome;
import java.util.List;
import com.mojang.datafixers.util.Pair;
public final class Climate {
    public static final class ParameterPoint {}
    public static final class ParameterList<T> {
        private final List<Pair<ParameterPoint, T>> values;
        public ParameterList(List<Pair<ParameterPoint, T>> values) { this.values = values; }
        public List<Pair<ParameterPoint, T>> values() { return values; }
    }
}
JAVA
javac -encoding UTF-8 -d "$TMP/classes"   $(find "$TMP/stubs" -name '*.java' -print)   "$ROOT/src/main/java/com/misp/mspellcompat/compat/biolith/BiolithGpuSafety.java"   "$ROOT/tests/biolith-gpu-safety/BiolithGpuSafetyTest.java"
java -cp "$TMP/classes" com.misp.mspellcompat.compat.biolith.BiolithGpuSafetyTest
