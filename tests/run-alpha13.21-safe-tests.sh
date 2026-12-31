#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
if grep -q '^mod_version=0.1.10-alpha.13.29$' "$ROOT/gradle.properties"; then
  exec bash "$ROOT/tests/run-alpha13.29-safe-tests.sh"
fi
if grep -q '^mod_version=0.1.10-alpha.13.24$' "$ROOT/gradle.properties"; then
  exec bash "$ROOT/tests/run-alpha13.24-safe-tests.sh"
fi

bash "$ROOT/tests/run-biolith-fast-search-tests.sh"
bash "$ROOT/tests/run-biolith-search-cache-tests.sh"
bash "$ROOT/tests/run-biolith-gpu-safety-tests.sh"
bash "$ROOT/tests/run-biolith-gpu-dispatch-tests.sh"
bash "$ROOT/tests/run-fastnoise-direct-dispatch-test.sh"
bash "$ROOT/tests/run-log-spam-tests.sh"
python3 "$ROOT/tests/verify-biolith-gpu-coremod.py"
python3 "$ROOT/tests/verify-c2me-mixin-config-registration.py"
python3 "$ROOT/tests/verify-biolith-gpu-per-tree-gate.py"
python3 "$ROOT/tests/verify-biolith-gpu-full-port.py"
python3 "$ROOT/tests/verify-biolith-opencl-reduction.py"

# LWJGL 3 OpenCL transfer methods do not provide LongBuffer overloads. Use byte views,
# and don't flip read buffers (native reads don't advance NIO positions).
python3 - "$ROOT" <<'PYOPENCL'
import sys
from pathlib import Path
root = Path(sys.argv[1])
repl = (root / "src/main/java/com/misp/mspellcompat/compat/biolith/BiolithGpuReplacementOpenCL.java").read_text()
rtree = (root / "src/main/java/com/misp/mspellcompat/compat/biolith/BiolithGpuRTreeOpenCL.java").read_text()
for label, source in (("replacement", repl), ("R-tree", rtree)):
    assert "private void writeBuffer(long mem, LongBuffer data)" in source, f"{label}: LongBuffer writer missing"
    writer_start = source.index("private void writeBuffer(long mem, LongBuffer data)")
    writer_end = source.index("\n        private void writeBuffer", writer_start + 1)
    long_writer = source[writer_start:writer_end]
    assert "Math.multiplyExact(data.remaining(), Long.BYTES)" in long_writer, f"{label}: LongBuffer byte count is incorrect"
    assert "memByteBuffer(memAddress(data), byteCount)" in long_writer, f"{label}: LongBuffer writer must use a LWJGL 3 ByteBuffer view"
    assert "clEnqueueWriteBuffer(queue, mem, true, 0, bytes, null, null)" in long_writer, f"{label}: LongBuffer writer must pass ByteBuffer"
    assert "clEnqueueWriteBuffer(queue, mem, true, 0, data, null, null)" not in long_writer, f"{label}: unsupported LongBuffer write overload remains"
assert "memByteBuffer(memAddress(output), Math.multiplyExact(output.remaining(), Long.BYTES))" in rtree, "R-tree: LongBuffer result read must use a ByteBuffer view"
assert "output.flip();" not in repl and "output.flip();" not in rtree, "OpenCL output buffer must not be flipped after native write"
print("LWJGL 3 OpenCL LongBuffer transfer/read-position checks: passed")
PYOPENCL

# Keep the reflection adapter aligned with the actual Minecraft 1.21.1 Climate.RTree.Node API.
python3 - "$ROOT" <<'PYTEST'
import sys
from pathlib import Path
root = Path(sys.argv[1])
source = (root / "src/main/java/com/misp/mspellcompat/compat/biolith/BiolithGpuDefaultDistanceAdapter.java").read_text()
assert 'fieldGetter(nodeType, "parameterSpace")' in source, "Minecraft 1.21.1 R-tree Node exposes parameterSpace, not min/max"
assert 'access.parameterSpaceGetter.invokeExact(node)' in source
assert 'parameter.min()' in source and 'parameter.max()' in source
assert 'fieldGetter(nodeType, "min")' not in source
assert 'fieldGetter(nodeType, "max")' not in source
print("Biolith R-tree 1.21.1 parameterSpace adapter: passed")
PYTEST

python3 - "$ROOT" <<'PY'
import json, sys
from pathlib import Path
root = Path(sys.argv[1])
for relative in (
    "src/main/resources/mspellcompat.mixins.json",
    "src/main/resources/mspellcompat-c2me-fastnoise.mixins.json",
):
    json.loads((root / relative).read_text(encoding="utf-8"))
