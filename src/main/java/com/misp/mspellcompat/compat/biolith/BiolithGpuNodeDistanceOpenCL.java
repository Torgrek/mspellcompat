package com.misp.mspellcompat.compat.biolith;

import com.misp.mspellcompat.compat.biolith.BiolithGpuDefaultDistanceAdapter.GpuTreeSnapshot;
import org.lwjgl.BufferUtils;
import org.lwjgl.PointerBuffer;

import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.nio.LongBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.lwjgl.opencl.CL10.*;
import static org.lwjgl.system.MemoryUtil.*;

/**
 * OpenCL distance engine for the default Biolith R-tree algorithm.
 *
 * Bounded target rows are admitted and coalesced across concurrent Biolith searches. The caller may
 * wait only for a strict adapter-level deadline; this engine never waits on the server/render thread.
 * The kernel computes only distance scalars; all R-tree traversal and selection remain in Biolith.
 */
public final class BiolithGpuNodeDistanceOpenCL {
    private static final int PARAMETER_COUNT = 7;
    private static final int MAX_NODE_COUNT = 131_072;
    private static final int MAX_SECTION_TARGETS = 64;
    private static final int MAX_QUEUE_SECTION_BATCHES = 32;
    private static final int MAX_DISPATCH_SECTION_BATCHES = 24;
    private static final int MAX_QUERY_ROWS_PER_KERNEL = 1_024;
    private static final long MAX_OUTPUT_VALUES_PER_KERNEL = 2_000_000L;
    private static final long BATCH_WINDOW_MICROS = 50;
    private static final long MAX_REQUEST_AGE_NANOS = TimeUnit.MILLISECONDS.toNanos(100);
    private static final int WORKGROUP_SIZE = 64;

    private static final AtomicBoolean INIT_ATTEMPTED = new AtomicBoolean();
    private static final AtomicBoolean BACKEND_WARMUP_SCHEDULED = new AtomicBoolean();
    private static final AtomicBoolean FAILURE_LOGGED = new AtomicBoolean();
    private static final AtomicBoolean READY_LOGGED = new AtomicBoolean();
    private static final AtomicBoolean SECTION_DRAIN_SCHEDULED = new AtomicBoolean();
    private static final AtomicLong GPU_BATCHES = new AtomicLong();
    private static final AtomicLong GPU_TARGET_POINTS = new AtomicLong();
    private static final AtomicLong GPU_NODE_DISTANCES = new AtomicLong();
    private static final AtomicLong SECTION_STALE_BATCHES = new AtomicLong();
    private static final AtomicLong SECTION_QUEUE_REJECTIONS = new AtomicLong();
    private static final AtomicLong SECTION_WARMUP_FALLBACKS = new AtomicLong();
    private static final AtomicLong SECTION_CPU_FALLBACKS = new AtomicLong();
    private static final AtomicInteger ACTIVE_BOUNDED_WAITERS = new AtomicInteger();
    private static final AtomicInteger MAX_BOUNDED_WAITERS = new AtomicInteger();
    private static final ConcurrentLinkedQueue<SectionBatchRequest> PENDING_SECTION_BATCHES =
            new ConcurrentLinkedQueue<>();
    private static final AtomicInteger PENDING_SECTION_BATCH_COUNT = new AtomicInteger();

    private static volatile Backend backend;
    private static volatile boolean permanentlyUnavailable;

    private BiolithGpuNodeDistanceOpenCL() { }

