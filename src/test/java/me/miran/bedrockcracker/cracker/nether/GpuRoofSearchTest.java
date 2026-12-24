package me.miran.bedrockcracker.cracker.nether;

import me.miran.bedrockcracker.SeedTestSupport;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static me.miran.bedrockcracker.cracker.util.CheckedRandom.ADD;
import static me.miran.bedrockcracker.cracker.util.CheckedRandom.MASK;
import static org.jocl.CL.CL_DEVICE_TYPE_GPU;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class GpuRoofSearchTest {
    @Test
    void productionGpuPreservesThresholdAndWraparound() throws Exception {
        var device = OpenClTestSupport.deviceForTest(CL_DEVICE_TYPE_GPU);
        assumeTrue(device != null, "OpenCL runtime or device unavailable");
        long inverse = SeedTestSupport.inverseMultiplier48();
        long threshold = DefaultNetherCracker.ROOF_THRESHOLD;
        var cracker = new DefaultNetherCracker();
        try (var gpu = new OpenClTestSupport.Fixture(device, false)) {
            var kernel = gpu.kernel(OpenClTestSupport.resource("/assets/bedrockcracker/roof-filter.cl"), "filter_roots");
            for (long seed : new long[]{0, 1L << 47, MASK, 0x123456789abcL}) {
                for (long state : new long[]{0, threshold - 1, threshold, MASK}) {
                    var tests = NetherSearchBenchmark.roofTests(seed);
                    var sample = tests[0];
                    long hashXor = seed ^ (((state - ADD) * inverse) & MASK);
                    tests[0] = new AbstractNetherCracker.Test(sample.x(), 123, sample.z(), hashXor, ADD, threshold);
                    long start = (seed >>> 12) & ~4095L;
                    long[] hashes = DefaultNetherCracker.prepareRoofHashes(tests);
                    List<Long> expected = new ArrayList<>();
                    for (long root = start; root < start + 4096; root++) {
                        cracker.runRoofChecks(tests, hashes, root << 12, expected);
                    }
                    try (var search = new GpuRoofSearch(gpu.context, gpu.queue, kernel,
                            tests, RoofBitsetFilter.prepareGpu(tests), 1)) {
                        List<Long> actual = search.searchBatch(start, start + 4096);
                        actual.sort(Long::compare);
                        assertEquals(expected, actual, "seed=" + seed + " state=" + state);
                        assertEquals(state >= threshold, actual.contains(seed));
                    }
                }
            }
        }
    }

    @Test
    void productionGpuBitsetsMatchScalarSearchAcrossSeedSpace() throws Exception {
        var device = OpenClTestSupport.deviceForTest(CL_DEVICE_TYPE_GPU);
        assumeTrue(device != null, "OpenCL runtime or device unavailable");
        try (var gpu = new OpenClTestSupport.Fixture(device, false)) {
            var kernel = gpu.kernel(OpenClTestSupport.resource("/assets/bedrockcracker/roof-filter.cl"), "filter_roots");
            var cracker = new DefaultNetherCracker();
            for (long seed : new long[]{0, 1L << 47, MASK, 0x123456789abcL}) {
                var tests = NetherSearchBenchmark.roofTests(seed);
                long[] hashes = DefaultNetherCracker.prepareRoofHashes(tests);
                try (var search = new GpuRoofSearch(gpu.context, gpu.queue, kernel,
                        tests, RoofBitsetFilter.prepareGpu(tests), 1)) {
                    for (long start : new long[]{0, (1L << 36) - 4096, (seed >>> 12) & ~4095L}) {
                        List<Long> expected = new ArrayList<>();
                        for (long root = start; root < start + 4096; root++) {
                            cracker.runRoofChecks(tests, hashes, root << 12, expected);
                        }
                        List<Long> actual = search.searchBatch(start, start + 4096);
                        actual.sort(Long::compare);
                        assertEquals(expected, actual, "seed=" + seed + " start=" + start);
                        if (start == ((seed >>> 12) & ~4095L)) assertTrue(actual.contains(seed));
                    }
                }
            }
        }
    }

    @Test
    void overflowRetryAndConsecutiveBatchesPreserveCandidates() throws Exception {
        var device = OpenClTestSupport.deviceForTest(CL_DEVICE_TYPE_GPU);
        assumeTrue(device != null, "OpenCL runtime or device unavailable");
        try (var gpu = new OpenClTestSupport.Fixture(device, false)) {
            var kernel = gpu.kernel(OpenClTestSupport.resource("/assets/bedrockcracker/roof-filter.cl"), "filter_roots");
            var tests = NetherSearchBenchmark.roofTests((12345L << 12) | 1234);
            var filter = RoofBitsetFilter.prepareGpu(tests);
            var cracker = new DefaultNetherCracker();
            List<Long> expected = new ArrayList<>();
            filter.search(0, 1L << 27, cracker, expected);
            try (var search = new GpuRoofSearch(gpu.context, gpu.queue, kernel, tests, filter, 1)) {
                List<Long> actual = new ArrayList<>(search.searchBatch(0, 1L << 26));
                actual.addAll(search.searchBatch(1L << 26, 1L << 27));
                actual.sort(Long::compare);
                assertEquals(expected, actual);
                var repeated = search.searchBatch(0, 1L << 27);
                repeated.sort(Long::compare);
                assertEquals(expected, repeated);
                assertTrue(search.searchBatch(0, 0).isEmpty());
                assertThrows(IllegalArgumentException.class, () -> search.searchBatch(1, 4096));
                assertThrows(IllegalArgumentException.class, () -> search.searchBatch(0, 1L << 31));
            }
        }
    }
}
