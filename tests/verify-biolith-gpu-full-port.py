#!/usr/bin/env python3
"""Static host/kernel ABI and section-wide bounded-wait contract for alpha13.27."""
import re
from pathlib import Path

root = Path(__file__).resolve().parents[1]
java = root / "src/main/java/com/misp/mspellcompat"
resources = root / "src/main/resources"
dispatch = (java / "compat/biolith/BiolithGpuNodeDistanceOpenCL.java").read_text(encoding="utf-8")
section = (java / "compat/biolith/BiolithGpuChunkSectionBatch.java").read_text(encoding="utf-8")
adapter = (java / "compat/biolith/BiolithGpuDefaultDistanceAdapter.java").read_text(encoding="utf-8")
cl = (resources / "assets/mspellcompat/c2me/biolith_node_distances_opencl.cl").read_text(encoding="utf-8")
match = re.search(r"__kernel\s+void\s+mspell_biolith_node_distances\s*\((.*?)\)\s*\{", cl, re.S)
assert match, "default node-distance kernel declaration missing"
assert len([part for part in match.group(1).split(",")]) == 5, "expected 5 kernel arguments"
for expected in (
    "setMemArg(0, targetsMem)",
    "setMemArg(1, deviceBounds.memory)",
    "setIntArg(2, nodeCount)",
    "setIntArg(3, queryCount)",
    "setMemArg(4, outputMem)",
):
    assert expected in dispatch, f"host/kernel ABI mismatch: {expected}"
assert "MAX_SECTION_TARGETS = 64" in dispatch
assert "FIRST_RESULT_WAIT_NANOS = TimeUnit.MICROSECONDS.toNanos(4_000)" in section
assert "requestDistancesBatch(snapshot, allTargets)" in section
assert "GPU_TARGET_TILE_SIZE" not in section
assert "MAX_OUTPUT_VALUES_PER_KERNEL = 2_000_000L" in dispatch
assert "WORKGROUP_SIZE = 64" in dispatch
assert "gid / (size_t) nodeCount" in cl
assert "axis < 7" in cl and "delta * delta" in cl
assert "requestDistancesBatch" in section and "CompletableFuture<long[][]>" in dispatch
assert "request.result.get(" not in dispatch and "request.result.join(" not in dispatch
assert "verifyBatchAgainstStockDistance" in section
assert '"mspellcompat.experimental.biolithGpuDistanceVerify"' in adapter
assert "public static boolean prepare(Object tree, Climate.TargetPoint point, Object metric) {\n        return false;" in adapter
assert "VERIFIED.contains(snapshot)" in adapter
assert "VERIFYING.add(snapshot)" in adapter
assert "parity will not be recomputed for this tree snapshot" in adapter
print("PASS: section-wide Biolith matrix, bounded first wait, one-time parity verification and CPU fallback contract.")