    /**
     * Queues one target-by-node distance row without waiting for completion. An already-completed
     * null future means this request should remain on the stock CPU path.
     */
    public static CompletableFuture<long[][]> requestDistancesBatch(GpuTreeSnapshot snapshot, long[][] targets) {
        // The adapter already performed the shared circuit admission check. Rechecking here
        // would consume/reject the single half-open probe before it reaches the OpenCL queue.
        if (!validBatch(snapshot, targets) || permanentlyUnavailable) {
            SECTION_CPU_FALLBACKS.incrementAndGet();
            return CompletableFuture.completedFuture(null);
        }

        Backend activeBackend = backend;
        if (activeBackend == null) {
            SECTION_WARMUP_FALLBACKS.incrementAndGet();
            requestBackendWarmup();
            return CompletableFuture.completedFuture(null);
        }

        int queued = PENDING_SECTION_BATCH_COUNT.incrementAndGet();
        if (queued > MAX_QUEUE_SECTION_BATCHES) {
            PENDING_SECTION_BATCH_COUNT.decrementAndGet();
            SECTION_QUEUE_REJECTIONS.incrementAndGet();
            SECTION_CPU_FALLBACKS.incrementAndGet();
            BiolithGpuDispatch.recordQueueRejection();
            return CompletableFuture.completedFuture(null);
        }

        SectionBatchRequest request = new SectionBatchRequest(snapshot, cloneTargets(targets));
        PENDING_SECTION_BATCHES.offer(request);
        scheduleSectionDrain();
        return request.result;
    }

    public static String statusSummary() {
        Backend activeBackend = backend;
        return "available=" + (activeBackend != null && !permanentlyUnavailable)
                + ",initialized=" + (activeBackend != null)
                + (activeBackend == null ? "" : ",device=" + activeBackend.deviceName)
                + ",gpuKernels=" + GPU_BATCHES.get()
                + ",targetPoints=" + GPU_TARGET_POINTS.get()
                + ",nodeDistances=" + GPU_NODE_DISTANCES.get()
                + ",staleBatches=" + SECTION_STALE_BATCHES.get()
                + ",queueRejections=" + SECTION_QUEUE_REJECTIONS.get()
                + ",warmupFallbacks=" + SECTION_WARMUP_FALLBACKS.get()
                + ",cpuFallbacks=" + SECTION_CPU_FALLBACKS.get()
                + ",queuedDistanceBatches=" + PENDING_SECTION_BATCH_COUNT.get()
                + ",boundedWaiters=" + ACTIVE_BOUNDED_WAITERS.get()
                + ",maxBoundedWaiters=" + MAX_BOUNDED_WAITERS.get();
    }

    public static boolean isBackendReady() {
        return backend != null && !permanentlyUnavailable;
    }

    public static void beginBoundedWait() {
        int active = ACTIVE_BOUNDED_WAITERS.incrementAndGet();
        MAX_BOUNDED_WAITERS.accumulateAndGet(active, Math::max);
    }

    public static void endBoundedWait() {
        ACTIVE_BOUNDED_WAITERS.updateAndGet(current -> Math.max(0, current - 1));
    }

    private static boolean validBatch(GpuTreeSnapshot snapshot, long[][] targets) {
        if (snapshot == null || targets == null || targets.length == 0
                || targets.length > MAX_SECTION_TARGETS || snapshot.distanceNodeCount() <= 0
                || snapshot.distanceNodeCount() > MAX_NODE_COUNT
                || snapshot.distanceBounds.length != snapshot.distanceNodeCount() * 14
                || (long) targets.length * snapshot.distanceNodeCount() > MAX_OUTPUT_VALUES_PER_KERNEL) {
            return false;
        }
        for (long[] target : targets) {
            if (target == null || target.length != PARAMETER_COUNT) return false;
        }
        return true;
    }

    private static long[][] cloneTargets(long[][] targets) {
        long[][] copy = new long[targets.length][];
        for (int i = 0; i < targets.length; i++) copy[i] = targets[i].clone();
        return copy;
    }

    private static void requestBackendWarmup() {
        if (permanentlyUnavailable || !BACKEND_WARMUP_SCHEDULED.compareAndSet(false, true)) return;
        BiolithGpuDispatch.schedule(() -> {
            try {
                ensureBackend();
            } catch (Throwable failure) {
                permanentlyUnavailable = true;
                reportFailure(failure);
            } finally {
                BACKEND_WARMUP_SCHEDULED.set(false);
            }
        }, 0, TimeUnit.MILLISECONDS);
    }

    private static void scheduleSectionDrain() {
        if (SECTION_DRAIN_SCHEDULED.compareAndSet(false, true)) {
            BiolithGpuDispatch.schedule(BiolithGpuNodeDistanceOpenCL::drainSectionBatches,
                    BATCH_WINDOW_MICROS, TimeUnit.MICROSECONDS);
        }
    }

