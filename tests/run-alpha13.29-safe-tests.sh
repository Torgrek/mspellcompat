#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
python3 "$ROOT/tests/verify-biolith-gpu-search-hook.py"
python3 - "$ROOT" <<'PYJSONC2ME'
import json, sys, tomllib
from pathlib import Path
root = Path(sys.argv[1])
resources = root / "src/main/resources"
main = json.loads((resources / "mspellcompat.mixins.json").read_text(encoding="utf-8"))
secondary = json.loads((resources / "mspellcompat-c2me-fastnoise.mixins.json").read_text(encoding="utf-8"))
assert "biolith.MixinBiolithClimateRTreeGpuWrapper" in main["mixins"]
assert "biolith.MixinBiolithClimateRTreeNodeGpuDistance" in main["mixins"]
assert "biolith.MixinBiolithClimateRTreeNodeDistance" in main["mixins"]
assert "biolith.MixinBiolithClimateRTreeFastSearch" not in main["mixins"]
assert "MixinC2MEFastNoiseBiomeCopyBinding" in secondary["mixins"]
assert "MixinLevelChunkSectionBiomeAccessor" in secondary["mixins"]
toml_text = (resources / "META-INF/neoforge.mods.toml").read_text(encoding="utf-8").replace("${mod_id}", "mspellcompat")
configs = [item["config"] for item in tomllib.loads(toml_text).get("mixins", [])]
assert configs.count("mspellcompat.mixins.json") == 1 and configs.count("mspellcompat-c2me-fastnoise.mixins.json") == 1
print("Biolith default-distance + C2ME FastNoise bridge registration: passed")
PYJSONC2ME
bash "$ROOT/tests/run-biolith-default-adapter-tests.sh"
bash "$ROOT/tests/run-biolith-gpu-dispatch-tests.sh"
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
python3 - "$ROOT" <<'PYHOTPATH'
import sys
from pathlib import Path
root = Path(sys.argv[1])
ctx = (root / "src/main/java/com/misp/mspellcompat/compat/biolith/BiolithGpuDefaultDistanceContext.java").read_text(encoding="utf-8")
dispatch = (root / "src/main/java/com/misp/mspellcompat/compat/biolith/BiolithGpuDispatch.java").read_text(encoding="utf-8")
assert "new Frame" not in ctx, "per-query Frame allocations returned to the Biolith hot path"
assert "context == null || context.depth != state.depth) return MISS" in ctx, "empty CPU contexts must fast-fail without global miss increments"
assert "LongAdder SUSPENDED_FALLBACKS" in dispatch, "fallback counter must not serialize updates"
assert "HALF_OPEN_PROBE_IN_FLIGHT.compareAndSet(false, true)" in dispatch, "cooldown must admit only one probe"
adapter = (root / "src/main/java/com/misp/mspellcompat/compat/biolith/BiolithGpuDefaultDistanceAdapter.java").read_text(encoding="utf-8")
for counter in ("QUERY_ATTEMPTS", "QUERY_SUCCESSES", "QUERY_CPU_FALLBACKS", "QUERY_MAIN_THREAD_SKIPS"):
    assert f"LongAdder {counter}" in adapter, f"{counter} must not use a contended per-query AtomicLong"
assert "LAST_FALLBACK_REASON.set(" not in adapter, "fallback reason must not be atomically rewritten for every CPU query"
assert "BiolithGpuDispatch.recordQuerySuccess()" in adapter, "successful default-distance probe outcome missing"
assert "BiolithGpuDispatch.recordQueryFallback()" in adapter, "half-open failure release missing"
for relative in ("src/main/java/com/misp/mspellcompat/compat/biolith/BiolithGpuRTreeOpenCL.java",
                 "src/main/java/com/misp/mspellcompat/compat/biolith/BiolithGpuReplacementOpenCL.java"):
    backend = (root / relative).read_text(encoding="utf-8")
    assert "BiolithGpuDispatch.recordQuerySuccess()" in backend, f"{relative}: successful probe outcome missing"
    assert "BiolithGpuDispatch.recordQueryFallback()" in backend, f"{relative}: failed probe release missing"
assert "synchronized (CIRCUIT_LOCK)" not in dispatch.split("public static boolean shouldAttemptGpu()", 1)[1].split("public static void recordQuerySuccess()", 1)[0], "cooldown admission must remain lock-free"
print("GPU hot-path: empty CPU scopes, lock-free cooldown, and single half-open probe: passed")
PYHOTPATH
CLANG="$(command -v clang || true)"
if [[ -z "$CLANG" && -x /usr/local/swift/usr/bin/clang ]]; then CLANG=/usr/local/swift/usr/bin/clang; fi
if [[ -n "$CLANG" ]]; then
  "$CLANG" -x cl -cl-std=CL1.2 -fsyntax-only "$ROOT/src/main/resources/assets/mspellcompat/c2me/biolith_node_distances_opencl.cl"
  echo "Biolith default Node.distance OpenCL C 1.2 syntax: passed"
else
  echo "SKIP: clang not installed; OpenCL syntax was not checked" >&2
fi
echo "Alpha13.29 GPU hot-path and default-distance adapter regression suite: passed"

# test
