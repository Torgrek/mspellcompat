# C2ME world-generation performance work

## JFR / GPU baseline — 2026-12-28 (captured with FastNoise still installed)

The 120-second Java Flight Recorder capture (`MSpellAlpha10.jfr`) was made during Chunky Overworld generation. It predates the user's plan to remove FastNoise from the test set, so it is a diagnostic snapshot of the earlier configuration, not the clean post-removal baseline. `jdk.ExecutionSample` recorded 42,300 samples. Percentages below are top-frame sample shares; stack-frame counts are not exclusive and must not be added together as if they were elapsed-time shares.

Top-frame CPU sample counts:

| Method | Samples | Share |
|---|---:|---:|
| `PalettedContainer.get` | 4,172 | 9.86% |
| `Climate.RTree.biolith$searchTreeGet` | 2,552 | 6.03% |
| `WorldGenRegion.getBlockState` | 2,229 | 5.27% |
| C2ME DFC `SplineNormalNode` | 1,979 | 4.68% |
| `SurfaceRules.TestRule.tryApply` | 1,966 | 4.65% |
| `SplineSupport.findRangeForLocation` | 1,189 | 2.81% |
| `DensityFunctions.HolderHolder.compute` | 1,109 | 2.62% |
| `Flowing Fluids PlugWaterFeature.plugAround` | 729 | 1.72% |

Additional stack-wide observations:

- `SurfaceRules.SequenceRule.tryApply` appeared in 10,273 stacks and `NoiseBasedChunkGenerator.buildSurface` in 9,244. These are broad vanilla surface-generation call paths, not a single isolated mod hook.
- Quark `BigStoneClusterGenerator` placement checks appeared in roughly 2,500 sampled stacks (`canPlaceAt` / `canPlaceBlock`). The exact installed Quark artifact/version is required before any Mixin can be designed safely.
- `LevelChunkSection` calls wrapped by AsyncParticles appeared in about 4,117 stacks. This identifies a call path, not proof that AsyncParticles itself is the expensive operation. Do not disable or rewrite it from this profile alone.
- Flowing Fluids `PlugWaterFeature` source scanning is visible, but its `plugAround` top-frame share is about 1.72%. The feature preserves fluid-boundary behaviour; disabling it would not be a safe performance fix.
- Biolith still spends measurable CPU in its R-tree lookup. The capture does not provide a reliable cache hit ratio for MSpellCompat's exact-query cache; do not assume that the cache is helping or hurting without counters or a controlled before/after profile.
- Allocation samples attributed a large estimated allocation weight to `Long2ObjectOpenHashMap.clone()` in `SkyLightSectionStorage` / `LayerLightSectionStorage`. JFR allocation weights are statistical estimates, not simultaneously live memory. Altering light-engine snapshot semantics is unsafe without a dedicated correctness proof.
- Total GC pause time was about 238 ms over 120 seconds; this capture does not point to stop-the-world GC as the main bottleneck.

The accompanying `nvidia-smi` one-second samples showed mostly 15–35% GPU utilization, intermittent peaks, and frequent short drops. Memory-controller utilization was 1–2%, with about 4.8 GiB VRAM allocated. This indicates bursty GPU activity but does not, by itself, identify which CPU stage is starving OpenCL.

### Confirmed boundaries and next investigation