    private static void drainSectionBatches() {
        List<SectionBatchRequest> drained = new ArrayList<>(MAX_DISPATCH_SECTION_BATCHES);
        try {
            SectionBatchRequest request;
            while (drained.size() < MAX_DISPATCH_SECTION_BATCHES
                    && (request = PENDING_SECTION_BATCHES.poll()) != null) {
                PENDING_SECTION_BATCH_COUNT.decrementAndGet();
                if (request.result.isDone()) continue;
                if (System.nanoTime() - request.createdNanos > MAX_REQUEST_AGE_NANOS) {
                    SECTION_STALE_BATCHES.incrementAndGet();
                    completeRequest(request, null);
                    continue;
                }
                drained.add(request);
            }
            if (drained.isEmpty()) return;

            Map<GpuTreeSnapshot, List<SectionBatchRequest>> grouped = new IdentityHashMap<>();
            for (SectionBatchRequest batch : drained) {
                grouped.computeIfAbsent(batch.snapshot, ignored -> new ArrayList<>()).add(batch);
            }

            for (Map.Entry<GpuTreeSnapshot, List<SectionBatchRequest>> entry : grouped.entrySet()) {
                GpuTreeSnapshot snapshot = entry.getKey();
                List<SectionBatchRequest> sectionBatches = entry.getValue();
                sectionBatches.removeIf(batch -> {
                    if (!batch.result.isDone()) return false;
                    return true;
                });
                if (sectionBatches.isEmpty()) continue;
                if (BiolithGpuDispatch.isCoolingDown()) {
                    BiolithGpuDispatch.recordCooldownFallbacks(sectionBatches.size());
                    completeFallback(sectionBatches);
                    continue;
                }
                try {
                    Backend activeBackend = ensureBackend();
                    if (activeBackend == null) {
                        completeFallback(sectionBatches);
                        continue;
                    }
                    executeSectionGroup(activeBackend, snapshot, sectionBatches);
                } catch (Throwable failure) {
                    reportFailure(failure);
                    completeFallback(sectionBatches);
                }
            }
        } catch (Throwable failure) {
            reportFailure(failure);
            completeFallback(drained);
        } finally {
            SECTION_DRAIN_SCHEDULED.set(false);
            if (!PENDING_SECTION_BATCHES.isEmpty()) scheduleSectionDrain();
        }
    }

    private static void executeSectionGroup(Backend activeBackend, GpuTreeSnapshot snapshot,
                                            List<SectionBatchRequest> sectionBatches) {
        int nodeCount = snapshot.distanceNodeCount();
        int maxTargetRows = (int) Math.max(1L,
                Math.min(MAX_QUERY_ROWS_PER_KERNEL, MAX_OUTPUT_VALUES_PER_KERNEL / nodeCount));
        List<SectionBatchRequest> pendingSections = new ArrayList<>();
        List<long[]> pendingTargets = new ArrayList<>();

        for (SectionBatchRequest section : sectionBatches) {
            if (section.result.isDone()) continue;
            if (System.nanoTime() - section.createdNanos > MAX_REQUEST_AGE_NANOS) {
                SECTION_STALE_BATCHES.incrementAndGet();
                completeRequest(section, null);
                continue;
            }
            if (section.targets.length > maxTargetRows) {
                completeRequest(section, null);
                continue;
            }
            if (pendingTargets.size() + section.targets.length > maxTargetRows) {
                executeSectionSlice(activeBackend, snapshot, pendingSections, pendingTargets);
                pendingSections.clear();
                pendingTargets.clear();
            }
            pendingSections.add(section);
            pendingTargets.addAll(Arrays.asList(section.targets));
        }
        if (!pendingSections.isEmpty()) {
            executeSectionSlice(activeBackend, snapshot, pendingSections, pendingTargets);
        }
    }

