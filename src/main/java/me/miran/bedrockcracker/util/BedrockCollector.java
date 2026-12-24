package me.miran.bedrockcracker.util;

import me.miran.bedrockcracker.BedrockCracker;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.LevelChunk;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class BedrockCollector {

    private static final int NETHER_BEDROCK_SIZE = 128;
    private static final int OVERWORLD_BEDROCK_SIZE = 512;

    private static final HashSet<BlockPos> netherBedrockRoof = new HashSet<>();
    private static final HashSet<BlockPos> netherBedrockFloor = new HashSet<>();
    private static final HashSet<BlockPos> overworldBedrock = new HashSet<>();

    private static boolean netherBedrockCollected = false;
    private static boolean overworldBedrockCollected = false;
    private static long generation;

    public static synchronized void collectBedrock(LevelChunk chunk) {
        WorldHelper.Dimension dimension = WorldHelper.getDimension();

        if (dimension == null || dimension == WorldHelper.Dimension.END) return;


        if (dimension == WorldHelper.Dimension.NETHER) {
            if (netherBedrockFloor.size() < NETHER_BEDROCK_SIZE) {
                scanLayer(chunk, 4, netherBedrockFloor);
            }

            if (netherBedrockRoof.size() < NETHER_BEDROCK_SIZE) {
                scanLayer(chunk, 123, netherBedrockRoof);
            }

            if (netherBedrockFloor.size() >= NETHER_BEDROCK_SIZE || netherBedrockRoof.size() >= NETHER_BEDROCK_SIZE) {
                if (!netherBedrockCollected) {
                    netherBedrockCollected = true;
                    BedrockCracker.sendChatMessage("§2Bedrock from the nether collected! " +
                            "§7(floor: "+netherBedrockFloor.size()+", roof: "+netherBedrockRoof.size()+")");
                }
            }

            if (netherBedrockRoof.size() >= 20) {
                BedrockCracker.startEarlyNetherCrack(generation);
            }
        } else if (dimension == WorldHelper.Dimension.OVERWORLD) {
            if (overworldBedrock.size() > OVERWORLD_BEDROCK_SIZE) {
                if (!overworldBedrockCollected) {
                    overworldBedrockCollected = true;
                    BedrockCracker.sendChatMessage("§2Bedrock from overworld collected! §7("+overworldBedrock.size()+")");
                }
                return;
            }

            scanLayer(chunk, -60, overworldBedrock);

        }

    }

    private static void scanLayer(LevelChunk chunk, int y, Set<BlockPos> destination) {
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                BlockPos pos = chunk.getPos().getBlockAt(x, y, z);
                if (chunk.getBlockState(pos).getBlock() == Blocks.BEDROCK) {
                    destination.add(pos);
                }
            }
        }
    }

    public static synchronized void reset() {
        netherBedrockFloor.clear();
        netherBedrockRoof.clear();
        overworldBedrock.clear();
        generation++;

        overworldBedrockCollected = false;
        netherBedrockCollected = false;
        BedrockCracker.resetEarlyNetherCrack();
    }

    public static synchronized List<BlockPos> getNetherRoofBedrock() {
        return netherBedrockRoof.stream().toList();
    }

    public static synchronized List<BlockPos> getNetherFloorBedrock() {
        return netherBedrockFloor.stream().toList();
    }

    public static synchronized List<BlockPos> getOverworldBedrock() {
        return overworldBedrock.stream().toList();
    }

    public static synchronized long getGeneration() {
        return generation;
    }

    public static synchronized boolean isCollected() {
        return netherBedrockFloor.size() >= NETHER_BEDROCK_SIZE &&
                netherBedrockRoof.size() >= NETHER_BEDROCK_SIZE &&
                overworldBedrock.size() >= OVERWORLD_BEDROCK_SIZE;
    }


}
