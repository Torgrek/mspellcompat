#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
python3 "$ROOT/tests/verify-c2me-mixin-config-registration.py"
bash "$ROOT/tests/run-biolith-c2me-batch-tests.sh"
bash "$ROOT/tests/run-biolith-gpu-safety-tests.sh"
bash "$ROOT/tests/run-fastnoise-direct-dispatch-test.sh"
bash "$ROOT/tests/run-log-spam-tests.sh"
python3 - "$ROOT" <<'PY2'
import json, sys, tomllib
from pathlib import Path
root = Path(sys.argv[1])
for relative in ("src/main/resources/mspellcompat.mixins.json", "src/main/resources/mspellcompat-c2me-fastnoise.mixins.json", "src/main/resources/META-INF/coremods.json"):
    json.loads((root / relative).read_text(encoding="utf-8"))
toml_text = (root / "src/main/resources/META-INF/neoforge.mods.toml").read_text(encoding="utf-8").replace("${mod_id}", "mspellcompat")
toml = tomllib.loads(toml_text)
assert len(toml["mixins"]) == 2
main = json.loads((root / "src/main/resources/mspellcompat.mixins.json").read_text(encoding="utf-8"))
secondary = json.loads((root / "src/main/resources/mspellcompat-c2me-fastnoise.mixins.json").read_text(encoding="utf-8"))
assert "c2me.MixinC2MEBiolithConfigCompatibility" not in main["mixins"]
assert "c2me.MixinC2MEBiolithSourceSafety" in main["mixins"]
assert "c2me.MixinC2MEBiolithBatchExecution" in main["mixins"]
assert not any(name.startswith("MixinC2MEBiolith") for name in secondary["mixins"])
print("PASS: Mixin JSON, CoreMod JSON and NeoForge mixin registration parse")
PY2
CLANG="$(command -v clang || true)"
if [[ -z "$CLANG" && -x /usr/local/swift/usr/bin/clang ]]; then CLANG=/usr/local/swift/usr/bin/clang; fi
if [[ -n "$CLANG" ]]; then
  for kernel in biolith_node_distances_opencl.cl biolith_rtree_opencl.cl biolith_full_selection_opencl.cl fastnoise_opencl.cl; do
    "$CLANG" -x cl -cl-std=CL1.2 -fsyntax-only "$ROOT/src/main/resources/assets/mspellcompat/c2me/$kernel"
  done
  echo "PASS: existing standalone OpenCL kernel syntax"
else
  echo "SKIP: clang unavailable; OpenCL syntax not checked" >&2
fi
echo "Shared source-level safe test suite passed (current release alpha13.33)"
