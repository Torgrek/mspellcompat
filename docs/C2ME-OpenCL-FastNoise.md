# C2ME OpenCL / Lithostitched FastNoise — test notes

## Purpose

This experimental overlay addresses the logged failure in C2ME OpenCL `0.4.0-alpha.0.124+1.21.1` where `OpenCLCGenRegistry` rejects Lithostitched's `GenericFastNoiseNode`. It registers an emitter at the end of C2ME's OpenCL registry class initialization and emits OpenCL C for the node's three coordinate expressions and FastNoiseLite state.

## Alpha.7 kernel-side invariant precomputation

For each emitted noise node, MSpellCompat computes the FastNoiseLite fractal-bounding coefficient once during OpenCL code generation. It uses Java `float` arithmetic with the same accumulation order as the previous OpenCL helper and emits the result as an exact hexadecimal float literal. The OpenCL noise helper receives the precomputed value, so it no longer runs the invariant normalization loop for every coordinate evaluation. The noise algorithms, transforms, octave accumulation and per-octave amplitudes are otherwise unchanged. The effect on end-to-end performance must be measured; OpenCL compiler constant-folding may already eliminate some of this work.

This optimization does not enable Biolith biome acceleration. C2ME's compatibility guard remains untouched.

## Required configuration

- Keep `vanillaWorldGenOptimizations.enableBuiltinDFCIntegrations = "default"` (enabled). Setting it to `false` prevents the relevant Lithostitched integration from producing the AST node handled by this patch and can leave the original `FastNoiseDensityFunction` as an unsupported delegate.
- Keep `[openclAccel].enabled = "default"` (enabled).
- For a GPU-only validation run, do not set `allowIncompatibilityFallback = "true"`; otherwise an unsupported node may be allowed to fall back away from OpenCL, invalidating the GPU test.
- No mod should be removed and no existing Mixin config should be replaced.

## Supported scope

- 3D FastNoiseLite v1.1.1 standard noise algorithms: `OpenSimplex2` (`noise_type=0`), `OpenSimplex2S` (`1`), `Cellular` (`2`), `Perlin` (`3`), `ValueCubic` (`4`) and `Value` (`5`).
- `Perlin`, `ValueCubic` and `Value` use the FastNoiseLite float-coordinate path, 32-bit lattice hashing, the 3D gradient table where applicable, the original interpolation functions, and the original normalization constants.
- Frequency, seed, 3D rotation, octave count, lacunarity, gain, weighted strength and ping-pong strength fields are passed to the OpenCL helper. Cellular distance functions, return types and jitter are read only for `Cellular`.
- Domain-warp operations are not handled by this emitter. Any other unsupported AST node continues through C2ME's normal incompatibility handling; do not enable permissive fallback for a GPU-only validation run.
- A successful game startup alone is not sufficient. Confirm the log reports registration of the MSpell emitter and no `Unknown class ... GenericFastNoiseNode` or `Unsupported density function type ... FastNoiseDensityFunction` message.

## Test procedure

1. Back up the entire MSpellCompat source tree and use a copied/test world. Do not test initial terrain changes on the production world.
2. Build the project with its complete local Gradle Wrapper in the development environment.
3. Run a small Chunky area first. Inspect the log for `Registered Lithostitched FastNoise OpenCL emitter for OpenSimplex2/OpenSimplex2S/Cellular/Perlin/ValueCubic/Value` and successful OpenCL code generation for `minecraft:overworld`.
4. Check several representative coordinates against a CPU-generated reference with the same seed and worldgen data. Stop if terrain features differ materially, the driver errors, or OpenCL compilation fails.
5. Measure chunks per second only after the parity check. This candidate has no verified performance figure or terrain-parity result. Validate generated terrain against the same FastNoiseLite configuration on CPU before using long Chunky runs.

## Rollback

Remove `src/main/java/com/misp/mspellcompat/compat/c2me/OpenCLFastNoiseCompat.java`, `src/main/java/com/misp/mspellcompat/mixin/c2me/C2MEOpenCLFastNoiseRegistryMixin.java`, `src/main/resources/assets/mspellcompat/c2me/fastnoise_opencl.cl`, and `src/main/resources/mspellcompat-c2me-fastnoise.mixins.json`. Remove only the `[[mixins]] config="mspellcompat-c2me-fastnoise.mixins.json"` block from `src/main/resources/META-INF/neoforge.mods.toml`. Restore the previous `gradle.properties`, README, changelog, and third-party notice if reverting the candidate version wholesale.

## Verification limitations

The source archive used as a base does not include `gradle/wrapper/gradle-wrapper.jar` or `gradle/wrapper/gradle-wrapper.properties`, and no system Gradle installation is available in this environment. Therefore the full project build and runtime Mixin application have not been verified here.


## Per-node OpenCL specialization (alpha.8)

Each distinct FastNoise AST configuration is emitted as a generated `static inline` wrapper whose only runtime inputs are the three coordinates. Seed, frequency, algorithm, coordinate rotation, fractal mode, octave count, normalization, lacunarity, gain, weighted strength, ping-pong strength and Cellular options are compile-time literals in that wrapper. Identical configurations in the same generation context reuse the same wrapper. A context is limited to 4096 unique wrappers; after the limit, the emitter falls back to the existing generic helper call.