- Alpha.13.5's baseline leaves C2ME's blanket Biolith compatibility guard untouched. Alpha.13.6 is a test-only exception: it bypasses that guard only for `openclAccel.enableBiomesAcceleration` and only feeds the GPU a finalized Biolith parameter tree when TerraBlender and replacement/sub-biome overlays are absent. When overlays exist, or internal state cannot be inspected, it returns C2ME's no-tree path so biome selection remains on CPU. This per-source fallback has not yet been verified in a full runtime; use only a disposable world and roll back if C2ME logs an option-disable, Mixin error, biome anomaly, or crash.
- The C2ME `ChunkDataEvent.Save` warning names Architectury and Ecliptic Seasons listeners. It concerns a chunk-save/serialization optimization path, not proof of a world-generation GPU-stage failure. Do not bypass these listeners; they may persist mod chunk data.
- Alpha.13.5 corrects two wiring mistakes discovered in the alpha.13.4 runtime log: Icy's actual mod ID is `icys_better_horses`, and the two unknown-attribute warnings are emitted from the synthetic Runnable lambda inside `AttributeMap.load`, not from `load` itself. The updated build adds a source-level redirect plus output-only fallback filters on the two exact loggers; runtime logs must distinguish the source-skip marker from the filter-install marker. This does not change attribute NBT, horse spawning, worldgen behavior or CPS.
- The TMRV/Create `An interpreter is already registered` messages are client-side JEI/EMI subtype registration errors and are separate from Chunky world-generation throughput. TMRV 0.9.0 advertises configurable plugin disabling, but its exact config schema has not been verified from the user's installed binary; no guessed config or global ERROR suppression should be shipped.
- For a meaningful post-FastNoise baseline, capture a new JFR and GPU CSV after FastNoise is removed from the test instance. Keep the same seed, Chunky area, Java runtime, worker settings and remaining mod versions.
- Before modifying the Biolith, Quark, AsyncParticles, Flowing Fluids, or TMRV paths, inspect the exact installed JAR/version and verify the corresponding method descriptors. The current profile is sufficient to prioritize investigation, not to justify broad mixins.


## Alpha.13.1 runtime binding hotfix

The first Fast Noise biome-copy patch did not apply: Mixin rejects a newly-added non-private static method. Alpha.13.1 no longer modifies `FastCopyBufferDataIntoChunks`; it redirects C2ME's `MethodHandles.Lookup.findStatic` call for the exact expected biome-copy signature to `FastNoiseBiomeCopyBridge.copyData`. The runtime log must show the redirect marker and then C2ME's successful `(Biomes)` binding. If those messages are absent, do not claim the binding or a performance improvement.

The Log4j filter also attaches to active configurations after reconfiguration and checks parameterized templates as well as formatted messages. The Quark optimization emits a one-time activation marker. These markers are diagnostics, not performance claims.

## Implemented in 0.1.10-alpha.13 — Quark block replacement predicate

The previous JFR showed `Quark BigStoneClusterGenerator.canPlaceBlock` in roughly 2,500 sampled stacks, with `BiPredicate.lambda$or$0` frequently at the top of a sample. Quark 4.1-491 builds `BigStoneClustersModule.blockReplacePredicate` by repeatedly composing predicates for its configured replaceable blocks. MSpellCompat now rebuilds that field after Quark's own configuration handler using an `IdentityHashMap<Block, RuleSet>`, which keeps the existing `Block` identity comparisons and unions duplicate block rules.

The optimization is gated to Quark 4.1-491. It retains unresolved-entry skipping, the `Blocks.AIR` exclusion, no-dimension rules, multiple dimension-specific entries, null-level rejection for dimension-bound rules, and the same dimension `location().toString()` comparison. It does not cache or skip world block reads and does not change cluster generation or placement order. Standalone parity tests compare it with a replica of the original composed `BiPredicate` behavior. The JFR predates alpha.13, so actual hit rate and CPS improvement are not yet measured.

## Implemented in 0.1.10-alpha.9 — direct FastNoise OpenCL specialization

The Lithostitched FastNoise emitter now generates a concrete OpenCL function for each unique node configuration. The selected algorithm (OpenSimplex2, OpenSimplex2S, Cellular, Perlin, ValueCubic or Value) and the supported 3D coordinate transform are emitted directly. FBm, Ridged and PingPong accumulation is expanded into explicit octave operations for up to eight octaves, removing per-sample algorithm/fractal selection and the octave loop from those specializations. Non-fractal nodes use one direct algorithm call.

