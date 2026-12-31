#!/usr/bin/env python3
from pathlib import Path
root = Path(__file__).resolve().parents[1]
policy = (root / "src/main/java/com/misp/mspellcompat/compat/c2me/BiolithC2MEBatchOptIn.java").read_text(encoding="utf-8")
plugin = (root / "src/main/java/com/misp/mspellcompat/mixin/CompatMixinPlugin.java").read_text(encoding="utf-8")
coremod = (root / "src/main/resources/coremods/mspell_biolith_opencl_guard.js").read_text(encoding="utf-8")
source_gate = (root / "src/main/java/com/misp/mspellcompat/mixin/c2me/MixinC2MEBiolithSourceSafety.java").read_text(encoding="utf-8")
batch_exec = (root / "src/main/java/com/misp/mspellcompat/mixin/c2me/MixinC2MEBiolithBatchExecution.java").read_text(encoding="utf-8")
for text, label in ((plugin, "Mixin plugin"), (coremod, "CoreMod"), (source_gate, "source gate"), (batch_exec, "batch execution")):
    assert "BiolithC2MEBatchOptIn.isEnabledForPinnedPair()" in text if label != "CoreMod" else "isEnabledForPinnedPair" in text, f"{label} does not use shared opt-in policy"
assert 'LEGACY_PROPERTY = "mspellcompat.experimental.biolithGpuBiomeSelection"' in policy
assert 'Boolean.getBoolean(LEGACY_PROPERTY)' in policy
assert 'NATIVE_PROPERTY = "mspellcompat.experimental.biolithC2meBatch"' in policy
assert 'Boolean.getBoolean(NATIVE_PROPERTY)' in policy
assert 'BIOLITH_VERSION = "3.0.14"' in policy
assert 'C2ME_VERSION_PREFIX = "0.4.0-alpha.0.124"' in policy
assert "!BiolithC2MEBatchOptIn.isEnabledForPinnedPair()" in plugin, "legacy per-query route could remain active when native batch is eligible"
print("PASS: existing GPU JVM flag migrates to native C2ME batch only for pinned Biolith/C2ME versions")
