#!/usr/bin/env python3
"""Opt-in gates and fail-closed behavior for the current alpha13.27 section batch."""
from pathlib import Path
import json

root = Path(__file__).resolve().parents[1]
java = root / "src/main/java/com/misp/mspellcompat"
resources = root / "src/main/resources"
main = json.loads((resources / "mspellcompat.mixins.json").read_text(encoding="utf-8"))
plugin = (java / "mixin/CompatMixinPlugin.java").read_text(encoding="utf-8")
wrapper = (java / "mixin/biolith/MixinBiolithClimateRTreeGpuWrapper.java").read_text(encoding="utf-8")
node = (java / "mixin/biolith/MixinBiolithClimateRTreeNodeGpuDistance.java").read_text(encoding="utf-8")
section = (java / "compat/biolith/BiolithGpuChunkSectionBatch.java").read_text(encoding="utf-8")
adapter = (java / "compat/biolith/BiolithGpuDefaultDistanceAdapter.java").read_text(encoding="utf-8")
assert "biolith.MixinBiolithClimateRTreeGpuWrapper" in main["mixins"]
assert "biolith.MixinBiolithClimateRTreeNodeGpuDistance" in main["mixins"]
assert "biolith.MixinLevelChunkSectionBiolithGpuBatch" in main["mixins"]
assert "biolith.MixinClimateSamplerBiolithGpuBatchCache" in main["mixins"]
for retired in ("biolith.MixinBiolithClimateRTreeTargetArray", "biolith.MixinBiolithClimateRTreeFastSearch", "biolith.MixinBiolithGpuReplacement"):
    assert retired not in main["mixins"], f"retired selector mixin still active: {retired}"
assert 'Boolean.getBoolean("mspellcompat.experimental.biolithGpuBiomeSelection")' in plugin
assert 'isModLoaded("biolith")' in plugin
assert "return isBiolithGpuSectionBatchEnabled();" in plugin
assert "BiolithGpuChunkSectionBatch.prepareTreeSearch(this, point, metric)" in wrapper
assert "BiolithGpuChunkSectionBatch.lookupDistance(this, target)" in node
assert "CompletableFuture<long[][]>" in section
assert "return false;" in adapter and "isTreeSnapshotRejected" in adapter
print("PASS: opt-in mixin gate, original Biolith selector preservation, and fail-closed async CPU fallback.")
