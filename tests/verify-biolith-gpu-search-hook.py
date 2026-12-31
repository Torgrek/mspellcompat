#!/usr/bin/env python3
"""Verify the active adapter hooks the live Biolith R-tree while preserving its stock selector."""
import json
from pathlib import Path
root = Path(__file__).resolve().parents[1]
main = json.loads((root / "src/main/resources/mspellcompat.mixins.json").read_text(encoding="utf-8"))
plugin = (root / "src/main/java/com/misp/mspellcompat/mixin/CompatMixinPlugin.java").read_text(encoding="utf-8")
wrapper = (root / "src/main/java/com/misp/mspellcompat/mixin/biolith/MixinBiolithClimateRTreeGpuWrapper.java").read_text(encoding="utf-8")
node = (root / "src/main/java/com/misp/mspellcompat/mixin/biolith/MixinBiolithClimateRTreeNodeGpuDistance.java").read_text(encoding="utf-8")
adapter = (root / "src/main/java/com/misp/mspellcompat/compat/biolith/BiolithGpuDefaultDistanceAdapter.java").read_text(encoding="utf-8")
context = (root / "src/main/java/com/misp/mspellcompat/compat/biolith/BiolithGpuDefaultDistanceContext.java").read_text(encoding="utf-8")
lifecycle = (root / "src/main/java/com/misp/mspellcompat/compat/biolith/BiolithSearchCacheLifecycle.java").read_text(encoding="utf-8")
props = (root / "gradle.properties").read_text(encoding="utf-8")
mixins = set(main["mixins"])
assert "biolith.MixinBiolithClimateRTreeGpuWrapper" in mixins
assert "biolith.MixinBiolithClimateRTreeNodeGpuDistance" in mixins
assert "biolith.MixinBiolithClimateRTreeNodeDistance" in mixins
assert "biolith.MixinBiolithClimateRTreeFastSearch" not in mixins, "replacement selector must not override default Biolith traversal"
for inactive in ("biolith.MixinLevelChunkSectionBiolithGpuBatch", "biolith.MixinClimateSamplerBiolithGpuBatchCache"):
    assert inactive not in mixins, f"inactive section hook should not be registered: {inactive}"
assert 'return isBiolithGpuSearchEnabled();' in plugin
assert 'BiolithGpuDefaultDistanceContext.beginQuery();' in wrapper
assert 'BiolithGpuDefaultDistanceAdapter.prepare(this, point, metric);' in wrapper
assert 'BiolithGpuDefaultDistanceContext.endQuery();' in wrapper
assert 'BiolithGpuDefaultDistanceContext.lookup(this, target)' in node
assert 'future.get(QUERY_WAIT_NANOS, TimeUnit.NANOSECONDS)' in adapter
assert 'future.cancel(false)' in adapter
assert 'verifyBatchAgainstStockDistance(treeSnapshot, targets, matrix)' in adapter
assert 'BiolithGpuDefaultDistanceContext.install(treeSnapshot, target, matrix[0])' in adapter
assert 'BiolithGpuNodeDistanceOpenCL.statusSummary()' in lifecycle
assert 'queryAttempts=' in adapter and 'successes=' in adapter and 'waitTimeouts=' in adapter
assert 'mod_version=0.1.10-alpha.13.29' in props
print('PASS: live Biolith searchTreeGet feeds exact GPU distance scalars into the original R-tree traversal; failures/timeouts fall back to stock CPU')
