package me.miran.bedrockcracker.cracker.util;

import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class CheckedRandomTest {
    @Test
    void matchesJavaRandomAcrossSignedAndLargeSeeds() {
        for (long seed : new long[]{0, 1, -1, Long.MIN_VALUE, Long.MAX_VALUE, CheckedRandom.MASK}) {
            Random expected = new Random(seed);
            CheckedRandom actual = new CheckedRandom(seed);
            for (int i = 0; i < 1_000; i++) {
                assertEquals(expected.nextLong(), actual.nextLong(), "seed=" + seed + ", draw=" + i);
            }
        }
    }

    @Test
    void reversesMaskedNextLongForDeterministicSeeds() {
        Random seeds = new Random(0xbedc0deL);
        for (int i = 0; i < 20_000; i++) {
            long seed = seeds.nextLong() & CheckedRandom.MASK;
            long value = new Random(seed).nextLong() & CheckedRandom.MASK;
            assertTrue(Helper.getSeedFromMaskedNextLong(value).contains(seed),
                    () -> "missing seed=" + seed + ", nextLong=" + value);
            for (long candidate : Helper.getSeedFromMaskedNextLong(value)) {
                assertEquals(value, new Random(candidate).nextLong() & CheckedRandom.MASK);
            }
        }
    }

    @Test
    void structureSeedRoundTripsForBothBedrockRules() {
        Random seeds = new Random(0x5eedL);
        for (String rule : new String[]{BedrockType.ROOF.name, BedrockType.FLOOR_NETHER.name}) {
            for (int i = 0; i < 2_000; i++) {
                long seed = seeds.nextLong() & CheckedRandom.MASK;
                long bedrockSeed = Helper.structureSeedToBedrockSeed(seed, rule);
                assertTrue(Helper.bedrockSeedToStructureSeed(bedrockSeed, rule).contains(seed),
                        () -> "missing structure seed=" + seed + ", rule=" + rule);
            }
        }
    }
}
