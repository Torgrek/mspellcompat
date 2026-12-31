#!/usr/bin/env python3
from pathlib import Path
import sys

ROOT = Path(__file__).resolve().parents[1]
fast = (ROOT / "src/main/java/com/misp/mspellcompat/mixin/biolith/MixinBiolithClimateRTreeFastSearch.java").read_text(encoding="utf-8")
original = (ROOT / "src/main/java/com/misp/mspellcompat/mixin/biolith/MixinBiolithClimateRTreeSearchCache.java").read_text(encoding="utf-8")

checks = {
    "fast-path Mixin owns the single cache lookup": fast.count("BiolithSearchResultCache.lookup(") == 1,
    "fallback cache Mixin performs no lookup": "BiolithSearchResultCache.lookup(" not in original,
    "fallback cache Mixin keeps RETURN store hook": '@At("RETURN")' in original and "BiolithSearchResultCache.store(" in original,
    "fallback cache Mixin no longer has HEAD hook": '@At("HEAD")' not in original,
}
failed = [name for name, passed in checks.items() if not passed]
for name, passed in checks.items():
    print(("PASS" if passed else "FAIL") + ": " + name)
if failed:
    sys.exit(1)
print("Biolith single-cache-lookup regression test: all checks passed")
