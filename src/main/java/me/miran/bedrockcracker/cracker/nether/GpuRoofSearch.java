package me.miran.bedrockcracker.cracker.nether;

import me.miran.bedrockcracker.cracker.util.jocl.IntBuffer;
import me.miran.bedrockcracker.cracker.util.jocl.LongBuffer;
import org.jocl.Pointer;
import org.jocl.Sizeof;
import org.jocl.cl_command_queue;
import org.jocl.cl_context;
import org.jocl.cl_kernel;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.jocl.CL.*;

/** GPU bit-parallel filtering followed by exact host verification. */
final class GpuRoofSearch implements AutoCloseable {
    // Below this many survivor prefixes the pool wake-up cost exceeds the
    // verification work; the crossover was measured at roughly 10k-16k.
    private static final int PARALLEL_VERIFY_THRESHOLD = 16384;
    private final cl_context context;
    private final cl_command_queue queue;
    private final cl_kernel kernel;
    private final AbstractNetherCracker.Test[] constraints;
    private final long[] exactHashes;
    private final DefaultNetherCracker verifier = new DefaultNetherCracker();
    private final int verifierParallelism = Math.max(1, Runtime.getRuntime().availableProcessors());
    private ExecutorService verifierPool;
    private LongBuffer masks;
    private LongBuffer hashes;
    private LongBuffer roots;
    private IntBuffer count;
    private int capacity;
    private boolean staticArgsSet;
    private boolean rootsArgSet;

    GpuRoofSearch(cl_context context, cl_command_queue queue, cl_kernel kernel,
                  AbstractNetherCracker.Test[] constraints, RoofBitsetFilter filter, int capacity) {
        if (constraints.length != 20 || capacity < 1) throw new IllegalArgumentException();
        this.context = context;
        this.queue = queue;
        this.kernel = kernel;
        this.constraints = constraints.clone();
        this.exactHashes = DefaultNetherCracker.prepareRoofHashes(constraints);
        if (exactHashes == null) throw new IllegalArgumentException("Expected roof constraints");
        this.capacity = capacity;
        try {
            verifierPool = Executors.newFixedThreadPool(verifierParallelism, task -> {
                Thread thread = new Thread(task, "Bedrock Seedcracker-GPU-verify");
                thread.setDaemon(true);
                return thread;
            });
            masks = new LongBuffer(context, filter.packedPairTables());
            hashes = new LongBuffer(context, Arrays.stream(constraints)
                    .mapToLong(AbstractNetherCracker.Test::hashXor).toArray());
            roots = new LongBuffer(context, capacity);
            count = new IntBuffer(context, 1);
        } catch (RuntimeException | Error failure) {
            close();
            throw failure;
        }
    }

    List<Long> searchBatch(long start, long end) {
        if (end - start > (1L << 30)) {
            throw new IllegalArgumentException("Expected at most 2^30 aligned root prefixes");
        }
        return searchRange(start, end);
    }

    /**
     * Same search without the per-batch size cap, so benchmarks can submit the
     * whole domain as few large launches. Not used by the batched production path.
     */
    List<Long> searchRange(long start, long end) {
        if (start < 0 || end < start || end > (1L << 36)
                || ((start | end) & (RoofBitsetFilter.GROUP_SIZE - 1)) != 0) {
            throw new IllegalArgumentException("Expected aligned root prefixes within 2^36");
        }
        if (start == end) return new ArrayList<>();
        while (true) {
            count.write(queue, new int[]{0});
            if (!staticArgsSet) {
                masks.passAsArg(kernel, 0);
                hashes.passAsArg(kernel, 1);
                count.passAsArg(kernel, 3);
                staticArgsSet = true;
            }
            if (!rootsArgSet) {
                roots.passAsArg(kernel, 2);
                rootsArgSet = true;
            }
            clSetKernelArg(kernel, 4, Sizeof.cl_int, Pointer.to(new int[]{capacity}));
            clSetKernelArg(kernel, 5, Sizeof.cl_ulong, Pointer.to(new long[]{start}));
            clSetKernelArg(kernel, 6, Sizeof.cl_ulong, Pointer.to(new long[]{end}));
            // One workgroup per 4096-prefix group (32 work items, two words each), so
            // the kernel can share each group's 10 paired bucket offsets locally.
            clEnqueueNDRangeKernel(queue, kernel, 1, null,
                    new long[]{((end - start) >>> 12) << 5}, new long[]{32}, 0, null, null);
            // The blocking read also waits for the preceding kernel on this in-order queue.
            int size = count.read(queue)[0];
            if (size < 0) throw new IllegalStateException("GPU root count overflow");
            if (size > capacity) {
                // The kernel counts every survivor, but guards every output write.
                // Allocate before releasing the old buffer so failures remain closeable.
                LongBuffer larger = new LongBuffer(context, size);
                LongBuffer previous = roots;
                roots = larger;
                capacity = size;
                rootsArgSet = false;
                previous.release();
                continue;
            }
            long[] prefixes = roots.read(queue, size);
            return verify(prefixes, size);
        }
    }

    private List<Long> verify(long[] prefixes, int size) {
        if (size < PARALLEL_VERIFY_THRESHOLD) {
            List<Long> results = new ArrayList<>();
            for (int i = 0; i < size; i++) verifier.runRoofChecks(constraints, exactHashes, prefixes[i], results);
            return results;
        }
        // Verify contiguous chunks so the pool sees a handful of tasks, not one
        // per prefix: the per-prefix work is tiny and task overhead would dominate.
        int chunks = Math.min(size, verifierParallelism * 4);
        int chunkSize = (size + chunks - 1) / chunks;
        List<Future<List<Long>>> futures = new ArrayList<>(chunks);
        for (int from = 0; from < size; from += chunkSize) {
            int start = from;
            int end = Math.min(size, from + chunkSize);
            futures.add(verifierPool.submit(() -> {
                List<Long> results = new ArrayList<>();
                for (int i = start; i < end; i++) verifier.runRoofChecks(constraints, exactHashes, prefixes[i], results);
                return results;
            }));
        }
        List<Long> results = new ArrayList<>();
        for (Future<List<Long>> future : futures) {
            try {
                results.addAll(future.get());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("GPU verification interrupted", e);
            } catch (ExecutionException e) {
                Throwable cause = e.getCause();
                if (cause instanceof RuntimeException runtime) throw runtime;
                if (cause instanceof Error error) throw error;
                throw new IllegalStateException("GPU verification failed", cause);
            }
        }
        return results;
    }

    @Override
    public void close() {
        if (verifierPool != null) { verifierPool.shutdownNow(); verifierPool = null; }
        if (count != null) { count.release(); count = null; }
        if (roots != null) { roots.release(); roots = null; }
        if (hashes != null) { hashes.release(); hashes = null; }
        if (masks != null) { masks.release(); masks = null; }
    }
}
