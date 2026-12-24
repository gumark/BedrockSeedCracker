package me.miran.bedrockcracker.cracker.nether;

import me.miran.bedrockcracker.BedrockCollectorTestSupport;
import me.miran.bedrockcracker.BedrockCracker;
import me.miran.bedrockcracker.ClientFixture;
import me.miran.bedrockcracker.util.BedrockCollector;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;

class EarlyNetherCrackTest {
    @Test
    void earlyCandidateSearchUsesExactlyTwentyRoofSamples() throws Exception {
        try (ClientFixture ignored = new ClientFixture()) {
            BedrockCollector.reset();
            Field implementationField = NetherCracker.class.getDeclaredField("implementation");
            implementationField.setAccessible(true);
            Object original = implementationField.get(null);
            AtomicInteger calls = new AtomicInteger();
            implementationField.set(null, new AbstractNetherCracker() {
                @Override
                protected List<Long> getSeedCandidates(Test[] tests) {
                    calls.incrementAndGet();
                    assertEquals(20, tests.length);
                    for (Test test : tests) assertEquals(123, test.y());
                    return List.of(123L);
                }
            });

            try {
                var roof = BedrockCollectorTestSupport.bedrockSet("netherBedrockRoof");
                for (int i = 0; i < 20; i++) roof.add(new BlockPos(i, 123, 0));
                BedrockCollectorTestSupport.bedrockSet("netherBedrockFloor").add(new BlockPos(0, 4, 0));

                long generation = BedrockCollector.getGeneration();
                BedrockCracker.startEarlyNetherCrack(generation);
                Field searchField = BedrockCracker.class.getDeclaredField("earlyStructureSearch");
                searchField.setAccessible(true);
                @SuppressWarnings("unchecked")
                CompletableFuture<?> search = (CompletableFuture<?>) searchField.get(null);
                Object result = search.get(5, TimeUnit.SECONDS);
                var accessor = result.getClass().getDeclaredMethod("structureSeeds");
                accessor.setAccessible(true);
                assertEquals(List.of(123L), accessor.invoke(result));
                assertEquals(1, calls.get());
            } finally {
                BedrockCracker.resetEarlyNetherCrack();
                BedrockCollector.reset();
                implementationField.set(null, original);
            }
        }
    }
}
