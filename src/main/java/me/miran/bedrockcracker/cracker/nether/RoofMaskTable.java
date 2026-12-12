package me.miran.bedrockcracker.cracker.nether;

import java.util.concurrent.ConcurrentHashMap;

import static me.miran.bedrockcracker.cracker.util.CheckedRandom.ADD;
import static me.miran.bedrockcracker.cracker.util.CheckedRandom.MULTIPLY;

/** Coordinate hashes only XOR-permute the same immutable mask table. */
final class RoofMaskTable {
    private static final ConcurrentHashMap<Integer, long[]> CANONICAL = new ConcurrentHashMap<>();

    static long[] forBuckets(int bucketBits) {
        // Production retains only the five- and six-bit layouts (48 KiB total).
        // Even all ten supported layouts together occupy less than 1 MiB.
        return CANONICAL.computeIfAbsent(bucketBits, RoofMaskTable::build);
    }

    private static long[] build(int bucketBits) {
        int buckets = 1 << bucketBits;
        long[] table = new long[buckets * 64];
        long phaseWidth = 1L << (36 - bucketBits);
        long bound = Math.ceilDiv(DefaultNetherCracker.ROOT_COMPARE - ADD, 4096);
        for (int bucket = 0; bucket < buckets; bucket++) {
            long phase = bucket * phaseWidth;
            for (int suffix = 0; suffix < 4096; suffix++) {
                long value = (phase + suffix * MULTIPLY) & ((1L << 36) - 1);
                if (value + phaseWidth - 4096 >= bound) {
                    table[bucket * 64 + (suffix >>> 6)] |= 1L << suffix;
                }
            }
        }
        return table;
    }

    static long xorPermute(long word, int bits) {
        // Swapping index bit k sends source bit i to i XOR (1 << k).
        if ((bits & 1) != 0) word = ((word & 0x5555555555555555L) << 1) | ((word >>> 1) & 0x5555555555555555L);
        if ((bits & 2) != 0) word = ((word & 0x3333333333333333L) << 2) | ((word >>> 2) & 0x3333333333333333L);
        if ((bits & 4) != 0) word = ((word & 0x0f0f0f0f0f0f0f0fL) << 4) | ((word >>> 4) & 0x0f0f0f0f0f0f0f0fL);
        if ((bits & 8) != 0) word = ((word & 0x00ff00ff00ff00ffL) << 8) | ((word >>> 8) & 0x00ff00ff00ff00ffL);
        if ((bits & 16) != 0) word = ((word & 0x0000ffff0000ffffL) << 16) | ((word >>> 16) & 0x0000ffff0000ffffL);
        if ((bits & 32) != 0) word = Long.rotateLeft(word, 32);
        return word;
    }

    private RoofMaskTable() {}
}
