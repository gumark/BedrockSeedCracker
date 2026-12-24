package me.miran.bedrockcracker.cracker.util.jocl;

import org.jocl.CL;
import org.jocl.CLException;
import org.jocl.cl_device_id;
import org.jocl.cl_platform_id;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.jocl.CL.*;

public final class OpenClSupport {
    private OpenClSupport() {
    }

    /** Returns the first matching device across all platforms, or null if none match. */
    public static cl_device_id findDevice(long deviceType) {
        CL.setExceptionsEnabled(true);
        int[] count = new int[1];
        clGetPlatformIDs(0, null, count);
        if (count[0] == 0) return null;
        cl_platform_id[] platforms = new cl_platform_id[count[0]];
        clGetPlatformIDs(platforms.length, platforms, null);
        for (cl_platform_id platform : platforms) {
            try {
                cl_device_id[] devices = new cl_device_id[1];
                clGetDeviceIDs(platform, deviceType, devices.length, devices, null);
                return devices[0];
            } catch (CLException failure) {
                if (failure.getStatus() != CL_DEVICE_NOT_FOUND) throw failure;
            }
        }
        return null;
    }

    /** Reads UTF-8 kernel source and closes the caller-provided stream. */
    public static String readSource(InputStream input) throws IOException {
        try (input) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
