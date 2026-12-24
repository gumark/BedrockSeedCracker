# Repository audit

This report records the earlier correctness audit. Subsequent dead-code,
packaging, and build changes are recorded in [CLEANUP.md](CLEANUP.md); source
line numbers and distribution contents below describe the earlier revision.

Date: December 5, 2026. Scope: the entire BedrockSeedCracker repository,
including all 20 original Java source files, the OpenCL kernel, packaging
metadata, Gradle configuration, and CI workflows. Baseline: `a9cc606`.

## Outcome

Seven confirmed defect groups were reproduced and fixed in separate commits.
One measured optimization was committed separately. Added regression coverage
contains 20 test invocations across nine test classes. The latest completed
`test check build` run passed all 20, with zero failures, errors, or skips,
including actual execution of the bounded production OpenCL kernel.

No commits were pushed. The pre-existing, untracked zero-byte file named
`git` was left untouched. No unrelated cleanup or API/configuration redesign
was performed.

## Baseline and method

The initial build under the default JDK 21 failed because the project requires
JDK 25. With the cached JDK 25.0.4.1, the original `test check build` succeeded,
but `test` was `NO-SOURCE`: there was no regression suite. JUnit 5 was added as
a test-only dependency in `faa0ee6` alongside deterministic RNG and reversal
tests. Existing production dependency versions were retained.

Review and changes followed recon, failing reproductions, focused fixes,
measured optimization, and verification. Each confirmed fix was followed by
its regression tests and the complete suite/build. CPU and GPU interval fixes
share one commit because they correct the same LCG interval defect on the
two execution paths. Worker failure and interruption share one lifecycle fix.

## Confirmed bugs

Locations below refer to the resulting source; regression names identify
the failing-before/passing-after proofs.

| Severity | Bug and source location | Reproduction and correction | Commit |
| --- | --- | --- | --- |
| High | Incorrect bedrock probability boundary, `src/main/java/me/miran/bedrockcracker/cracker/util/Helper.java:37` | `HelperBoundaryTest` failed at exact 24-bit float boundaries for roof, Nether floor, and overworld floor. Match Minecraft's float-versus-double comparison using `ceil(probability * 2^24)`. | `4aab27d` |
| High | CPU/GPU candidate rejection at interval boundaries and wraparound, `src/main/java/me/miran/bedrockcracker/cracker/nether/AbstractNetherCracker.java:84` and `src/main/resources/assets/bedrockcracker/cracking.cl:30` | `NetherBoundsTest` and actual `GpuKernelTest` execution disagreed with brute force. Use half-open intervals on the 2^48 ring, the exact roof threshold, and the LCG `+11` in the kernel. CPU interval rotation is at `AbstractNetherCracker.java:109`; unsigned kernel constants start at line 1. | `77a4b4d` |
| Medium | Installed distribution lacked the JOCL dependency, `build.gradle:33` | `DistributionTest.fabricDistributionIncludesJoclClassesAndNativeLibrary` failed because the built JAR lacked Fabric nested-JAR metadata for JOCL. Include the existing JOCL dependency in the distribution; verify metadata, classes, and its Windows native library. | `1d90b0b` |
| Medium | Queued chat used a disconnected/replaced player, `src/main/java/me/miran/bedrockcracker/BedrockCracker.java:76` | Both `ChatLifecycleTest` cases failed before the fix. Capture the original player and recheck its identity on the client thread before sending. This prevents the disconnect exception and drops previous-connection messages. | `c13a4c2` |
| High | CPU worker failures stranded the coordinator; coordinator interruption abandoned workers, `src/main/java/me/miran/bedrockcracker/cracker/nether/DefaultNetherCracker.java:50` | Two `CpuWorkerTest` reproductions force a worker exception and interrupt the coordinator. Always decrement the latch, propagate the first failure, signal cancellation, join workers, and restore the coordinator's interrupt status. | `58e07ca` |
| High | Overlapping requests entered the shared cracker concurrently, `src/main/java/me/miran/bedrockcracker/BedrockCracker.java:91` | `ConcurrentCrackTest` initially failed with "Duplicate request started another blocking search". An atomic gate admits one world-seed search and releases in `finally`. The same test verifies that a subsequent retry runs. Shared GPU kernel/buffer corruption is a risk of overlap; the test proves concurrent entry, not a native-driver crash. | `326f0b5` |
| Low | Fabric's declared icon was missing at its metadata path, `src/main/resources/fabric.mod.json:14` | `DistributionTest.declaredIconExistsInDistribution` failed on `assets/bedrockcracker/icon.png`. Point metadata at the already-packaged `icon.png`. | `ab8fbe6` |

