# Overworld search measurements

Measured locally during the repository audit on December 5, 2026. These are
measurements of the overworld phase, not of the complete 48-bit Nether search
or interactive Minecraft gameplay.

## Change

`OverworldCracker` previously called `fromHashOf("minecraft:bedrock_floor")`
for each of 65,536 candidate world seeds. The named rule never changes.
Cache its 128-bit hash once, then combine it with the same two `nextLong()`
values consumed by Minecraft's `forkPositional()` implementation. Continue
using Minecraft's RNG, hash-combination, and sample-checking implementations.

The production code before this optimization is commit `ab8fbe6`. The benchmark
retains that original search as its reference implementation.

## Reproduce

Run with JDK 25 from the repository root:

```powershell
.\gradlew.bat benchmarkOverworld --offline --console=plain --max-workers=2
```

Omit `--offline` if dependencies have not been downloaded. The benchmark is
opt-in and is not part of `test` or `build`. It uses the test runtime classpath
and adds no production dependencies.

Environment: Windows 10 amd64; Intel Core i3-1005G1 (2 cores, 4 logical
processors); JDK 25.0.4.1; Minecraft 26.3; JVM heap fixed at 512 MiB.

Each search enumerates all 65,536 upper-bit candidates for structure seed
`0x56789abcdef0`, with 512 genuine bedrock samples at Y=-60 generated using
Minecraft's unmodified RNG for world seed `0x123456789abcdef0`.
Both paths use the same collector iteration order. Every search must return
exactly that world seed; its result also contributes to a volatile checksum.

Warmup: five batches of four complete searches for each path. Measurement:
nine batches of four searches per path, alternating the order of the reference
and optimized paths in the same JVM. Timing uses `System.nanoTime()`;
allocated bytes use `com.sun.management.ThreadMXBean` for the search thread.
This reports cumulative allocation, not peak live memory or process RSS.

## Paired results

| Batch | Reference ms/search | Optimized ms/search |
| --- | ---: | ---: |
| 1 | 37.372 | 7.951 |
| 2 | 30.883 | 7.405 |
| 3 | 31.573 | 6.573 |
| 4 | 42.970 | 8.440 |
| 5 | 41.750 | 12.639 |
| 6 | 30.205 | 14.824 |
| 7 | 31.274 | 7.960 |
| 8 | 33.435 | 9.217 |
| 9 | 38.185 | 10.915 |
| Median | **33.435** | **8.440** |

Median time improved by approximately **3.96x** (74.8% less elapsed time) in
this paired workload. Allocated bytes per search fell from **44,075,048** to
**19,957,800**, a **54.7% reduction**. Allocation counts were identical across
all measured batches for each respective path.

Initial separate JVM runs were noisy: the original production median was
33.529 ms (29.139-48.184 ms), while an initial optimized run measured
48.345 ms (21.082-87.711 ms). Those separate runs do not demonstrate a speedup.
The paired comparison above addresses order and machine-load variation; it
still represents one local benchmark process, not a cross-hardware guarantee.
Raw local logs are in the ignored `build/reports/overworld-before.txt`,
`overworld-after.txt`, and `overworld-paired.txt` files.

## Correctness and limits

`OverworldCrackerTest` independently uses the original Minecraft positional
factory chain. It compares complete result lists across every upper-bit
candidate for world seeds 0, -1, `0x123456789abcdef0`, and `Long.MIN_VALUE`.
It also checks that the public method appends results rather than clearing
an existing list. All four cases passed before and after the optimization.

The tradeoff is a cached 128-bit value and explicit knowledge that this
Minecraft version's positional fork consumes two RNG longs. The parity tests
are intended to catch changes to that contract on game upgrades. Only the
configured Minecraft 26.3 dependency was tested locally. No performance claim
is made for other game versions, GPU devices, the full Nether search, or total
time to crack a world seed.

# 2026-12-06: inlined positional RNG and parallel upper-seed search

