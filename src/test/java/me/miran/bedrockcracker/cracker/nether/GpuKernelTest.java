package me.miran.bedrockcracker.cracker.nether;

import me.miran.bedrockcracker.SeedTestSupport;
import me.miran.bedrockcracker.cracker.util.CheckedRandom;
import me.miran.bedrockcracker.cracker.util.jocl.IntBuffer;
import me.miran.bedrockcracker.cracker.util.jocl.LongBuffer;
import org.jocl.*;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.jocl.CL.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class GpuKernelTest {
    @Test
    void boundedKernelMatchesExactBruteForceAtThresholdAndWraparound() throws Exception {
        long inverse = SeedTestSupport.inverseMultiplier48();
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
        var device = OpenClTestSupport.deviceForTest(CL_DEVICE_TYPE_ALL);
        assumeTrue(device != null, "OpenCL runtime or device unavailable");
        try (var gpu = new OpenClTestSupport.Fixture(device, false)) {
            String reference = OpenClTestSupport.resource("/assets/bedrockcracker/cracking.cl");
            String source = reference.replace("#define ID_LIMIT (1L << 30)", "#define ID_LIMIT 1L");
            if (source.equals(reference)) throw new AssertionError("Search limit was not reduced");
            cl_kernel kernel = gpu.kernel(source, "crack");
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
                try (var lowBits = new LongBuffer(gpu.context, new long[]{sample.prefix() >>> 12});
                     var tests = new LongBuffer(gpu.context, hashes);
                     var results = new LongBuffer(gpu.context, 4096);
                     var count = new IntBuffer(gpu.context, 1)) {
                    count.write(gpu.queue, new int[]{0});
                    lowBits.passAsArg(kernel, 0);
                    tests.passAsArg(kernel, 1);
                    results.passAsArg(kernel, 2);
                    count.passAsArg(kernel, 3);
                    clSetKernelArg(kernel, 4, Sizeof.cl_int, Pointer.to(new int[]{4096}));
                    clEnqueueNDRangeKernel(gpu.queue, kernel, 1, null, new long[]{1}, null, 0, null, null);
                    clFinish(gpu.queue);
                    int resultCount = count.read(gpu.queue)[0];
                    long[] values = results.read(gpu.queue, resultCount);
                    List<Long> actual = new ArrayList<>();
                    for (int i = 0; i < resultCount; i++) actual.add(values[i]);
                    actual.sort(Long::compare);
                    assertEquals(expected.size(), actual.size(), "candidate count: prefix=" + sample.prefix());
                    for (int i = 0; i < expected.size(); i++) {
                        assertEquals(expected.get(i), actual.get(i), "candidate " + i + ": prefix=" + sample.prefix());
                    }
                }
            }
        }
    }
}
