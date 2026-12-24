package me.miran.bedrockcracker.cracker.nether;

import me.miran.bedrockcracker.BedrockCollectorTestSupport;
import me.miran.bedrockcracker.util.BedrockCollector;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static me.miran.bedrockcracker.cracker.util.CheckedRandom.*;
import static org.junit.jupiter.api.Assertions.*;

class CpuRoofFilterTest {
    @Test
    void collectedRoofObservationsEnablePreparedSearch() throws Exception {
        var cracker = new DefaultNetherCracker();
        long knownSeed = 0x123456789abcL;
        BedrockCollector.reset();
        try {
            var observations = BedrockCollectorTestSupport.bedrockSet("netherBedrockRoof");
            var synthetic = NetherSearchBenchmark.roofTests(knownSeed);
            for (var test : synthetic) {
                observations.add(new BlockPos(test.x(), test.y(), test.z()));
            }

            var tests = cracker.loadTests().toArray(AbstractNetherCracker.Test[]::new);
            assertEquals(synthetic.length, tests.length);
            long[] hashes = DefaultNetherCracker.prepareRoofHashes(tests);
            assertNotNull(hashes);
            var bitsets = RoofBitsetFilter.prepare(tests);
            assertNotNull(bitsets);

            long prefix = knownSeed & ~4095L;
            List<Long> expected = new ArrayList<>();
            cracker.runChecks(tests, prefix, 12, expected);
            List<Long> actual = new ArrayList<>();
            cracker.runRoofChecks(tests, hashes, prefix, actual);
            assertEquals(expected, actual);
            assertTrue(actual.contains(knownSeed));

            long start = (knownSeed >>> 12) & ~(RoofBitsetFilter.GROUP_SIZE - 1L);
            List<Long> bitsetResults = new ArrayList<>();
            cracker.searchRange(tests, hashes, bitsets, start, start + RoofBitsetFilter.GROUP_SIZE,
                    bitsetResults, ignored -> {}, () -> false);
            assertEquals(expected, bitsetResults.stream().filter(seed -> (seed & ~4095L) == prefix).toList());
            assertTrue(bitsetResults.contains(knownSeed));
        } finally {
            BedrockCollector.reset();
        }
    }

    @Test
    void preparedRootFilterMatchesBruteForceAcrossSeedSpace() {
        var cracker = new DefaultNetherCracker();
        Random random = new Random(0xbedc0de);
        for (int sample = 0; sample < 8; sample++) {
            long knownSeed = random.nextLong() & MASK;
            var tests = NetherSearchBenchmark.roofTests(knownSeed);
            long[] hashes = DefaultNetherCracker.prepareRoofHashes(tests);
            assertNotNull(hashes);
            for (long prefix : new long[]{0, 1L << 47, MASK & ~4095L, knownSeed & ~4095L}) {
                List<Long> expected = new ArrayList<>();
                seedLoop:
                for (long seed = prefix; seed < prefix + 4096; seed++) {
                    for (var test : tests) {
                        if ((((seed ^ test.hashXor()) * MULTIPLY + ADD) & MASK) < test.add()) continue seedLoop;
                    }
                    expected.add(seed);
                }
                List<Long> actual = new ArrayList<>();
                cracker.runRoofChecks(tests, hashes, prefix, actual);
                assertEquals(expected, actual, "prefix=" + prefix);
            }
        }
    }

    @Test
    void unsupportedConstraintsRetainGenericSearch() {
        assertNull(DefaultNetherCracker.prepareRoofHashes(new AbstractNetherCracker.Test[0]));
        var tests = NetherSearchBenchmark.roofTests(42);
        var test = tests[0];
        tests[0] = new AbstractNetherCracker.Test(test.x(), 124, test.z(), test.hashXor(), test.offset(), test.add());
        assertNull(DefaultNetherCracker.prepareRoofHashes(tests));
    }
}
