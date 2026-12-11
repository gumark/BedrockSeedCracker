package me.miran.bedrockcracker.cracker.nether;

import me.miran.bedrockcracker.cracker.util.jocl.Buffer;
import me.miran.bedrockcracker.cracker.util.jocl.IntBuffer;
import me.miran.bedrockcracker.cracker.util.jocl.LongBuffer;
import org.jocl.*;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import static org.jocl.CL.*;

/** Opt-in equal-domain comparison of GPU DFS and bitsets plus exact CPU verification. */
public final class RoofGpuBenchmark {
    public static void main(String[] args) throws Exception {
        CL.setExceptionsEnabled(true);
        var device = findGpu();
        if (device == null) throw new IllegalStateException("No OpenCL GPU available for this benchmark");
        int prefixBits = args.length > 0 ? Integer.parseInt(args[0]) : 27;
        if (prefixBits < 14 || prefixBits > 30) throw new IllegalArgumentException("Expected 14..30 root-prefix bits");
        long limit = 1L << prefixBits;
        long knownSeed = (12345L << 12) | 1234;
        var constraints = NetherSearchBenchmark.roofTests(knownSeed);
        long[] hashes = Arrays.stream(constraints).mapToLong(AbstractNetherCracker.Test::hashXor).toArray();
        long buildStart = System.nanoTime();
        var filter = RoofBitsetFilter.prepareGpu(constraints);
        long[] flattened = filter.packedPairTables();
        System.out.printf(Locale.ROOT, "table_build_ms=%.3f bytes=%d prefixes=%d%n",
                (System.nanoTime() - buildStart) / 1_000_000.0, flattened.length * 8, limit);
        String reference = resource("/assets/bedrockcracker/cracking.cl");
        if (!reference.contains("#define ID_LIMIT (1L << 30)")
                || !reference.contains("(id << 6 | lowBits) << 12")) {
            throw new AssertionError("Reference search domain could not be adapted");
        }
        String baseline = reference
                .replace("#define ID_LIMIT (1L << 30)", "#define ID_LIMIT (1L << " + prefixBits + ")")
                .replace("(id << 6 | lowBits) << 12", "(id + lowBits) << 12");
        String optimized = resource("/assets/bedrockcracker/roof-filter.cl");
        var cracker = new DefaultNetherCracker();
        long[] exact = DefaultNetherCracker.prepareRoofHashes(constraints);
        try (var gpu = new BenchmarkFixture(device)) {
            var lowBits = gpu.buffer(new LongBuffer(gpu.context, new long[]{0}));
            var tests = gpu.buffer(new LongBuffer(gpu.context, hashes));
            var masks = gpu.buffer(new LongBuffer(gpu.context, flattened));
            var results = gpu.buffer(new LongBuffer(gpu.context, 1 << 20));
            var count = gpu.buffer(new IntBuffer(gpu.context, 1));
            cl_kernel[] kernels = new cl_kernel[2];
            String[] sources = {baseline, optimized};
            for (int variant = 0; variant < 2; variant++) {
                kernels[variant] = gpu.kernel(sources[variant], variant == 0 ? "crack" : "filter_roots");
                (variant == 0 ? lowBits : masks).passAsArg(kernels[variant], 0);
                tests.passAsArg(kernels[variant], 1);
                results.passAsArg(kernels[variant], 2);
                count.passAsArg(kernels[variant], 3);
                clSetKernelArg(kernels[variant], 4, Sizeof.cl_int, Pointer.to(new int[]{1 << 20}));
                if (variant == 1) {
                    clSetKernelArg(kernels[variant], 5, Sizeof.cl_ulong, Pointer.to(new long[]{0}));
                    clSetKernelArg(kernels[variant], 6, Sizeof.cl_ulong, Pointer.to(new long[]{limit}));
                }
            }
            double[][] deviceTimes = new double[2][9];
            double[][] wallTimes = new double[2][9];
            for (int sample = -3; sample < 9; sample++) {
                List<Long> expected = null;
                for (int order = 0; order < 2; order++) {
                    int variant = (Math.max(sample, 0) + order) & 1;
                    long wallStart = System.nanoTime();
                    count.write(gpu.queue, new int[]{0});
                    cl_event event = new cl_event();
                    // The bitset kernel runs one workgroup per 4096-prefix group
                    // (32 work items processing two words each), matching GpuRoofSearch's production launch.
                    clEnqueueNDRangeKernel(gpu.queue, kernels[variant], 1, null,
                            variant == 0 ? new long[]{1 << 20} : new long[]{(limit >> 12) << 5},
                            variant == 0 ? null : new long[]{32}, 0, null, event);
                    try {
                        clFinish(gpu.queue);
                        long[] start = new long[1], end = new long[1];
                        clGetEventProfilingInfo(event, CL_PROFILING_COMMAND_START, Sizeof.cl_ulong, Pointer.to(start), null);
                        clGetEventProfilingInfo(event, CL_PROFILING_COMMAND_END, Sizeof.cl_ulong, Pointer.to(end), null);
                        int size = count.read(gpu.queue)[0];
                        if (size < 0 || size > (1 << 20)) throw new AssertionError("Output overflow: " + size);
                        long[] values = results.read(gpu.queue, size);
                        List<Long> actual = new ArrayList<>();
                        for (int i = 0; i < size; i++) {
                            long value = values[i];
                            if (variant == 0) actual.add(value);
                            else cracker.runRoofChecks(constraints, exact, value, actual);
                        }
                        double wallMs = (System.nanoTime() - wallStart) / 1_000_000.0;
                        actual.sort(Long::compare);
                        if (!actual.contains(knownSeed)) throw new AssertionError("Lost known seed");
                        if (expected == null) expected = actual;
                        else if (!expected.equals(actual)) throw new AssertionError("GPU candidate sets differ");
                        if (sample >= 0) {
                            deviceTimes[variant][sample] = (end[0] - start[0]) / 1_000_000.0;
                            wallTimes[variant][sample] = wallMs;
                            System.out.printf(Locale.ROOT, "variant=%s sample=%d device_ms=%.3f wall_ms=%.3f outputs=%d candidates=%d%n",
                                    variant == 0 ? "dfs" : "bitset", sample + 1, deviceTimes[variant][sample], wallMs, size, actual.size());
                        }
                    } finally {
                        clReleaseEvent(event);
                    }
                }
            }
            for (int variant = 0; variant < 2; variant++) {
                Arrays.sort(deviceTimes[variant]);
                Arrays.sort(wallTimes[variant]);
                System.out.printf(Locale.ROOT, "variant=%s median_device_ms=%.3f median_wall_ms=%.3f%n",
                        variant == 0 ? "dfs" : "bitset", deviceTimes[variant][4], wallTimes[variant][4]);
            }
        }
    }

