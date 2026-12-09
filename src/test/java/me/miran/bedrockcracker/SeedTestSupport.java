package me.miran.bedrockcracker;

import me.miran.bedrockcracker.cracker.util.CheckedRandom;

import java.math.BigInteger;

public final class SeedTestSupport {
    private static final long INVERSE_MULTIPLIER_48 = BigInteger.valueOf(CheckedRandom.MULTIPLY)
            .modInverse(BigInteger.ONE.shiftLeft(48)).longValueExact();

    private SeedTestSupport() {
    }

    public static long inverseMultiplier48() {
        return INVERSE_MULTIPLIER_48;
    }
}