To keep driver compilation and native-code memory bounded, each C2ME code-generation context is limited to 4096 specializations and 512 KiB of generated specialized-function source. Configurations exceeding either cap, or fractal configurations with more than eight octaves, use the existing generic FastNoise helper path with all original settings. The helper formulas and the C2ME GPU stage are not replaced.

The standalone verification compiled 72 generated algorithm/fractal/rotation combinations with Clang 17 as OpenCL 1.2, checked six exact fractal-normalization fixtures, and found no generic `mspell_fnl_noise3d` dispatcher reference in the optimized LLVM IR for the direct-specialization fixture. This is a compiler-level structural check only: actual NVIDIA OpenCL build, CPU/GPU numerical parity, C2ME in-game registration and Chunky CPS remain unverified. It does not enable Biolith GPU biome generation or add another GPU stage.

## Implemented in 0.1.10-alpha.6 — experimental Biolith repeated-query cache

The optional Biolith integration injects at the HEAD and RETURN of Biolith 3.0.14's dynamically-added `Climate.RTree.biolith$searchTreeGet` method. It keeps a bounded 64-slot direct-mapped cache per world-generation thread. A cache hit requires the same RTree object, the same distance-metric object identity, and an exact match of all six climate coordinates. On a hit, the cached immutable `BiolithFittestNodes` result is returned; on a miss, the method's original body executes unchanged and its result is stored on return. Cache collisions only cause a normal search, never an approximate result.

Biolith 3.0.14 passes the non-capturing `TreeNode::getSquaredDistance` method-reference metric. The cache uses the metric object identity as part of the exact key; if the runtime creates a different instance, it safely misses rather than reusing a result from another metric. The cache key includes RTree identity so datapack reloads or different biome sources do not share results. A lifecycle epoch advances on server shutdown; each worker clears its own entries lazily on the next query. It does not cache `getEndBiome`, mutate Biolith's tree, or alter nearest/second-nearest selection. This is a CPU fallback optimization, not GPU biome acceleration. Its benefit depends on repeated identical queries; measure hit rate and JFR/CPS before considering it for release. If exact coordinate repeats are rare, the extra key check may make this path slightly slower.

Biolith API compile dependency is development-only; no Biolith classes are bundled and the result-cache Mixin is enabled only with Biolith 3.0.14. The separate target-array redirect retains its existing 3.0.14+ gate.


## Implemented in 0.1.10-alpha.5

### C2ME / Lithostitched FastNoise GPU coverage

The optional OpenCL emitter now handles all six standard 3D FastNoiseLite noise types exposed by the node: OpenSimplex2, OpenSimplex2S, Cellular, Perlin, ValueCubic and Value. This prevents those three additional algorithms from being rejected by this emitter when they occur in the density graph. It does not create new C2ME GPU stages and may not change CPS if the current datapacks do not use the added types. CPU/GPU terrain parity remains to be verified in-game.

## Previously implemented in 0.1.10-alpha.4

### Biolith 3.0.14+ — reusable target-point buffer

The optional redirect in `Climate.RTree.biolith$searchTreeGet` replaces the per-query `Climate.TargetPoint.toParameterArray()` allocation with a seven-long buffer held in a `ThreadLocal`. It writes the six climate coordinates in the vanilla order: temperature, humidity, continentalness, erosion, depth, weirdness, followed by the required zero offset dimension. Minecraft 1.21.1's climate R-tree uses seven-dimensional parameter spaces even though `TargetPoint` exposes six climate coordinates; omitting the final zero causes `Climate.RTree.Node.distance` to access index 6 of a six-element query array. The Biolith tree traversal and its selection rules are not replaced. The buffer is isolated per world-generation worker thread and consumed synchronously during the query.

The target-point buffer removes the per-query climate array allocation. Alpha.13.3 adds a separate traversal optimization for the confirmed `SimpleArrayIterator` allocation hotspot; see the section below. Neither change is a GPU port. C2ME's biome stage remains disabled by its Biolith compatibility guard.

