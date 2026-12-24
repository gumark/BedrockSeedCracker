# Nether GPU stage profiling and early search

Date: 2026-12-09. Machine: Intel UHD Graphics with the repository's available
OpenCL runtime, JDK 25. Measurements are local and should not be generalized to
other drivers or GPUs.

## Stage profiler

`GpuStageProfile` reproduces the production GPU domain: all `2^36` prefixes in
64 batches of `2^30`, with the same 20 roof constraints, lookup tables, result
buffer, and exact serial host verification. Run it with:

```powershell
.\gradlew.bat profileGpuStages --console=plain
```

It reports kernel compile, table preparation/packing, allocations, counter
resets, argument setup/enqueue, `clFinish` wait, OpenCL event device time,
count/root reads, exact verification, and an end-to-end production-wrapper
check. `finish_ms` includes device execution; do not add it to `device_ms`.
The benchmark uses synthetic observations for a known seed, not a recorded
world. Every run must find the known seed and all candidates.

Three runs before the kernel change and three after it gave:

| Stage | Before median | After median |
| --- | ---: | ---: |
| Probe total | 2,512.7 ms | 1,990.6 ms |
| OpenCL device execution | 1,401.1 ms | 1,215.9 ms |
| `clFinish` host wait (includes device time) | 2,222.2 ms | 1,842.4 ms |
| Exact host verification | 205.6 ms | 80.6 ms |
| Table construction | 31.7 ms | 16.7 ms |

The first run in each set is warm-up affected; medians above cover all three
runs. The device-time change is **13.2% less** and the probe total fell **20.8%**.
The production `GpuRoofSearch` wrapper completed in **2,205 ms** after the
change, returning 45 candidates including the known seed. `clFinish` dominates
wall time; its difference from device event time reflects host/driver queue and
synchronization overhead, not additional device execution. Kernel compilation
was measured separately (1,407 ms in the first process and 553 ms in the
second) and is paid only when compiling the kernel, not on subsequent searches.

This explains why reducing host verification alone had limited effect. The
prior full-search number in `BITSET_PERFORMANCE.md` used an earlier build and
is not an apples-to-apples before measurement for this profiler.

## Parallel per-group phase offsets

The production kernel used one work item to calculate all 20 bucket offsets for
a group while the other 63 waited at the barrier. Now work items 0-19 each
calculate one offset concurrently. The phase keeps only its low 24 bits, so
32-bit multiplication and XOR preserve the exact modulo-`2^24` result.

The production 64-batch stage profile above compared the original and modified
kernel on the same GPU. Survivor count was **1,359,044** in every profile and
the exact verifier returned **45 candidates**, including the known seed. The
bounded GPU correctness suite also passed against exact scalar checks and
wraparound cases.

## Early Nether candidate search

As soon as 20 roof samples are collected, the mod now starts the Nether
candidate phase asynchronously. It searches only the 20 roof constraints,
then retains the candidate list until the normal crack request can validate
those candidates against all currently collected Nether floor and roof
samples. This overlaps the expensive candidate phase with continued sample
collection; the exact validation and full-world-seed search still require the
normal completed sample set. World generations invalidate old results after a
disconnect, and Nether OpenCL operations are serialized so early and manual
requests do not share the kernel concurrently.

The overlap benefit varies with player activity and collection timing. This
change does not skip candidates, constraints, or any section of the 48-bit
search. A focused test verifies that the early path passes exactly 20 roof
constraints to the candidate search.

## Verification

`gradlew test` passed with JDK 25. Tests executed the packaged GPU kernel on
the local Intel GPU, including candidate parity and boundary/wraparound checks.
The early-search test passed. The full in-game timing benefit was not measured.
Gradle deprecation, native-access, and test-fixture `Unsafe` warnings remain.
