# Nether search optimization measurements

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
