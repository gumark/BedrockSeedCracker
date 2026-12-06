package me.miran.bedrockcracker.cracker.nether;

import me.miran.bedrockcracker.BedrockCracker;
import me.miran.bedrockcracker.util.BedrockCollector;
import me.miran.bedrockcracker.cracker.util.BedrockType;
import me.miran.bedrockcracker.cracker.util.CheckedRandom;
import me.miran.bedrockcracker.cracker.util.Helper;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;

import java.util.*;

import static me.miran.bedrockcracker.cracker.util.CheckedRandom.*;

abstract class AbstractNetherCracker {


    public List<Long> crack() {
        List<Test> tests = loadTests();

        BedrockCracker.sendChatMessage("§7Checking §f" + tests.size() + " §7bedrock samples...");

        List<Test> mainTests = new ArrayList<>(tests);

        mainTests.removeIf((test) -> test.y < 64);
        mainTests = mainTests.subList(0,20);


        Test[] testArr = mainTests.toArray(new Test[0]);


        List<Long> results = getSeedCandidates(testArr);

        BedrockCracker.sendChatMessage("§7Verifying §f" + results.size() + " §7candidate(s) against all bedrock samples...");

        List<Long> structureSeeds = new ArrayList<>();

        for (long l : results) {
            structureSeeds.addAll(Helper.bedrockSeedToStructureSeed(l,"minecraft:bedrock_roof" ));
        }

        structureSeeds.removeIf((l) -> {
            for (Test test : tests) {
                long s = Helper.structureSeedToBedrockSeed(l, BedrockType.getFromY(test.y).name);
                CheckedRandom.RandomSplitter splitter = new CheckedRandom.RandomSplitter(s);

                if (!Helper.performCheck(test.x,test.y,test.z, splitter)) return true;
            }

            return false;
        });

        BedrockCracker.sendChatMessage("§7Verification done: §f" + structureSeeds.size() + " §7structure seed(s) survived");

        return structureSeeds;
    }

    protected abstract List<Long> getSeedCandidates(Test[] testArr);


    protected void runChecks(Test[] tests,long upperBits, int unknownBits, List<Long> resultList) {
        long lowerBitMask = (1L << unknownBits) - 1;
        long sub = lowerBitMask * MULTIPLY;
        long hashMask = MASK ^ lowerBitMask;

        for (Test test : tests) {
            if ((((upperBits ^ test.hashXor & hashMask) * MULTIPLY + test.offset) & MASK) < test.add - sub) return;
        }

        if (unknownBits == 0) {
            resultList.add(upperBits);
            return;
        }

        unknownBits--;

        long split = 1L << unknownBits;

        runChecks(tests,upperBits, unknownBits, resultList);
        runChecks(tests,upperBits | split, unknownBits, resultList);
    }


    protected long[] getBounds(int y) {
        long threshold = (long) Helper.getDesiredIntFromYHeight(y) << 24;
        return BedrockType.getFromY(y).invert
                ? new long[]{threshold, MASK + 1}
                : new long[]{0, threshold};
    }

    protected List<Test> loadTests() {
        List<BlockPos> netherBedrock = new ArrayList<>();
        netherBedrock.addAll(BedrockCollector.getNetherFloorBedrock());
        netherBedrock.addAll(BedrockCollector.getNetherRoofBedrock());

        List<Test> tests = new ArrayList<>();

        for (BlockPos pos : netherBedrock) {
            int x = pos.getX();
            int y = pos.getY();
            int z = pos.getZ();

            int lowerThan = Helper.getDesiredIntFromYHeight(y);
            long[] bounds = getBounds(y);

            // Rotate the accepted half-open interval [lower, upper) to the top
            // of the 48-bit ring, including the LCG's +11 before comparison.
            tests.add(new Test(Mth.getSeed(x, y, z), x, y, z, lowerThan, bounds[0], bounds[1],
                    Mth.getSeed(x, y, z) ^ MULTIPLY, ADD - bounds[1], MASK + 1 - bounds[1] + bounds[0]));
        }

        return tests;
    }


    protected record Test(long hash,int x, int y, int z, int lowerThan, long lowerBound, long upperBound, long hashXor, long offset, long add){
    }


}
