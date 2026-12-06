package me.miran.bedrockcracker.cracker;

import me.miran.bedrockcracker.util.BedrockCollector;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.levelgen.XoroshiroRandomSource;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

final class OverworldTestData {
    private OverworldTestData() {
    }

    @SuppressWarnings("unchecked")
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
        Field field = BedrockCollector.class.getDeclaredField("overworldBedrock");
        field.setAccessible(true);
        ((Set<BlockPos>) field.get(null)).addAll(samples);
        // Use the collector's iteration order in both implementations.
        return BedrockCollector.getOverworldBedrock();
    }
}
