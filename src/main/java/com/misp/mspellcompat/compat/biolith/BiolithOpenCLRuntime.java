package com.misp.mspellcompat.compat.biolith;

import org.lwjgl.BufferUtils;
import org.lwjgl.PointerBuffer;
import org.lwjgl.opencl.CL;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;

import static org.lwjgl.opencl.CL10.*;
import static org.lwjgl.system.MemoryUtil.memAlloc;
import static org.lwjgl.system.MemoryUtil.memFree;
import static org.lwjgl.system.MemoryUtil.memUTF8;

/** Serializes LWJGL's process-global OpenCL function-provider initialization across GPU backends. */
final class BiolithOpenCLRuntime {
    private BiolithOpenCLRuntime() {}

    static void ensureInitialized() {
        synchronized (CL.class) {
            try {
                CL.getFunctionProvider();
            } catch (IllegalStateException notInitialized) {
                CL.create();
                // Force the provider lookup here so subsequent backend setup sees initialization errors.
                CL.getFunctionProvider();
            }
        }
    }

    /** LWJGL 3 represents OpenCL platform/device IDs as raw native handles. */
    static GpuDevice selectPreferredGpuDevice() {
        IntBuffer platformCount = BufferUtils.createIntBuffer(1);
        int result = clGetPlatformIDs((PointerBuffer) null, platformCount);
        if (result != CL_SUCCESS) {
            throw new IllegalStateException("clGetPlatformIDs(count) failed with " + result);
        }
        int platformTotal = platformCount.get(0);
        if (platformTotal <= 0) throw new IllegalStateException("No OpenCL platforms are available");

        PointerBuffer platformIds = BufferUtils.createPointerBuffer(platformTotal);
        result = clGetPlatformIDs(platformIds, platformCount);
        if (result != CL_SUCCESS) {
            throw new IllegalStateException("clGetPlatformIDs(list) failed with " + result);
        }

        GpuDevice selected = null;
        boolean selectedNvidia = false;
        for (int p = 0; p < platformTotal; p++) {
            long platform = platformIds.get(p);
            IntBuffer deviceCount = BufferUtils.createIntBuffer(1);
            deviceCount.put(0, 0);
            int deviceResult = clGetDeviceIDs(platform, CL_DEVICE_TYPE_GPU, (PointerBuffer) null, deviceCount);
            if (deviceResult == CL_DEVICE_NOT_FOUND || (deviceResult == CL_SUCCESS && deviceCount.get(0) == 0)) continue;
            if (deviceResult != CL_SUCCESS) continue;

            int deviceTotal = deviceCount.get(0);
            PointerBuffer deviceIds = BufferUtils.createPointerBuffer(deviceTotal);
            deviceResult = clGetDeviceIDs(platform, CL_DEVICE_TYPE_GPU, deviceIds, deviceCount);
            if (deviceResult != CL_SUCCESS) continue;

            for (int d = 0; d < deviceTotal; d++) {
                long device = deviceIds.get(d);
                String name;
                try {
                    name = deviceInfoString(device, CL_DEVICE_NAME);
                } catch (Throwable ignored) {
                    continue;
                }
                if (name == null || name.isBlank()) continue;
                String normalized = name.toLowerCase(java.util.Locale.ROOT);
                boolean nvidia = normalized.contains("nvidia");
                GpuDevice candidate = new GpuDevice(platform, device, name);
                if (selected == null || (nvidia && !selectedNvidia)) {
                    selected = candidate;
                    selectedNvidia = nvidia;
                }
                if (normalized.contains("nvidia geforce rtx 5070 ti")) return candidate;
            }
        }
        if (selected == null) throw new IllegalStateException("No OpenCL GPU device is available");
        return selected;
    }

    private static String deviceInfoString(long device, int property) {
        PointerBuffer sizeRet = BufferUtils.createPointerBuffer(1);
        int result = clGetDeviceInfo(device, property, (ByteBuffer) null, sizeRet);
        if (result != CL_SUCCESS) throw new IllegalStateException("clGetDeviceInfo(size) failed with " + result);
        int size = (int) Math.max(1L, sizeRet.get(0));
        ByteBuffer data = memAlloc(size);
        try {
            result = clGetDeviceInfo(device, property, data, null);
            if (result != CL_SUCCESS) throw new IllegalStateException("clGetDeviceInfo(value) failed with " + result);
            return memUTF8(data, size).replace(String.valueOf((char) 0), "").trim();
        } finally {
            memFree(data);
        }
    }

    record GpuDevice(long platform, long device, String name) {}
}