    private static void executeSectionSlice(Backend activeBackend, GpuTreeSnapshot snapshot,
                                            List<SectionBatchRequest> sections, List<long[]> ignoredTargets) {
        if (sections.isEmpty()) return;
        List<SectionBatchRequest> activeSections = new ArrayList<>(sections.size());
        List<long[]> activeTargets = new ArrayList<>(ignoredTargets.size());
        for (SectionBatchRequest section : sections) {
            if (section.result.isDone()) continue;
            if (System.nanoTime() - section.createdNanos > MAX_REQUEST_AGE_NANOS) {
                SECTION_STALE_BATCHES.incrementAndGet();
                completeRequest(section, null);
                continue;
            }
            activeSections.add(section);
            activeTargets.addAll(Arrays.asList(section.targets));
        }
        if (activeSections.isEmpty() || activeTargets.isEmpty()) return;
        if (BiolithGpuDispatch.isCoolingDown()) {
            BiolithGpuDispatch.recordCooldownFallbacks(activeSections.size());
            completeFallback(activeSections);
            return;
        }
        long[][] matrix = activeBackend.executeTargets(snapshot, activeTargets);
        int offset = 0;
        for (SectionBatchRequest section : activeSections) {
            int end = offset + section.targets.length;
            if (end > matrix.length) {
                completeRequest(section, null);
            } else {
                completeRequest(section, Arrays.copyOfRange(matrix, offset, end));
            }
            offset = end;
        }
        GPU_BATCHES.incrementAndGet();
        GPU_TARGET_POINTS.addAndGet(activeTargets.size());
        GPU_NODE_DISTANCES.addAndGet((long) activeTargets.size() * snapshot.distanceNodeCount());
        if (READY_LOGGED.compareAndSet(false, true)) {
            System.getLogger(BiolithGpuNodeDistanceOpenCL.class.getName()).log(
                    System.Logger.Level.INFO,
                    "[MSpellCompat] Biolith default Node.distance matrix is executing on GPU "
                            + activeBackend.deviceName + "; each search has an 8 ms bounded wait, then falls back to stock CPU distance; original Biolith R-tree traversal and selection remain active");
        }
    }

    private static void completeFallback(List<SectionBatchRequest> requests) {
        for (SectionBatchRequest request : requests) completeRequest(request, null);
    }

    private static void completeRequest(SectionBatchRequest request, long[][] value) {
        request.result.complete(value);
    }

    private static Backend ensureBackend() throws Exception {
        Backend current = backend;
        if (current != null) return current;
        if (permanentlyUnavailable) return null;
        synchronized (BiolithGpuNodeDistanceOpenCL.class) {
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
            System.getLogger(BiolithGpuNodeDistanceOpenCL.class.getName()).log(
                    System.Logger.Level.WARNING,
                    "[MSpellCompat] Biolith default Node.distance GPU adapter unavailable; original Biolith logic remains active",
                    failure);
        }
    }

    private static final class SectionBatchRequest {
        private final GpuTreeSnapshot snapshot;
        private final long[][] targets;
        private final CompletableFuture<long[][]> result = new CompletableFuture<>();
        private final long createdNanos = System.nanoTime();

        private SectionBatchRequest(GpuTreeSnapshot snapshot, long[][] targets) {
            this.snapshot = snapshot;
            this.targets = targets;
        }
    }

    private static final class Backend {
        private static final int MAX_DEVICE_TREE_SNAPSHOTS = 12;
        private final long context;
        private final long queue;
        private final long program;
        private final long kernel;
        private final long device;
        private final String deviceName;
        private final LinkedHashMap<GpuTreeSnapshot, DeviceBounds> deviceSnapshots =
                new LinkedHashMap<>(16, 0.75f, true);

        private Backend(long context, long queue, long program, long kernel, long device, String deviceName) {
            this.context = context;
            this.queue = queue;
            this.program = program;
            this.kernel = kernel;
            this.device = device;
            this.deviceName = deviceName;
        }

