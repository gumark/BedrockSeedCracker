package me.miran.bedrockcracker.cracker.nether;

import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.LongConsumer;

import static me.miran.bedrockcracker.cracker.util.CheckedRandom.*;

/**
 * Conservative root filter: each word checks 64 prefixes, followed by exact verification.
 *
 * A root has 36 fixed seed bits and 12 unknown bits. Split those fixed bits into
 * a 24-bit group and a 12-bit index. Multiplication distributes over their sum,
 * so the group contributes a phase on the 36-bit ring and the index selects a
 * bit in a precomputed mask. Bucket phases downwards; a bit may be cleared only
 * when its entire bucket lies below the rejection bound without wrapping.
 * Rounding therefore admits extra prefixes, but cannot reject a valid seed.
 */
final class RoofBitsetFilter {
    static final int DEFAULT_BUCKET_BITS = 6;
    private static final int GROUP_BITS = 12;
    static final int GROUP_SIZE = 1 << GROUP_BITS;
    private static final int WORDS = 1 << (GROUP_BITS - 6);
    private static final long PREFIX_MASK = (1L << 36) - 1;
    private static final long PHASE_MASK = PREFIX_MASK >>> GROUP_BITS;
    private static final long ROOT_BOUND = Math.ceilDiv(225179984723968L - 4095L * MULTIPLY - ADD, 4096);
    private final long[][] tables;
    private final int[] highHashes;
    private final int bucketShift;
    private final AbstractNetherCracker.Test[] tests;
    private final long[] exactHashes;

    static RoofBitsetFilter prepare(AbstractNetherCracker.Test[] tests) {
        return tests.length >= 16 && DefaultNetherCracker.prepareRoofHashes(tests) != null
                ? new RoofBitsetFilter(tests, DEFAULT_BUCKET_BITS) : null;
    }

    RoofBitsetFilter(AbstractNetherCracker.Test[] tests, int bucketBits) {
        if (tests.length < 16 || bucketBits < 1 || bucketBits > 10) throw new IllegalArgumentException();
        exactHashes = DefaultNetherCracker.prepareRoofHashes(tests);
        if (exactHashes == null) throw new IllegalArgumentException("Expected uniform Y=123 roof constraints");
        this.tests = tests.clone();
        bucketShift = 36 - GROUP_BITS - bucketBits;
        int buckets = 1 << bucketBits;
        long phaseWidth = 1L << (36 - bucketBits);
        long maxPhaseDelta = phaseWidth - GROUP_SIZE;
        tables = new long[tests.length][buckets * WORDS];
        highHashes = new int[tests.length];
        for (int t = 0; t < tests.length; t++) {
            long hash = tests[t].hashXor();
            highHashes[t] = (int) ((hash >>> (12 + GROUP_BITS)) & PHASE_MASK);
            int lowHash = (int) (hash >>> 12) & (GROUP_SIZE - 1);
            for (int bucket = 0; bucket < buckets; bucket++) {
                long phase = bucket * phaseWidth;
                for (int suffix = 0; suffix < GROUP_SIZE; suffix++) {
                    long value = (phase + (suffix ^ lowHash) * MULTIPLY) & PREFIX_MASK;
                    if (value + maxPhaseDelta >= ROOT_BOUND) {
                        tables[t][bucket * WORDS + (suffix >>> 6)] |= 1L << (suffix & 63);
                    }
                }
            }
        }
    }

    long[] packedTables() {
        int tableWords = tables[0].length;
        long[] packed = new long[tables.length * tableWords];
        for (int t = 0; t < tables.length; t++) {
            System.arraycopy(tables[t], 0, packed, t * tableWords, tableWords);
        }
        return packed;
    }

    /** Prefix-index range [start,end), aligned to GROUP_SIZE roots. */
    void search(long start, long end, DefaultNetherCracker cracker, List<Long> results) {
        search(start, end, cracker, results, ignored -> {}, () -> false);
    }

    void search(long start, long end, DefaultNetherCracker cracker, List<Long> results,
                LongConsumer progress, BooleanSupplier cancelled) {
        if ((start & (GROUP_SIZE - 1)) != 0 || (end & (GROUP_SIZE - 1)) != 0 || start < 0 || end < start || end > (1L << 36)) {
            throw new IllegalArgumentException("Unaligned prefix range");
        }
        int[] offsets = new int[tables.length];
        long[] words = new long[WORDS];
        long firstGroup = start >>> GROUP_BITS;
        long completed = start;
        try {
            for (long group = firstGroup; group < (end >>> GROUP_BITS); group++) {
                if (((group - firstGroup) & 255) == 0) {
                    progress.accept(completed - start);
                    if (cancelled.getAsBoolean()) return;
                }
                for (int t = 0; t < tables.length; t++) {
                    long phase = ((group ^ highHashes[t]) * MULTIPLY) & PHASE_MASK;
                    offsets[t] = (int) (phase >>> bucketShift) * WORDS;
                }
                // Contiguous intersections can be vectorized without an incubator module.
                System.arraycopy(tables[0], offsets[0], words, 0, WORDS);
                for (int t = 1; t < 16; t++) {
                    long[] table = tables[t];
                    int offset = offsets[t];
                    for (int w = 0; w < WORDS; w++) words[w] &= table[offset + w];
                }
                for (int w = 0; w < WORDS; w++) {
                    long candidates = words[w];
                    for (int t = 16; t < tables.length && candidates != 0; t++) {
                        candidates &= tables[t][offsets[t] + w];
                    }
                    while (candidates != 0) {
                        int bit = Long.numberOfTrailingZeros(candidates);
                        long prefix = ((group << GROUP_BITS) | ((long) w << 6) | bit) << 12;
                        cracker.runRoofChecks(tests, exactHashes, prefix, results);
                        candidates &= candidates - 1;
                    }
                }
                completed += GROUP_SIZE;
            }
        } finally {
            progress.accept(completed - start);
        }
    }
}
