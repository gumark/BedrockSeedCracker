# Full-domain GPU filtering and synchronization experiments

Measured December 11, 2026, on Windows, JDK 25.0.4.1, Intel Core i3-1005G1
and Intel UHD Graphics. The starting point is the implementation at the
beginning of the active 10x goal, not the historical DFS search.

## Goal status

The overall 10x goal remains unmet. Five alternating full-domain measurement
pairs after one warmup pair gave **1,595.219 ms starting / 1,600.363 ms current**
(0.997x). Every run returned the same sorted list of 45 candidates, including
the known seed. The approximate target implied by that baseline is 160 ms.

The current version includes cached mask preparation from `d53ac25` and removes
the redundant `clFinish` immediately before a blocking count read. Neither the
complete-search timings nor these experiments establish a significant overall
improvement. The blocking read is sufficient for completion on the existing
in-order command queue; output-capacity checks and overflow retries remain.

## Reproduction

```powershell
$env:JAVA_HOME = "$env:USERPROFILE\.gradle\jdks\jdk-25.0.4.1+1"
.\gradlew.bat benchmarkGpuBatches --args="5" --offline --console=plain --max-workers=1
```

`GpuBatchBenchmark` runs both paths in the same JVM, context, and queue. It
compiles both kernels before timing, alternates the first variant in each pair,
and checks complete mask arrays before searching and sorted candidate lists
after every search. Every run covers all 64 batches of 2^30 root prefixes and
their suffixes, representing the complete 48-bit domain. Timings include mask
construction/packing, buffer allocation/transfers, overflow retries, exact host
verification, and resource release. Sorting and comparison are outside timing.

The baseline host is frozen in `StartingGpuRoofSearch`; the baseline kernel
is in test resources as `roof-filter-starting.cl`. The host has the same search
and verification algorithm as the saved starting implementation, accepting an
already packed mask array instead of a filter object. The original mask
arithmetic is retained in `RoofTableBenchmark.reference`, followed by the
original pair-packing loops. Its flat-array allocation avoids a small part of
the original array/copy overhead, favoring the baseline. Reference code stays
outside the distributed mod.

| Pair | Starting ms | Current ms |
| --- | ---: | ---: |
| 1 | 1595.219 | 1600.363 |
| 2 | 1613.245 | 1597.039 |
| 3 | 1598.465 | 1614.827 |
| 4 | 1574.975 | 1605.632 |
| 5 | 1577.854 | 1582.246 |
| Median | **1595.219** | **1600.363** |

After adding the pre-search mask equality assertion and making the benchmark
fixture independent of uncommitted shared test helpers, a second five-pair run
gave **1,584.329 ms starting / 1,599.829 ms current (0.990x)**. All candidate
sets again matched. The two runs support the same conclusion: there is no
measurable overall gain from removing the redundant finish.

## Rejected experiments

These variants were implemented, compared over the complete domain with exact
candidate equality, then removed. Earlier experimental comparisons shared the
cached mask constructor on both paths, isolating the GPU/host changes. Each
row comes from its own alternating paired run, so absolute times between rows
should not be treated as controlled comparisons. Each used one warmup pair;
the first used five measured pairs and the others three.

| Experiment | Synchronous baseline median ms | Experimental median ms |
| --- | ---: | ---: |
| Queue eight batches into independent counter/output slots | 1578.952 | 1596.830 |
| One full-domain dispatch with 64 bounded output slots | 1605.774 | 1657.719 |
| Remove local offsets/barrier, one word per work item | 1553.338 | 3020.441 |
| Four words per item with vector loads | 1537.113 | 1858.903 |
| Sixteen words per item with vector loads | 1574.290 | 3422.718 |
| Explicitly unroll the mask intersection loop | 1617.504 | 1643.500 |
| Eight prefix groups per 256-item workgroup | 1606.412 | 1867.184 |

Queueing batches did not reduce elapsed time. Removing the barrier duplicated
phase computations; wider loads processed words that a narrower work item
could have stopped checking earlier. These measurements do not support adopting
those variants on the available Intel GPU.

A separate summary-table probe inspected all 1,024 phase-bucket combinations
and 64 words for every pair of observations. In all ten production pairs,
**0% of words were empty** before intersection with other pairs. A summary of
nonempty words for each pair therefore cannot prune this workload. That probe
was also removed.

The measurements point toward reducing the amount of filtering work itself
rather than removing more host waits. A candidate algorithm should first be
compared with the frozen baseline using this complete-domain benchmark; setup
or bounded-kernel improvements alone do not satisfy the 10x objective.

## Stage profile and validation