        static Backend create() throws Exception {
            BiolithOpenCLRuntime.ensureInitialized();
            BiolithOpenCLRuntime.GpuDevice selected = BiolithOpenCLRuntime.selectPreferredGpuDevice();
            IntBuffer error = BufferUtils.createIntBuffer(1);
            PointerBuffer properties = BufferUtils.createPointerBuffer(3);
            properties.put(CL_CONTEXT_PLATFORM).put(selected.platform()).put(NULL).flip();
            PointerBuffer devices = BufferUtils.createPointerBuffer(1);
            devices.put(selected.device()).flip();
            long context = clCreateContext(properties, devices, null, NULL, error);
            checkHandle(context, error.get(0), "clCreateContext");
            error.put(0, CL_SUCCESS);
            long queue = clCreateCommandQueue(context, selected.device(), 0, error);
            if (queue == NULL || error.get(0) != CL_SUCCESS) {
                clReleaseContext(context);
                checkHandle(queue, error.get(0), "clCreateCommandQueue");
            }

            String source;
            try (InputStream input = BiolithGpuNodeDistanceOpenCL.class.getResourceAsStream(
                    "/assets/mspellcompat/c2me/biolith_node_distances_opencl.cl")) {
                if (input == null) throw new IllegalStateException("Bundled Biolith node-distance kernel is missing");
                source = new String(input.readAllBytes(), StandardCharsets.UTF_8);
            }
            error.put(0, CL_SUCCESS);
            long program = clCreateProgramWithSource(context, source, error);
            if (program == NULL || error.get(0) != CL_SUCCESS) {
                clReleaseCommandQueue(queue);
                clReleaseContext(context);
                checkHandle(program, error.get(0), "clCreateProgramWithSource");
            }
            error.put(0, CL_SUCCESS);
            PointerBuffer deviceList = BufferUtils.createPointerBuffer(1);
            deviceList.put(selected.device()).flip();
            int build = clBuildProgram(program, deviceList, "", null, NULL);
            if (build != CL_SUCCESS) {
                String log = buildLog(program, selected.device());
                clReleaseProgram(program);
                clReleaseCommandQueue(queue);
                clReleaseContext(context);
                throw new IllegalStateException("OpenCL Biolith node-distance kernel compilation failed with "
                        + build + ": " + log);
            }
            error.put(0, CL_SUCCESS);
            long kernel = clCreateKernel(program, "mspell_biolith_node_distances", error);
            if (kernel == NULL || error.get(0) != CL_SUCCESS) {
                clReleaseProgram(program);
                clReleaseCommandQueue(queue);
                clReleaseContext(context);
                checkHandle(kernel, error.get(0), "clCreateKernel");
            }
            return new Backend(context, queue, program, kernel, selected.device(), selected.name());
        }

        long[][] executeTargets(GpuTreeSnapshot snapshot, List<long[]> queries) {
            int queryCount = queries.size();
            int nodeCount = snapshot.distanceNodeCount();
            long valueCountLong = (long) queryCount * nodeCount;
            if (queryCount <= 0 || nodeCount <= 0 || valueCountLong > MAX_OUTPUT_VALUES_PER_KERNEL
                    || snapshot.distanceBounds.length != nodeCount * 14) {
                throw new IllegalArgumentException("Invalid Biolith GPU node-distance batch");
            }
            int valueCount = Math.toIntExact(valueCountLong);
            LongBuffer targets = memAllocLong(Math.multiplyExact(queryCount, 7));
            LongBuffer output = memAllocLong(valueCount);
            long targetsMem = NULL;
            long outputMem = NULL;
            IntBuffer error = BufferUtils.createIntBuffer(1);
            try {
                for (long[] target : queries) {
                    if (target == null || target.length != 7) {
                        throw new IllegalArgumentException("Invalid climate target in Biolith distance batch");
                    }
                    for (long value : target) targets.put(value);
                }
                targets.flip();
                DeviceBounds deviceBounds = deviceBounds(snapshot);
                targetsMem = createBuffer(CL_MEM_READ_ONLY, (long) targets.remaining() * Long.BYTES, error);
                outputMem = createBuffer(CL_MEM_WRITE_ONLY, (long) valueCount * Long.BYTES, error);
                writeLongBuffer(targetsMem, targets);

                setMemArg(0, targetsMem);
                setMemArg(1, deviceBounds.memory);
                setIntArg(2, nodeCount);
                setIntArg(3, queryCount);
                setMemArg(4, outputMem);

                long globalSize = ((long) valueCount + WORKGROUP_SIZE - 1L) / WORKGROUP_SIZE * WORKGROUP_SIZE;
                PointerBuffer global = BufferUtils.createPointerBuffer(1);
                PointerBuffer local = BufferUtils.createPointerBuffer(1);
                global.put(globalSize).flip();
                local.put((long) WORKGROUP_SIZE).flip();
                int result = clEnqueueNDRangeKernel(queue, kernel, 1, null, global, local, null, null);
                if (result != CL_SUCCESS) throw new IllegalStateException("clEnqueueNDRangeKernel returned " + result);

                ByteBuffer outputBytes = memByteBuffer(memAddress(output), Math.multiplyExact(valueCount, Long.BYTES));
                result = clEnqueueReadBuffer(queue, outputMem, true, 0, outputBytes, null, null);
                if (result != CL_SUCCESS) throw new IllegalStateException("clEnqueueReadBuffer returned " + result);

                long[][] results = new long[queryCount][nodeCount];
                for (int query = 0; query < queryCount; query++) {
                    output.position(query * nodeCount);
                    output.get(results[query]);
                }
                return results;
            } finally {
                if (targetsMem != NULL) clReleaseMemObject(targetsMem);
                if (outputMem != NULL) clReleaseMemObject(outputMem);
                memFree(targets);
                memFree(output);
            }
        }

