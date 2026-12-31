package com.misp.mspellcompat.compat.biolith;

import com.misp.mspellcompat.compat.biolith.BiolithRTreeFastSearch.GpuTreeSnapshot;
import org.lwjgl.BufferUtils;
import org.lwjgl.PointerBuffer;

import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.nio.LongBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.lwjgl.opencl.CL10.*;
import static org.lwjgl.system.MemoryUtil.*;

/**
 * Batched OpenCL implementation of Biolith's nearest-two distinct-biome R-tree query.
 *
 * The class owns a small, independent OpenCL context/queue on top of the OpenCL ICD already
 * initialized by C2ME. It never mutates C2ME config or its compatibility guard. Queries are
 * collected briefly from C2ME worldgen workers; a batch is dispatched only when enough work is
 * waiting. On device/driver/runtime failure the request completes with null and the caller uses
 * BiolithRTreeFastSearch's exact CPU fallback.
 */
public final class BiolithGpuRTreeOpenCL {
    private static final int MAX_BATCH = 128;
    private static final int MIN_BATCH = 8;
    private static final int WORKGROUP_SIZE = 64;
    private static final long BATCH_WINDOW_MICROS = 750;
    private static final int MAX_QUEUE = 1024;
    // Includes shared-dispatch queue wait, batch coalescing, lazy device-snapshot upload,
    // kernel execution and blocking readback. A 6 ms wall-clock deadline caused false
    // CPU fallbacks under normal worldgen bursts even when the GPU backend was healthy.
    private static final long REQUEST_TIMEOUT_MILLIS = 100;
    private static final AtomicBoolean INIT_ATTEMPTED = new AtomicBoolean();
    private static final AtomicBoolean FAILURE_LOGGED = new AtomicBoolean();
    private static final AtomicBoolean READY_LOGGED = new AtomicBoolean();
    private static final AtomicLong GPU_BATCHES = new AtomicLong();
    private static final AtomicLong GPU_QUERIES = new AtomicLong();
    private static final AtomicLong SMALL_BATCH_GPU_BATCHES = new AtomicLong();
    private static final AtomicLong SMALL_BATCH_CPU_FALLBACK_QUERIES = new AtomicLong();
    private static final ConcurrentLinkedQueue<Request> PENDING = new ConcurrentLinkedQueue<>();
    private static final AtomicInteger PENDING_COUNT = new AtomicInteger();
    private static final AtomicBoolean DRAIN_SCHEDULED = new AtomicBoolean();

    private static volatile Backend backend;
    private static volatile boolean permanentlyUnavailable;

    private BiolithGpuRTreeOpenCL() {}

    /** Returns null on any unavailable/unsupported OpenCL path, allowing the caller to use CPU. */
    public static Result search(GpuTreeSnapshot snapshot, long[] target) {
        if (snapshot == null || target == null || target.length != 7 || permanentlyUnavailable) return null;
        if (!BiolithGpuDispatch.shouldAttemptGpu()) return null;
        Request request = new Request(snapshot, target.clone());
        if (!offerRequest(request)) {
            BiolithGpuDispatch.recordQueueRejection();
            BiolithGpuDispatch.recordQueryFallback();
            return null;
        }
        scheduleDrain();
        try {
            // Keep individual world-generation workers responsive under GPU load. A timeout uses
            // the CPU path; later completion of an already-dispatched kernel result is discarded.
            Result result = request.result.get(REQUEST_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS);
            if (result == null) BiolithGpuDispatch.recordQueryFallback();
            else BiolithGpuDispatch.recordQuerySuccess();
            return result;
        } catch (InterruptedException interrupted) {
            request.result.cancel(false);
            Thread.currentThread().interrupt();
            BiolithGpuDispatch.recordQueryFallback();
            return null;
        } catch (TimeoutException timeout) {
            request.result.cancel(false);
            BiolithGpuDispatch.recordTimeout("R-tree", backend != null);
            return null;
        } catch (Exception failure) {
            request.result.cancel(false);
            BiolithGpuDispatch.recordQueryFallback();
            return null;
        }
    }

