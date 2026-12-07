package me.miran.bedrockcracker.cracker;

import me.miran.bedrockcracker.util.BedrockCollector;
import me.miran.bedrockcracker.cracker.util.BedrockType;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.levelgen.RandomSupport;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

public class OverworldCracker {
    private static final RandomSupport.Seed128bit FLOOR_RULE_SEED =
            RandomSupport.seedFromHashOf(BedrockType.FLOOR_OVERWORLD.name);

    // Constants from RandomSupport and Xoroshiro128PlusPlus. Keeping them here
    // lets the hot loop use the exact same arithmetic without allocating a
    // RandomSource for every seed/sample pair.
    private static final long GOLDEN_RATIO_64 = 0x9E3779B97F4A7C15L;
    private static final long SILVER_RATIO_64 = 0x6A09E667F3BCC909L;
    private static final float FLOAT_UNIT = 5.9604645E-8f;

    private static final int UPPER_SEED_RANGE = 1 << 16;
    private static final int CHUNKS = 256;
    private static final int CHUNK_SIZE = UPPER_SEED_RANGE / CHUNKS;

    // brute forces the top bits of the world seed from the structure seed
    // it is mimicking the bedrock pattern spawning in overworld and checking against previously cached blocks
    public static void addOverworldSeedToList(long structureSeed, List<Long> resultList) {
        List<BlockPos> list = BedrockCollector.getOverworldBedrock();
        BedrockType bedrockType = BedrockType.FLOOR_OVERWORLD;

        int sampleCount = list.size();
        long[] sampleSeeds = new long[sampleCount];
        double[] probabilities = new double[sampleCount];
        for (int i = 0; i < sampleCount; i++) {
            BlockPos pos = list.get(i);
            sampleSeeds[i] = Mth.getSeed(pos.getX(), pos.getY(), pos.getZ());
            probabilities[i] = Mth.map(pos.getY(), bedrockType.startY, bedrockType.endY, 1.0, 0.0);
        }
        // The seed loop stops at the first failing sample, so check the most
        // selective samples (lowest pass probability) first. Stable insertion
        // sort keeps equal-probability samples in collector order; it is O(n)
        // when the samples already share a height.
        for (int i = 1; i < sampleCount; i++) {
            long sampleSeed = sampleSeeds[i];
            double probability = probabilities[i];
            int j = i - 1;
            while (j >= 0 && probabilities[j] > probability) {
                sampleSeeds[j + 1] = sampleSeeds[j];
                probabilities[j + 1] = probabilities[j];
                j--;
            }
            sampleSeeds[j + 1] = sampleSeed;
            probabilities[j + 1] = probability;
        }

        long floorRuleLo = FLOOR_RULE_SEED.seedLo();
        long floorRuleHi = FLOOR_RULE_SEED.seedHi();

        @SuppressWarnings("unchecked")
        List<Long>[] chunks = new List[CHUNKS];
        IntStream.range(0, CHUNKS).parallel().forEach(chunk -> {
            int start = chunk * CHUNK_SIZE;
            chunks[chunk] = searchRange(structureSeed, start, start + CHUNK_SIZE,
                    sampleSeeds, probabilities, floorRuleLo, floorRuleHi);
        });
        for (List<Long> chunk : chunks) {
            resultList.addAll(chunk);
        }
    }

    private static List<Long> searchRange(long structureSeed, int start, int end,
            long[] sampleSeeds, double[] probabilities, long floorRuleLo, long floorRuleHi) {
        List<Long> matches = new ArrayList<>();
        seedLoop:
        for (int i = start; i < end; i++) {
            long seed = ((long) i << 48) | structureSeed;

            // new XoroshiroRandomSource(seed): RandomSupport.upgradeSeedTo128bit(seed)
            long stateLo = seed ^ SILVER_RATIO_64;
            long stateHi = stateLo + GOLDEN_RATIO_64;
            stateLo = mixStafford13(stateLo);
            stateHi = mixStafford13(stateHi);
            if ((stateLo | stateHi) == 0L) {
                stateLo = GOLDEN_RATIO_64;
                stateHi = SILVER_RATIO_64;
            }

            // forkPositional() consumes two nextLong() values.
            long draw = Long.rotateLeft(stateLo + stateHi, 17) + stateLo;
            stateHi ^= stateLo;
            stateLo = Long.rotateLeft(stateLo, 49) ^ stateHi ^ (stateHi << 21);
            stateHi = Long.rotateLeft(stateHi, 28);
            long ruleLo = draw ^ floorRuleLo;

            draw = Long.rotateLeft(stateLo + stateHi, 17) + stateLo;
            stateHi ^= stateLo;
            stateLo = Long.rotateLeft(stateLo, 49) ^ stateHi ^ (stateHi << 21);
            stateHi = Long.rotateLeft(stateHi, 28);
            long ruleHi = draw ^ floorRuleHi;

            // new XoroshiroRandomSource(ruleSeed).forkPositional()
            if ((ruleLo | ruleHi) == 0L) {
                ruleLo = GOLDEN_RATIO_64;
                ruleHi = SILVER_RATIO_64;
            }
            draw = Long.rotateLeft(ruleLo + ruleHi, 17) + ruleLo;
            ruleHi ^= ruleLo;
            ruleLo = Long.rotateLeft(ruleLo, 49) ^ ruleHi ^ (ruleHi << 21);
            ruleHi = Long.rotateLeft(ruleHi, 28);
            long splitterLo = draw;

            draw = Long.rotateLeft(ruleLo + ruleHi, 17) + ruleLo;
            long splitterHi = draw;

            for (int s = 0; s < sampleSeeds.length; s++) {
                long lo = sampleSeeds[s] ^ splitterLo;
                long hi = splitterHi;
                if ((lo | hi) == 0L) {
                    lo = GOLDEN_RATIO_64;
                    hi = SILVER_RATIO_64;
                }
                long value = Long.rotateLeft(lo + hi, 17) + lo;
                float sample = (float) (value >>> 40) * FLOAT_UNIT;
                if ((double) sample >= probabilities[s]) continue seedLoop;
            }

            matches.add(seed);
        }
        return matches;
    }

    private static long mixStafford13(long value) {
        value = (value ^ (value >>> 30)) * 0xBF58476D1CE4E5B9L;
        value = (value ^ (value >>> 27)) * 0x94D049BB133111EBL;
        return value ^ (value >>> 31);
    }

}
