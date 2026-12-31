import json
from pathlib import Path

root = Path(__file__).resolve().parents[1]
main = json.loads((root / "src/main/resources/mspellcompat.mixins.json").read_text(encoding="utf-8"))
c2me = json.loads((root / "src/main/resources/mspellcompat-c2me-fastnoise.mixins.json").read_text(encoding="utf-8"))
plugin = (root / "src/main/java/com/misp/mspellcompat/mixin/CompatMixinPlugin.java").read_text(encoding="utf-8")
section = (root / "src/main/java/com/misp/mspellcompat/compat/biolith/BiolithGpuChunkSectionBatch.java").read_text(encoding="utf-8")
opencl = (root / "src/main/java/com/misp/mspellcompat/compat/biolith/BiolithGpuNodeDistanceOpenCL.java").read_text(encoding="utf-8")
adapter = (root / "src/main/java/com/misp/mspellcompat/compat/biolith/BiolithGpuDefaultDistanceAdapter.java").read_text(encoding="utf-8")
wrapper = (root / "src/main/java/com/misp/mspellcompat/mixin/biolith/MixinBiolithClimateRTreeGpuWrapper.java").read_text(encoding="utf-8")
node = (root / "src/main/java/com/misp/mspellcompat/mixin/biolith/MixinBiolithClimateRTreeNodeGpuDistance.java").read_text(encoding="utf-8")
properties = (root / "gradle.properties").read_text(encoding="utf-8")

mixins = set(main["mixins"])
for required in (
    "biolith.MixinBiolithClimateRTreeGpuWrapper",
    "biolith.MixinBiolithClimateRTreeNodeGpuDistance",
    "biolith.MixinLevelChunkSectionBiolithGpuBatch",
    "biolith.MixinClimateSamplerBiolithGpuBatchCache",
    "biolith.MixinBiolithClimateRTreeNodeDistance",
):
    assert required in mixins, f"section batch mixin missing from config: {required}"

for required in ("MixinC2MEFastNoiseBiomeCopyBinding", "MixinLevelChunkSectionBiomeAccessor"):
    assert required in c2me["mixins"], f"working C2ME FastNoise bridge missing: {required}"

assert 'Boolean.getBoolean("mspellcompat.experimental.biolithGpuBiomeSelection")' in plugin
assert 'isModLoaded("biolith")' in plugin
assert "return isBiolithGpuSectionBatchEnabled();" in plugin
assert "mspell$prepareSectionGpuDistanceBatch" in wrapper
assert "BiolithGpuChunkSectionBatch.prepareTreeSearch(this, point, metric)" in wrapper
assert "BiolithGpuChunkSectionBatch.lookupDistance(this, target)" in node
assert "BiolithGpuNodeDistanceOpenCL.requestDistancesBatch(snapshot, allTargets)" in section
assert "MAX_SECTION_TARGETS = 64" in opencl
assert "FIRST_RESULT_WAIT_NANOS = TimeUnit.MICROSECONDS.toNanos(4_000)" in section
assert "firstResultWaitTimeouts=" in section
assert "cancelledPendingBatches=" in section
assert "maybeLogLiveStatus()" in section
assert "GPU_TARGET_TILE_SIZE" not in section
assert "targetPointsConsumed=" in section
assert "MAX_REQUEST_AGE_NANOS" in opencl
assert "request.result.get(" not in opencl
assert "request.result.join(" not in opencl
assert "CompletableFuture<long[][]> requestDistancesBatch" in opencl
assert "requestBackendWarmup()" in opencl
assert "MAX_REQUEST_AGE_NANOS" in opencl
assert ",blockingWaiters=0" in opencl
assert "@Deprecated(forRemoval = false)" in adapter
assert "public static boolean prepare(Object tree, Climate.TargetPoint point, Object metric) {\n        return false;" in adapter
assert "BiolithGpuNodeDistanceOpenCL.distances(snapshot, target)" not in adapter
assert "sectionBatches=" in (root / "src/main/java/com/misp/mspellcompat/compat/biolith/BiolithSearchCacheLifecycle.java").read_text(encoding="utf-8")
assert "mod_version=0.1.10-alpha.13.27" in properties
print("Biolith section-batched GPU adapter wiring and legacy per-query disable: passed")
print("C2ME FastNoise/OpenCL bridge remains registered: passed")
