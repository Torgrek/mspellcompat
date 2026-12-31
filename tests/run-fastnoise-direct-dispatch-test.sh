#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
OUT="$(mktemp -d)"
trap 'rm -rf "$OUT"' EXIT
find "$ROOT/tests/c2me-opencl-fastnoise/direct-dispatch-stubs" -name '*.java' -print > "$OUT/stubs.txt"
javac -encoding UTF-8 -d "$OUT/classes" \
  @"$OUT/stubs.txt" \
  "$ROOT/src/main/java/com/misp/mspellcompat/compat/c2me/OpenCLFastNoiseCompat.java" \
  "$ROOT/tests/c2me-opencl-fastnoise/DirectFastNoiseDispatchTest.java"
java -cp "$OUT/classes:$ROOT/src/main/resources" com.misp.mspellcompat.compat.c2me.DirectFastNoiseDispatchTest
