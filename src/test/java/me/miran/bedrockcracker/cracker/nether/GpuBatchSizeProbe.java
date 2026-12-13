package me.miran.bedrockcracker.cracker.nether;

import org.jocl.CL;
import org.jocl.cl_kernel;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Measures how the number of kernel submissions affects the exhaustive 2^36
 * domain. Samples are interleaved across batch counts so that thermal drift and
 * background load cannot favour one configuration. Every size must return the
 * same sorted candidate list.
 */
public final class GpuBatchSizeProbe {
    private static final int[] BATCH_COUNTS = {64, 32, 16, 8, 4, 2, 1};

    public static void main(String[] args) throws Exception {
        int runs = args.length == 0 ? 3 : Integer.parseInt(args[0]);
        if (runs < 1 || runs > 9) throw new IllegalArgumentException("Expected runs in 1..9");
        long seed = (12345L << 12) | 1234;
        var tests = NetherSearchBenchmark.roofTests(seed);
        CL.setExceptionsEnabled(true);
        var device = RoofGpuBenchmark.findGpu();
        if (device == null) throw new IllegalStateException("No OpenCL GPU available");
        try (var gpu = new GpuBatchBenchmark.Fixture(device)) {
            cl_kernel kernel = gpu.kernel(OpenClTestSupport.resource("/assets/bedrockcracker/roof-filter.cl"));
            var filter = RoofBitsetFilter.prepareGpu(tests);
            List<Long> expected = search(gpu, kernel, tests, filter, (1L << 36) / 64, 64);
            if (expected.size() != 45) throw new AssertionError("Unexpected candidate count " + expected.size());
            Map<Integer, double[]> timings = new HashMap<>();
            for (int count : BATCH_COUNTS) timings.put(count, new double[runs]);
            for (int sample = 0; sample < runs; sample++) {
                for (int count : BATCH_COUNTS) {
                    long size = (1L << 36) / count;
                    long started = System.nanoTime();
                    List<Long> actual = search(gpu, kernel, tests, filter, size, count);
                    timings.get(count)[sample] = (System.nanoTime() - started) / 1_000_000.0;
                    if (!expected.equals(actual)) throw new AssertionError("Candidates differ at " + count);
                    System.out.printf(Locale.ROOT,
                            "sample=%d batches=%d full_domain_ms=%.3f candidates=%d parity=true%n",
                            sample, count, timings.get(count)[sample], actual.size());
                }
            }
            double reference = median(timings.get(64));
            for (int count : BATCH_COUNTS) {
                double median = median(timings.get(count));
                System.out.printf(Locale.ROOT, "batches=%d median_ms=%.3f speedup_vs_64=%.3fx%n",
                        count, median, reference / median);
            }
        }
    }

    private static List<Long> search(GpuBatchBenchmark.Fixture gpu, cl_kernel kernel,
                                     AbstractNetherCracker.Test[] tests, RoofBitsetFilter filter,
                                     long size, int count) {
        List<Long> result = new ArrayList<>();
        try (var search = new GpuRoofSearch(gpu.context, gpu.queue, kernel, tests, filter, 1 << 23)) {
            for (int batch = 0; batch < count; batch++) {
                result.addAll(search.searchRange(batch * size, (batch + 1) * size));
            }
        }
        result.sort(Long::compare);
        return result;
    }

    private static double median(double[] values) {
        double[] copy = values.clone();
        Arrays.sort(copy);
        return copy[copy.length / 2];
    }
}
