#!/usr/bin/env python3
"""Static registration contract for alpha13.33's opt-in early C2ME guard transformer."""
import json
import tomllib
from pathlib import Path

root = Path(__file__).resolve().parents[1]
resources = root / "src/main/resources"
toml_text = (resources / "META-INF/neoforge.mods.toml").read_text(encoding="utf-8").replace("${mod_id}", "mspellcompat")
toml = tomllib.loads(toml_text)
configs = [item["config"] for item in toml.get("mixins", [])]
assert configs.count("mspellcompat.mixins.json") == 1, configs
assert configs.count("mspellcompat-c2me-fastnoise.mixins.json") == 1, configs
props = (root / "gradle.properties").read_text(encoding="utf-8")
assert "mod_version=0.1.10-alpha.13.33" in props
build = (root / "build.gradle").read_text(encoding="utf-8")
assert "'MixinConfigs': 'mspellcompat.mixins.json'" in build
assert "'MixinConfigs': 'mspellcompat.mixins.json,mspellcompat-c2me-fastnoise.mixins.json'" not in build
main = json.loads((resources / "mspellcompat.mixins.json").read_text(encoding="utf-8"))
secondary = json.loads((resources / "mspellcompat-c2me-fastnoise.mixins.json").read_text(encoding="utf-8"))
plugin = (root / "src/main/java/com/misp/mspellcompat/mixin/CompatMixinPlugin.java").read_text(encoding="utf-8")
for name in (
    "c2me.MixinC2MEBiolithSourceSafety",
    "c2me.MixinC2MEBiolithBatchExecution",
    "c2me.MixinMultiNoiseBiomeSourceAccessor",
):
    assert name in main["mixins"], f"main mixin config missing {name}"
    assert name.split(".", 1)[1] not in secondary["mixins"], f"late duplicate registration of {name}"
assert "c2me.MixinC2MEBiolithConfigCompatibility" not in main["mixins"]
assert not any("MixinC2MEBiolithConfigCompatibility" in name for name in secondary["mixins"])
assert "C2ME_BIOLITH_SOURCE_SAFETY_MIXIN.equals(mixinClassName)" in plugin
assert "C2ME_BIOLITH_BATCH_EXECUTION_MIXIN.equals(mixinClassName)" in plugin
assert "MULTINOISE_BIOME_SOURCE_ACCESSOR_MIXIN.equals(mixinClassName)" in plugin
assert "C2ME_BIOLITH_CONFIG_COMPATIBILITY_MIXIN" not in plugin

coremods_path = resources / "META-INF/coremods.json"
assert coremods_path.exists(), "early CoreMod registration missing"
coremods = json.loads(coremods_path.read_text(encoding="utf-8"))
assert coremods.get("mspellcompat_biolith_opencl_guard") == "coremods/mspell_biolith_opencl_guard.js"
script_path = resources / "coremods/mspell_biolith_opencl_guard.js"
assert script_path.exists(), "CoreMod transformer script missing"
script = script_path.read_text(encoding="utf-8")
for token in (
    '"com.ishland.c2me.base.common.config.ConfigSystem$ConfigAccessor"',
    '"methodName": "incompatibleMod"',
    '"openclAccel.enableBiomesAcceleration"',
    '"biolith"',
    '"*"',
    'com/misp/mspellcompat/compat/c2me/BiolithC2MEBatchOptIn',
    'isEnabledForPinnedPair',
    'Opcodes.ARETURN',
    'CoreMod registered the opt-in Biolith guard transformer',
    'CoreMod intercepted C2ME',
    'method.instructions.insert(injected)',
):
    assert token in script, f"CoreMod transformer missing contract token: {token}"
assert 'Java.type("java.lang.System")' not in script
assert 'com.ishland.c2me.base.config.ignoreIncompatibility' not in script
assert 'vanillaWorldGenOptimizations.useEndBiomeCache' not in script

# Source gate still uses the Mixin invoker to access Minecraft's private parameters().
gate = (root / "src/main/java/com/misp/mspellcompat/compat/c2me/BiolithC2MEBatchGate.java").read_text(encoding="utf-8")
accessor = (root / "src/main/java/com/misp/mspellcompat/mixin/c2me/MixinMultiNoiseBiomeSourceAccessor.java").read_text(encoding="utf-8")
assert "mspell$getParameters()" in gate and "source.parameters()" not in gate
assert '@Invoker("parameters")' in accessor
assert "BiolithC2MEBatchOptIn.isEnabledForPinnedPair()" in plugin
assert 'isModVersionExactly("biolith", 3, 0, 14)' in plugin
assert 'isModVersionWithPrefix("c2me_opts_accel_opencl", "0.4.0-alpha.0.124")' in plugin
assert "C2MEOpenCLFastNoiseRegistryMixin" in secondary["mixins"]
assert "MixinC2MEFastNoiseBiomeCopyBinding" in secondary["mixins"]
assert "MixinLevelChunkSectionBiomeAccessor" in secondary["mixins"]

policy = (root / "src/main/java/com/misp/mspellcompat/compat/c2me/BiolithC2MEBatchOptIn.java").read_text(encoding="utf-8")
assert "mspellcompat.experimental.biolithGpuBiomeSelection" in policy
assert "mspellcompat.experimental.biolithC2meBatch" in policy
assert 'BIOLITH_VERSION = "3.0.14"' in policy
assert 'C2ME_VERSION_PREFIX = "0.4.0-alpha.0.124"' in policy
assert "isLegacyAliasActive" in policy
batch_mixin = (root / "src/main/java/com/misp/mspellcompat/mixin/c2me/MixinC2MEBiolithBatchExecution.java").read_text(encoding="utf-8")
diagnostics = (root / "src/main/java/com/misp/mspellcompat/compat/c2me/BiolithC2MEBatchDiagnostics.java").read_text(encoding="utf-8")
assert '@Inject(method = "execute0", at = @At("RETURN")' in batch_mixin
assert "future.whenComplete" in batch_mixin
assert "Array.getLength(mappings) > 0" in diagnostics
assert "c2meBatchExecutionsCompleted=" in diagnostics and "c2meBatchExecutionsFailed=" in diagnostics
print("PASS: early CoreMod and legacy-flag alias share exact-version fail-closed routing; private accessor and source gate remain registered.")
