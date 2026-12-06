package me.miran.bedrockcracker.cracker.nether;

import net.minecraft.util.Mth;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import static me.miran.bedrockcracker.cracker.util.CheckedRandom.*;

/** Opt-in paired benchmark of bounded, identical CPU search regions. */
public final class NetherSearchBenchmark {
    static final long ROOF_THRESHOLD = 225179984723968L;
    private static volatile long checksum;

    public static void main(String[] args) {
        var cracker = new DefaultNetherCracker();
        var tests = roofTests((12345L << 12) | 1234);
        long[] hashes = DefaultNetherCracker.prepareRoofHashes(tests);
        int size = 1 << 22;
        int warmups = 5;
        int measurements = 9;
        for (int i = 0; i < warmups; i++) {
            search(cracker, tests, hashes, size, true);
            search(cracker, tests, hashes, size, false);
        }
        double[][] times = new double[2][measurements];
        for (int sample = 0; sample < measurements; sample++) {
            List<Long> reference = null;
            List<Long> optimized = null;
            for (int order = 0; order < 2; order++) {
                int variant = (sample + order) & 1;
                long start = System.nanoTime();
                List<Long> result = search(cracker, tests, hashes, size, variant == 0);
                times[variant][sample] = (System.nanoTime() - start) / 1_000_000.0;
                if (variant == 0) reference = result;
                else optimized = result;
                for (long seed : result) checksum = checksum * 31 + seed;
                System.out.printf(Locale.ROOT, "variant=%s sample=%d ms=%.3f candidates=%d%n",
                        variant == 0 ? "reference" : "optimized", sample + 1,
                        times[variant][sample], result.size());
            }
            if (!reference.equals(optimized)) throw new AssertionError("Candidate lists differ");
        }
        for (int variant = 0; variant < 2; variant++) {
            Arrays.sort(times[variant]);
            double median = times[variant][measurements / 2];
            System.out.printf(Locale.ROOT,
                    "variant=%s median_ms=%.3f min_ms=%.3f max_ms=%.3f million_prefixes_per_second=%.3f%n",
                    variant == 0 ? "reference" : "optimized", median, times[variant][0],
                    times[variant][measurements - 1], (2.0 * size) / (median * 1000));
        }
        System.out.println("checksum=" + checksum + " java=" + System.getProperty("java.version"));
    }

    private static List<Long> search(DefaultNetherCracker cracker, AbstractNetherCracker.Test[] tests,
                                     long[] hashes, int size, boolean reference) {
        List<Long> results = new ArrayList<>();
        for (long start : new long[]{0, 1L << 34}) {
            for (long i = start; i < start + size; i++) {
                long prefix = i << 12;
                if (reference) cracker.runChecks(tests, prefix, 12, results);
                else cracker.runRoofChecks(tests, hashes, prefix, results);
            }
        }
        return results;
    }

    static AbstractNetherCracker.Test[] roofTests(long seed) {
        List<AbstractNetherCracker.Test> tests = new ArrayList<>();
        for (int x = -4096; tests.size() < 20; x++) {
            int z = x * 31 + 7;
            long hash = Mth.getSeed(x, 123, z);
            long hashXor = hash ^ MULTIPLY;
            if ((((seed ^ hashXor) * MULTIPLY + ADD) & MASK) < ROOF_THRESHOLD) continue;
            tests.add(new AbstractNetherCracker.Test(hash, x, 123, z, (int) (ROOF_THRESHOLD >>> 24),
                    ROOF_THRESHOLD, MASK + 1, hashXor, ADD, ROOF_THRESHOLD));
        }
        return tests.toArray(AbstractNetherCracker.Test[]::new);
    }
}
