package me.miran.bedrockcracker.cracker;

import me.miran.bedrockcracker.BedrockCollectorTestSupport;
import me.miran.bedrockcracker.util.BedrockCollector;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.levelgen.XoroshiroRandomSource;

import java.util.ArrayList;
import java.util.List;

final class OverworldTestData {
    private OverworldTestData() {
    }

    static List<BlockPos> installSamples(long worldSeed) throws Exception {
        BedrockCollector.reset();
        var factory = new XoroshiroRandomSource(worldSeed).forkPositional()
                .fromHashOf("minecraft:bedrock_floor").forkPositional();
        List<BlockPos> samples = new ArrayList<>();
        for (int x = -2048; samples.size() < 512; x++) {
            int z = x * 31;
            if ((double) factory.at(x, -60, z).nextFloat() < 0.2) {
                samples.add(new BlockPos(x, -60, z));
            }
        }
        BedrockCollectorTestSupport.bedrockSet("overworldBedrock").addAll(samples);
        // Use the collector's iteration order in both implementations.
        return BedrockCollector.getOverworldBedrock();
    }
}
