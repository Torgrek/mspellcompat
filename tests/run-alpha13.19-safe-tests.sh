#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
bash "$ROOT/tests/run-alpha13.16-safe-tests.sh"
bash "$ROOT/tests/run-biolith-gpu-safety-tests.sh"
python3 "$ROOT/tests/verify-biolith-gpu-per-tree-gate.py"
python3 "$ROOT/tests/verify-biolith-gpu-coremod.py"
python3 "$ROOT/tests/verify-c2me-mixin-config-registration.py"
python3 "$ROOT/tests/verify-biolith-cache-single-lookup.py"
node --check "$ROOT/src/main/resources/coremods/mspell_biolith_opencl_guard.js"
