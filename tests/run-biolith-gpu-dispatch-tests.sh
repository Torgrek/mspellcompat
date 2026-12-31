#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT
javac --release 21 -d "$TMP" \
  "$ROOT/src/main/java/com/misp/mspellcompat/compat/biolith/BiolithGpuDispatch.java" \
  "$ROOT/tests/biolith-gpu-dispatch/BiolithGpuDispatchTest.java"
java -cp "$TMP" com.misp.mspellcompat.compat.biolith.BiolithGpuDispatchTest
