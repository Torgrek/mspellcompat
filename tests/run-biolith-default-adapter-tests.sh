#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
OUT="$(mktemp -d)"
trap 'rm -rf "$OUT"' EXIT
STUBS="$ROOT/tests/biolith-default-adapter-stubs"
javac --release 21 -Xlint:all -d "$OUT" \
  $(find "$STUBS" -type f -name '*.java' -print | sort) \
  "$ROOT/src/main/java/com/misp/mspellcompat/compat/biolith/BiolithGpuDefaultDistanceContext.java" \
  "$ROOT/src/main/java/com/misp/mspellcompat/compat/biolith/BiolithTargetPointArrayCache.java" \
  "$ROOT/src/main/java/com/misp/mspellcompat/compat/biolith/BiolithGpuDefaultDistanceAdapter.java" \
  "$ROOT/tests/biolith-default-adapter/BiolithGpuDefaultDistanceAdapterTest.java"
java -cp "$OUT" com.misp.mspellcompat.compat.biolith.BiolithGpuDefaultDistanceAdapterTest
