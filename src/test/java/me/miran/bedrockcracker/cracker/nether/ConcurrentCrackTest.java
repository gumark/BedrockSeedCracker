package me.miran.bedrockcracker.cracker.nether;

import me.miran.bedrockcracker.BedrockCracker;
import me.miran.bedrockcracker.ClientFixture;
import me.miran.bedrockcracker.util.BedrockCollector;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class ConcurrentCrackTest {
    @Test
    void overlappingRequestsRunOnlyOneSearchAndAllowSubsequentRetry() throws Exception {
        try (ClientFixture ignored = new ClientFixture()) {
            prepareCollectedSamples();
            Field implementationField = NetherCracker.class.getDeclaredField("implementation");
            implementationField.setAccessible(true);
            Object original = implementationField.get(null);
            CountDownLatch started = new CountDownLatch(1);
            CountDownLatch release = new CountDownLatch(1);
            AtomicInteger calls = new AtomicInteger();
            AtomicReference<Throwable> error = new AtomicReference<>();
            implementationField.set(null, new AbstractNetherCracker() {
                @Override
                public List<Long> crack() {
                    calls.incrementAndGet();
                    started.countDown();
                    try {
                        if (!release.await(5, TimeUnit.SECONDS)) throw new AssertionError("Search release timed out");
                    } catch (InterruptedException e) {
                        throw new AssertionError(e);
                    }
                    return List.of();
                }

                @Override
                protected List<Long> getSeedCandidates(Test[] tests) {
                    throw new AssertionError("unreachable");
                }
            });
            Thread first = request(error);
            Thread second = null;
            try {
                assertTrue(started.await(2, TimeUnit.SECONDS));
                second = request(error);
                second.join(1_000);
                assertFalse(second.isAlive(), "Duplicate request started another blocking search");
                assertEquals(1, calls.get(), "Concurrent searches share the same GPU kernel and buffers");
                release.countDown();
                first.join(2_000);
                assertNull(error.get());
                BedrockCracker.crackWorldSeed();
                assertEquals(2, calls.get(), "Search gate was not released for a retry");
            } finally {
                release.countDown();
                first.join(2_000);
                if (second != null) second.join(2_000);
                implementationField.set(null, original);
                BedrockCollector.reset();
            }
        }
    }

    private static Thread request(AtomicReference<Throwable> error) {
        Thread thread = new Thread(() -> {
            try {
                BedrockCracker.crackWorldSeed();
            } catch (Throwable e) {
                error.compareAndSet(null, e);
            }
        });
        thread.start();
        return thread;
    }

    @SuppressWarnings("unchecked")
    private static void prepareCollectedSamples() throws Exception {
        BedrockCollector.reset();
        for (String name : new String[]{"netherBedrockFloor", "netherBedrockRoof", "overworldBedrock"}) {
            Field field = BedrockCollector.class.getDeclaredField(name);
            field.setAccessible(true);
            Set<BlockPos> samples = (Set<BlockPos>) field.get(null);
            int y = name.equals("netherBedrockRoof") ? 123 : name.equals("overworldBedrock") ? -60 : 4;
            for (int i = 0; i < 512; i++) samples.add(new BlockPos(i, y, 0));
        }
    }
}
