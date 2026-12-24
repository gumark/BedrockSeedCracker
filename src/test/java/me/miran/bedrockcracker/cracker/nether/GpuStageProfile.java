package me.miran.bedrockcracker.cracker.nether;

import me.miran.bedrockcracker.cracker.util.jocl.IntBuffer;
import me.miran.bedrockcracker.cracker.util.jocl.LongBuffer;
import org.jocl.Pointer;
import org.jocl.Sizeof;
import org.jocl.cl_event;
import org.jocl.cl_kernel;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import static org.jocl.CL.*;

/**
 * Opt-in stage breakdown of the complete production GPU candidate phase:
 * 64 batches of 2^30 root prefixes, as GPUNetherCracker runs them.
 */
public final class GpuStageProfile {
    public static void main(String[] args) throws Exception {
        int runs = args.length > 0 ? Integer.parseInt(args[0]) : 3;
        long seed = (12345L << 12) | 1234;
        var tests = NetherSearchBenchmark.roofTests(seed);
        try (var gpu = new OpenClTestSupport.Fixture(OpenClTestSupport.requireGpu(), true)) {
            long compileStart = System.nanoTime();
            cl_kernel kernel = gpu.kernel(OpenClTestSupport.resource("/assets/bedrockcracker/roof-filter.cl"), "filter_roots");
            System.out.printf(Locale.ROOT, "compile_ms=%.3f%n", ms(System.nanoTime() - compileStart));

            for (int run = 0; run < runs; run++) {
                profile(gpu, kernel, tests, seed, run);
            }

            // Cross-check the production wrapper end to end.
            long started = System.nanoTime();
            var filter = RoofBitsetFilter.prepareGpu(tests);
            List<Long> production = new ArrayList<>();
            try (var search = new GpuRoofSearch(gpu.context, gpu.queue, kernel, tests, filter, 1 << 16)) {
                for (int batch = 0; batch < 64; batch++) {
                    production.addAll(search.searchBatch((long) batch << 30, (long) (batch + 1) << 30));
                }
            }
            System.out.printf(Locale.ROOT, "production_wrapper_total_ms=%.3f candidates=%d%n",
                    ms(System.nanoTime() - started), production.size());
            if (!production.contains(seed)) throw new AssertionError("Lost known seed");
        }
    }

    private static void profile(OpenClTestSupport.Fixture gpu, cl_kernel kernel,
                                AbstractNetherCracker.Test[] tests, long seed, int run) {
        long total = System.nanoTime();

        long t = System.nanoTime();
        var filter = RoofBitsetFilter.prepareGpu(tests);
        long tableNs = System.nanoTime() - t;

        t = System.nanoTime();
        long[] packed = filter.packedPairTables();
        long packNs = System.nanoTime() - t;

        long[] exact = DefaultNetherCracker.prepareRoofHashes(tests);
        var cracker = new DefaultNetherCracker();
        int capacity = 1 << 16;

        t = System.nanoTime();
        var masks = new LongBuffer(gpu.context, packed);
        var hashes = new LongBuffer(gpu.context, Arrays.stream(tests)
                .mapToLong(AbstractNetherCracker.Test::hashXor).toArray());
        var roots = new LongBuffer(gpu.context, capacity);
        var count = new IntBuffer(gpu.context, 1);
        masks.passAsArg(kernel, 0);
        hashes.passAsArg(kernel, 1);
        roots.passAsArg(kernel, 2);
        count.passAsArg(kernel, 3);
        clSetKernelArg(kernel, 4, Sizeof.cl_int, Pointer.to(new int[]{capacity}));
        long allocNs = System.nanoTime() - t;

        long resetNs = 0, enqueueNs = 0, finishNs = 0, deviceNs = 0, countNs = 0, readNs = 0, verifyNs = 0;
        long survivors = 0;
        List<Long> candidates = new ArrayList<>();
        try {
            for (int batch = 0; batch < 64; batch++) {
                long start = (long) batch << 30, end = (long) (batch + 1) << 30;

                t = System.nanoTime();
                count.write(gpu.queue, new int[]{0});
                resetNs += System.nanoTime() - t;

                t = System.nanoTime();
                clSetKernelArg(kernel, 5, Sizeof.cl_ulong, Pointer.to(new long[]{start}));
                clSetKernelArg(kernel, 6, Sizeof.cl_ulong, Pointer.to(new long[]{end}));
                cl_event event = new cl_event();
                clEnqueueNDRangeKernel(gpu.queue, kernel, 1, null,
                        new long[]{((end - start) >>> 12) << 5}, new long[]{32}, 0, null, event);
                enqueueNs += System.nanoTime() - t;

                t = System.nanoTime();
                clFinish(gpu.queue);
                finishNs += System.nanoTime() - t;
                long[] s = new long[1], e = new long[1];
                clGetEventProfilingInfo(event, CL_PROFILING_COMMAND_START, Sizeof.cl_ulong, Pointer.to(s), null);
                clGetEventProfilingInfo(event, CL_PROFILING_COMMAND_END, Sizeof.cl_ulong, Pointer.to(e), null);
                deviceNs += e[0] - s[0];
                clReleaseEvent(event);

                t = System.nanoTime();
                int size = count.read(gpu.queue)[0];
                countNs += System.nanoTime() - t;
                if (size < 0 || size > capacity) throw new AssertionError("Probe capacity too small: " + size);
                survivors += size;

                t = System.nanoTime();
                long[] prefixes = roots.read(gpu.queue, size);
                readNs += System.nanoTime() - t;

                t = System.nanoTime();
                for (int i = 0; i < size; i++) cracker.runRoofChecks(tests, exact, prefixes[i], candidates);
                verifyNs += System.nanoTime() - t;
            }
        } finally {
            count.release();
            roots.release();
            hashes.release();
            masks.release();
        }
        long totalNs = System.nanoTime() - total;
        if (!candidates.contains(seed)) throw new AssertionError("Lost known seed");

        System.out.printf(Locale.ROOT,
                "run=%d total_ms=%.1f table_build_ms=%.1f pack_ms=%.1f alloc_ms=%.1f reset_ms=%.1f enqueue_ms=%.1f"
                        + " finish_ms=%.1f device_ms=%.1f count_read_ms=%.1f roots_read_ms=%.1f verify_ms=%.1f"
                        + " survivors=%d candidates=%d%n",
                run + 1, ms(totalNs), ms(tableNs), ms(packNs), ms(allocNs), ms(resetNs), ms(enqueueNs),
                ms(finishNs), ms(deviceNs), ms(countNs), ms(readNs), ms(verifyNs), survivors, candidates.size());
    }

    private static double ms(long nanos) {
        return nanos / 1_000_000.0;
    }
}