    public static String statusSummary() {
        Backend b = backend;
        if (b == null) return "available=" + !permanentlyUnavailable + ",initialized=false,queued=" + PENDING_COUNT.get()
                + ",smallBatchGpuBatches=" + SMALL_BATCH_GPU_BATCHES.get()
                + ",smallBatchCpuFallbackQueries=" + SMALL_BATCH_CPU_FALLBACK_QUERIES.get();
        return "available=true,device=" + b.deviceName + ",batches=" + GPU_BATCHES.get()
                + ",queries=" + GPU_QUERIES.get() + ",queued=" + PENDING_COUNT.get()
                + ",smallBatchGpuBatches=" + SMALL_BATCH_GPU_BATCHES.get()
                + ",smallBatchCpuFallbackQueries=" + SMALL_BATCH_CPU_FALLBACK_QUERIES.get();
    }

    private static boolean offerRequest(Request request) {
        int queued = PENDING_COUNT.incrementAndGet();
        if (queued > MAX_QUEUE) {
            PENDING_COUNT.decrementAndGet();
            return false;
        }
        PENDING.offer(request);
        return true;
    }

    private static void scheduleDrain() {
        if (DRAIN_SCHEDULED.compareAndSet(false, true)) {
            BiolithGpuDispatch.schedule(BiolithGpuRTreeOpenCL::drain, BATCH_WINDOW_MICROS, TimeUnit.MICROSECONDS);
        }
    }

    private static void drain() {
        try {
            List<Request> batch = new ArrayList<>(MAX_BATCH);
            Request first;
            while (batch.size() < MAX_BATCH && (first = PENDING.poll()) != null) {
                PENDING_COUNT.decrementAndGet();
                if (!first.result.isCancelled()) batch.add(first);
            }
            if (batch.isEmpty()) return;

            // Keep each OpenCL dispatch homogeneous: one immutable tree snapshot per kernel launch.
            Map<GpuTreeSnapshot, List<Request>> grouped = new IdentityHashMap<>();
            for (Request r : batch) grouped.computeIfAbsent(r.snapshot, ignored -> new ArrayList<>()).add(r);
            for (Map.Entry<GpuTreeSnapshot, List<Request>> entry : grouped.entrySet()) {
                List<Request> group = entry.getValue();
                group.removeIf(request -> request.result.isCancelled());
                if (group.isEmpty()) continue;
                boolean allowSmallBatches = batch.size() < MIN_BATCH && PENDING_COUNT.get() < MIN_BATCH;
                if (BiolithGpuDispatch.isCoolingDown()) {
                    BiolithGpuDispatch.recordCooldownFallbacks(group.size());
                    for (Request request : group) request.result.complete(null);
                    continue;
                }
                if (group.size() < MIN_BATCH && !allowSmallBatches) {
                    SMALL_BATCH_CPU_FALLBACK_QUERIES.addAndGet(group.size());
                    for (Request request : group) request.result.complete(null);
                    continue;
                }
                boolean smallBatch = group.size() < MIN_BATCH;
                try {
                    Backend b = ensureBackend();
                    if (b == null) {
                        for (Request request : group) request.result.complete(null);
                        continue;
                    }
                    // Backend creation / kernel setup may have outlived some caller deadlines.
                    group.removeIf(request -> request.result.isCancelled());
                    if (group.isEmpty()) continue;
                    Result[] results = b.search(entry.getKey(), group);
                    for (int i = 0; i < group.size(); i++) group.get(i).result.complete(results[i]);
                    GPU_BATCHES.incrementAndGet();
                    GPU_QUERIES.addAndGet(group.size());
                    if (smallBatch) SMALL_BATCH_GPU_BATCHES.incrementAndGet();
                    if (READY_LOGGED.compareAndSet(false, true)) {
                        System.getLogger(BiolithGpuRTreeOpenCL.class.getName()).log(
                                System.Logger.Level.INFO,
                                "[MSpellCompat] Biolith R-tree nearest-two queries are executing in batched OpenCL work-items on "
                                        + b.deviceName + "; automatic CPU fallback remains enabled"
                        );
                    }
                } catch (Throwable failure) {
                    permanentlyUnavailable = true;
                    reportFailure(failure);
                    for (Request request : group) request.result.complete(null);
                }
            }
        } catch (Throwable failure) {
            reportFailure(failure);
        } finally {
            DRAIN_SCHEDULED.set(false);
            if (!PENDING.isEmpty()) scheduleDrain();
        }
    }

    private static Backend ensureBackend() throws Exception {
        Backend b = backend;
        if (b != null) return b;
        if (permanentlyUnavailable) return null;
        synchronized (BiolithGpuRTreeOpenCL.class) {
            if (backend != null) return backend;
            if (permanentlyUnavailable) return null;
            if (!INIT_ATTEMPTED.compareAndSet(false, true)) return backend;
            try {
                backend = Backend.create();
                return backend;
            } catch (Throwable failure) {
                permanentlyUnavailable = true;
                reportFailure(failure);
                return null;
            }
        }
    }

