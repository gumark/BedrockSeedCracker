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

import static org.jocl.CL.*;

/** GPU bit-parallel rejection followed by the unchanged exact CPU search. */
final class GpuRoofSearch implements AutoCloseable {
    private final cl_context context;
    private final cl_command_queue queue;
    private final cl_kernel kernel;
    private final AbstractNetherCracker.Test[] constraints;
    private final long[] exactHashes;
    private final DefaultNetherCracker verifier = new DefaultNetherCracker();
    private LongBuffer masks;
    private LongBuffer hashes;
    private LongBuffer roots;
    private IntBuffer count;
    private int capacity;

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
            masks = new LongBuffer(context, filter.packedTables());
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
        if (start < 0 || end < start || end > (1L << 36) || end - start > (1L << 30)
                || ((start | end) & (RoofBitsetFilter.GROUP_SIZE - 1)) != 0) {
            throw new IllegalArgumentException("Expected at most 2^30 aligned root prefixes");
        }
        if (start == end) return new ArrayList<>();
        while (true) {
            count.write(queue, new int[]{0});
            masks.passAsArg(kernel, 0);
            hashes.passAsArg(kernel, 1);
            roots.passAsArg(kernel, 2);
            count.passAsArg(kernel, 3);
            clSetKernelArg(kernel, 4, Sizeof.cl_int, Pointer.to(new int[]{capacity}));
            clSetKernelArg(kernel, 5, Sizeof.cl_ulong, Pointer.to(new long[]{start}));
            clSetKernelArg(kernel, 6, Sizeof.cl_ulong, Pointer.to(new long[]{end}));
            clEnqueueNDRangeKernel(queue, kernel, 1, null,
                    new long[]{Math.min(1L << 20, (end - start) >>> 6)}, null, 0, null, null);
            clFinish(queue);
            int size = count.read(queue)[0];
            if (size < 0) throw new IllegalStateException("GPU root count overflow");
            if (size > capacity) {
                // The kernel counts every survivor, but guards every output write.
                // Allocate before releasing the old buffer so failures remain closeable.
                LongBuffer larger = new LongBuffer(context, size);
                roots.release();
                roots = larger;
                capacity = size;
                continue;
            }
            long[] prefixes = roots.read(queue, size);
            List<Long> results = new ArrayList<>();
            for (int i = 0; i < size; i++) verifier.runRoofChecks(constraints, exactHashes, prefixes[i], results);
            return results;
        }
    }

    @Override
    public void close() {
        if (count != null) { count.release(); count = null; }
        if (roots != null) { roots.release(); roots = null; }
        if (hashes != null) { hashes.release(); hashes = null; }
        if (masks != null) { masks.release(); masks = null; }
    }
}