        private DeviceBounds deviceBounds(GpuTreeSnapshot snapshot) {
            DeviceBounds cached = deviceSnapshots.get(snapshot);
            if (cached != null) return cached;
            LongBuffer bounds = memAllocLong(snapshot.distanceBounds.length);
            long memory = NULL;
            IntBuffer error = BufferUtils.createIntBuffer(1);
            try {
                bounds.put(snapshot.distanceBounds).flip();
                memory = createBuffer(CL_MEM_READ_ONLY, (long) bounds.remaining() * Long.BYTES, error);
                writeLongBuffer(memory, bounds);
                DeviceBounds created = new DeviceBounds(memory);
                memory = NULL;
                deviceSnapshots.put(snapshot, created);
                while (deviceSnapshots.size() > MAX_DEVICE_TREE_SNAPSHOTS) {
                    Iterator<Map.Entry<GpuTreeSnapshot, DeviceBounds>> iterator = deviceSnapshots.entrySet().iterator();
                    Map.Entry<GpuTreeSnapshot, DeviceBounds> oldest = iterator.next();
                    iterator.remove();
                    oldest.getValue().release();
                }
                return created;
            } finally {
                if (memory != NULL) clReleaseMemObject(memory);
                memFree(bounds);
            }
        }

        private final class DeviceBounds {
            final long memory;
            DeviceBounds(long memory) { this.memory = memory; }
            void release() { if (memory != NULL) clReleaseMemObject(memory); }
        }

        private long createBuffer(long flags, long bytes, IntBuffer error) {
            if (bytes <= 0) throw new IllegalArgumentException("OpenCL buffer size must be positive");
            error.put(0, CL_SUCCESS);
            long result = clCreateBuffer(context, flags, bytes, error);
            checkHandle(result, error.get(0), "clCreateBuffer");
            return result;
        }

        private void writeLongBuffer(long memory, LongBuffer data) {
            int byteCount = Math.multiplyExact(data.remaining(), Long.BYTES);
            ByteBuffer bytes = memByteBuffer(memAddress(data), byteCount);
            int result = clEnqueueWriteBuffer(queue, memory, true, 0, bytes, null, null);
            if (result != CL_SUCCESS) throw new IllegalStateException("clEnqueueWriteBuffer returned " + result);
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
                int result = clGetProgramBuildInfo(program, device, CL_PROGRAM_BUILD_LOG, (ByteBuffer) null, sizeRet);
                if (result != CL_SUCCESS) return "(build log query failed: " + result + ")";
                int size = (int) Math.max(1L, sizeRet.get(0));
                ByteBuffer buffer = memAlloc(size);
                try {
                    result = clGetProgramBuildInfo(program, device, CL_PROGRAM_BUILD_LOG, buffer, null);
                    if (result != CL_SUCCESS) return "(build log read failed: " + result + ")";
                    return memUTF8(buffer, Math.min(size, buffer.remaining()))
                            .replace(String.valueOf((char) 0), "").trim();
                } finally {
                    memFree(buffer);
                }
            } catch (Throwable ignored) {
                return "(build log unavailable)";
            }
        }
    }
}
