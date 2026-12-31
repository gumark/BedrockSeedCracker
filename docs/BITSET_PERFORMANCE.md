# Bit-parallel Nether search

Measured on December 6, 2026, against the previously optimized production
search at `0617cad`, using JDK 25.0.4.1, Windows, an Intel Core i3-1005G1
(4 logical processors), and Intel UHD Graphics, driver 27.20.100.9664.

The later [cleanup](CLEANUP.md) moves the previous DFS kernel to test
resources. Current distribution checks require the bitset kernel and exclude
both historical DFS kernels. The results below record the earlier build.

The later GPU optimization packs adjacent constraint masks into ten paired
intersection tables. With five phase-bucket bits, the GPU table is 5,242,880
bytes instead of the experimental six-bit paired layout's 20,971,520 bytes;
this trades fewer table reads for a coarser conservative filter. The exact host
verifier remains unchanged, and the production CPU path continues to use six-bit
tables.

## Paired GPU masks and five-bit buckets

Measured December 9-10, 2026, on the same Intel UHD GPU and JDK 25. Before
these experiments the bounded unpaired kernel measured 2.379 ms device /
3.892 ms wall. The final layout below measured 1.448 ms / 2.670 ms: 39.1%
less device time and 31.4% less wall time in separate process runs. This does
not establish the requested twofold improvement for the complete workflow.

The paired GPU table intersects adjacent constraints for every pair of phase
buckets before upload. The kernel selects one row using both bucket offsets and
therefore performs ten global mask reads rather than twenty. The GPU uses a
32-item workgroup, with each item processing two of the group's 64 words.

A bounded `benchmarkRoofGpu` run over 2^27 prefixes returned the same 45 exact
candidates and known seed in all samples. The five-bit paired table produced
4,803 conservative survivors with median **1.448 ms device / 2.670 ms wall**
for the measured run. A separate six-bit run produced 2,841 survivors with
median **1.773 ms device / 3.180 ms wall**. The five-bit table also reduced the
packed upload size from 20,971,520 to 5,242,880 bytes. These short measurements
are hardware-specific, but support retaining five-bit buckets for the GPU;
the CPU implementation keeps its established six-bit default.

The full-domain stage profile with five-bit GPU buckets and 32-item workgroups
found 2,312,853 conservative survivors and 45 exact candidates. A standalone
run measured **748.9 ms device / 1,272.6 ms production-wrapper time**. A later
run alongside the test suite measured 741.9 ms / 1,346.9 ms; its wall time is
affected by that contention. The earlier five-bit run with 64-item workgroups
measured **857.0 ms device / 1,405.6 ms wrapper time**, with the same survivor
count. These are separate process runs, not an alternating paired comparison.
Those wrapper profiles used an initial output capacity of `1 << 20`; production
starts at `1 << 16` and retries with a larger buffer if necessary.

The paired-mask change is conservative: an intersection clears a bit only when
at least one component mask rejects it. Every surviving prefix continues
through exact verification. The final five-bit GPU table is eight times the
original unpaired six-bit upload (655,360 bytes); the 75% reduction above is
relative to the experimental six-bit paired table.

The isolated paired-mask commit passed `test check build` with **33 tests,
zero failures, zero errors, and zero skips**, including real GPU execution.
The working tree, which also contains earlier cleanup and collection changes,
passed 35 tests. The GPU regression suite covers threshold equality,
wraparound, consecutive batches, and capacity overflow/retry.

Final verification of the isolated commit ran `benchmarkFullNether` followed
by `benchmarkRoofGpu`, without concurrent test execution. The exhaustive run
returned identical sorted lists of **45 candidates**, including the known
seed, from all three paths over the complete 48-bit domain:

| Search | Elapsed seconds |
| --- | ---: |
| Historical GPU DFS reference | 67.645 |
| Paired GPU masks and exact host verification | **1.110** |
| CPU bitsets with production workers | 12.779 |

The GPU and CPU bitset timings include table construction; the GPU timing also
includes packing, allocation, transfers, and exact host verification. This is
one exhaustive coverage check, not a full-search timing median. The DFS
reference predates the task's unpaired bitset baseline, so its 60.9x ratio
does not measure this task's incremental gain.

The following bounded run measured medians of **1.451 ms device / 2.680 ms
wall**, with 4,803 conservative survivors and the same 45 exact candidates
in every sample. This independently confirms the earlier 1.448 / 2.670 ms
measurement. Compared with the task's initial 2.379 / 3.892 ms measurement,
it used 39.0% less device time and 31.1% less wall time in separate runs.