## Implemented in 0.1.10-alpha.3

### Flowing Fluids 2.0.3+ ignored-fluid tag cache

JFR profiling showed repeated `Holder.is(TagKey)` calls inside Flowing Fluids' `FFConfig.isTaggedIgnored(Fluid)` path, reached from `PlugWaterFeature`'s source scan. The compatibility patch caches only the result of the `flowing_fluids:ignored` membership check for each Fluid instance. The map is replaced on NeoForge `TagsUpdatedEvent`.

The patch deliberately does not cache `FFConfig.isFluidAllowed` as a whole: `fluidBlacklist` is checked by the upstream method on every call and remains live. The optimization is disabled for Flowing Fluids before 2.0.3.

## Profiled targets and pending work

### Biolith 3.0.14 — iterator/traversal allocations

JFR showed repeated `SimpleArrayIterator` and iterator-array allocations in `Climate.RTree.biolith$searchTreeGet`, reached through `VanillaCompat.getBiome` from C2ME's `genBiomesFallback`. Alpha.13.3 adds an exact-version-gated allocation-reduced depth-first traversal for Biolith's `VanillaCompat` `Node::distance` metric. It uses reusable per-worker traversal arrays and the previous query's best two leaves as initial bounds, rather than constructing one iterator at each branch. Other metric implementations, unexpected tree nodes and excessive nesting return to Biolith's original method. The adaptation is LGPL-3.0-or-later and identified in `THIRD_PARTY_NOTICES.md`.

The standalone harness compares 1,000 randomized queries against exhaustive depth-first selection and checks both result leaves and distances, including duplicate biome keys, repeated use of the same search state and single-leaf trees. This establishes algorithm-level parity against the expected traversal contract; it does not prove that the real 3.0.14 Mixin is applied or that biome distribution/CPS is unchanged in the game. Confirm the runtime activation marker and capture a comparable JFR after installing the build. C2ME's Biolith biome-stage guard remains untouched: this optimization reduces the CPU fallback cost and does not run Biolith's biome selection on the GPU.

### Lithostitched 1.8.1 — `ParameterMap.matches` / `ForcePlacement.matches`

JFR attributed boxed `Double` allocations to this numeric constraint-matching path. A primitive comparison patch is pending exact source/bytecode inspection. It must preserve inclusive/exclusive range behavior, absent-parameter handling, and every comparison boundary. No global mutable scratch buffer is allowed because biome queries run concurrently.

### Vanilla/C2ME lighting and surface generation

The sampled `Long2ObjectOpenHashMap.clone()` allocations came from vanilla light-storage map copies in the Light Engine. `SurfaceRules.TestRule.tryApply` and `PalettedContainer.get` samples are mixed across several callers and are not sufficient to justify a broad Mixin. These are not modified in this patch. MSpellCompat does not bundle, depend on, or configure ScalableLux. The light-engine internals remain untouched because changing snapshot/copy semantics would risk lighting correctness. Collect deeper call-stack samples before attempting any SurfaceRules/PalettedContainer patch.

## Test protocol

1. Back up the current JAR and use a copied world.
2. Start with Flowing Fluids 2.0.3 and confirm MSpellCompat starts with no Mixin application error.
3. Generate a small new Chunky area, then reload datapacks and repeat. Include a test fluid in and out of `flowing_fluids:ignored` to verify tag invalidation.
4. Change Flowing Fluids' ignored-fluid list through its supported settings and verify the blacklist remains effective without a tag reload.
5. Capture JFR using the same Chunky area, worker configuration, Java runtime, seed and mod set as the baseline. Compare `FFConfig.isTaggedIgnored`, `Holder.Reference.is(TagKey)` / `SetN.probe`, `Climate.TargetPoint.toParameterArray`, allocation samples and Chunky CPS.
6. Confirm Biolith's `biolith$searchTreeGet` redirect applies. If it does not, keep the rest of the mod running and report the Mixin application message.
7. Treat a performance result as unverified until repeated same-area captures show the expected reduction without worldgen or fluid-behaviour differences.