    private static void reportFailure(Throwable failure) {
        if (FAILURE_LOGGED.compareAndSet(false, true)) {
            System.getLogger(BiolithGpuRTreeOpenCL.class.getName()).log(
                    System.Logger.Level.WARNING,
                    "[MSpellCompat] Biolith OpenCL query backend unavailable; all affected queries fall back to CPU",
                    failure
            );
        }
    }

    private record Request(GpuTreeSnapshot snapshot, long[] target, CompletableFuture<Result> result) {
        private Request(GpuTreeSnapshot snapshot, long[] target) {
            this(snapshot, target, new CompletableFuture<>());
        }
    }

    public static final class Result {
        public final int bestLeafIndex;
        public final int secondLeafIndex;
        public final long bestDistance;
        public final long secondDistance;

        public Result(int bestLeafIndex, int secondLeafIndex, long bestDistance, long secondDistance) {
            this.bestLeafIndex = bestLeafIndex;
            this.secondLeafIndex = secondLeafIndex;
            this.bestDistance = bestDistance;
            this.secondDistance = secondDistance;
        }
    }

    private static final class Backend {
        private final long context;
        private final long queue;
        private final long program;
        private final long kernel;
        private final long device;
        private final String deviceName;
        // Tree data is immutable for a worldgen biome tree. Keep it resident on-device instead of
        // re-uploading all leaf bounds for every query batch.
        private final LinkedHashMap<GpuTreeSnapshot, DeviceTreeSnapshot> deviceTreeSnapshots =
                new LinkedHashMap<>(16, 0.75f, true);
        private static final int MAX_DEVICE_TREE_SNAPSHOTS = 12;

        private Backend(long context, long queue, long program, long kernel, long device, String deviceName) {
            this.context = context;
            this.queue = queue;
            this.program = program;
            this.kernel = kernel;
            this.device = device;
            this.deviceName = deviceName;
        }

        static Backend create() throws Exception {
            // C2ME normally initializes LWJGL OpenCL first. If it has not, initialize once here;
            // if it has, retain the already loaded ICD and do not call CL.create() a second time.
            BiolithOpenCLRuntime.ensureInitialized();

            BiolithOpenCLRuntime.GpuDevice selectedGpu = BiolithOpenCLRuntime.selectPreferredGpuDevice();
            long selectedPlatform = selectedGpu.platform();
            long selectedDevice = selectedGpu.device();
            String selectedName = selectedGpu.name();

            IntBuffer error = BufferUtils.createIntBuffer(1);
            PointerBuffer properties = BufferUtils.createPointerBuffer(3);
            properties.put(CL_CONTEXT_PLATFORM).put(selectedPlatform).put(NULL).flip();
            PointerBuffer devices = BufferUtils.createPointerBuffer(1);
            devices.put(selectedDevice).flip();
            long context = clCreateContext(properties, devices, null, NULL, error);
            checkHandle(context, error.get(0), "clCreateContext");
            error.put(0, CL_SUCCESS);
            long queue = clCreateCommandQueue(context, selectedDevice, 0, error);
            if (queue == NULL || error.get(0) != CL_SUCCESS) {
                clReleaseContext(context);
                checkHandle(queue, error.get(0), "clCreateCommandQueue");
            }

            String source;
            try (InputStream input = BiolithGpuRTreeOpenCL.class.getResourceAsStream(
                    "/assets/mspellcompat/c2me/biolith_rtree_opencl.cl")) {
                if (input == null) throw new IllegalStateException("Bundled Biolith OpenCL kernel is missing");
                source = new String(input.readAllBytes(), StandardCharsets.UTF_8);
            }
            error.put(0, CL_SUCCESS);
            long program = clCreateProgramWithSource(context, source, error);
            checkHandle(program, error.get(0), "clCreateProgramWithSource");
            error.put(0, CL_SUCCESS);
            PointerBuffer deviceList = BufferUtils.createPointerBuffer(1);
            deviceList.put(selectedDevice).flip();
            int build = clBuildProgram(program, deviceList, "", null, NULL);
            if (build != CL_SUCCESS) {
                String log = buildLog(program, selectedDevice);
                clReleaseProgram(program);
                clReleaseCommandQueue(queue);
                clReleaseContext(context);
                throw new IllegalStateException("OpenCL Biolith kernel compilation failed with " + build + ": " + log);
            }
            error.put(0, CL_SUCCESS);
            long kernel = clCreateKernel(program, "mspell_biolith_rtree_search", error);
            if (kernel == NULL || error.get(0) != CL_SUCCESS) {
                clReleaseProgram(program);
                clReleaseCommandQueue(queue);
                clReleaseContext(context);
                checkHandle(kernel, error.get(0), "clCreateKernel");
            }
            return new Backend(context, queue, program, kernel, selectedDevice, selectedName);
        }