## Algorithm and correctness

The old CPU and GPU loops independently tested all `2^36` fixed prefixes,
each covering 12 unknown seed bits. The new search shares work between
prefixes. For each group of 4,096 prefixes, it intersects precomputed bit
masks; each 64-bit word represents 64 prefixes. The CPU intersects the first
16 constraints in simple contiguous loops, then checks the remaining masks
for nonzero words. The GPU performs these intersections in parallel and
returns surviving root prefixes to the unchanged exact CPU checker.

For a root prefix index `r`, the root predicate can be expressed on a 36-bit
ring as `((r XOR h) * A) mod 2^36 >= B`. Split `r` into a 24-bit group and a
12-bit mask index. Their contributions to the multiplication add modulo
`2^36`. The group's contribution is rounded down into one of 64 phase
buckets for the CPU layout, or one of 32 buckets for the GPU layout. A mask bit
is cleared only if its bucket's largest possible value is still below `B`,
without crossing the ring boundary. Buckets that could wrap are kept. This can
admit extra roots, but cannot discard a valid root.
Every surviving root undergoes the existing exact predicates and complete
suffix traversal. All 48 seed bits remain covered.

The usual 20-sample CPU search uses **655,360 bytes** of lookup data. CPU workers
share these read-only tables and retain their existing thread count. GPU searches
build ten paired intersections from five-bit component masks; the
packed upload is **5,242,880 bytes**. The GPU uploads it once per search, reuses
buffers across the 64 batches, and performs exact suffix verification on the
host. Output overflow causes a larger buffer and a retry; it never truncates
candidates. Nonstandard CPU constraints retain the previous scalar path; the GPU
bitset path requires the usual 20 roof constraints.

## Bounded CPU comparison

```powershell
$env:JAVA_HOME = "$env:USERPROFILE\.gradle\jdks\jdk-25.0.4.1+1"
.\gradlew.bat benchmarkRoofBitsets --args="6 25" --offline --console=plain --max-workers=1
```

The comparison uses the previously optimized `runRoofChecks` scalar loop
and the new production bitset search. Both search 33,554,432 prefixes from
zero and the same number from `2^34`: **67,108,864 prefixes per search**,
using the same 20 coordinate hashes. Both return the same **45 candidates**
in order, including the known seed. Five warmup rounds precede nine paired
measurements, alternating which variant runs first. Each measured scalar
sample runs once; each bitset sample averages 32 identical searches to
reduce scheduling and timer noise. Equality is checked on every repetition.
The heap is fixed at 512 MiB.

| Pair | Scalar wall ms | Bitset wall ms | Scalar thread CPU ms | Bitset thread CPU ms |
| --- | ---: | ---: | ---: | ---: |
| 1 | 1166.132 | 29.479 | 875.000 | 21.973 |
| 2 | 1214.497 | 26.221 | 1000.000 | 21.973 |
| 3 | 919.080 | 17.873 | 890.625 | 17.578 |
| 4 | 817.074 | 18.066 | 781.250 | 18.066 |
| 5 | 1443.031 | 95.609 | 984.375 | 23.438 |
| 6 | 1744.538 | 91.417 | 1109.375 | 26.855 |
| 7 | 1013.460 | 20.620 | 859.375 | 20.020 |
| 8 | 796.142 | 23.021 | 796.875 | 21.484 |
| 9 | 896.048 | 22.660 | 875.000 | 21.484 |
| Median | **1013.460** | **23.021** | **875.000** | **21.484** |

This is **44.0x faster by median elapsed time**, or **40.7x by median thread
CPU time**. Substantial background scheduling noise remains visible, so
both clocks and every pair are reported. Table construction took 53.534 ms
in this process and is excluded from the repeated search measurements.
This bounded comparison is single-threaded; it does not establish a 44x
speedup for the complete Minecraft workflow.

Preliminary sweeps tried 1,024-, 4,096-, and 16,384-prefix groups and phase
bucket widths from 4 to 10 bits. The retained 4,096-prefix/6-bit layout
balanced cache use, setup, and conservative survivors. Initial short samples
were noisy (an early 8-bit table run ranged from 8.520 to 141.799 ms), so
they were replaced by the longer repeated measurements above. The target
of 100x is not supported by these results.

## Historical bounded GPU comparison

```powershell
.\gradlew.bat benchmarkRoofGpu --offline --console=plain --max-workers=1
```