A subsequent full-domain stage profile measured **743.0 ms of OpenCL device
execution**, 1,566.2 ms waiting for dispatch completion (including device time),
and 123.1 ms of serial exact host verification. It produced 2,312,853 conservative
survivors and 45 exact candidates. The production wrapper completed in
1,629.250 ms. The raw profiler still uses its explicit finish to time the wait;
the production wrapper uses the blocking count read. Removing most host-side
verification alone cannot achieve a 160 ms complete search while the filtering
kernel still consumes approximately 743 ms.

`test check build` passed with 37 tests, zero failures, zero errors, and zero
skips, including real OpenCL GPU execution. Existing native-access, deprecated-API,
and test-fixture `Unsafe` warnings remain.

## Why the table filter cannot be tightened further

The paired tables are not merely coarse; their density has a structural floor.
For one observation the filter keeps a 12-bit prefix with probability **0.598**
(measured; the paired density 0.3577 is exactly its square). A fully exact
one-bit-per-prefix decision would keep 0.2.

The gap is set by the 12 low prefix bits that the table must cover with a single
bit. For a fixed 24-bit group, the top 24 bits of the 48-bit comparison advance
by

```
4096 * 25214903917 / 2^24 = 6,155,000 ≈ 0.367 * 2^24
```

as those 12 bits run from 0 to 4095. The acceptance window is 0.2 of the 24-bit
ring, so the bit is set whenever the 0.367-wide arc meets the window: roughly
`0.2 + 0.367 * 0.8 ≈ 0.49`, plus the five-bit bucket rounding, which lands on the
measured 0.598. This is monotone behaviour of the comparison, not an
implementation mistake, and it cannot be reduced without giving the table more
than one bit for those 12 positions.

The practical consequence is quantitative. Because a pair keeps 0.3577 instead of
the exact 0.04, 64-bit candidate words almost never become zero: the expected
number of paired-table reads per group is about 4.1 of 10, and the first read
alone is 512 bytes for every one of the 2^24 groups, i.e. 8.6 GB of unavoidable
traffic. The measured 743 ms is therefore roughly 35 GB of table traffic at about
47 GB/s, which is already the local GPU's effective random-read bandwidth.

Covering more prefix bits per table bit lowers 0.598 towards 0.2, but each extra
covered bit doubles the number of prefixes that must be enumerated. A 13-bit
cover keeps about 0.38 and needs 2^37 prefixes; a 14-bit cover keeps about 0.30
and needs 2^38. Work per seed is constant, so the product does not improve. That
is why workgroup sweeps, queued dispatch, vector widths, unrolling, and table
pruning all measured neutral: the kernel is bandwidth-bound and the traffic is
fixed by the filter's representation, not by how the loop is written.

## Kernel submission count

`probeGpuBatchSize` runs the identical 2^36 domain as 64 down to 1 submissions,
interleaving the configurations so drift cannot favour one, and requires the same
sorted 45-candidate list from every run:

| Submissions | Median | Samples |
| ---: | ---: | --- |
| 64 | 2,471.5 ms | 1,427.6 / 2,820.6 / 2,471.5 |
| 32 | 1,386.7 ms | 4,193.4 / 1,386.7 / 1,152.6 |
| 16 | 1,152.4 ms | 1,258.8 / 1,152.4 / 1,126.8 |
| 8 | 1,130.6 ms | 1,216.1 / 1,099.8 / 1,130.6 |
| 4 | 1,120.1 ms | 1,179.9 / 1,117.0 / 1,120.1 |
| 2 | 1,149.7 ms | 1,249.1 / 1,096.1 / 1,149.7 |
| 1 | 1,320.2 ms | 1,320.2 / 1,336.6 / 1,285.7 |

Every run returned 45 candidates including the known seed. The 64-submission
configuration is both the slowest and the least stable. Against its best sample
(1,427.6 ms), the 4-16 submission cluster is **1.2-1.3x** faster. That is far
short of 10x, and it trades away progress and cancellation granularity, so the
production path keeps its existing per-batch submissions. One or two submissions
are slower again (1.29-1.34 s), so the effect is not "fewer is always better":
smaller result reads and verification chunks matter more than submission count.

## Conclusion

The complete search cannot be made 10x faster on this machine by changing the
code. The exhaustive scan moves a fixed ~35 GB of mask traffic at the local GPU's
~47 GB/s, about 743 ms of device time, plus ~123 ms of exact verification; the
best measured configuration change is ~1.2x. A 10x complete search would need
either roughly 10x the memory bandwidth or an algorithm that does not enumerate
all 2^36 prefixes, and no such algorithm has been found or proven.
