# Dead-weight cleanup

Date: December 6, 2026. Baseline: `6f1bce3`.

This cleanup follows the repository-wide dead-code review. It preserves the
command, automatic-start extension point, GPU setting, progress setting,
controller callbacks, CPU fallback, and exact seed arithmetic.

## Scope and review corrections

The review identified unused members and build scaffolding, but some of its
broader removal suggestions needed qualification:

- A Maven publication without a remote repository still supports
  `publishToMavenLocal`, which JitPack can consume. Removing that obsolete
  distribution configuration also removes that local publication task.
- The README screenshot is used. It is retained under
  `docs/images/seed-result.png` with a relative README link.
- Historical OpenCL kernels remain useful as independent benchmark and test
  references. They belong in test resources rather than the installed mod.
- The old GPU branch was reachable, contrary to the initial review. Loaded
  roof constraints used `ADD - 2^48` as their offset, while the optimized
  filter required exactly `ADD`. Normalizing offsets modulo `2^48` preserves
  the exact predicate and lets real collected samples select the intended
  bitset path. Unsupported constraints use CPU search.
- `CheckedRandom` supports the seed reversal code through its exposed
  positional seed. Its unused reseeding method can go; the class stays.
- The custom division helper agrees with `Math.floorDiv` for its actual
  positive power-of-two divisors. It is not equivalent for all `long` inputs.
- Java/OpenCL constants and independent expected values in regression tests
  sometimes repeat intentionally. Generating every reference from production
  constants would weaken the checks.

The empty, untracked root file `git` was removed. Generated `logs/` is ignored.
Earlier audit and performance reports remain historical records.

## Removed or consolidated

- Removed the write-only bedrock-rule hash, unused buffer constructor and
  read overload, unused RNG reseeding method, unused imports, and redundant
  `performCheck` overload. Replaced the custom division helper with
  `Math.floorDiv`.
- Reduced Nether constraints from ten record components to the six fields
  actually used. Bounds are computed locally; coordinate hashes are computed
  once. Java roof thresholds now share a single definition.
- Removed the legacy GPU batch wrapper from production. Shared OpenCL support
  handles device selection and source reading; common test support replaces
  benchmark/test helper copies.
- Removed empty mixin configuration, the redundant Shadow packaging setup,
  Maven publication scaffolding, obsolete JDK 17 JitPack setup, and build
  template comments. JOCL remains a Fabric nested dependency. GitHub Releases,
  the sources JAR, and all six opt-in benchmarks remain supported.
- Replaced Gradle property-assignment and execution-time project lookups in
  the touched build configuration with supported forms.

## Verification

Run with JDK 25 from the repository root:

```powershell
.\gradlew.bat clean test check build --offline --console=plain --max-workers=2 --warning-mode=all
```

The clean build matters here: it prevents the moved historical kernel from
remaining in a stale resource output directory. Distribution tests check the
installed bitset kernel, excluded test references, icon, and nested JOCL
classes/native library. Arithmetic, boundaries, worker lifecycle, concurrent
requests, and loaded-sample filter selection are covered by the regression
suite.

The loaded-sample regression specifically guards the offset normalization:
collector observations must enable prepared roof filters, agree with generic
search for the known seed's root, and retain that seed in bitset results.

### Results

- The clean command above completed successfully with all nine actionable
  tasks executed. After final test-review adjustments, `test check build`
  passed again. The final JUnit XML reports 33 tests, zero failures, zero
  errors, and zero skipped tests, including the GPU checks.
- Bounded `benchmarkNetherGpu` and `benchmarkRoofGpu --args=16` runs passed on
  Intel UHD Graphics. The historical reference and optimized kernels each
  returned 259 candidates for their bounded domain. The roof comparison
  returned the same 45 exact candidates from DFS and bitset filtering over
  65,536 root prefixes.
- Fresh `Bedrock-Seedcracker-v0.0.8.jar` inspection confirmed that
  `assets/bedrockcracker/roof-filter.cl` is its only OpenCL source. JOCL classes
  and the Windows native library remain in the nested dependency; mixin
  configuration, historical kernels, and benchmark/test helpers are absent.
  The sources JAR was also produced.
- Gradle task inspection confirmed all six opt-in benchmarks remain and
  obsolete publishing and Shadow tasks are absent. Independent Java/build
  and OpenCL reviews found no further actionable issues. `git diff --check`
  passed.

Verification covered bounded searches and packaging. An exhaustive 48-bit
benchmark and an interactive Minecraft session were not run. Existing JDK
native-access, deprecated-API, and `Unsafe` warnings remain in Gradle,
dependencies, and the client test fixture. Gradle task listing also emits an
injected-Project deprecation warning; the clean build succeeds.
