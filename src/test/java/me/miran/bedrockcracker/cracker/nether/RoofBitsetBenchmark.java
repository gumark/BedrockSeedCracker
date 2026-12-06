package me.miran.bedrockcracker.cracker.nether;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.lang.management.ManagementFactory;

/** Opt-in comparison with the previously optimized scalar CPU search. */
public final class RoofBitsetBenchmark {
    private static volatile long checksum;

    public static void main(String[] args) {
        String[] bitOptions = (args.length > 0 ? args[0] : Integer.toString(RoofBitsetFilter.DEFAULT_BUCKET_BITS)).split(",");
        int prefixBits = args.length > 1 ? Integer.parseInt(args[1]) : 25;
        if (prefixBits < 12 || prefixBits > 30) throw new IllegalArgumentException("Expected prefix bits between 12 and 30");
        int size = 1 << prefixBits;
        var cracker = new DefaultNetherCracker();
        var tests = NetherSearchBenchmark.roofTests((12345L << 12) | 1234);
        long[] hashes = DefaultNetherCracker.prepareRoofHashes(tests);
        var filters = new RoofBitsetFilter[bitOptions.length + 1];
        String[] names = new String[filters.length];
        names[0] = "scalar";
        for (int i = 1; i < filters.length; i++) {
            int bits = Integer.parseInt(bitOptions[i - 1]);
            long buildStart = System.nanoTime();
            filters[i] = new RoofBitsetFilter(tests, bits);
            names[i] = "bitset" + bits;
            System.out.printf(Locale.ROOT, "bucket_bits=%d build_ms=%.3f%n", bits,
                    (System.nanoTime() - buildStart) / 1_000_000.0);
        }
        var timer = ManagementFactory.getThreadMXBean();
        if (!timer.isCurrentThreadCpuTimeSupported()) throw new IllegalStateException("CPU timer unavailable");
        timer.setThreadCpuTimeEnabled(true);
        for (int i = 0; i < 5; i++) {
            search(cracker, tests, hashes, null, size, true);
            for (int variant = 1; variant < filters.length; variant++) {
                for (int repeat = 0; repeat < 16; repeat++) {
                    search(cracker, tests, hashes, filters[variant], size, false);
                }
            }
        }
        double[][] times = new double[filters.length][9];
        double[][] cpuTimes = new double[filters.length][9];
        List<Long> expected = search(cracker, tests, hashes, null, size, true);
        for (int sample = 0; sample < 9; sample++) {
            for (int order = 0; order < filters.length; order++) {
                int variant = (sample + order) % filters.length;
                int repeats = variant == 0 ? 1 : 32;
                long cpuStart = timer.getCurrentThreadCpuTime();
                long start = System.nanoTime();
                List<Long> result = null;
                for (int repeat = 0; repeat < repeats; repeat++) {
                    result = search(cracker, tests, hashes, filters[variant], size, variant == 0);
                    if (!expected.equals(result)) throw new AssertionError("Candidate lists differ: " + names[variant]);
                    for (long seed : result) checksum = checksum * 31 + seed;
                }
                double ms = (System.nanoTime() - start) / (1_000_000.0 * repeats);
                double cpuMs = (timer.getCurrentThreadCpuTime() - cpuStart) / (1_000_000.0 * repeats);
                times[variant][sample] = ms;
                cpuTimes[variant][sample] = cpuMs;
                System.out.printf(Locale.ROOT, "variant=%s sample=%d ms=%.3f cpu_ms=%.3f candidates=%d repeats=%d%n",
                        names[variant], sample + 1, ms, cpuMs, result.size(), repeats);
            }
        }
        for (int variant = 0; variant < filters.length; variant++) {
            Arrays.sort(times[variant]);
            Arrays.sort(cpuTimes[variant]);
            System.out.printf(Locale.ROOT, "variant=%s median_ms=%.3f min_ms=%.3f max_ms=%.3f median_cpu_ms=%.3f%n",
                    names[variant], times[variant][4], times[variant][0], times[variant][8], cpuTimes[variant][4]);
        }
        System.out.println("checksum=" + checksum + " java=" + System.getProperty("java.version"));
    }

    private static List<Long> search(DefaultNetherCracker cracker, AbstractNetherCracker.Test[] tests,
                                     long[] hashes, RoofBitsetFilter filter, int size, boolean scalar) {
        List<Long> results = new ArrayList<>();
        for (long start : new long[]{0, 1L << 34}) {
            if (scalar) {
                for (long i = start; i < start + size; i++) {
                    cracker.runRoofChecks(tests, hashes, i << 12, results);
                }
            } else filter.search(start, start + size, cracker, results);
        }
        return results;
    }
}