    static cl_device_id findGpu() {
        int[] count = new int[1];
        clGetPlatformIDs(0, null, count);
        if (count[0] == 0) return null;
        cl_platform_id[] platforms = new cl_platform_id[count[0]];
        clGetPlatformIDs(platforms.length, platforms, null);
        for (cl_platform_id platform : platforms) {
            try {
                cl_device_id[] devices = new cl_device_id[1];
                clGetDeviceIDs(platform, CL_DEVICE_TYPE_GPU, devices.length, devices, null);
                return devices[0];
            } catch (CLException failure) {
                if (failure.getStatus() != CL_DEVICE_NOT_FOUND) throw failure;
            }
        }
        return null;
    }

    private static String resource(String path) throws IOException {
        try (var input = RoofGpuBenchmark.class.getResourceAsStream(path)) {
            if (input == null) throw new IOException("Missing OpenCL source: " + path);
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static final class BenchmarkFixture implements AutoCloseable {
        final cl_context context;
        final cl_command_queue queue;
        private final List<cl_kernel> kernels = new ArrayList<>();
        private final List<Buffer> buffers = new ArrayList<>();

        BenchmarkFixture(cl_device_id device) {
            context = clCreateContext(null, 1, new cl_device_id[]{device}, null, null, null);
            try {
                var properties = new cl_queue_properties();
                properties.addProperty(CL_QUEUE_PROPERTIES, CL_QUEUE_PROFILING_ENABLE);
                queue = clCreateCommandQueueWithProperties(context, device, properties, null);
            } catch (RuntimeException | Error failure) {
                clReleaseContext(context);
                throw failure;
            }
        }

        <T extends Buffer> T buffer(T buffer) {
            try {
                buffers.add(buffer);
            } catch (RuntimeException | Error failure) {
                buffer.release();
                throw failure;
            }
            return buffer;
        }

        cl_kernel kernel(String source, String name) {
            cl_program program = clCreateProgramWithSource(context, 1, new String[]{source}, null, null);
            try {
                clBuildProgram(program, 0, null, null, null, null);
                cl_kernel kernel = clCreateKernel(program, name, null);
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
            for (int i = kernels.size() - 1; i >= 0; i--) clReleaseKernel(kernels.get(i));
            for (int i = buffers.size() - 1; i >= 0; i--) buffers.get(i).release();
            clReleaseCommandQueue(queue);
            clReleaseContext(context);
        }
    }
}
