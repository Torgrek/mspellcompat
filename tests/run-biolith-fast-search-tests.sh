#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
TEST_ROOT="$ROOT/tests/biolith-fast-search"
OUT="$(mktemp -d)"
trap 'rm -rf "$OUT"' EXIT

mapfile -t SOURCES < <(find \
  "$TEST_ROOT/stubs" \
  "$ROOT/src/main/java/com/misp/mspellcompat/mixin/biolith/MixinBiolithClimateRTreeNodeDistance.java" \
  "$ROOT/src/main/java/com/misp/mspellcompat/mixin/biolith/MixinBiolithClimateRTreeTargetArray.java" \
  "$ROOT/src/main/java/com/misp/mspellcompat/mixin/biolith/MixinBiolithClimateRTreeSearchCache.java" \
  "$ROOT/src/main/java/com/misp/mspellcompat/mixin/biolith/MixinBiolithClimateRTreeFastSearch.java" \
  "$ROOT/src/main/java/com/misp/mspellcompat/compat/biolith/BiolithTargetPointArrayCache.java" \
  "$ROOT/src/main/java/com/misp/mspellcompat/compat/biolith/BiolithSearchDiagnostics.java" \
  "$ROOT/src/main/java/com/misp/mspellcompat/compat/biolith/BiolithSearchCacheLifecycle.java" \
  "$ROOT/src/main/java/com/misp/mspellcompat/compat/biolith/BiolithGpuDispatch.java" \
  "$ROOT/src/main/java/com/misp/mspellcompat/compat/biolith/BiolithSearchResultCache.java" \
  "$ROOT/src/main/java/com/misp/mspellcompat/compat/biolith/BiolithRTreeFastSearch.java" \
  "$TEST_ROOT/BiolithRTreeFastSearchTest.java" \
  -type f -name '*.java' -print | sort)

javac --release 21 -Xlint:all -d "$OUT" "${SOURCES[@]}"
java -cp "$OUT" BiolithRTreeFastSearchTest