This section supersedes the measurement above; it was produced after the
`OverworldCracker` hot loop was rewritten.

## Change

- Per-sample `Mth.getSeed(x, y, z)` and `Mth.map(y, ...)` are computed once per
  search into `long[]` and `double[]` instead of once per seed and sample.
- The positional fork (`RandomSupport.upgradeSeedTo128bit` -> `Xoroshiro128PlusPlus`
  -> `nextLong` twice) and the per-sample `nextFloat()` are inlined with the
  exact constants and operations from Minecraft 26.3, removing the `RandomSource`
  allocation for every seed/sample pair.
- The 65,536 upper-seed candidates are split into 256 contiguous chunks that are
  searched with a parallel stream (`ForkJoinPool` common pool), then merged in
  ascending seed order. `addOverworldSeedToList` still appends to the caller's
  list and returns nothing.

The original algorithm remains in `OverworldBenchmark.referenceSearch` for
paired measurements.

## Reproduce

Run with JDK 25 from the repository root:

```powershell
.\gradlew.bat benchmarkOverworld --console=plain "-Porg.gradle.java.installations.paths=$env:USERPROFILE\.gradle\jdks\jdk-25.0.4.1+1"
```

Environment: Windows 10 amd64; Intel Core i3-1005G1 (2 cores, 4 logical
processors); JDK 25.0.4.1; Minecraft 26.3. Workload, warmup, sample count,
timing source, and allocation source are the same as the earlier section: four
complete searches per batch, five warmup batches, nine measured batches per
path, alternating path order, `System.nanoTime()` for time and
`com.sun.management.ThreadMXBean` for allocation on the calling thread.

## Results

Three benchmark processes on the same machine gave:

| Run | Reference ms/search | Optimized ms/search | Optimized bytes/search |
| --- | ---: | ---: | ---: |
| 1 | 16.940 | 1.247 | 17,460 |
| 2 | 15.358 | 0.656 | 18,200 |
| 3 | 17.793 | 0.956 | 18,264 |

Before this change the same benchmark measured the optimized path at
**3.401 ms/search** and **19,957,800 bytes/search** (reference 16.183 ms). The
middle optimized run above is **0.956 ms/search**, about **3.6x faster** than
that baseline, and allocation fell to roughly **18 KB/search** (over 1000x
less). Run-to-run variance is significant on this shared laptop, so the table
is reported instead of a single figure.

A serial variant (one chunk) measured 1.384 ms/search in a separate run, so the
parallel split is a modest improvement on this 4-thread machine; the large gain
comes from hoisting the sample work and removing the per-sample allocations.

## Sample-order sorting

The seed loop stops at the first failing sample, so samples are now stably
sorted by ascending pass probability before the loop: the most selective
sample is checked first. The sort is an in-place insertion sort over the two
precomputed arrays and is O(n) when probabilities are equal.

`OverworldTestData` installs **512 samples, all at Y=-60**. `Mth.map(-60, -64,
-59, 1.0, 0.0)` is 0.2 for every one of them, so the sort leaves the order
unchanged and cannot reduce the number of checks in this benchmark. Three
runs after the change measured optimized medians of **0.718, 0.784, and 0.804
ms/search** with **17,940, 18,296, and 18,372 bytes/search**; the three runs
before it were 1.247, 0.656, and 0.956 ms/search with 17,460, 18,200, and 18,264
bytes/search. The ranges overlap, so there is no measurable gain here. Real
collections with samples at differing heights may benefit, but this benchmark
cannot demonstrate that.

## Correctness

`OverworldCrackerTest` compares complete result lists against the original
Minecraft positional-factory chain for world seeds 0, -1,
`0x123456789abcdef0`, and `Long.MIN_VALUE`, across every upper-bit candidate.
All four cases pass with the inlined implementation. The full test suite also
passes. The inlined code mirrors Minecraft 26.3 exactly, including the
zero-state substitution in `Xoroshiro128PlusPlus`; a game upgrade that changes
those classes must update this file and the parity test.
