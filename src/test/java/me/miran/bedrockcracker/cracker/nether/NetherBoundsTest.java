package me.miran.bedrockcracker.cracker.nether;

import me.miran.bedrockcracker.cracker.util.CheckedRandom;
import me.miran.bedrockcracker.cracker.util.Helper;
import me.miran.bedrockcracker.util.BedrockCollector;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

class NetherBoundsTest {
    private static final long INVERSE_MULTIPLIER = BigInteger.valueOf(CheckedRandom.MULTIPLY)
            .modInverse(BigInteger.ONE.shiftLeft(48)).longValueExact();
    private final DefaultNetherCracker cracker = new DefaultNetherCracker();

    @Test
    void leafChecksMatchExactRandomStateAtThresholdsAndWraparound() throws Exception {
        for (int y : new int[]{0, 1, 2, 3, 4, 123, 124, 125, 126, 127}) {
            AbstractNetherCracker.Test sample = sampleAt(y);
            long threshold = (long) Helper.getDesiredIntFromYHeight(y) << 24;
            for (long nextState : new long[]{0, 1, threshold - 1, threshold, threshold + 1,
                    CheckedRandom.MASK - 10, CheckedRandom.MASK}) {
                nextState &= CheckedRandom.MASK;
                long seed = seedForNextState(nextState, y);
                List<Long> actual = new ArrayList<>();
                cracker.runChecks(new AbstractNetherCracker.Test[]{sample}, seed, 0, actual);
                boolean expected = Helper.performCheck(17, y, -29, new CheckedRandom.RandomSplitter(seed));
                assertEquals(expected, actual.contains(seed), "y=" + y + ", next state=" + nextState);
            }
        }
    }

    @Test
    void recursivePruningMatchesBruteForceOverTwelveUnknownBits() throws Exception {
        for (int y : new int[]{4, 123}) {
            AbstractNetherCracker.Test sample = sampleAt(y);
            long threshold = (long) Helper.getDesiredIntFromYHeight(y) << 24;
            for (long nextState : new long[]{0, threshold - 1, threshold, CheckedRandom.MASK}) {
                long prefix = seedForNextState(nextState, y) & ~4095L;
                List<Long> expected = new ArrayList<>();
                for (long seed = prefix; seed < prefix + 4096; seed++) {
                    if (Helper.performCheck(17, y, -29, new CheckedRandom.RandomSplitter(seed))) expected.add(seed);
                }
                List<Long> actual = new ArrayList<>();
                cracker.runChecks(new AbstractNetherCracker.Test[]{sample}, prefix, 12, actual);
                assertEquals(expected.size(), actual.size(), "candidate count: y=" + y + ", next state=" + nextState);
                for (int i = 0; i < expected.size(); i++) {
                    assertEquals(expected.get(i), actual.get(i), "candidate " + i + ": y=" + y);
                }
            }
        }
    }

    private static long seedForNextState(long nextState, int y) {
        long previous = (nextState - CheckedRandom.ADD) * INVERSE_MULTIPLIER & CheckedRandom.MASK;
        return (previous ^ CheckedRandom.MULTIPLY ^ Mth.getSeed(17, y, -29)) & CheckedRandom.MASK;
    }

    @SuppressWarnings("unchecked")
    private AbstractNetherCracker.Test sampleAt(int y) throws Exception {
        BedrockCollector.reset();
        try {
            Field field = BedrockCollector.class.getDeclaredField(y < 64 ? "netherBedrockFloor" : "netherBedrockRoof");
            field.setAccessible(true);
            ((Set<BlockPos>) field.get(null)).add(new BlockPos(17, y, -29));
            return cracker.loadTests().getFirst();
        } finally {
            BedrockCollector.reset();
        }
    }
}
