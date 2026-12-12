package me.miran.bedrockcracker.cracker.nether;

import java.util.Arrays;
import java.util.Locale;

import static me.miran.bedrockcracker.cracker.util.CheckedRandom.ADD;
import static me.miran.bedrockcracker.cracker.util.CheckedRandom.MULTIPLY;

/** Paired construction benchmark against the exact pre-optimization algorithm. */
public final class RoofTableBenchmark {
    private static volatile long checksum;

    public static void main(String[] args) {
        int bits = args.length > 0 ? Integer.parseInt(args[0]) : 6;
        var tests = NetherSearchBenchmark.roofTests((12345L << 12) | 1234);
        long cold = System.nanoTime();
        var first = new RoofBitsetFilter(tests, bits);
        System.out.printf(Locale.ROOT, "cold_build_ms=%.3f bucket_bits=%d%n", (System.nanoTime() - cold) / 1e6, bits);
        long[] expected = reference(tests, bits);
        if (!Arrays.equals(expected, first.packedTables())) throw new AssertionError("Mask tables differ");
        for (int i = 0; i < 30; i++) {
            checksum ^= reference(tests, bits)[i];
            checksum ^= new RoofBitsetFilter(tests, bits).packedTables()[i];
        }
        double[][] times = new double[2][9];
        for (int sample = 0; sample < 9; sample++) {
            for (int order = 0; order < 2; order++) {
                int variant = (sample + order) & 1;
                int repeats = variant == 0 ? 8 : 64;
                long start = System.nanoTime();
                long[] actual = null;
                for (int repeat = 0; repeat < repeats; repeat++) {
                    actual = variant == 0 ? reference(tests, bits) : new RoofBitsetFilter(tests, bits).packedTables();
                    checksum ^= actual[(repeat * 131) % actual.length];
                }
                times[variant][sample] = (System.nanoTime() - start) / (1e6 * repeats);
                if (!Arrays.equals(expected, actual)) throw new AssertionError("Mask tables differ");
                System.out.printf(Locale.ROOT, "variant=%s sample=%d build_ms=%.4f identical=true%n",
                        variant == 0 ? "original" : "permuted", sample, times[variant][sample]);
            }
        }
        Arrays.sort(times[0]);
        Arrays.sort(times[1]);
        System.out.printf(Locale.ROOT, "original_median_ms=%.4f permuted_median_ms=%.4f speedup=%.2fx checksum=%d%n",
                times[0][4], times[1][4], times[0][4] / times[1][4], checksum);
    }

    static long[] reference(AbstractNetherCracker.Test[] tests, int bits) {
        int buckets = 1 << bits;
        int tableWords = buckets * 64;
        long[] packed = new long[tests.length * tableWords];
        long phaseWidth = 1L << (36 - bits);
        long bound = Math.ceilDiv(DefaultNetherCracker.ROOT_COMPARE - ADD, 4096);
        for (int test = 0; test < tests.length; test++) {
            int lowHash = (int) (tests[test].hashXor() >>> 12) & 4095;
            for (int bucket = 0; bucket < buckets; bucket++) {
                long phase = bucket * phaseWidth;
                for (int suffix = 0; suffix < 4096; suffix++) {
                    long value = (phase + (suffix ^ lowHash) * MULTIPLY) & ((1L << 36) - 1);
                    if (value + phaseWidth - 4096 >= bound) {
                        packed[test * tableWords + bucket * 64 + (suffix >>> 6)] |= 1L << suffix;
                    }
                }
            }
        }
        return packed;
    }
}