## Rollback

Remove `flowingfluids.MixinFlowingFluidsIgnoredTagCache` from `src/main/resources/mspellcompat.mixins.json`, remove `MixinFlowingFluidsIgnoredTagCache.java` and `FlowingFluidsIgnoredTagCache.java`, remove the listener registration/import from `MSpellCompat.java`, and remove the corresponding gate and version helper from `CompatMixinPlugin.java`. This leaves the existing Flowing Fluids compatibility integrations and C2ME OpenCL bridge intact.


## Biolith 3.0.14 cache application

The optional Biolith query cache is injected directly at the HEAD/RETURN of Biolith's dynamically-added `Climate.RTree.biolith$searchTreeGet` method. The former accessor Mixin used an `Object` parameter and therefore searched for a method descriptor that does not exist: Biolith's method takes the package-private `Climate.DistanceMetric` type. The accessor was removed. The replacement injects with `@Coerce Object` callback parameters and does not invoke or replace Biolith's search on a miss. Mixin priority 1200 applies after Biolith's default-priority 1000 mixin, and both injections are optional (`require = 0`) and version-gated to Biolith 3.0.14.


## Lithostitched 1.8.1 biome injector matching (alpha.10)

The uploaded published JAR was inspected with `javap`. Its `ParameterMap.matches` uses `Either.map` to turn a climate `Long` or a density-function result into `Double`, then boxes the value again for `InclusiveRange.isValueInRange`. Alpha.10 snapshots the existing map entries at construction and after `mapAll`, preserving iteration order. Climate parameter values are read directly from the six `Climate.TargetPoint` primitive accessors and divided by `10000.0d`; range checks use `Double.compare` to preserve `Double.compareTo` ordering semantics. Density values continue using the existing per-query `HashMap<DensityFunction, Double>` cache. This is a CPU-side allocation optimization in Lithostitched's biome injection path, not a new GPU biome implementation.

The Mixin is gated to Lithostitched 1.8.1 and uses optional injections. The optimized path is enabled only after a successful `mapAll` snapshot rebuild; unknown parameter key shapes disable it. An unmatched Mixin signature leaves the original implementation active.


## Startup regression isolation (alpha.13.2)

The Quark Big Stone predicate Mixin and MSpellCompat global log-filter installation are disabled for this diagnostic candidate. They were not proven to be the root cause; this isolates two changes introduced/expanded in the alpha.13 patch series. The C2ME/Fast Noise biome-copy redirect remains enabled. Do not compare CPS in this candidate; first verify whether the client starts and the config-loading crash is gone.


## Alpha.13.14 runtime diagnostics

`biolith_search_diagnostics` is an opt-in setting in `config/mspellcompat-server.toml`. When enabled, MSpellCompat aggregates exact-cache hit/miss/slot-replacement counts and the custom allocation-reduced R-tree search duration/distance evaluations. A summary is emitted on server stop. Keep it disabled for clean CPS comparisons because timing and counters add overhead.

Interpretation:

- A very low `cacheHitRate` means increasing cache capacity is unlikely to improve generation; compare the hit benefit against the added key checks.
- High `fastSearchAvgUs` or large `avgDistanceEvaluationsPerSearch` points to the custom R-tree traversal as a target for deeper optimization.
- `fastSearchFallbacks` counts queries for which the custom path declined and original Biolith search remains in control.

The C2ME warning about `ChunkDataEvent.Save` names third-party listeners from Architectury and Ecliptic Seasons. MSpellCompat does not own those subscribers. Suppressing C2ME's compatibility guard or patching the event listeners without inspecting their save semantics could compromise chunk persistence; this build intentionally leaves them unchanged.

