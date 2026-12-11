package me.miran.bedrockcracker.cracker.nether;

import me.miran.bedrockcracker.ClientFixture;
import me.miran.bedrockcracker.cracker.util.jocl.IntBuffer;
import me.miran.bedrockcracker.cracker.util.jocl.LongBuffer;
import org.jocl.*;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import static org.jocl.CL.*;

/** Opt-in exhaustive 48-bit candidate-phase comparison; may take several minutes. */
public final class FullNetherBenchmark {
    public static void main(String[] args) throws Exception {
        long seed = (12345L << 12) | 1234;
        var tests = NetherSearchBenchmark.roofTests(seed);
        try (var gpu = new GpuRoofSearchTest.GpuFixture(); var client = new ClientFixture()) {
            cl_kernel baseline = clCreateKernel(gpu.program, "crack", null);
            long[] hashes = Arrays.stream(tests).mapToLong(AbstractNetherCracker.Test::hashXor).toArray();
            List<Long> expected = new ArrayList<>();
            LongBuffer hashBuffer = new LongBuffer(gpu.context, hashes);
            LongBuffer output = new LongBuffer(gpu.context, 1 << 20);
            IntBuffer count = new IntBuffer(gpu.context, 1);
            try {
                long started = System.nanoTime();
                for (int batch = 0; batch < 64; batch++) {
                    LongBuffer partition = new LongBuffer(gpu.context, new long[]{batch});
                    try {
                        count.write(gpu.queue, new int[]{0});
                        partition.passAsArg(baseline, 0);
                        hashBuffer.passAsArg(baseline, 1);
                        output.passAsArg(baseline, 2);
                        count.passAsArg(baseline, 3);
                        clSetKernelArg(baseline, 4, Sizeof.cl_int, Pointer.to(new int[]{1 << 20}));
                        clEnqueueNDRangeKernel(gpu.queue, baseline, 1, null,
                                new long[]{1 << 20}, null, 0, null, null);
                        clFinish(gpu.queue);
                        int size = count.read(gpu.queue)[0];
                        if (size < 0 || size > (1 << 20)) throw new AssertionError("Reference output overflow: " + size);
                        long[] values = output.read(gpu.queue, size);
                        for (int i = 0; i < size; i++) expected.add(values[i]);
                    } finally {
                        partition.release();
                    }
                }
                report("gpu_dfs", started, expected);
            } finally {
                count.release();
                output.release();
                hashBuffer.release();
                clReleaseKernel(baseline);
            }
            expected.sort(Long::compare);
            if (!expected.contains(seed)) throw new AssertionError("Reference lost known seed");
            long started = System.nanoTime();
            var filter = RoofBitsetFilter.prepareGpu(tests);
            List<Long> actual = new ArrayList<>();
            try (var search = new GpuRoofSearch(gpu.context, gpu.queue, gpu.kernel, tests, filter, 1 << 16)) {
                for (int batch = 0; batch < 64; batch++) {
                    actual.addAll(search.searchBatch((long) batch << 30, (long) (batch + 1) << 30));
                }
            }
            report("gpu_bitsets_including_tables_and_cpu_verification", started, actual);
            actual.sort(Long::compare);
            if (!expected.equals(actual)) throw new AssertionError("Full GPU candidate sets differ");
            started = System.nanoTime();
            List<Long> cpu = new DefaultNetherCracker().getSeedCandidates(tests);
            report("cpu_bitsets_production_workers_including_tables", started, cpu);
            cpu.sort(Long::compare);
            if (!expected.equals(cpu)) throw new AssertionError("Full CPU candidate sets differ");
            System.out.println("full_48_bit_candidate_sets_identical=true known_seed_present=true");
        }
    }

    private static void report(String variant, long started, List<Long> results) {
        System.out.printf(Locale.ROOT, "variant=%s elapsed_ms=%.3f candidates=%d%n",
                variant, (System.nanoTime() - started) / 1_000_000.0, results.size());
    }
}
