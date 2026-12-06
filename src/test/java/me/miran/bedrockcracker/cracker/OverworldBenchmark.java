package me.miran.bedrockcracker.cracker;

import com.sun.management.ThreadMXBean;
import me.miran.bedrockcracker.cracker.util.CheckedRandom;
import me.miran.bedrockcracker.cracker.util.BedrockType;
import me.miran.bedrockcracker.util.BedrockCollector;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.levelgen.PositionalRandomFactory;
import net.minecraft.world.level.levelgen.XoroshiroRandomSource;

import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** Opt-in whole-search benchmark; no timing assertions in the unit suite. */
public final class OverworldBenchmark {
    private static volatile long checksum;

    public static void main(String[] args) throws Exception {
        long worldSeed = 0x123456789abcdef0L;
        long structureSeed = worldSeed & CheckedRandom.MASK;
        int warmups = 5;
        int measurements = 9;
        int searches = 4;
        var allocation = (ThreadMXBean) ManagementFactory.getThreadMXBean();
        if (!allocation.isThreadAllocatedMemorySupported()) {
            throw new IllegalStateException("This benchmark requires thread allocation measurements");
        }
        allocation.setThreadAllocatedMemoryEnabled(true);
        long threadId = Thread.currentThread().threadId();
        try {
            OverworldTestData.installSamples(worldSeed);
            for (int i = 0; i < warmups; i++) {
                runSearches(structureSeed, worldSeed, searches, true);
                runSearches(structureSeed, worldSeed, searches, false);
            }
            double[][] milliseconds = new double[2][measurements];
            double[][] bytes = new double[2][measurements];
            for (int i = 0; i < measurements; i++) {
                for (int order = 0; order < 2; order++) {
                    int variant = (i + order) & 1;
                    long allocatedBefore = allocation.getThreadAllocatedBytes(threadId);
                    long start = System.nanoTime();
                    runSearches(structureSeed, worldSeed, searches, variant == 0);
                    long elapsed = System.nanoTime() - start;
                    long allocated = allocation.getThreadAllocatedBytes(threadId) - allocatedBefore;
                    milliseconds[variant][i] = elapsed / 1_000_000.0 / searches;
                    bytes[variant][i] = (double) allocated / searches;
                    System.out.printf(Locale.ROOT, "variant=%s sample=%d ms/search=%.3f bytes/search=%.0f%n",
                            variant == 0 ? "reference" : "optimized", i + 1,
                            milliseconds[variant][i], bytes[variant][i]);
                }
            }
            for (int variant = 0; variant < 2; variant++) {
                Arrays.sort(milliseconds[variant]);
                Arrays.sort(bytes[variant]);
                System.out.printf(Locale.ROOT,
                        "variant=%s median_ms=%.3f median_bytes=%.0f min_ms=%.3f max_ms=%.3f checksum=%d%n",
                        variant == 0 ? "reference" : "optimized",
                        milliseconds[variant][measurements / 2], bytes[variant][measurements / 2],
                        milliseconds[variant][0], milliseconds[variant][measurements - 1], checksum);
            }
            System.out.printf("java=%s os=%s arch=%s processors=%d%n",
                    System.getProperty("java.version"), System.getProperty("os.name"),
                    System.getProperty("os.arch"), Runtime.getRuntime().availableProcessors());
        } finally {
            BedrockCollector.reset();
        }
    }

    private static void runSearches(long structureSeed, long expectedSeed, int count, boolean reference) {
        for (int i = 0; i < count; i++) {
            List<Long> results = new ArrayList<>();
            if (reference) referenceSearch(structureSeed, results);
            else OverworldCracker.addOverworldSeedToList(structureSeed, results);
            if (!results.equals(List.of(expectedSeed))) throw new AssertionError(results);
            checksum = 31 * checksum + results.getFirst();
        }
    }

    /** Original production implementation, retained only for paired measurements. */
    private static void referenceSearch(long structureSeed, List<Long> resultList) {
        List<BlockPos> list = BedrockCollector.getOverworldBedrock();
        BedrockType bedrockType = BedrockType.FLOOR_OVERWORLD;
        seedLoop:
        for (long i = 0; i < (1 << 16); i++) {
            long seed = i << 48 | structureSeed;
            XoroshiroRandomSource random = new XoroshiroRandomSource(seed);
            PositionalRandomFactory splitter = random.forkPositional();
            PositionalRandomFactory bedrockSplitter = splitter.fromHashOf(bedrockType.name).forkPositional();
            for (BlockPos pos : list) {
                int x = pos.getX();
                int y = pos.getY();
                int z = pos.getZ();
                double probability = Mth.map(y, bedrockType.startY, bedrockType.endY, 1.0, 0.0);
                RandomSource sampleRandom = bedrockSplitter.at(x, y, z);
                if ((double) sampleRandom.nextFloat() >= probability) continue seedLoop;
            }
            resultList.add(seed);
        }
    }
}