The Sable message for `create_connected:copycat_wall` comes from Sable's own physics-property loading. The block ID is not registered in the current mod list, so MSpellCompat cannot assign that block physics. Sable: Weighted (https://modrinth.com/project/QyIhOSai) specifically documents a fix for this class of startup log spam; treat it as a separate optional modpack-level compatibility choice, not a MSpellCompat code fix.


## Alpha.13.19: C2ME guard policy

MSpellCompat does not modify `config/c2me.toml`. By default, the C2ME Biolith compatibility guard remains fully active. To test C2ME's base MultiNoise GPU selector despite Biolith 3.0.14 being blocklisted, add the JVM property `-Dmspellcompat.experimental.biolithGpuBiomeSelection=true` to a **copied Modrinth test profile**. This changes only MSpellCompat's narrow handling of `openclAccel.enableBiomesAcceleration` + `biolith` + `*`; it does not change `allowIncompatibilityFallback`, `disableBuiltinDeviceBlocklist`, or `vanillaWorldGenOptimizations.useEndBiomeCache`.

Without that JVM property, C2ME's original guard runs as shipped. The property is deliberately not a regular Forge config option because C2ME evaluates its guard during early bootstrap, before MSpellCompat's `ModConfigSpec` is reliably loaded. The per-tree Biolith safety gate still fails closed, but this experiment does not implement GPU-side sub-biome/replacement semantics. Do not use the bypassed path for a world that will be kept.


## Alpha.13.30 — C2ME-owned biome batch path for safe Biolith trees

Alpha.13.29 runtime counters demonstrated that the separate MSpellCompat per-query queue was the wrong architecture: it submitted a full row of distances for each climate target, yet about 98.65% of lookups returned to CPU; fewer than 6% of computed scalar distances were consumed by Biolith's original R-tree. The C2ME OpenCL module already owns a batched biome/noise context and a device queue, and its blanket Biolith compatibility guard disabled its built-in biome selector. The new opt-in integrates at C2ME's code-generation boundary rather than creating another queue.

When `-Dmspellcompat.experimental.biolithC2meBatch=true` is set and the exact C2ME OpenCL 0.4.0-alpha.0.124 / Biolith 3.0.14 pairing is present, one narrowly scoped early Mixin rewrites only the `incompatibleMod("biolith", "*")` arguments at `Config.<clinit>`, deferring C2ME's Biolith incompatibility decision for `openclAccel.enableBiomesAcceleration`; a second Mixin validates each compiled MultiNoise source. The validation calls the existing fail-closed `BiolithGpuSafety` request/overlay check and compares the unique registry-key set of the finalized `MultiNoiseBiomeSource.parameters()` against C2ME's compiled biome mapping. A source is allowed to use C2ME's native batch kernel only when both checks pass. On any active replacement/sub-biome overlay, TerraBlender compatibility, mapping mismatch, unknown field shape, or reflection failure, `biomeMappings` is set to null so C2ME takes its existing CPU BiomeSource fallback for that source, while the rest of the C2ME batch (noise/terrain) remains on C2ME's own GPU queue. No C2ME implementation code is copied into MSpellCompat.

The legacy MSpellCompat per-query Biolith GPU mixins are explicitly disabled while `biolithC2meBatch` is set. This prevents a second OpenCL queue from running alongside C2ME. Runtime counters separate config bypass, source eligibility, per-source CPU gate, total C2ME batch executions, and a one-in-128 sample of actual batch mapping availability. The sample is diagnostic rather than an exact counter of GPU kernel completions.

This is a safe foundation for sources whose Biolith parameter tree requires no extra replacement/sub-biome selection. It is not yet a full GPU port of Biolith's overlay semantics, and no performance multiplier is claimed. Verify source-level eligibility and sampled mapped batches in `latest.log`, compare biomes against a CPU baseline on a disposable seed, then benchmark equivalent Chunky regions. A full Gradle build and in-game NVIDIA validation have not been performed in the development container.
