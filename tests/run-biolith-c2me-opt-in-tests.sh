#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT
mkdir -p "$TMP/stubs/net/neoforged/fml/loading" "$TMP/stubs/net/neoforged/fml/loading/moddiscovery" "$TMP/classes"
cat > "$TMP/stubs/net/neoforged/fml/loading/LoadingModList.java" <<'JAVA'
package net.neoforged.fml.loading;
import java.util.HashMap;
import java.util.Map;
import net.neoforged.fml.loading.moddiscovery.ModFileInfo;
public final class LoadingModList {
  private static final LoadingModList INSTANCE = new LoadingModList();
  private final Map<String, ModFileInfo> mods = new HashMap<>();
  public static LoadingModList get() { return INSTANCE; }
  public ModFileInfo getModFileById(String id) { return mods.get(id); }
  public void put(String id, String version) { mods.put(id, new ModFileInfo(id, version)); }
  public void clear() { mods.clear(); }
}
JAVA
cat > "$TMP/stubs/net/neoforged/fml/loading/moddiscovery/ModFileInfo.java" <<'JAVA'
package net.neoforged.fml.loading.moddiscovery;
import java.util.List;
public final class ModFileInfo {
  private final List<ModInfo> mods;
  public ModFileInfo(String id, String version) { this.mods = List.of(new ModInfo(id, version)); }
  public List<ModInfo> getMods() { return mods; }
  public static final class ModInfo {
    private final String id; private final Version version;
    public ModInfo(String id, String version) { this.id = id; this.version = new Version(version); }
    public String getModId() { return id; }
    public Version getVersion() { return version; }
  }
  public static final class Version {
    private final String value;
    public Version(String value) { this.value = value; }
    @Override public String toString() { return value; }
  }
}
JAVA
javac -encoding UTF-8 -d "$TMP/classes" \
  $(find "$TMP/stubs" -name '*.java' -print) \
  "$ROOT/src/main/java/com/misp/mspellcompat/compat/c2me/BiolithC2MEBatchOptIn.java" \
  "$ROOT/tests/biolith-c2me-opt-in/BiolithC2MEBatchOptInTest.java"
java -cp "$TMP/classes" com.misp.mspellcompat.compat.c2me.BiolithC2MEBatchOptInTest
