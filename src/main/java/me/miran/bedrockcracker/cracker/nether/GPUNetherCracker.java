package me.miran.bedrockcracker.cracker.nether;

import me.miran.bedrockcracker.BedrockCracker;
import me.miran.bedrockcracker.cracker.util.jocl.OpenClSupport;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import org.jetbrains.annotations.NotNull;
import org.jocl.*;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import static org.jocl.CL.*;

class GPUNetherCracker extends AbstractNetherCracker implements AutoCloseable {

    private static boolean initialized;
    private static boolean available;

    private static cl_kernel roofKernel;
    private static cl_command_queue queue;
    private static cl_context context;

    private static void init() throws IOException {
        cl_device_id device = OpenClSupport.findDevice(CL_DEVICE_TYPE_GPU);
        if (device == null) throw new IllegalStateException("No OpenCL GPU available");
        String source = readCrackerSource();
        cl_context newContext = clCreateContext(null, 1, new cl_device_id[]{device}, null, null, null);
        cl_command_queue newQueue = null;
        cl_kernel newKernel = null;
        try {
            newQueue = clCreateCommandQueueWithProperties(newContext, device, null, null);
            cl_program program = clCreateProgramWithSource(newContext, 1, new String[]{source}, null, null);
            try {
                clBuildProgram(program, 0, null, null, null, null);
                newKernel = clCreateKernel(program, "filter_roots", null);
            } finally {
                clReleaseProgram(program);
            }
            context = newContext;
            queue = newQueue;
            roofKernel = newKernel;
        } catch (RuntimeException | Error failure) {
            if (newKernel != null) clReleaseKernel(newKernel);
            if (newQueue != null) clReleaseCommandQueue(newQueue);
            clReleaseContext(newContext);
            throw failure;
        }
    }

    private static String readCrackerSource() throws IOException {
        ResourceManager resourceManager = Minecraft.getInstance().getResourceManager();
        Identifier sourceId = Identifier.fromNamespaceAndPath("bedrockcracker", "roof-filter.cl");

        Resource resource = resourceManager.getResourceOrThrow(sourceId);

        return OpenClSupport.readSource(resource.open());
    }


    static boolean available() {
        if (initialized) return available;

        initialized = true;

        try {
            init();
            available = true;
        } catch (Throwable ignored) {
            available = false;
        }

        return available;
    }

    @Override
    protected @NotNull List<Long> getSeedCandidates(Test[] testArr) {
        RoofBitsetFilter filter = testArr.length == 20 ? RoofBitsetFilter.prepareGpu(testArr) : null;
        if (filter == null) return new DefaultNetherCracker().getSeedCandidates(testArr);
        return getFilteredCandidates(testArr, filter);
    }

    private List<Long> getFilteredCandidates(Test[] tests, RoofBitsetFilter filter) {
        List<Long> output = new ArrayList<>();
        int batches = 64;
        long batchSize = 1L << 30;
        long startTime = System.currentTimeMillis();
        BedrockCracker.sendChatMessage("§7Using §dGPU §7cracker §8(" + batches + " bitset batches)");
        try (var search = new GpuRoofSearch(context, queue, roofKernel, tests, filter, 1 << 16)) {
            for (int i = 0; i < batches; i++) {
                output.addAll(search.searchBatch(i * batchSize, (i + 1) * batchSize));
                long elapsed = (System.currentTimeMillis() - startTime) / 1000;
                long eta = elapsed * (batches - i - 1) / (i + 1);
                BedrockCracker.sendChatMessage("§7Batch §f" + (i + 1) + "/" + batches + " §7done §8("
                        + output.size() + " candidate(s), " + elapsed + "s elapsed, ~" + eta + "s left)");
            }
        }
        return output;
    }


    @Override
    public void close() {
        available = false;
        if (roofKernel != null) { clReleaseKernel(roofKernel); roofKernel = null; }
        if (queue != null) { clReleaseCommandQueue(queue); queue = null; }
        if (context != null) { clReleaseContext(context); context = null; }
    }
}
