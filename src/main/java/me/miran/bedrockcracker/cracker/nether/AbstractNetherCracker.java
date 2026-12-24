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
        List<Long> results = getSeedCandidates(mainTests(tests));
        return verifyStructureSeeds(results, tests);
    }

    public List<Long> crackStructureSeedCandidates() {
        List<Test> tests = loadTests();
        BedrockCracker.sendChatMessage("§7Checking §f" + tests.size() + " §7bedrock samples for early candidates...");
        return getSeedCandidates(mainTests(tests));
    }

    private Test[] mainTests(List<Test> tests) {
        List<Test> roofTests = new ArrayList<>(20);
        for (Test test : tests) {
            if (test.y >= 64) roofTests.add(test);
            if (roofTests.size() == 20) break;
        }
        if (roofTests.size() < 20) {
            throw new IllegalStateException("At least 20 Nether roof samples are required");
        }
        return roofTests.toArray(new Test[0]);
    }

    public List<Long> verifyStructureSeeds(List<Long> candidates) {
        return verifyStructureSeeds(candidates, loadTests());
    }

    private List<Long> verifyStructureSeeds(List<Long> results, List<Test> tests) {
        BedrockCracker.sendChatMessage("§7Verifying §f" + results.size() + " §7candidate(s) against all bedrock samples...");

        List<Long> structureSeeds = new ArrayList<>();
        for (long bedrockSeed : results) {
            structureSeeds.addAll(Helper.bedrockSeedToStructureSeed(bedrockSeed, BedrockType.ROOF.name));
        }

        structureSeeds.removeIf((structureSeed) -> {
            for (Test test : tests) {
                long seed = Helper.structureSeedToBedrockSeed(structureSeed, BedrockType.getFromY(test.y).name);
                CheckedRandom.RandomSplitter splitter = new CheckedRandom.RandomSplitter(seed);

                if (!Helper.performCheck(test.x, test.y, test.z, splitter)) return true;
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


    protected List<Test> loadTests() {
        List<BlockPos> netherBedrock = new ArrayList<>();
        netherBedrock.addAll(BedrockCollector.getNetherFloorBedrock());
        netherBedrock.addAll(BedrockCollector.getNetherRoofBedrock());

        List<Test> tests = new ArrayList<>();

        for (BlockPos pos : netherBedrock) {
            int x = pos.getX();
            int y = pos.getY();
            int z = pos.getZ();

            long hash = Mth.getSeed(x, y, z);
            long threshold = (long) Helper.getDesiredIntFromYHeight(y) << 24;
            boolean invert = BedrockType.getFromY(y).invert;
            long lowerBound = invert ? threshold : 0;
            long upperBound = invert ? MASK + 1 : threshold;

            // Rotate the accepted half-open interval [lower, upper) to the top
            // of the 48-bit ring, including the LCG's +11 before comparison.
            // Canonical offsets let equivalent roof constraints use prepared filters.
            tests.add(new Test(x, y, z, hash ^ MULTIPLY,
                    (ADD - upperBound) & MASK, MASK + 1 - upperBound + lowerBound));
        }

        return tests;
    }


    protected record Test(int x, int y, int z, long hashXor, long offset, long add){
    }


}
