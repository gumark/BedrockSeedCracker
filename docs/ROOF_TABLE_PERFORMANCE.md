# Cached roof-mask construction

Measured December 11, 2026 on Windows, JDK 25.0.4.1, Intel Core i3-1005G1
(four logical processors), with the existing working-tree changes preserved.

## Result and scope

The roof-mask preparation stage is over 10x faster after its canonical table
has been initialized. This is **not a 10x improvement to a complete seed crack**.
The CPU/GPU search loops, candidate domain, and exact verification are unchanged.

| Layout | Original median | Cached permutation median | Speedup |
| --- | ---: | ---: | ---: |
| CPU, six-bit phase buckets | 13.2959 ms | 0.7338 ms | 18.12x |
| GPU component masks, five-bit phase buckets | 6.6552 ms | 0.4220 ms | 15.77x |

The first construction in a fresh JVM, including canonical-table initialization,
took 15.637 ms for six-bit buckets and 7.596 ms for five-bit buckets in separate
processes. These cold timings are not covered by the steady-state speedup.
GPU pair-table packing, upload, kernel execution, and host verification are
outside this table-construction measurement.

## Change

Previously every observation evaluated the same 4,096 suffixes independently
for every phase bucket. Coordinate hashes only change the suffix by XOR, so
all observations can share one canonical table per bucket width.

The upper six bits of a suffix XOR select the source word. Its lower six bits
permute the 64 bits within that word using up to six fixed swap operations.
This reproduces each original mask exactly, rather than changing the rejection
bound or admitting more survivors. Canonical tables are initialized through a
thread-safe cache; the two production layouts retain 48 KiB combined. All ten
supported experimental widths together retain less than 1 MiB.

## Reproduction and methodology

```powershell
$env:JAVA_HOME = "$env:USERPROFILE\.gradle\jdks\jdk-25.0.4.1+1"
.\gradlew.bat benchmarkRoofTables --args="6" --offline --console=plain --max-workers=1
.\gradlew.bat benchmarkRoofTables --args="5" --offline --console=plain --max-workers=1
```

`RoofTableBenchmark` compares the original suffix-by-suffix arithmetic with
the production constructor plus `packedTables()`. Both return the same flat
array. The reference writes directly into its flat array, avoiding some of
the original constructor's allocation/copy overhead and favoring the baseline.

Each process uses 20 real coordinate hashes satisfying the same known seed,
30 warmup pairs, and nine alternating measurement pairs. Each original sample
averages eight constructions; each optimized sample averages 64. The benchmark
compares every output word before timing and after every sample, and consumes
table values during timing. Heap size is fixed at 512 MiB.

Recorded command summaries:

```text
original_median_ms=13.2959 permuted_median_ms=0.7338 speedup=18.12x
original_median_ms=6.6552 permuted_median_ms=0.4220 speedup=15.77x
```

## Correctness and complete-search limits

The regression tests compare complete tables against the original arithmetic
for three datasets and bucket widths 1, 5, 6, 9, and 10. They also check all
4,096 combinations of a one-bit word and its 64 possible XOR permutations.
Existing tests cover exact candidates, threshold equality, ring wraparound,
GPU buffer overflow/retry, and CPU worker cancellation/failure.

`clean test check build --offline --console=plain --max-workers=1` passed with
37 tests, zero failures, zero errors, and zero skips, including real OpenCL GPU
execution. Existing Gradle native-access/deprecation and test-fixture `Unsafe`
warnings remain.

Before this change, the current GPU wrapper's complete 48-bit candidate phase
had a median of 1,605.033 ms across three measured searches after warmup, and
returned the same 45 candidates as the CPU. An independent stage profile
measured 759.4 ms device time and 1,963.088 ms wrapper time. These establish
that mask construction accounts for only a small part of the total cost.

After the change, `benchmarkFullNether` exhaustively compared every candidate
over the full 48-bit domain and printed:

```text
variant=gpu_dfs elapsed_ms=105306.442 candidates=45
variant=gpu_bitsets_including_tables_and_cpu_verification elapsed_ms=1717.523 candidates=45
variant=cpu_bitsets_production_workers_including_tables elapsed_ms=18301.643 candidates=45
full_48_bit_candidate_sets_identical=true known_seed_present=true
```

The historical DFS comparison is a coverage oracle, not this task's baseline.
Its 61.3x ratio must not be attributed to this change. The current GPU result
is close to the measured starting baseline and does not establish a full-search
speedup. CPU timing varied substantially between runs on this machine.

Two additional experiments were rejected: a transposed GPU sieve preserved
45 candidates but took about 5.8 seconds per complete search; a fused CPU
intersection loop also failed to improve the full-search measurements. Neither
is included in production.
