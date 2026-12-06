package me.miran.bedrockcracker.cracker.nether;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

import static me.miran.bedrockcracker.cracker.util.CheckedRandom.*;
import static org.junit.jupiter.api.Assertions.*;

class CpuRoofFilterTest {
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
        tests[0] = new AbstractNetherCracker.Test(test.hash(), test.x(), 124, test.z(),
                test.lowerThan(), test.lowerBound(), test.upperBound(), test.hashXor(), test.offset(), test.add());
        assertNull(DefaultNetherCracker.prepareRoofHashes(tests));
    }
}