        Result[] search(GpuTreeSnapshot snapshot, List<Request> requests) {
            int n = requests.size();
            int leafCount = snapshot.leafNodes.length;
            if (n <= 0 || leafCount <= 0 || snapshot.bounds.length != leafCount * 14
                    || snapshot.leafBiomeIds.length != leafCount) {
                throw new IllegalArgumentException("Invalid Biolith GPU snapshot/batch layout");
            }

            DeviceTreeSnapshot deviceTree = deviceTreeSnapshot(snapshot);
            LongBuffer targets = memAllocLong(n * 7);
            LongBuffer output = memAllocLong(n * 4);
            long targetMem = NULL, outputMem = NULL;
            IntBuffer error = BufferUtils.createIntBuffer(1);
            try {
                for (Request request : requests) for (long value : request.target) targets.put(value);
                targets.flip();
                targetMem = createBuffer(CL_MEM_READ_ONLY, targets.remaining() * (long) Long.BYTES, error);
                outputMem = createBuffer(CL_MEM_WRITE_ONLY, output.capacity() * (long) Long.BYTES, error);
                writeBuffer(targetMem, targets);

                setMemArg(0, targetMem);
                setMemArg(1, deviceTree.boundsMem);
                setMemArg(2, deviceTree.biomeIdsMem);
                setIntArg(3, leafCount);
                setIntArg(4, n);
                setMemArg(5, outputMem);

                PointerBuffer global = BufferUtils.createPointerBuffer(1);
                PointerBuffer local = BufferUtils.createPointerBuffer(1);
                global.put((long) n * WORKGROUP_SIZE).flip();
                local.put((long) WORKGROUP_SIZE).flip();
                int result = clEnqueueNDRangeKernel(queue, kernel, 1, null, global, local, null, null);
                if (result != CL_SUCCESS) throw new IllegalStateException("clEnqueueNDRangeKernel returned " + result);
                ByteBuffer outputBytes = memByteBuffer(memAddress(output), Math.multiplyExact(output.remaining(), Long.BYTES));
                result = clEnqueueReadBuffer(queue, outputMem, true, 0, outputBytes, null, null);
                if (result != CL_SUCCESS) throw new IllegalStateException("clEnqueueReadBuffer returned " + result);
                // Reading through a ByteBuffer view does not advance LongBuffer.position().
                // Do not flip output: its limit already spans the full result allocation.
                Result[] results = new Result[n];
                for (int i = 0; i < n; i++) {
                    int best = Math.toIntExact(output.get());
                    int second = Math.toIntExact(output.get());
                    long bestDistance = output.get();
                    long secondDistance = output.get();
                    results[i] = best < 0 || best >= leafCount
                            ? null : new Result(best, second, bestDistance, secondDistance);
                }
                return results;
            } finally {
                if (targetMem != NULL) clReleaseMemObject(targetMem);
                if (outputMem != NULL) clReleaseMemObject(outputMem);
                memFree(targets); memFree(output);
            }
        }

