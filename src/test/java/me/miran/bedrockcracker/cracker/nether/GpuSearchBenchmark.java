package me.miran.bedrockcracker.cracker.nether;

import me.miran.bedrockcracker.cracker.util.jocl.IntBuffer;
import me.miran.bedrockcracker.cracker.util.jocl.LongBuffer;
import org.jocl.*;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import static org.jocl.CL.*;

/** Device-profiled paired GPU benchmark; never launches the full 48-bit search. */
public final class GpuSearchBenchmark {
    public static void main(String[] args) throws Exception {
        cl_device_id device = OpenClTestSupport.requireGpu();
        long knownSeed = (12345L << 18) | 1234;
        long[] hashes = Arrays.stream(NetherSearchBenchmark.roofTests(knownSeed))
                .mapToLong(AbstractNetherCracker.Test::hashXor).toArray();
        String reference = OpenClTestSupport.resource("/nether-reference.cl");
        String optimized = OpenClTestSupport.resource("/assets/bedrockcracker/cracking.cl");
        long[] length = new long[1];
        clGetDeviceInfo(device, CL_DEVICE_NAME, 0, null, length);
        byte[] name = new byte[(int) length[0]];
        clGetDeviceInfo(device, CL_DEVICE_NAME, name.length, Pointer.to(name), null);
        System.out.println("GPU=" + new String(name, StandardCharsets.UTF_8).trim());
        System.out.println("prefixes_per_dispatch=67108864 global_work_size=1048576 warmup_pairs=3 measurement_pairs=9");
        try (var gpu = new OpenClTestSupport.Fixture(device, true);
             var lowBits = new LongBuffer(gpu.context, new long[]{0});
             var tests = new LongBuffer(gpu.context, hashes);
             var results = new LongBuffer(gpu.context, 65536);
             var count = new IntBuffer(gpu.context, 1)) {
            cl_kernel[] kernels = new cl_kernel[2];
            String[] sources = {reference, optimized};
            for (int variant = 0; variant < 2; variant++) {
                String bounded = sources[variant].replace("#define ID_LIMIT (1L << 30)", "#define ID_LIMIT (1L << 26)");
                if (bounded.equals(sources[variant])) throw new AssertionError("Search limit was not reduced");
                kernels[variant] = gpu.kernel(bounded, "crack");
                lowBits.passAsArg(kernels[variant], 0);
                tests.passAsArg(kernels[variant], 1);
                results.passAsArg(kernels[variant], 2);
                count.passAsArg(kernels[variant], 3);
                clSetKernelArg(kernels[variant], 4, Sizeof.cl_int, Pointer.to(new int[]{65536}));
            }
            double[][] times = new double[2][9];
            for (int sample = -3; sample < 9; sample++) {
                List<Long> expected = null;
                for (int order = 0; order < 2; order++) {
                    int variant = (Math.max(sample, 0) + order) & 1;
                    count.write(gpu.queue, new int[]{0});
                    cl_event event = new cl_event();
                    clEnqueueNDRangeKernel(gpu.queue, kernels[variant], 1, null,
                            new long[]{1 << 20}, null, 0, null, event);
                    try {
                        clFinish(gpu.queue);
                        long[] start = new long[1];
                        long[] end = new long[1];
                        clGetEventProfilingInfo(event, CL_PROFILING_COMMAND_START, Sizeof.cl_ulong, Pointer.to(start), null);
                        clGetEventProfilingInfo(event, CL_PROFILING_COMMAND_END, Sizeof.cl_ulong, Pointer.to(end), null);
                        int size = count.read(gpu.queue)[0];
                        if (size < 0 || size > 65536) throw new AssertionError("Results exceed benchmark capacity: " + size);
                        long[] values = results.read(gpu.queue, size);
                        List<Long> actual = new ArrayList<>();
                        for (int i = 0; i < size; i++) actual.add(values[i]);
                        actual.sort(Long::compare);
                        if (!actual.contains(knownSeed)) throw new AssertionError("Lost known seed");
                        if (expected == null) expected = actual;
                        else if (!expected.equals(actual)) throw new AssertionError("GPU candidate sets differ");
                        if (sample >= 0) {
                            times[variant][sample] = (end[0] - start[0]) / 1_000_000.0;
                            System.out.printf(Locale.ROOT, "variant=%s sample=%d device_ms=%.3f candidates=%d%n",
                                    variant == 0 ? "reference" : "optimized", sample + 1, times[variant][sample], size);
                        }
                    } finally {
                        clReleaseEvent(event);
                    }
                }
            }
            for (int variant = 0; variant < 2; variant++) {
                Arrays.sort(times[variant]);
                System.out.printf(Locale.ROOT, "variant=%s median_device_ms=%.3f min_ms=%.3f max_ms=%.3f%n",
                        variant == 0 ? "reference" : "optimized", times[variant][4], times[variant][0], times[variant][8]);
            }
        }
    }
}