print("Mixin JSON syntax: passed")
PY

# Never block the Minecraft main game threads waiting for a per-query OpenCL result. This guards
# synchronous biome-cache producers such as Waves' PlayerLoggedInEvent from stalling server ticks.
python3 - "$ROOT" <<'PYMAINTHREAD'
import sys
from pathlib import Path
root = Path(sys.argv[1])
source = (root / "src/main/java/com/misp/mspellcompat/compat/biolith/BiolithGpuDefaultDistanceAdapter.java").read_text()
assert 'if (!isGpuOptedIn() || isMinecraftMainThread()' in source, "GPU R-tree must bypass synchronous OpenCL waits on main game threads"
assert '"Server thread".equals(name)' in source, "server thread bypass missing"
assert '"Render thread".equals(name)' in source, "render thread bypass missing"
assert 'return null;' in source[source.index('if (isMinecraftMainThread())'):source.index('if (ACCESS == null', source.index('if (isMinecraftMainThread())'))], "main-thread bypass must use exact CPU fallback"
print("Biolith GPU main-thread stall guard: passed")
PYMAINTHREAD

CLANG="$(command -v clang || true)"
if [[ -z "$CLANG" && -x /usr/local/swift/usr/bin/clang ]]; then CLANG=/usr/local/swift/usr/bin/clang; fi
if [[ -n "$CLANG" ]]; then
  "$CLANG" -x cl -cl-std=CL1.2 -fsyntax-only "$ROOT/src/main/resources/assets/mspellcompat/c2me/biolith_rtree_opencl.cl"
  "$CLANG" -x cl -cl-std=CL1.2 -fsyntax-only "$ROOT/src/main/resources/assets/mspellcompat/c2me/biolith_full_selection_opencl.cl"
  echo "OpenCL C 1.2 kernel syntax: passed"
else
  echo "SKIP: clang not installed; OpenCL syntax was not checked" >&2
fi

# Bound OpenCL request dispatch under worldgen load: no O(n) ConcurrentLinkedQueue.size() in hot paths,
# adaptive small-batch GPU dispatch, bounded queue depth, and a finite per-query deadline.
python3 - "$ROOT" <<'PYBACKPRESSURE'
import sys
from pathlib import Path
root = Path(sys.argv[1])
for relative in (
    "src/main/java/com/misp/mspellcompat/compat/biolith/BiolithGpuRTreeOpenCL.java",
    "src/main/java/com/misp/mspellcompat/compat/biolith/BiolithGpuReplacementOpenCL.java",
):
    source = (root / relative).read_text()
    assert "PENDING.size()" not in source, f"{relative}: O(n) queue-size check remains"
    assert "PENDING_COUNT" in source, f"{relative}: O(1) pending counter missing"
    assert "MAX_QUEUE = 1024" in source, f"{relative}: queue bound mismatch"
    assert "REQUEST_TIMEOUT_MILLIS = 100" in source, f"{relative}: request deadline must allow queueing and blocking OpenCL readback"
    assert source.count("group.removeIf(request -> request.result.isCancelled())") >= 2, f"{relative}: abandoned requests must be pruned before and after backend initialization"
    assert "MIN_BATCH = 8" in source, f"{relative}: loaded dispatch should use a useful batch minimum"
    assert "BiolithGpuDispatch.schedule(" in source, f"{relative}: independent dispatcher remains"
    assert "BiolithGpuDispatch.shouldAttemptGpu()" in source, f"{relative}: fallback circuit not checked"
    assert "BiolithGpuDispatch.recordTimeout(" in source, f"{relative}: request timeout not counted"
    assert "BiolithGpuDispatch.isCoolingDown()" in source, f"{relative}: queued batches ignore cooldown"
    assert source.count("boolean allowSmallBatches = batch.size() < MIN_BATCH && PENDING_COUNT.get() < MIN_BATCH;") == 1, f"{relative}: adaptive small-batch policy missing"
    assert "smallBatchGpuBatches=" in source and "smallBatchCpuFallbackQueries=" in source, f"{relative}: small-batch metrics missing"
print("Biolith shared OpenCL dispatch and adaptive backpressure checks: passed")
PYBACKPRESSURE

echo "Alpha.13.24 static/safe tests passed. Full Gradle build and in-game GPU/CPU parity are not covered by this suite."

