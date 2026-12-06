package me.miran.bedrockcracker.cracker;

import me.miran.bedrockcracker.cracker.util.CheckedRandom;
import me.miran.bedrockcracker.util.BedrockCollector;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.levelgen.XoroshiroRandomSource;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class OverworldCrackerTest {
    @ParameterizedTest
    @ValueSource(longs = {0L, -1L, 0x123456789abcdef0L, Long.MIN_VALUE})
    void matchesVanillaForEveryUpperSeedAndAppendsResults(long worldSeed) throws Exception {
        try {
            List<BlockPos> samples = OverworldTestData.installSamples(worldSeed);
            long structureSeed = worldSeed & CheckedRandom.MASK;
            List<Long> expected = vanillaSearch(structureSeed, samples);
            assertEquals(List.of(worldSeed), expected);
            List<Long> actual = new ArrayList<>(List.of(42L));
            OverworldCracker.addOverworldSeedToList(structureSeed, actual);
            assertEquals(42L, actual.removeFirst());
            assertEquals(expected, actual);
        } finally {
            BedrockCollector.reset();
        }
    }

    private static List<Long> vanillaSearch(long structureSeed, List<BlockPos> samples) {
        List<Long> result = new ArrayList<>();
        seedLoop:
        for (long upper = 0; upper < (1 << 16); upper++) {
            long seed = (upper << 48) | structureSeed;
            var factory = new XoroshiroRandomSource(seed).forkPositional()
                    .fromHashOf("minecraft:bedrock_floor").forkPositional();
            for (BlockPos pos : samples) {
                double probability = Mth.map(pos.getY(), -64, -59, 1.0, 0.0);
                if ((double) factory.at(pos.getX(), pos.getY(), pos.getZ()).nextFloat() >= probability) {
                    continue seedLoop;
                }
            }
            result.add(seed);
        }
        return result;
    }
}
