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
        CL.setExceptionsEnabled(true);
        cl_device_id device = findGpu();
        if (device == null) throw new IllegalStateException("No OpenCL GPU available for this benchmark");
        long knownSeed = (12345L << 18) | 1234;
        long[] hashes = Arrays.stream(NetherSearchBenchmark.roofTests(knownSeed))
                .mapToLong(AbstractNetherCracker.Test::hashXor).toArray();
        String reference;
        try (var input = GpuSearchBenchmark.class.getResourceAsStream("/nether-reference.cl")) {
            if (input == null) throw new AssertionError("Missing reference kernel");
            reference = new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
        String optimized;
        try (var input = GpuSearchBenchmark.class.getResourceAsStream("/assets/bedrockcracker/cracking.cl")) {
            if (input == null) throw new AssertionError("Missing production kernel");
            optimized = new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
        long[] length = new long[1];
        clGetDeviceInfo(device, CL_DEVICE_NAME, 0, null, length);
        byte[] name = new byte[(int) length[0]];
        clGetDeviceInfo(device, CL_DEVICE_NAME, name.length, Pointer.to(name), null);
        System.out.println("GPU=" + new String(name, StandardCharsets.UTF_8).trim());
        System.out.println("prefixes_per_dispatch=67108864 global_work_size=1048576 warmup_pairs=3 measurement_pairs=9");
        cl_context context = clCreateContext(null, 1, new cl_device_id[]{device}, null, null, null);
        var properties = new cl_queue_properties();
        properties.addProperty(CL_QUEUE_PROPERTIES, CL_QUEUE_PROFILING_ENABLE);
        cl_command_queue queue = clCreateCommandQueueWithProperties(context, device, properties, null);
        cl_program[] programs = new cl_program[2];
        cl_kernel[] kernels = new cl_kernel[2];
        LongBuffer lowBits = new LongBuffer(context, new long[]{0});
        LongBuffer tests = new LongBuffer(context, hashes);
        LongBuffer results = new LongBuffer(context, 65536);
        IntBuffer count = new IntBuffer(context, 1);
        try {
            String[] sources = {reference, optimized};
            for (int variant = 0; variant < 2; variant++) {
                String bounded = sources[variant].replace("#define ID_LIMIT (1L << 30)", "#define ID_LIMIT (1L << 26)");
                if (bounded.equals(sources[variant])) throw new AssertionError("Search limit was not reduced");
                programs[variant] = clCreateProgramWithSource(context, 1, new String[]{bounded}, null, null);
                clBuildProgram(programs[variant], 0, null, null, null, null);
                kernels[variant] = clCreateKernel(programs[variant], "crack", null);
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
                    count.write(queue, new int[]{0});
                    cl_event event = new cl_event();
                    try {
                        clEnqueueNDRangeKernel(queue, kernels[variant], 1, null,
                                new long[]{1 << 20}, null, 0, null, event);
                        clFinish(queue);
                        long[] start = new long[1];
                        long[] end = new long[1];
                        clGetEventProfilingInfo(event, CL_PROFILING_COMMAND_START, Sizeof.cl_ulong, Pointer.to(start), null);
                        clGetEventProfilingInfo(event, CL_PROFILING_COMMAND_END, Sizeof.cl_ulong, Pointer.to(end), null);
                        int size = count.read(queue)[0];
                        if (size < 0 || size > 65536) throw new AssertionError("Results exceed benchmark capacity: " + size);
                        long[] values = results.read(queue, size);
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
        } finally {
            count.release();
            results.release();
            tests.release();
            lowBits.release();
            for (cl_kernel kernel : kernels) if (kernel != null) clReleaseKernel(kernel);
            for (cl_program program : programs) if (program != null) clReleaseProgram(program);
            clReleaseCommandQueue(queue);
            clReleaseContext(context);
        }
    }

    private static cl_device_id findGpu() {
        int[] size = new int[1];
        clGetPlatformIDs(0, null, size);
        cl_platform_id[] platforms = new cl_platform_id[size[0]];
        clGetPlatformIDs(platforms.length, platforms, null);
        for (var platform : platforms) {
            try {
                cl_device_id[] device = new cl_device_id[1];
                clGetDeviceIDs(platform, CL_DEVICE_TYPE_GPU, 1, device, null);
                return device[0];
            } catch (CLException e) {
                if (e.getStatus() != CL_DEVICE_NOT_FOUND) throw e;
            }
        }
        return null;
    }
}
