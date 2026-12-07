# Nether search optimization measurements

These measurements describe the earlier root-loop optimizations. The newer
bit-parallel CPU/GPU search and its measurements are documented in
[BITSET_PERFORMANCE.md](BITSET_PERFORMANCE.md).

The later [cleanup](CLEANUP.md) keeps the DFS kernels under test resources
for these comparisons. The distributed mod now contains only the bitset
kernel; the measurements below describe the original implementations.

Baseline production code: `6d5d8b6`. Measured locally on December 5, 2026,
with JDK 25.0.4.1 on Windows 10, Intel Core i3-1005G1 (4 logical processors).

## CPU prefix rejection

Most 12-bit search trees are rejected at their root. The generic recursive
checker previously recomputed hash masks and interval subtraction and read
multiple record fields for every constraint at every one of billions of
roots. The CPU cracker now prepares a compact array of masked roof hashes
once per search and uses a constant interval for this common root case.
Survivors enter the existing recursive checker with both children; no
constraint is removed from the remainder of the search. Nonstandard
constraints retain the generic implementation.

Run the opt-in, paired benchmark with JDK 25:

```powershell
.\gradlew.bat benchmarkNetherCpu --offline --console=plain --max-workers=2
```

The benchmark checks identical regions: 4,194,304 prefixes starting at zero
and the same number starting at prefix index `2^34`. Each prefix represents
4,096 potential seeds. Both paths use the same 20 actual coordinate hashes
for roof samples satisfying a known bedrock seed. All 45 resulting candidates
must match in order for every measured pair. This exercises both rejection
and surviving search trees.

Five warmup pairs precede nine measurement pairs, with the first path
alternating each pair. JVM heap is fixed at 512 MiB. The reference is the
unchanged generic `runChecks` implementation; the optimized path invokes
the production `runRoofChecks` implementation.

| Batch | Generic ms | Prepared-root ms |
| --- | ---: | ---: |
| 1 | 131.431 | 100.322 |
| 2 | 124.993 | 107.313 |
| 3 | 154.272 | 106.088 |
| 4 | 154.122 | 111.416 |
| 5 | 140.211 | 108.230 |
| 6 | 145.553 | 108.741 |
| 7 | 140.422 | 112.307 |
| 8 | 134.196 | 113.363 |
| 9 | 133.400 | 107.930 |
| Median | **140.211** | **108.230** |

This is **22.8% less time**, or approximately **29.5% higher prefix throughput**
(59.8 to 77.5 million prefixes/second), for this bounded single-thread search
benchmark. A preliminary prototype also improved the median (139.145 to
112.598 ms). It is not a measurement of a complete 48-bit search or of
interactive, multithreaded Minecraft throughput.

The per-search tradeoff is one small `long[]` (20 hashes for the usual search).
`CpuRoofFilterTest` compares the optimized search directly with all 4,096
suffixes for 32 prefix/sample combinations, including zero, the sign-bit
boundary of the 48-bit domain, the maximum prefix, and seeded surviving
prefixes. Existing generic interval, interruption, and failure tests also pass.

## GPU root specialization

The OpenCL kernel now checks the common root with constant masks/bounds
before entering the variable-depth traversal. A surviving root starts at
its first child and keeps its second child pending. The same unrolled
predicate checks all 20 constraints in both stages; the accepted seed space,
suffix depth, capacity guard, and grid-stride coverage are unchanged.

Run the paired benchmark with an OpenCL GPU:

```powershell
.\gradlew.bat benchmarkNetherGpu --offline --console=plain --max-workers=2
```

This benchmark explicitly selects a GPU, rather than permitting an OpenCL CPU
device. It compares the production kernel with the previous kernel retained
in `src/test/resources/nether-reference.cl`. That reference is not shipped
inside the mod. Both kernels receive the same 20 actual roof-coordinate
hashes, fixed low-bit partition, and output capacity.

Each dispatch searches **67,108,864 prefixes**, with the production global
work size of **1,048,576**, so each work item grid-strides over 64 prefixes.
Only `ID_LIMIT` is reduced from production (`2^30` to `2^26`). Three warmup
pairs precede nine measurement pairs, alternating the first kernel each
pair. Times use OpenCL event profiling of device execution, not Gradle build
time, compilation, or buffer transfers.

Device: **Intel UHD Graphics**, OpenCL driver **27.20.100.9664**.

| Batch | Previous kernel ms | Specialized-root ms |
| --- | ---: | ---: |
| 1 | 60.799 | 46.831 |
| 2 | 60.659 | 46.715 |
| 3 | 61.612 | 46.707 |
| 4 | 59.331 | 46.706 |
| 5 | 61.386 | 46.707 |
| 6 | 59.149 | 46.860 |
| 7 | 59.034 | 46.701 |
| 8 | 59.072 | 46.504 |
| 9 | 60.785 | 46.591 |
| Median | **60.659** | **46.707** |

This is **23.0% less GPU execution time**, or about **29.9% higher throughput**
for this workload. Both kernels returned the same **259 candidates** in every
pair, including the known seed used to generate the constraints. A preliminary
smaller dispatch also improved the median (6.465 to 4.326 ms), but showed
larger relative timing variation; the longer dispatch above is the reported
comparison.

`GpuKernelTest` additionally compares the production kernel directly with
all 4,096 suffixes at threshold/wraparound cases and at four distinct
20-sample datasets spanning the 48-bit seed space. These tests exercise
surviving trees, both root children, and candidate output.

The tradeoff is specialization of the root's code alongside the generic
variable-depth code, which may compile differently on other drivers. Only
the local Intel GPU was measured; AMD/NVIDIA performance is unverified.

## GPU group-shared bucket offsets

The bitset kernel recomputed the 20 phase bucket offsets for every 64-prefix
word, although they depend only on the 4096-prefix group. The kernel now runs
one workgroup per group (64 work items, explicit local size 64): column 0
computes the 20 offsets once into local memory and the workgroup shares them
after a barrier. The table intersections, conservative masks, and exact host
verification are unchanged.

Measured with `benchmarkRoofGpu` on the same 2^27-prefix domain and 20
constraints (Intel UHD Graphics): **2,841 conservative survivors and 45
candidates before and after, identical in every sample**.

| Variant | Device ms | Wall ms |
| --- | ---: | ---: |
| Previous per-word offsets | 3.886 | 5.964 |
| Group-shared offsets | **2.755** | **4.404** |

That is **29.1% less device time** (about 1.41x) and 26.2% less elapsed time
for this bounded comparison. A prototype over 2^30 prefixes measured 29.865 to
21.884 ms (26.7% less device time). `GpuRoofSearchTest` passes across four
seeds and three domains per seed, consecutive batches, and the
capacity-overflow retry path.

Staging the table rows themselves in local memory was also prototyped and
measured about 2x slower at both 2^27 and 2^30, so it was not adopted. The
kernel now requires the matching launch shape (global size `groups * 64`, local
size 64); only the local Intel GPU was measured.

## Verification and scope

Both optimizations passed `test check build` with **23 test invocations**,
zero failures, and zero skips on this machine. No thread-count increase,
weaker sample filtering, candidate cap, or reduced production search space
was used to obtain these gains. The benchmarks are opt-in and do not extend
normal build/test time.

These are separate measurements of CPU and GPU search work; their gains
must not be added or multiplied into an end-to-end speedup. Full interactive
Minecraft cracking and an exhaustive 48-bit run were not timed. GPU
initialization/device-selection/fallback behavior is unchanged by these
search-loop optimizations, including the previously reported sticky fallback
after initialization failure. Existing Gradle deprecation/native-access and
test-fixture `Unsafe` warnings remain.