Before the paired-mask optimization, both variants covered exactly
**134,217,728 consecutive prefixes** from zero,
with global work size `2^20`. For this equal-domain comparison only, the
old kernel's prefix mapping is changed from interleaved low-bit partitions
to consecutive indices, and its limit is reduced from `2^30` to `2^27`.
Its root predicates and suffix traversal are unchanged. The bitset kernel
uses the production table format and exact host verifier. Three warmup
pairs precede nine measurement pairs, alternating the first variant.
Every pair returns identical **45 candidates**, including the known seed.

| Pair | Old GPU device ms | Bitset device ms | Old wall ms | Bitset + exact CPU wall ms |
| --- | ---: | ---: | ---: | ---: |
| 1 | 109.120 | 3.951 | 163.916 | 9.135 |
| 2 | 107.783 | 3.893 | 176.586 | 7.011 |
| 3 | 108.078 | 3.893 | 150.822 | 6.125 |
| 4 | 107.700 | 3.891 | 156.351 | 5.896 |
| 5 | 108.183 | 3.891 | 164.012 | 5.914 |
| 6 | 108.013 | 3.890 | 153.850 | 6.847 |
| 7 | 107.475 | 3.896 | 158.356 | 6.810 |
| 8 | 107.778 | 3.940 | 158.337 | 7.478 |
| 9 | 106.860 | 3.891 | 149.800 | 7.677 |
| Median | **107.783** | **3.893** | **158.337** | **6.847** |

This is **27.7x faster device execution** and **23.1x faster elapsed search**
for this bounded workload. Device time uses OpenCL event profiling. Wall
time includes resetting the counter, dispatch, synchronization, reading
results, and (for bitsets) exact CPU verification of the 2,841 conservative
root survivors. Sorting and pair comparison occur after timing. OpenCL
compilation and table construction/upload are excluded from these hot-loop
measurements; table construction and packing took 41.724 ms in this run.

## Exhaustive comparison and scope

The opt-in `benchmarkFullNether` task compares all `2^48` potential seeds,
using the old GPU kernel's unchanged 64 low-bit partitions, the new GPU
search's 64 contiguous partitions, and the production CPU worker path.
It checks complete sorted candidate lists for equality. This measures the
Nether candidate phase, rather than block collection, structure-seed
reversal, verification against all collected samples, or the overworld phase.

```powershell
.\gradlew.bat benchmarkFullNether --offline --console=plain --max-workers=1
```

Before the paired-mask optimization, one exhaustive comparison on the same
machine produced:

| Complete 48-bit candidate search | Elapsed seconds | Candidates |
| --- | ---: | ---: |
| Previous production GPU DFS | 129.601 | 45 |
| GPU bitsets + exact CPU verification | **6.269** | **45** |
| CPU bitsets, production worker count | 23.055 | 45 |

All three complete sorted lists were identical and contained the known seed.
The full GPU candidate phase improved by **20.7x** in this run. The new GPU
and CPU timings include table construction; the GPU timing also includes
packing, buffer allocation, transfers, exact host verification, and buffer
release. The old GPU reference reuses its output/hash buffers, giving it
less allocation overhead than the old production batch wrapper. Kernel
compilation, sorting, and list comparison are excluded. This exhaustive
comparison was run once, so it is evidence of coverage and an observed full
search speedup, rather than a statistically stable full-search median.

The full comparison used the real production search limits: 64 GPU batches
of `2^30` roots and the entire CPU `2^36`-root range. No sampled or skipped
portion of the seed space was used. The 20 hashes are from real coordinate
hashing with synthetic observations satisfying a known bedrock seed; this
is not a recorded interactive Minecraft session.

Regression checks compare masks with exact scalar search across random
datasets, known seeds, both ends of the 48-bit ring, and float-threshold
boundaries. GPU checks execute the packaged kernel on a real GPU, compare
consecutive partitions, exercise output overflow/retry, and verify reuse of
the counter. CPU lifecycle checks exercise interruption and worker failure
on both the scalar and bitset paths. Distribution checks require both
production kernels and exclude benchmark/reference resources.

That earlier build passed `test check build --rerun-tasks` with **32 test
invocations, zero failures, zero errors, and zero skips**, including actual
Intel GPU execution. The distribution was rebuilt as
`build/libs/Bedrock-Seedcracker-v0.0.7.jar`. Existing Gradle deprecation,
native-access, deprecated-API, and test-fixture `Unsafe` warnings remain.

CPU and GPU gains are alternatives and must not be multiplied together.
Only the local Intel GPU has been measured; other devices and drivers may
have different memory/compute tradeoffs. The previously documented GPU
initialization and sticky-fallback issues are outside this optimization.
