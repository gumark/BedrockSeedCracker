package me.miran.bedrockcracker.cracker.nether;

import me.miran.bedrockcracker.SeedTestSupport;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

import static me.miran.bedrockcracker.cracker.util.CheckedRandom.*;
import static org.junit.jupiter.api.Assertions.*;

class RoofBitsetFilterTest {
    @Test
    void bitsetsMatchExactSearchIncludingKnownSeedsAndRingBoundaries() {
        var cracker = new DefaultNetherCracker();
        Random random = new Random(0x100bed);
        for (int sample = 0; sample < 8; sample++) {
            long seed = random.nextLong() & MASK;
            var tests = NetherSearchBenchmark.roofTests(seed);
            long[] hashes = DefaultNetherCracker.prepareRoofHashes(tests);
            var filter = new RoofBitsetFilter(tests, sample % 2 == 0 ? 6 : 9);
            for (long start : new long[]{0, 1L << 35, (1L << 36) - 4096, (seed >>> 12) & ~4095L}) {
                List<Long> expected = new ArrayList<>();
                for (long prefix = start; prefix < start + 4096; prefix++) {
                    cracker.runRoofChecks(tests, hashes, prefix << 12, expected);
                }
                List<Long> actual = new ArrayList<>();
                filter.search(start, start + 4096, cracker, actual);
                assertEquals(expected, actual, "sample=" + sample + " start=" + start);
                if (start == ((seed >>> 12) & ~4095L)) assertTrue(actual.contains(seed));
            }
        }
    }

    @Test
    void rejectsUnalignedRangesAndUnsupportedConstraints() {
        var tests = NetherSearchBenchmark.roofTests(42);
        var filter = new RoofBitsetFilter(tests, 6);
        assertThrows(IllegalStateException.class, filter::packedPairTables);
        var cracker = new DefaultNetherCracker();
        assertThrows(IllegalArgumentException.class, () -> filter.search(1, 4096, cracker, new ArrayList<>()));
        assertThrows(IllegalArgumentException.class, () -> filter.search(4096, 0, cracker, new ArrayList<>()));
        assertThrows(IllegalArgumentException.class, () -> new RoofBitsetFilter(tests, 0));
        assertThrows(IllegalArgumentException.class,
                () -> new RoofBitsetFilter(new AbstractNetherCracker.Test[0], 6));
        assertNull(RoofBitsetFilter.prepare(new AbstractNetherCracker.Test[0]));
        var sample = tests[0];
        tests[0] = new AbstractNetherCracker.Test(sample.hash(), sample.x(), 124, sample.z(),
                sample.lowerThan(), sample.lowerBound(), sample.upperBound(), sample.hashXor(), sample.offset(), sample.add());
        assertNull(RoofBitsetFilter.prepare(tests));
    }

    @Test
    void preservesThresholdAndWraparoundCasesAgainstBruteForce() {
        long inverse = SeedTestSupport.inverseMultiplier48();
        long threshold = NetherSearchBenchmark.ROOF_THRESHOLD;
        var cracker = new DefaultNetherCracker();
        for (long seed : new long[]{0, 1L << 47, MASK, 0x123456789abcL}) {
            for (long state : new long[]{0, threshold - 1, threshold, MASK}) {
                var tests = NetherSearchBenchmark.roofTests(seed);
                var sample = tests[0];
                long hashXor = seed ^ (((state - ADD) * inverse) & MASK);
                tests[0] = new AbstractNetherCracker.Test(hashXor ^ MULTIPLY, sample.x(), 123, sample.z(),
                        sample.lowerThan(), threshold, MASK + 1, hashXor, ADD, threshold);
                long root = seed & ~4095L;
                List<Long> expected = new ArrayList<>();
                seedLoop:
                for (long candidate = root; candidate < root + 4096; candidate++) {
                    for (var test : tests) {
                        if ((((candidate ^ test.hashXor()) * MULTIPLY + ADD) & MASK) < threshold) continue seedLoop;
                    }
                    expected.add(candidate);
                }
                List<Long> actual = new ArrayList<>();
                long start = (seed >>> 12) & ~4095L;
                RoofBitsetFilter.prepare(tests).search(start, start + 4096, cracker, actual);
                assertEquals(expected, actual.stream().filter(value -> (value & ~4095L) == root).toList());
                assertEquals(state >= threshold, actual.contains(seed));
            }
        }
    }

    @Test
    void productionRangeSearchReportsProgressAndHonorsCancellation() {
        var tests = NetherSearchBenchmark.roofTests(42);
        var cracker = new DefaultNetherCracker();
        var progress = new ArrayList<Long>();
        var checks = new AtomicInteger();
        var actual = new ArrayList<Long>();
        cracker.searchRange(tests, DefaultNetherCracker.prepareRoofHashes(tests), RoofBitsetFilter.prepare(tests),
                0, 1L << 30, actual, progress::add, () -> checks.incrementAndGet() == 2);
        assertEquals(2, checks.get());
        assertEquals(0L, progress.getFirst());
        assertEquals(1L << 20, progress.getLast());
        List<Long> expected = new ArrayList<>();
        long[] hashes = DefaultNetherCracker.prepareRoofHashes(tests);
        for (long root = 0; root < (1L << 20); root++) cracker.runRoofChecks(tests, hashes, root << 12, expected);
        assertEquals(expected, actual);
    }
}
