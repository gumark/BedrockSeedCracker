# GPU Nether host-verification performance

Date: 2026-12-06
Scope: `GpuRoofSearch` host-side verification and kernel-argument setup. The
paired-mask kernel optimization added later is documented in
[BITSET_PERFORMANCE.md](BITSET_PERFORMANCE.md) and
[NETHER_PERFORMANCE.md](NETHER_PERFORMANCE.md).

## What changed

`GpuRoofSearch.searchBatch` used to run the exact CPU verification of every
conservative survivor prefix on the calling thread, one prefix after another.
The prefixes are independent, so verification now runs on a dedicated
`ExecutorService` owned by each `GpuRoofSearch` instance:

- Pool size is `Runtime.getRuntime().availableProcessors()`, with daemon
  threads, shut down in `close()`.
- Prefixes are split into contiguous chunks (`min(size, 4 * parallelism)`)
  rather than one task per prefix. Per-prefix tasks cost far more in dispatch
  than the verification itself (see below).
- Each chunk returns its own result list. Lists are concatenated in chunk
  order, and chunks cover prefixes in order, so the returned candidate order is
  unchanged and deterministic.
- Worker exceptions are unwrapped from `ExecutionException` and rethrown
  (`RuntimeException`/`Error`) or wrapped in `IllegalStateException`.
  Interrupts restore the interrupt flag and fail with `IllegalStateException`.
- Below `PARALLEL_VERIFY_THRESHOLD` (16,384 survivors) verification stays on
  the calling thread, because pool wake-up cost exceeds the work at that size.
- The overflow-retry loop is unchanged: it still re-dispatches the kernel with
  a larger root buffer before any verification starts.
- Invariant kernel arguments (`masks`, `hashes`, `count`) are now set once per
  `GpuRoofSearch`; the roots argument is re-set only when the buffer is
  reallocated, while `capacity`, `start` and `end` are still set per batch.

## Methodology

Machine: Intel Core i3-1005G1, 2 cores / 4 logical processors, Intel UHD
OpenCL GPU. JDK 25. Commands were run with:

```powershell
.\gradlew.bat test "-Porg.gradle.java.installations.paths=$env:USERPROFILE\.gradle\jdks\jdk-25.0.4.1+1"
.\gradlew.bat benchmarkRoofGpu "-Porg.gradle.java.installations.paths=$env:USERPROFILE\.gradle\jdks\jdk-25.0.4.1+1"
```

`benchmarkRoofGpu` uses 2^27 root prefixes. Note that this benchmark performs
its own serial exact verification in the harness instead of calling
`GpuRoofSearch.searchBatch`, so it measures the kernel, not the host
verification change. Its device time is the relevant kernel number; its wall
time is reported for completeness.

The host-verification numbers come from a temporary probe (not committed) that
dispatched the same kernel to obtain the survivor prefixes, then timed serial
verification against the chunked pool. Each variant was warmed up and the
median of nine samples is shown. The probe was run at the benchmark size
(2^27, 2,841 survivors) and at a production-sized batch (2^30, 22,359
survivors).

## Results

`benchmarkRoofGpu`, bitset variant, 2^27 prefixes:

| Metric | Before | After (run 1) | After (run 2) |
| --- | ---: | ---: | ---: |
| device_ms median | 3.886 | 3.885 | 3.933 |
| wall_ms median | 5.964 | 5.937 | 6.630 |
| survivors | 2,841 | 2,841 | 2,841 |
| candidates | 45 | 45 | 45 |

The kernel was not modified, so the device median is expected to be unchanged.
The two after-runs bracket the baseline; the spread (especially wall time,
which also moved for the DFS variant) is machine noise on a 4-thread CPU.

Host verification only, 4 logical processors:

| Survivors | Serial median | Chunked pool median | Change |
| ---: | ---: | ---: | --- |
| 2,841 (2^27) | 0.266-0.603 ms | 1.031 ms | slower; kept serial below threshold |
| 22,359 (2^30) | 1.421-1.839 ms | 1.187-1.634 ms | ~13-16% faster |

The first naive implementation (one task per prefix) took 4.935 ms for the
2,841-prefix case, which is why chunking and the threshold exist.

## Honest scope note

- The host verification is a small part of the 2^27 wall time: roughly 0.3 ms
  of ~6 ms, not the ~2 ms that includes `clFinish`, count/root reads and
  argument setup. Parallel verification therefore cannot move the benchmark
  wall median much, and with only 4 logical CPUs the measured gain at
  production-sized batches is a few tenths of a millisecond.
- The per-batch parallel gain is small, but it is in the right direction for
  large survivor counts and the serial path is retained where the pool would
  lose.
- Timings on this machine are short and noisy; the ranges above are reported
  instead of a single number.

## Kernel micro-optimization proposals (not applied)

`roof-filter.cl` currently has unrelated uncommitted changes, so it was left
untouched. These are proposed follow-ups, to be validated against
`GpuKernelTest` and `GpuRoofSearchTest` before adoption:

1. Keep the phase computation in 32 bits. The final bucket only uses the low
   24 bits, and `(uint)((group ^ highHash) * MULTIPLY) & 0xffffff` equals
   `(((uint)(group & 0xffffff) ^ highHash) * (uint)MULTIPLY) & 0xffffff`
   modulo 2^24. On this GPU the 64-bit multiply is likely the most expensive
   instruction in the inner loop.
2. Hoist the invariant part of `group` out of the `t` loop: compute
   `uint group = (uint)(word >> 6) & 0xffffff` once per word.
3. Replace `t * TABLE_WORDS + bucket * WORDS + column` with an incremented
   table offset plus `bucket << BUCKET_BITS`, removing multiplies from the
   inner loop.
4. Precomputing all 20 `hashes[t] >> 24` values once per work item is only a
   win when each work item processes many words (the full 2^36 search). At the
   2^27 benchmark size each work item handles about two words, so eager
   precomputation can do more work than the early-exit `t` loop. Measure both.
5. Any change must stay conservative: never reject a prefix that the exact
   search could accept. Keep Java and kernel constants in sync.
