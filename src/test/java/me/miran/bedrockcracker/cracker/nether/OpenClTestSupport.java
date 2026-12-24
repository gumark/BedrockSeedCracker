package me.miran.bedrockcracker.cracker.nether;

import me.miran.bedrockcracker.cracker.util.jocl.OpenClSupport;
import org.jocl.*;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import static org.jocl.CL.*;

/** Shared OpenCL setup for bounded tests and opt-in benchmarks. */
final class OpenClTestSupport {
    private OpenClTestSupport() {
    }

    static cl_device_id deviceForTest(long deviceType) {
        try {
            return OpenClSupport.findDevice(deviceType);
        } catch (CLException | LinkageError unavailable) {
            return null;
        }
    }

    static cl_device_id requireGpu() {
        cl_device_id device = OpenClSupport.findDevice(CL_DEVICE_TYPE_GPU);
        if (device == null) throw new IllegalStateException("No OpenCL GPU available for this benchmark");
        return device;
    }

    static String resource(String path) throws IOException {
        var input = OpenClTestSupport.class.getResourceAsStream(path);
        if (input == null) throw new IOException("Missing OpenCL source: " + path);
        return OpenClSupport.readSource(input);
    }

    static final class Fixture implements AutoCloseable {
        final cl_context context;
        final cl_command_queue queue;
        private final List<cl_kernel> kernels = new ArrayList<>();

        Fixture(cl_device_id device, boolean profiling) {
            context = clCreateContext(null, 1, new cl_device_id[]{device}, null, null, null);
            try {
                var properties = new cl_queue_properties();
                if (profiling) properties.addProperty(CL_QUEUE_PROPERTIES, CL_QUEUE_PROFILING_ENABLE);
                queue = clCreateCommandQueueWithProperties(context, device, properties, null);
            } catch (RuntimeException | Error failure) {
                clReleaseContext(context);
                throw failure;
            }
        }

        cl_kernel kernel(String source, String name) {
            cl_program program = clCreateProgramWithSource(context, 1, new String[]{source}, null, null);
            try {
                clBuildProgram(program, 0, null, null, null, null);
                cl_kernel kernel = clCreateKernel(program, name, null);
                try {
                    kernels.add(kernel);
                } catch (RuntimeException | Error failure) {
                    clReleaseKernel(kernel);
                    throw failure;
                }
                return kernel;
            } finally {
                clReleaseProgram(program);
            }
        }

        @Override
        public void close() {
            for (int i = kernels.size() - 1; i >= 0; i--) clReleaseKernel(kernels.get(i));
            clReleaseCommandQueue(queue);
            clReleaseContext(context);
        }
    }
}
