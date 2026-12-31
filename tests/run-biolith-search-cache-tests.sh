#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
OUT="$(mktemp -d)"
trap 'rm -rf "$OUT"' EXIT
javac --release 21 -Xlint:all -d "$OUT" \
  "$ROOT/tests/biolith-search-cache/stubs/net/minecraft/world/level/biome/Climate.java" \
  "$ROOT/tests/biolith-search-cache/stubs/com/terraformersmc/biolith/api/biome/BiolithFittestNodes.java" \
  "$ROOT/tests/biolith-search-cache/stubs/net/neoforged/neoforge/event/server/ServerStoppedEvent.java" \
  "$ROOT/tests/biolith-search-cache/stubs/org/slf4j/Logger.java" \
  "$ROOT/tests/biolith-search-cache/stubs/com/mojang/logging/LogUtils.java" \
  "$ROOT/tests/biolith-search-cache/stubs/com/misp/mspellcompat/compat/biolith/BiolithGpuRTreeOpenCL.java" \
  "$ROOT/tests/biolith-search-cache/stubs/com/misp/mspellcompat/compat/biolith/BiolithGpuReplacementOpenCL.java" \
  "$ROOT/tests/biolith-search-cache/stubs/com/misp/mspellcompat/compat/biolith/BiolithGpuNodeDistanceOpenCL.java" \
  "$ROOT/tests/biolith-search-cache/stubs/com/misp/mspellcompat/compat/biolith/BiolithGpuDefaultDistanceContext.java" \
  "$ROOT/tests/biolith-search-cache/stubs/com/misp/mspellcompat/compat/biolith/BiolithRTreeFastSearch.java" \
  "$ROOT/tests/biolith-search-cache/stubs/com/misp/mspellcompat/compat/biolith/BiolithGpuDefaultDistanceAdapter.java" \
  "$ROOT/tests/biolith-search-cache/stubs/com/misp/mspellcompat/compat/biolith/BiolithGpuChunkSectionBatch.java" \
  "$ROOT/src/main/java/com/misp/mspellcompat/compat/biolith/BiolithSearchDiagnostics.java" \
  "$ROOT/src/main/java/com/misp/mspellcompat/compat/biolith/BiolithGpuDispatch.java" \
  "$ROOT/src/main/java/com/misp/mspellcompat/compat/biolith/BiolithSearchCacheLifecycle.java" \
  "$ROOT/src/main/java/com/misp/mspellcompat/compat/biolith/BiolithSearchResultCache.java" \
  "$ROOT/tests/biolith-search-cache/BiolithSearchResultCacheTest.java"
java -cp "$OUT" BiolithSearchResultCacheTest
