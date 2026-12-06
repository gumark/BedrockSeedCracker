package me.miran.bedrockcracker.cracker.nether;

import me.miran.bedrockcracker.ClientFixture;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;

import static org.junit.jupiter.api.Assertions.*;

class CpuWorkerTest {
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void workerExceptionFinishesCoordinatorAndSurfacesCause(boolean bitsets) throws Exception {
        try (ClientFixture ignored = new ClientFixture()) {
            IllegalStateException expected = new IllegalStateException("forced worker failure");
            DefaultNetherCracker cracker = new DefaultNetherCracker() {
                @Override
                protected void runChecks(Test[] tests, long upperBits, int unknownBits, List<Long> results) {
                    throw expected;
                }
            };
            AtomicReference<Throwable> error = new AtomicReference<>();
            Thread coordinator = start(cracker, error, bitsets);
            try {
                coordinator.join(2_000);
                assertFalse(coordinator.isAlive(), "Coordinator remained blocked after its workers failed");
                assertNotNull(error.get(), "Worker failure was silently reported as success");
                assertSame(expected, error.get().getCause());
            } finally {
                coordinator.interrupt();
                coordinator.join(2_000);
            }
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void interruptingCoordinatorStopsEverySearchWorker(boolean bitsets) throws Exception {
        try (ClientFixture ignored = new ClientFixture()) {
            Set<Thread> workers = ConcurrentHashMap.newKeySet();
            CountDownLatch started = new CountDownLatch(1);
            DefaultNetherCracker cracker = new DefaultNetherCracker() {
                @Override
                protected void runChecks(Test[] tests, long upperBits, int unknownBits, List<Long> results) {
                    workers.add(Thread.currentThread());
                    started.countDown();
                    LockSupport.parkNanos(10_000);
                    if (Thread.currentThread().isInterrupted()) throw new IllegalStateException("worker interrupted");
                }
            };
            AtomicReference<Throwable> error = new AtomicReference<>();
            Thread coordinator = start(cracker, error, bitsets);
            try {
                assertTrue(started.await(2, TimeUnit.SECONDS), "No worker started");
                coordinator.interrupt();
                coordinator.join(3_000);
                assertFalse(coordinator.isAlive(), "Interrupted coordinator did not finish");
                assertTrue(workers.stream().noneMatch(Thread::isAlive), "Workers kept searching after interruption");
                assertTrue(coordinator.isInterrupted(), "Coordinator lost its interrupt status");
                assertInstanceOf(InterruptedException.class, error.get().getCause());
            } finally {
                coordinator.interrupt();
                for (Thread worker : workers) worker.interrupt();
                for (Thread worker : workers) worker.join(2_000);
                coordinator.join(2_000);
            }
        }
    }

    private static Thread start(DefaultNetherCracker cracker, AtomicReference<Throwable> error, boolean bitsets) {
        var tests = bitsets ? NetherSearchBenchmark.roofTests(0) : new AbstractNetherCracker.Test[0];
        Thread coordinator = new Thread(() -> {
            try {
                cracker.getSeedCandidates(tests);
            } catch (Throwable e) {
                error.set(e);
            }
        }, "CPU regression coordinator");
        coordinator.setDaemon(true);
        coordinator.start();
        return coordinator;
    }
}