## Measured optimization

Commit `8da4e4a` caches the invariant overworld bedrock-rule hash in
`src/main/java/me/miran/bedrockcracker/cracker/OverworldCracker.java:15`, instead
of hashing the same rule for every candidate. It preserves Minecraft's RNG
call order and uses the game's existing hash-combination implementation.

An alternating, same-JVM comparison of complete 65,536-candidate searches
measured median time **33.435 ms -> 8.440 ms** (approximately **3.96x** faster)
and cumulative allocation **44,075,048 -> 19,957,800 bytes/search** (**54.7%**
less). Both paths checked the same 512 genuine samples and returned the same
world seed in every search. These numbers describe the overworld phase only.

The initial separate-JVM timing runs were noisy and did not show an
improvement; those results, the paired samples, hardware, JVM settings,
methodology, tradeoffs, and the repeatable `benchmarkOverworld` command are
documented in [PERFORMANCE.md](PERFORMANCE.md).

The optimization trades a cached 128-bit value and explicit knowledge of
Minecraft's two-long positional fork for fewer allocations and repeated
hash calculations. Four complete-search comparisons against the original
Minecraft factory chain guard that contract. No total cracking-time speedup
or cross-hardware guarantee is claimed.

## Added tests

All sources are under `src/test/java/me/miran/bedrockcracker/`.

| Test class | Invocations | Coverage |
| --- | ---: | --- |
| `cracker.util.CheckedRandomTest` | 3 | Java RNG parity for signed/extreme seeds; 20,000 deterministic masked-nextLong reversals; 2,000 structure-seed round trips for each rule. |
| `cracker.util.HelperBoundaryTest` | 3 | Exact float thresholds for all three bedrock types and their height boundaries. |
| `cracker.nether.NetherBoundsTest` | 2 | Leaf intervals and recursive 12-bit pruning against brute force, including wraparound. |
| `cracker.nether.GpuKernelTest` | 1 | Compile and execute the packaged production kernel with only its search limit reduced; compare all 4,096 suffixes at threshold/wraparound inputs. |
| `DistributionTest` | 2 | Built-JAR JOCL metadata/classes/native library and the declared icon. |
| `ChatLifecycleTest` | 2 | Disconnect and replacement connection before queued chat delivery. |
| `cracker.nether.CpuWorkerTest` | 2 | Worker exceptions, coordinator completion, cancellation, worker termination, and interrupt preservation. |
| `cracker.nether.ConcurrentCrackTest` | 1 | Overlapping requests execute one search; later requests can retry. |
| `cracker.OverworldCrackerTest` | 4 | Complete upper-bit enumeration against vanilla RNG for four signed/extreme seeds; append semantics. |
| **Total** | **20** | |

`ClientFixture` supplies headless client scheduling for lifecycle tests and
restores the previous client singleton. `OverworldTestData` supplies generated
bedrock samples for parity tests and the opt-in benchmark. The fixture uses
`Unsafe` only in test code; no such dependency was added to production.

## Verification

Run from the repository root with JDK 25:

```powershell
$env:JAVA_HOME = "$env:USERPROFILE\.gradle\jdks\jdk-25.0.4.1+1"
.\gradlew.bat test check build --rerun-tasks --offline --console=plain --max-workers=2 --warning-mode=all
```