        private DeviceTreeSnapshot deviceTreeSnapshot(GpuTreeSnapshot snapshot) {
            DeviceTreeSnapshot cached = deviceTreeSnapshots.get(snapshot);
            if (cached != null) return cached;

            LongBuffer bounds = memAllocLong(snapshot.bounds.length);
            IntBuffer biomeIds = memAllocInt(snapshot.leafBiomeIds.length);
            long boundsMem = NULL, idsMem = NULL;
            IntBuffer error = BufferUtils.createIntBuffer(1);
            try {
                bounds.put(snapshot.bounds).flip();
                biomeIds.put(snapshot.leafBiomeIds).flip();
                boundsMem = createBuffer(CL_MEM_READ_ONLY, bounds.remaining() * (long) Long.BYTES, error);
                idsMem = createBuffer(CL_MEM_READ_ONLY, biomeIds.remaining() * (long) Integer.BYTES, error);
                writeBuffer(boundsMem, bounds);
                writeBuffer(idsMem, biomeIds);
                DeviceTreeSnapshot uploaded = new DeviceTreeSnapshot(boundsMem, idsMem);
                boundsMem = NULL;
                idsMem = NULL;
                deviceTreeSnapshots.put(snapshot, uploaded);
                while (deviceTreeSnapshots.size() > MAX_DEVICE_TREE_SNAPSHOTS) {
                    Iterator<Map.Entry<GpuTreeSnapshot, DeviceTreeSnapshot>> iterator = deviceTreeSnapshots.entrySet().iterator();
                    Map.Entry<GpuTreeSnapshot, DeviceTreeSnapshot> eldest = iterator.next();
                    iterator.remove();
                    eldest.getValue().release();
                }
                return uploaded;
            } finally {
                if (boundsMem != NULL) clReleaseMemObject(boundsMem);
                if (idsMem != NULL) clReleaseMemObject(idsMem);
                memFree(bounds);
                memFree(biomeIds);
            }
        }

        private final class DeviceTreeSnapshot {
            final long boundsMem;
            final long biomeIdsMem;
            DeviceTreeSnapshot(long boundsMem, long biomeIdsMem) {
                this.boundsMem = boundsMem;
                this.biomeIdsMem = biomeIdsMem;
            }
            void release() {
                if (boundsMem != NULL) clReleaseMemObject(boundsMem);
                if (biomeIdsMem != NULL) clReleaseMemObject(biomeIdsMem);
            }
        }

        private long createBuffer(long flags, long bytes, IntBuffer error) {
            error.put(0, CL_SUCCESS);
            long mem = clCreateBuffer(context, flags, bytes, error);
            checkHandle(mem, error.get(0), "clCreateBuffer");
            return mem;
        }

        private void writeBuffer(long mem, LongBuffer data) {
            int byteCount = Math.multiplyExact(data.remaining(), Long.BYTES);
            ByteBuffer bytes = memByteBuffer(memAddress(data), byteCount);
            int result = clEnqueueWriteBuffer(queue, mem, true, 0, bytes, null, null);
            if (result != CL_SUCCESS) throw new IllegalStateException("clEnqueueWriteBuffer(long) returned " + result);
        }
        private void writeBuffer(long mem, IntBuffer data) {
            int result = clEnqueueWriteBuffer(queue, mem, true, 0, data, null, null);
            if (result != CL_SUCCESS) throw new IllegalStateException("clEnqueueWriteBuffer(int) returned " + result);
        }

        private void setMemArg(int index, long value) {
            int result = clSetKernelArg1p(kernel, index, value);
            if (result != CL_SUCCESS) throw new IllegalStateException("clSetKernelArg1p(" + index + ") returned " + result);
        }
        private void setIntArg(int index, int value) {
            int result = clSetKernelArg1i(kernel, index, value);
            if (result != CL_SUCCESS) throw new IllegalStateException("clSetKernelArg1i(" + index + ") returned " + result);
        }

        private static void checkHandle(long handle, int error, String function) {
            if (handle == NULL || error != CL_SUCCESS) {
                throw new IllegalStateException(function + " failed, error=" + error + ", handle=" + handle);
            }
        }

        private static String buildLog(long program, long device) {
            try {
                PointerBuffer sizeRet = BufferUtils.createPointerBuffer(1);
                int sizeResult = clGetProgramBuildInfo(
                        program, device, CL_PROGRAM_BUILD_LOG, (ByteBuffer) null, sizeRet);
                if (sizeResult != CL_SUCCESS) return "(build log query failed: " + sizeResult + ")";
                int size = (int) Math.max(1L, sizeRet.get(0));
                ByteBuffer buffer = memAlloc(size);
                try {
                    int readResult = clGetProgramBuildInfo(
                            program, device, CL_PROGRAM_BUILD_LOG, buffer, null);
                    if (readResult != CL_SUCCESS) return "(build log read failed: " + readResult + ")";
                    return memUTF8(buffer, Math.min(size, buffer.remaining())).replace(String.valueOf((char) 0), "").trim();
                } finally {
                    memFree(buffer);
                }
            } catch (Throwable ignored) {
                return "(build log unavailable)";
            }
        }
    }
}
