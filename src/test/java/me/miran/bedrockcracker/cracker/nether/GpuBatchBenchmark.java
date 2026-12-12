package me.miran.bedrockcracker.cracker.nether;

import org.jocl.CL;
import org.jocl.cl_command_queue;
import org.jocl.cl_context;
import org.jocl.cl_device_id;
import org.jocl.cl_kernel;
import org.jocl.cl_program;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import static org.jocl.CL.clBuildProgram;
import static org.jocl.CL.clCreateCommandQueueWithProperties;
import static org.jocl.CL.clCreateContext;
import static org.jocl.CL.clCreateKernel;
import static org.jocl.CL.clCreateProgramWithSource;
import static org.jocl.CL.clReleaseCommandQueue;
import static org.jocl.CL.clReleaseContext;
import static org.jocl.CL.clReleaseKernel;
import static org.jocl.CL.clReleaseProgram;

/** Paired full-domain comparison against the host, masks, and kernel at goal start. */
public final class GpuBatchBenchmark {
    public static void main(String[] args) throws Exception {
        int runs = args.length > 0 ? Integer.parseInt(args[0]) : 5;
        if (runs < 1 || runs > 99 || (runs & 1) == 0) throw new IllegalArgumentException("Expected an odd run count in 1..99");
        long seed = (12345L << 12) | 1234;
        var tests = NetherSearchBenchmark.roofTests(seed);
        if (!Arrays.equals(startingPairTables(tests), RoofBitsetFilter.prepareGpu(tests).packedPairTables())) {
            throw new AssertionError("Starting/current mask tables differ");
        }
        CL.setExceptionsEnabled(true);
        var device = RoofGpuBenchmark.findGpu();
        if (device == null) throw new IllegalStateException("No OpenCL GPU available for this benchmark");
        try (var gpu = new Fixture(device)) {
            cl_kernel kernel = gpu.kernel(resource("/assets/bedrockcracker/roof-filter.cl"));
            cl_kernel starting = gpu.kernel(resource("/roof-filter-starting.cl"));
            double[][] times = new double[2][runs];
            List<Long> expected = null;
            for (int sample = -1; sample < runs; sample++) {
                for (int order = 0; order < 2; order++) {
                    int variant = (Math.max(sample, 0) + order) & 1;
                    long started = System.nanoTime();
                    List<Long> actual = new ArrayList<>();
                    if (variant == 0) {
                        long[] paired = startingPairTables(tests);
                        try (var search = new StartingGpuRoofSearch(gpu.context, gpu.queue, starting, tests, paired, 1 << 16)) {
                            for (int batch = 0; batch < 64; batch++) {
                                actual.addAll(search.searchBatch((long) batch << 30, (long) (batch + 1) << 30));
                            }
                        }
                    } else {
                        var filter = RoofBitsetFilter.prepareGpu(tests);
                        try (var search = new GpuRoofSearch(gpu.context, gpu.queue, kernel, tests, filter, 1 << 16)) {
                            for (int batch = 0; batch < 64; batch++) {
                                actual.addAll(search.searchBatch((long) batch << 30, (long) (batch + 1) << 30));
                            }
                        }
                    }
                    double elapsed = (System.nanoTime() - started) / 1e6;
                    actual.sort(Long::compare);
                    if (!actual.contains(seed)) throw new AssertionError("Known seed lost");
                    if (expected == null) expected = actual;
                    else if (!expected.equals(actual)) throw new AssertionError("Full-domain candidates differ");
                    if (sample >= 0) times[variant][sample] = elapsed;
                    System.out.printf(Locale.ROOT, "variant=%s sample=%d full_domain_ms=%.3f candidates=%d parity=true%n",
                            variant == 0 ? "starting" : "current", sample, elapsed, actual.size());
                }
            }
            Arrays.sort(times[0]);
            Arrays.sort(times[1]);
            System.out.printf(Locale.ROOT, "starting_median_ms=%.3f current_median_ms=%.3f speedup=%.3fx%n",
                    times[0][runs / 2], times[1][runs / 2], times[0][runs / 2] / times[1][runs / 2]);
        }
    }

    static long[] startingPairTables(AbstractNetherCracker.Test[] tests) {
        long[] tables = RoofTableBenchmark.reference(tests, 5);
        int pairWords = 32 * 32 * 64;
        long[] packed = new long[10 * pairWords];
        for (int pair = 0; pair < 10; pair++) {
            for (int firstBucket = 0; firstBucket < 32; firstBucket++) {
                int firstOffset = pair * 2 * 2048 + firstBucket * 64;
                for (int secondBucket = 0; secondBucket < 32; secondBucket++) {
                    int secondOffset = (pair * 2 + 1) * 2048 + secondBucket * 64;
                    int outputOffset = pair * pairWords + (firstBucket * 32 + secondBucket) * 64;
                    for (int word = 0; word < 64; word++) {
                        packed[outputOffset + word] = tables[firstOffset + word] & tables[secondOffset + word];
                    }
                }
            }
        }
        return packed;
    }

    private static String resource(String path) throws IOException {
        try (var input = GpuBatchBenchmark.class.getResourceAsStream(path)) {
            if (input == null) throw new IOException("Missing OpenCL source: " + path);
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static final class Fixture implements AutoCloseable {
        final cl_context context;
        final cl_command_queue queue;
        private final List<cl_kernel> kernels = new ArrayList<>();

        Fixture(cl_device_id device) {
            context = clCreateContext(null, 1, new cl_device_id[]{device}, null, null, null);
            try {
                queue = clCreateCommandQueueWithProperties(context, device, null, null);
            } catch (RuntimeException | Error failure) {
                clReleaseContext(context);
                throw failure;
            }
        }

        cl_kernel kernel(String source) {
            cl_program program = clCreateProgramWithSource(context, 1, new String[]{source}, null, null);
            try {
                clBuildProgram(program, 0, null, null, null, null);
                cl_kernel kernel = clCreateKernel(program, "filter_roots", null);
                try {
                    kernels.add(kernel);
                } catch (RuntimeException | Error failure) {
                    clReleaseKernel(kernel);
                    throw failure;
                }
                return kernel;
            } finally {
                clReleaseProgram(program);
            }
        }

        @Override
        public void close() {
            for (var kernel : kernels) clReleaseKernel(kernel);
            clReleaseCommandQueue(queue);
            clReleaseContext(context);
        }
    }
}
