package me.miran.bedrockcracker.cracker.nether;

import me.miran.bedrockcracker.cracker.util.CheckedRandom;
import me.miran.bedrockcracker.cracker.util.jocl.IntBuffer;
import me.miran.bedrockcracker.cracker.util.jocl.LongBuffer;
import org.jocl.*;
import org.junit.jupiter.api.Test;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.jocl.CL.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class GpuKernelTest {
    @Test
    void boundedKernelMatchesExactBruteForceAtThresholdAndWraparound() throws Exception {
        long inverse = BigInteger.valueOf(CheckedRandom.MULTIPLY)
                .modInverse(BigInteger.ONE.shiftLeft(48)).longValueExact();
        long threshold = (long) Math.ceil(0.8 * (1 << 24)) << 24;
        List<KernelCase> cases = new ArrayList<>();
        for (long nextState : new long[]{threshold - 1, threshold, CheckedRandom.MASK}) {
            long hashXor = (nextState - CheckedRandom.ADD) * inverse & CheckedRandom.MASK;
            long[] hashes = new long[20];
            Arrays.fill(hashes, hashXor);
            cases.add(new KernelCase(hashes, 0));
        }
        verifyCases(cases);
    }

    @Test
    void distinctRoofConstraintsMatchBruteForceAcrossSeedSpace() throws Exception {
        List<KernelCase> cases = new ArrayList<>();
        for (long seed : new long[]{0, 1L << 47, CheckedRandom.MASK, (12345L << 12) | 1234}) {
            long[] hashes = Arrays.stream(NetherSearchBenchmark.roofTests(seed))
                    .mapToLong(AbstractNetherCracker.Test::hashXor).toArray();
            cases.add(new KernelCase(hashes, seed & ~4095L));
        }
        verifyCases(cases);
    }

    private record KernelCase(long[] hashes, long prefix) {
    }

    private void verifyCases(List<KernelCase> cases) throws Exception {
        cl_device_id device = findDevice();
        cl_context context = clCreateContext(null, 1, new cl_device_id[]{device}, null, null, null);
        cl_command_queue queue = null;
        cl_program program = null;
        cl_kernel kernel = null;
        try {
            queue = clCreateCommandQueueWithProperties(context, device, null, null);
            String source;
            try (var input = getClass().getResourceAsStream("/assets/bedrockcracker/cracking.cl")) {
                if (input == null) throw new AssertionError("Missing packaged cracking.cl");
                source = new String(input.readAllBytes(), StandardCharsets.UTF_8)
                        .replace("#define ID_LIMIT (1L << 30)", "#define ID_LIMIT 1L");
            }
            program = clCreateProgramWithSource(context, 1, new String[]{source}, null, null);
            clBuildProgram(program, 0, null, null, null, null);
            kernel = clCreateKernel(program, "crack", null);
            long threshold = (long) Math.ceil(0.8 * (1 << 24)) << 24;
            for (KernelCase sample : cases) {
                long[] hashes = sample.hashes();
                List<Long> expected = new ArrayList<>();
                seedLoop:
                for (long seed = sample.prefix(); seed < sample.prefix() + 4096; seed++) {
                    for (long hash : hashes) {
                        if ((((seed ^ hash) * CheckedRandom.MULTIPLY + CheckedRandom.ADD) & CheckedRandom.MASK) < threshold) {
                            continue seedLoop;
                        }
                    }
                    expected.add(seed);
                }
                LongBuffer lowBits = new LongBuffer(context, new long[]{sample.prefix() >>> 12});
                LongBuffer tests = new LongBuffer(context, hashes);
                LongBuffer results = new LongBuffer(context, 4096);
                IntBuffer count = new IntBuffer(context, 1);
                try {
                    count.write(queue, new int[]{0});
                    lowBits.passAsArg(kernel, 0);
                    tests.passAsArg(kernel, 1);
                    results.passAsArg(kernel, 2);
                    count.passAsArg(kernel, 3);
                    clSetKernelArg(kernel, 4, Sizeof.cl_int, Pointer.to(new int[]{4096}));
                    clEnqueueNDRangeKernel(queue, kernel, 1, null, new long[]{1}, null, 0, null, null);
                    clFinish(queue);
                    int resultCount = count.read(queue)[0];
                    long[] values = results.read(queue, resultCount);
                    List<Long> actual = new ArrayList<>();
                    for (int i = 0; i < resultCount; i++) actual.add(values[i]);
                    actual.sort(Long::compare);
                    assertEquals(expected.size(), actual.size(), "candidate count: prefix=" + sample.prefix());
                    for (int i = 0; i < expected.size(); i++) {
                        assertEquals(expected.get(i), actual.get(i), "candidate " + i + ": prefix=" + sample.prefix());
                    }
                } finally {
                    count.release();
                    results.release();
                    tests.release();
                    lowBits.release();
                }
            }
        } finally {
            if (kernel != null) clReleaseKernel(kernel);
            if (program != null) clReleaseProgram(program);
            if (queue != null) clReleaseCommandQueue(queue);
            clReleaseContext(context);
        }
    }

    private static cl_device_id findDevice() {
        int[] count = new int[1];
        try {
            CL.setExceptionsEnabled(true);
            clGetPlatformIDs(0, null, count);
        } catch (CLException | LinkageError e) {
            assumeTrue(false, "OpenCL runtime unavailable: " + e);
        }
        cl_platform_id[] platforms = new cl_platform_id[count[0]];
        clGetPlatformIDs(platforms.length, platforms, null);
        for (cl_platform_id platform : platforms) {
            try {
                clGetDeviceIDs(platform, CL_DEVICE_TYPE_ALL, 0, null, count);
                if (count[0] > 0) {
                    cl_device_id[] devices = new cl_device_id[count[0]];
                    clGetDeviceIDs(platform, CL_DEVICE_TYPE_ALL, devices.length, devices, null);
                    return devices[0];
                }
            } catch (CLException e) {
                if (e.getStatus() != CL_DEVICE_NOT_FOUND) throw e;
            }
        }
        assumeTrue(false, "No OpenCL device available");
        throw new AssertionError("unreachable");
    }
}