The dispatcher for the six algorithms is expressed inline so the OpenCL compiler can fold the constant algorithm selector after inlining the wrapper. The underlying FastNoise formulas and arithmetic order are unchanged. This is a compiler-specialization opportunity, not a claim that every vendor driver will produce faster machine code; benchmark on the target GPU.


## Alpha.8.1 Biolith Mixin hotfix

This hotfix does not modify the OpenCL emitter or its kernel. It only replaces the Biolith 3.0.14 result-cache accessor with optional injections around the existing Biolith RTree search method.


## Alpha.9 direct specialization

Alpha.9 emits one direct algorithm path per FastNoise node. Noise type and coordinate rotation are selected at code-generation time, rather than passing runtime selector values through the generic dispatcher. FBm, Ridged and PingPong fractal modes are emitted as explicit octave steps for up to eight octaves. Non-fractal modes emit one direct algorithm call. Configurations with more than eight fractal octaves use the existing generic helper.

Specialized function source is capped at 512 KiB per C2ME code-generation context, in addition to the 4096-function cap. When either cap is reached, remaining nodes use the existing generic emitter call; this bounds generated-source growth without changing their noise settings.

This changes the generated source shape, not the FastNoiseLite formulas. The standalone test compiles 72 algorithm/fractal/rotation variants with Clang OpenCL 1.2 and inspects optimized LLVM IR to ensure the direct test kernel no longer needs the generic noise dispatcher. That compiler check is not a substitute for NVIDIA-driver compilation, device-side CPU/GPU parity or a game benchmark. No new C2ME GPU stage is added; Biolith remains on the existing CPU-compatible path.


## Alpha.12.1 NeoForge API name hotfix

The initial alpha.12 bridge used the intermediary/Yarn-style method names `getStatus()` and `setStatus()` for `ProtoChunk`. NeoForge 1.21.1 Mojmap exposes these operations as `getPersistedStatus()` and `setPersistedStatus()`. Alpha.12.1 updates the bridge and its standalone test to use the NeoForge/Mojmap names; the status semantics and copy algorithm are otherwise unchanged.

## Alpha.12 — Fast Noise 1.0.13 biome copy hook

The runtime log for C2ME OpenCL `0.4.0-alpha.0.124+1.21.1` showed that the block-output overload was found while the biome-output overload lookup failed. C2ME resolves this overload by the exact descriptor `(StaticCache2D, Holder[], IntBuffer, ChunkPos, int)void`.

Fast Noise's published source implements the corresponding biome copy as a batch traversal: it reads the GPU `IntBuffer` in `[section][quartY][batchQuartZ][batchQuartX]` order, maps indices through the biome mapping array, writes each 4×4×4 quart volume into a chunk section, and advances the chunk to `BIOMES` status. Alpha.12 adds the expected overload to the Fast Noise target class through an optional Mixin and reproduces this layout. Where the public Fast Noise `FastNoisePaletteHelper.pack` method is available, the bridge reuses it so the fast palette-packing implementation remains in use; the fallback uses `PalettedContainer.recreate()`, acquires the container's write lock, writes the 64 quart entries through `set()`, releases the lock, and replaces the section's biome container through a Mixin accessor. The hot buffer-copy loop uses precomputed row/section offsets rather than recalculating and validating all six coordinates for every quart cell.

The mixins are enabled only for Fast Noise `1.0.13+1.21.1` and C2ME OpenCL `0.4.0-alpha.0.124`. No third-party JAR is modified or redistributed. The fix does not disable C2ME's Biolith incompatibility guard. With Biolith loaded, actual GPU biome generation remains unavailable until a separate Biolith-compatible GPU implementation exists.

### Alpha.12 validation

The standalone Java 21 test checks that the buffer-index mapping is gap-free and non-overlapping for batch sizes 1, 2, and 4 across multiple sections. Runtime Mixin application, successful `Biomes` binding, GPU execution, terrain parity, and Chunky CPS remain unverified until tested in the game.


## Biolith 3.0.14 R-tree CPU fallback optimization

Alpha.13.3 adds a separately version-gated fast path around Biolith's dynamically-added `Climate.RTree.biolith$searchTreeGet` method. It only handles the `VanillaCompat` `Node::distance` method-reference metric used by Biolith's normal biome lookup. It walks the existing vanilla R-tree depth-first, with a reusable per-worker index stack and cached previous best/second-best leaves as initial bounds. The code reads the existing `root`, `children` and `value` fields and calls the existing `Node.distance(long[])`; it does not change the tree, biome data, distance metric or C2ME code.

The fast path is limited to Biolith 3.0.14. If reflection, node access, metric identity or tree shape does not match, MSpellCompat leaves the original Biolith search active. `BiolithFittestNodes` is reconstructed with the same leaf/distance pair semantics. The algorithm adaptation files are LGPL-3.0-or-later.

This optimization addresses CPU fallback cost only. C2ME OpenCL still does not accelerate the Biolith biome-selection stage; its compatibility guard is deliberately unchanged.