The final forced rerun executed all seven actionable Gradle tasks successfully.
The XML results independently total 20 tests, zero failures, zero errors, and
zero skips. `compileJava`, `compileTestJava`, `test`, `check`, JAR creation,
sources JAR creation, and `build` succeeded. Actual OpenCL execution passed on this
machine; the GPU test can skip on machines without an OpenCL runtime/device.
The HTML report is generated at `build/reports/tests/test/index.html`, with
machine-readable results under `build/test-results/test/`.

There is no configured standalone linter, type-analysis task, coverage tool,
or security scanner. Java compilation supplies type checking; no lint,
coverage percentage, or vulnerability-scanner pass is claimed. Existing Gradle
build-script deprecations (property-assignment syntax and execution-time access
to `Task.project`), deprecated Java API notes, native-access warnings, and
test-fixture/JOML `Unsafe` warnings remain visible.

## Explicit behavior changes

- Candidate filtering now follows the exact Minecraft probability and LCG
  boundaries rather than rejecting valid boundary candidates.
- The distributed mod includes JOCL and references its actual icon asset.
- Queued chat is dropped when its original player connection has changed.
- CPU worker failures surface to the coordinator instead of hanging it.
  Interruption requests cancellation, waits for workers to finish, and
  preserves interrupt status. Cancellation is checked periodically, so this
  is not a guarantee of instantaneous termination.
- Duplicate world-seed requests are ignored while another request is active.
  The existing internal GPU-to-CPU retry stays inside that active request.
- The overworld hash cache changes implementation cost, with unchanged
  results and append semantics in the parity tests.

Public method signatures, settings, command names, sample thresholds, and
controller interfaces were retained.

## Deferred concerns and limits

The following are review concerns, not additional reproduced/fixed bugs.
They were left unchanged rather than applying speculative fixes:

- **Collector/session concurrency:** `util/BedrockCollector.java:16`, `:82`,
  and `:91` use shared mutable sets while searches run on background threads.
  Resetting or collecting during a search could affect snapshot consistency
  or associate work with a later connection. The search gate prevents search
  overlap but does not synchronize collection/reset or cancel a search on
  disconnect. A bounded, deterministic world-transition reproduction is the
  next useful investigation.
- **OpenCL cleanup on exceptional paths:**
  `cracker/nether/GPUNetherCracker.java:41` and `:115` warrant resource-lifetime
  review. A deliberately invalid kernel call failed as expected, but the
  context-reference-count probe did not establish a leak. That probe was
  removed; no resource-cleanup fix or leak-free claim is made.
- **Device selection and hardware limits:** GPU initialization chooses the
  first platform/device and uses a fixed global work size. Other vendors,
  CPU-only OpenCL installations, buffer-overflow resizing at production
  scale, and driver failure/recovery were not comprehensively tested.
- **Collection notifications:** the Nether ready-message predicate and the
  overworld message timing differ from the final readiness predicate.
  User-visible consequences were not reproduced in gameplay.

The full interactive Minecraft client and an exhaustive 48-bit crack were
not run. Release-workflow Minecraft 26.2/26.1.2 builds, other operating
systems, and other GPU drivers were not verified; local dependencies target
Minecraft 26.3. No confirmed security issue was found in the reviewed paths,
which is not a penetration test or dependency vulnerability audit.

## Commit trail

1. `faa0ee6` — baseline regression suite and test setup.
2. `4aab27d` — probability boundary fix.
3. `77a4b4d` — CPU/GPU LCG interval fix.
4. `1d90b0b` — JOCL distribution fix.
5. `c13a4c2` — queued-chat lifecycle fix.
6. `58e07ca` — CPU worker lifecycle fix.
7. `326f0b5` — overlapping-search fix.
8. `ab8fbe6` — icon metadata fix.
9. `8da4e4a` — measured overworld hash-cache optimization and benchmark.

This report is committed separately from production changes.
