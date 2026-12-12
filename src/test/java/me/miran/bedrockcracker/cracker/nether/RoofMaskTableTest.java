package me.miran.bedrockcracker.cracker.nether;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

class RoofMaskTableTest {
    @Test
    void xorPermutationMovesEveryBitToItsExactIndex() {
        for (int permutation = 0; permutation < 64; permutation++) {
            for (int bit = 0; bit < 64; bit++) {
                assertEquals(1L << (bit ^ permutation), RoofMaskTable.xorPermute(1L << bit, permutation));
            }
        }
    }

    @Test
    void cachedTablesMatchOriginalArithmeticForCpuAndGpuLayouts() {
        for (long seed : new long[]{0, (1L << 48) - 1, 0x123456789abcL}) {
            var tests = NetherSearchBenchmark.roofTests(seed);
            for (int bits : new int[]{1, 5, 6, 9, 10}) {
                assertArrayEquals(RoofTableBenchmark.reference(tests, bits), new RoofBitsetFilter(tests, bits).packedTables());
            }
        }
    }
}
