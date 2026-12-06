package me.miran.bedrockcracker.cracker.util;

import net.minecraft.util.Mth;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.math.BigInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;

class HelperBoundaryTest {
    private static final long INVERSE_MULTIPLIER = BigInteger.valueOf(CheckedRandom.MULTIPLY)
            .modInverse(BigInteger.ONE.shiftLeft(48)).longValueExact();

    @ParameterizedTest
    @EnumSource(BedrockType.class)
    void matchesMinecraftNextFloatComparisonAtEveryHeightBoundary(BedrockType type) {
        for (int y = type.startY; y < type.endY; y++) {
            int trueAtAndBelow = type.invert ? type.startY - 1 : type.startY;
            int falseAtAndAbove = type.invert ? type.endY - 1 : type.endY;
            double probability = Mth.map(y, trueAtAndBelow, falseAtAndAbove, 1.0, 0.0);
            int boundary = (int) Math.ceil(probability * (1 << 24));
            for (int value = Math.max(0, boundary - 2); value <= Math.min((1 << 24) - 1, boundary + 2); value++) {
                long stateAfterDraw = (long) value << 24;
                long stateBeforeDraw = (stateAfterDraw - CheckedRandom.ADD) * INVERSE_MULTIPLIER & CheckedRandom.MASK;
                long bedrockSeed = stateBeforeDraw ^ CheckedRandom.MULTIPLY ^ Mth.getSeed(17, y, -29);
                float actualDraw = new java.util.Random(bedrockSeed ^ Mth.getSeed(17, y, -29)).nextFloat();
                boolean expected = type.invert ? actualDraw >= probability : actualDraw < probability;
                assertEquals(expected, Helper.performCheck(17, y, -29,
                                new CheckedRandom.RandomSplitter(bedrockSeed)),
                        "type=" + type + ", y=" + y + ", next(24)=" + value + ", draw=" + actualDraw);
            }
        }
    }
}
