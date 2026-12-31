#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

python3 "$ROOT/tests/verify-biolith-gpu-stall-hotfix.py"
python3 "$ROOT/tests/verify-biolith-gpu-coremod.py"
python3 "$ROOT/tests/verify-biolith-gpu-full-port.py"
python3 "$ROOT/tests/verify-biolith-gpu-per-tree-gate.py"
python3 "$ROOT/tests/verify-c2me-mixin-config-registration.py"
bash "$ROOT/tests/run-biolith-default-adapter-tests.sh"
bash "$ROOT/tests/run-biolith-gpu-dispatch-tests.sh"
bash "$ROOT/tests/run-biolith-fast-search-tests.sh"
bash "$ROOT/tests/run-biolith-search-cache-tests.sh"
bash "$ROOT/tests/run-biolith-gpu-safety-tests.sh"
bash "$ROOT/tests/run-fastnoise-direct-dispatch-test.sh"
bash "$ROOT/tests/run-log-spam-tests.sh"

python3 - "$ROOT" <<'PYJSON'
import json, sys
from pathlib import Path
root = Path(sys.argv[1])
for rel in ("src/main/resources/mspellcompat.mixins.json", "src/main/resources/mspellcompat-c2me-fastnoise.mixins.json"):
    json.loads((root / rel).read_text(encoding="utf-8"))
print("Mixin JSON syntax: passed")
PYJSON

CLANG="$(command -v clang || true)"
if [[ -z "$CLANG" && -x /usr/local/swift/usr/bin/clang ]]; then CLANG=/usr/local/swift/usr/bin/clang; fi
if [[ -n "$CLANG" ]]; then
  "$CLANG" -x cl -cl-std=CL1.2 -fsyntax-only "$ROOT/src/main/resources/assets/mspellcompat/c2me/biolith_node_distances_opencl.cl"
  echo "Biolith OpenCL C 1.2 syntax: passed"
else
  echo "SKIP: clang not installed; OpenCL syntax was not checked" >&2
fi

echo "Alpha13.27 focused regression suite: passed"
