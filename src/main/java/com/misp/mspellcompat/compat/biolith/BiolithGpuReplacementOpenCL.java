package com.misp.mspellcompat.compat.biolith;

import org.lwjgl.BufferUtils;
import org.lwjgl.PointerBuffer;

import java.io.InputStream;
import java.lang.ref.WeakReference;
import java.nio.ByteBuffer;
import java.nio.DoubleBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.LongBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.IdentityHashMap;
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
 * Independent OpenCL execution of Biolith's built-in replacement and sub-biome criteria.
 * Unknown custom criteria, threshold-edge results, timeouts and all OpenCL errors return -1;
 * the calling mixin then lets Biolith's original Java implementation run unchanged.
 */
public final class BiolithGpuReplacementOpenCL {
    public static final int QUERY_STRIDE = 17;
    public static final int OP_TRUE = 0;
    public static final int OP_FALSE = 1;
    public static final int OP_VALUE = 2;
    public static final int OP_DEVIATION = 3;
    public static final int OP_RATIO = 4;
    public static final int OP_ORIGINAL = 5;
    public static final int OP_NEIGHBOR = 6;
    public static final int OP_ALTERNATE = 7;
    public static final int OP_ALL = 8;
    public static final int OP_ANY = 9;
    public static final int OP_NOT = 10;

    private static final int MAX_BATCH = 128;
    private static final int MIN_BATCH = 8;
    private static final int MAX_QUEUE = 1024;
    private static final long BATCH_WINDOW_MICROS = 750;
    // Includes shared-dispatch queue wait, batch coalescing, lazy device-snapshot upload,
    // kernel execution and blocking readback. A 6 ms wall-clock deadline caused false
    // CPU fallbacks under normal worldgen bursts even when the GPU backend was healthy.
    private static final long REQUEST_TIMEOUT_MILLIS = 100;
    private static final int MAX_DEVICE_SNAPSHOTS = 12;
    private static final AtomicBoolean INIT_ATTEMPTED = new AtomicBoolean();
    private static final AtomicBoolean FAILURE_LOGGED = new AtomicBoolean();
    private static final AtomicBoolean READY_LOGGED = new AtomicBoolean();
    private static final AtomicBoolean FALLBACK_LOGGED = new AtomicBoolean();
    private static final AtomicLong GPU_BATCHES = new AtomicLong();
    private static final AtomicLong GPU_QUERIES = new AtomicLong();
    private static final AtomicLong SMALL_BATCH_GPU_BATCHES = new AtomicLong();
    private static final AtomicLong SMALL_BATCH_CPU_FALLBACK_QUERIES = new AtomicLong();
    private static final ConcurrentLinkedQueue<Request> PENDING = new ConcurrentLinkedQueue<>();
    private static final AtomicInteger PENDING_COUNT = new AtomicInteger();
    private static final AtomicBoolean DRAIN_SCHEDULED = new AtomicBoolean();

    private static volatile Backend backend;
    private static volatile boolean permanentlyUnavailable;

    private BiolithGpuReplacementOpenCL() {}

    /** Returns -1 for any query that should use Biolith's original CPU implementation. */
    public static int select(BiolithGpuReplacement.Snapshot snapshot,
                             BiolithRTreeFastSearch.GpuTreeSnapshot tree,
                             long[] query) {
        if (snapshot == null || tree == null || query == null || query.length != QUERY_STRIDE
                || permanentlyUnavailable) return -1;
        if (!BiolithGpuDispatch.shouldAttemptGpu()) return -1;
        Request request = new Request(snapshot, query.clone());
        if (!offerRequest(request)) {
            BiolithGpuDispatch.recordQueueRejection();
            BiolithGpuDispatch.recordQueryFallback();
            return -1;
        }
        scheduleDrain();
        try {
            Integer result = request.result.get(REQUEST_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS);
            if (result == null) BiolithGpuDispatch.recordQueryFallback();
            else BiolithGpuDispatch.recordQuerySuccess();
            return result == null ? -1 : result;
        } catch (InterruptedException interrupted) {
            request.result.cancel(false);
            Thread.currentThread().interrupt();
            BiolithGpuDispatch.recordQueryFallback();
            return -1;
        } catch (TimeoutException timeout) {
            request.result.cancel(false);
            BiolithGpuDispatch.recordTimeout("replacement/sub-biome", backend != null);
            return -1;
        } catch (Exception timeoutOrFailure) {
            request.result.cancel(false);
            BiolithGpuDispatch.recordQueryFallback();
            return -1;
        }
    }

    public static String deviceName() {
        Backend current = backend;
        return current == null ? "OpenCL device (not initialized)" : current.deviceName;
    }

    public static String statusSummary() {
        Backend current = backend;
        if (current == null) return "available=" + !permanentlyUnavailable + ",initialized=false,queued=" + PENDING_COUNT.get()
                + ",smallBatchGpuBatches=" + SMALL_BATCH_GPU_BATCHES.get()
                + ",smallBatchCpuFallbackQueries=" + SMALL_BATCH_CPU_FALLBACK_QUERIES.get();
        return "available=true,device=" + current.deviceName + ",batches=" + GPU_BATCHES.get()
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
            BiolithGpuDispatch.schedule(BiolithGpuReplacementOpenCL::drain, BATCH_WINDOW_MICROS, TimeUnit.MICROSECONDS);
        }
    }

    private static void drain() {
        try {
            List<Request> batch = new ArrayList<>(MAX_BATCH);
            Request item;
            while (batch.size() < MAX_BATCH && (item = PENDING.poll()) != null) {
                PENDING_COUNT.decrementAndGet();
                if (!item.result.isCancelled()) batch.add(item);
            }
            if (batch.isEmpty()) return;

            Map<BiolithGpuReplacement.Snapshot, List<Request>> grouped = new IdentityHashMap<>();
            for (Request request : batch) grouped.computeIfAbsent(request.snapshot, ignored -> new ArrayList<>()).add(request);
            for (Map.Entry<BiolithGpuReplacement.Snapshot, List<Request>> entry : grouped.entrySet()) {
                List<Request> group = entry.getValue();
                group.removeIf(request -> request.result.isCancelled());
                if (group.isEmpty()) continue;
                boolean allowSmallBatches = batch.size() < MIN_BATCH && PENDING_COUNT.get() < MIN_BATCH;
                if (BiolithGpuDispatch.isCoolingDown()) {
                    BiolithGpuDispatch.recordCooldownFallbacks(group.size());
                    for (Request request : group) request.result.complete(-1);
                    continue;
                }
                if (group.size() < MIN_BATCH && !allowSmallBatches) {
                    SMALL_BATCH_CPU_FALLBACK_QUERIES.addAndGet(group.size());
                    for (Request request : group) request.result.complete(-1);
                    continue;
                }
                boolean smallBatch = group.size() < MIN_BATCH;
                try {
                    Backend current = ensureBackend();
                    if (current == null) {
                        for (Request request : group) request.result.complete(-1);
                        continue;
                    }
                    // Backend creation / kernel setup may have outlived some caller deadlines.
                    group.removeIf(request -> request.result.isCancelled());
                    if (group.isEmpty()) continue;
                    int[] results = current.execute(entry.getKey(), group);
                    for (int i = 0; i < group.size(); i++) group.get(i).result.complete(results[i]);
                    GPU_BATCHES.incrementAndGet();
                    GPU_QUERIES.addAndGet(group.size());
                    if (smallBatch) SMALL_BATCH_GPU_BATCHES.incrementAndGet();
                    if (READY_LOGGED.compareAndSet(false, true)) {
                        System.getLogger(BiolithGpuReplacementOpenCL.class.getName()).log(
                                System.Logger.Level.INFO,
                                "[MSpellCompat] Biolith replacement/sub-biome evaluation is executing in OpenCL on "
                                        + current.deviceName + "; unsupported/edge queries still fall back to the original CPU path");
                    }
                } catch (Throwable failure) {
                    permanentlyUnavailable = true;
                    reportFailure(failure);
                    for (Request request : group) request.result.complete(-1);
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
        Backend current = backend;
        if (current != null) return current;
        if (permanentlyUnavailable) return null;
        synchronized (BiolithGpuReplacementOpenCL.class) {
            if (backend != null) return backend;
            if (permanentlyUnavailable || !INIT_ATTEMPTED.compareAndSet(false, true)) return backend;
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
            System.getLogger(BiolithGpuReplacementOpenCL.class.getName()).log(
                    System.Logger.Level.WARNING,
                    "[MSpellCompat] Biolith full GPU replacement backend is unavailable; all affected requests use Biolith's original CPU implementation",
                    failure);
        }
    }

    private record Request(BiolithGpuReplacement.Snapshot snapshot, long[] query, CompletableFuture<Integer> result) {
        private Request(BiolithGpuReplacement.Snapshot snapshot, long[] query) {
            this(snapshot, query, new CompletableFuture<>());
        }
    }

    private static final class Backend {
        private final long context;
        private final long queue;
        private final long program;
        private final long kernel;
        private final long device;
        private final String deviceName;
        private final List<DeviceSnapshot> deviceSnapshots = new ArrayList<>();

        private Backend(long context, long queue, long program, long kernel, long device, String deviceName) {
            this.context = context; this.queue = queue; this.program = program; this.kernel = kernel;
            this.device = device; this.deviceName = deviceName;
        }

        static Backend create() throws Exception {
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
            try (InputStream input = BiolithGpuReplacementOpenCL.class.getResourceAsStream(
                    "/assets/mspellcompat/c2me/biolith_full_selection_opencl.cl")) {
                if (input == null) throw new IllegalStateException("Bundled Biolith full-selection OpenCL kernel is missing");
                source = new String(input.readAllBytes(), StandardCharsets.UTF_8);
            }
            error.put(0, CL_SUCCESS);
            long program = clCreateProgramWithSource(context, source, error);
            checkHandle(program, error.get(0), "clCreateProgramWithSource");
            error.put(0, CL_SUCCESS);
            PointerBuffer selected = BufferUtils.createPointerBuffer(1);
            selected.put(selectedDevice).flip();
            int build = clBuildProgram(program, selected, "-cl-std=CL1.2", null, NULL);
            if (build != CL_SUCCESS) {
                String log = buildLog(program, selectedDevice);
                clReleaseProgram(program); clReleaseCommandQueue(queue); clReleaseContext(context);
                throw new IllegalStateException("Full Biolith OpenCL kernel compile failed " + build + ": " + log);
            }
            error.put(0, CL_SUCCESS);
            long kernel = clCreateKernel(program, "mspell_biolith_full_selection", error);
            if (kernel == NULL || error.get(0) != CL_SUCCESS) {
                clReleaseProgram(program); clReleaseCommandQueue(queue); clReleaseContext(context);
                checkHandle(kernel, error.get(0), "clCreateKernel");
            }
            return new Backend(context, queue, program, kernel, selectedDevice, selectedName);
        }

        int[] execute(BiolithGpuReplacement.Snapshot snapshot, List<Request> requests) {
            if (snapshot.treeBounds.length != snapshot.treeLeafCount * 14 || snapshot.biomeCount <= 0
                    || snapshot.directOffsets.length != snapshot.biomeCount + 1
                    || snapshot.subOffsets.length != snapshot.biomeCount + 1) {
                throw new IllegalArgumentException("Invalid Biolith full-selection snapshot layout");
            }
            DeviceSnapshot deviceSnapshot = deviceSnapshot(snapshot);
            int n = requests.size();
            LongBuffer queryData = memAllocLong(Math.max(1, n * QUERY_STRIDE));
            IntBuffer output = memAllocInt(Math.max(1, n));
            long queryMem = NULL, outputMem = NULL;
            IntBuffer error = BufferUtils.createIntBuffer(1);
            try {
                for (Request request : requests) for (long value : request.query) queryData.put(value);
                queryData.flip();
                queryMem = createBuffer(CL_MEM_READ_ONLY, (long)Math.max(1, n * QUERY_STRIDE) * Long.BYTES, error);
                outputMem = createBuffer(CL_MEM_WRITE_ONLY, (long)Math.max(1, n) * Integer.BYTES, error);
                writeBuffer(queryMem, queryData);

                setMemArg(0, queryMem);
                for (int i = 0; i < deviceSnapshot.buffers.length; i++) setMemArg(i + 1, deviceSnapshot.buffers[i]);
                setIntArg(19, snapshot.biomeCount);
                setIntArg(20, snapshot.targetCount);
                setIntArg(21, snapshot.treeLeafCount);
                setIntArg(22, snapshot.directCount);
                setIntArg(23, snapshot.subRequestCount);
                setIntArg(24, snapshot.opcodeCount);
                setIntArg(25, snapshot.dimensionMode);
                setIntArg(26, n);
                setMemArg(27, outputMem);

                PointerBuffer global = BufferUtils.createPointerBuffer(1);
                global.put((long)n).flip();
                int result = clEnqueueNDRangeKernel(queue, kernel, 1, null, global, null, null, null);
                if (result != CL_SUCCESS) throw new IllegalStateException("clEnqueueNDRangeKernel full-selection returned " + result);
                result = clEnqueueReadBuffer(queue, outputMem, true, 0, output, null, null);
                if (result != CL_SUCCESS) throw new IllegalStateException("clEnqueueReadBuffer full-selection returned " + result);
                // OpenCL writes into the buffer's memory without advancing the NIO position.
                // Keep the original [0, capacity) view readable; flip() here would set limit=0.
                int[] results = new int[n];
                for (int i = 0; i < n; i++) results[i] = output.get();
                return results;
            } finally {
                if (queryMem != NULL) clReleaseMemObject(queryMem);
                if (outputMem != NULL) clReleaseMemObject(outputMem);
                memFree(queryData); memFree(output);
            }
        }

        private DeviceSnapshot deviceSnapshot(BiolithGpuReplacement.Snapshot snapshot) {
            for (int i = deviceSnapshots.size() - 1; i >= 0; i--) {
                DeviceSnapshot current = deviceSnapshots.get(i);
                if (current.source.get() == snapshot) return current;
                if (current.source.get() == null) {
                    current.release(); deviceSnapshots.remove(i);
                }
            }
            DeviceSnapshot created = new DeviceSnapshot(snapshot, new long[] {
                    uploadLong(snapshot.treeBounds), uploadLong(snapshot.noiseLongs), uploadDouble(snapshot.noiseScales),
                    uploadInt(snapshot.directOffsets), uploadInt(snapshot.directDestinations), uploadDouble(snapshot.directEnds),
                    uploadFloat(snapshot.directStarts), uploadFloat(snapshot.directFloatEnds), uploadInt(snapshot.subOffsets),
                    uploadInt(snapshot.subDestinations), uploadInt(snapshot.subProgramStarts), uploadInt(snapshot.subProgramLengths),
                    uploadInt(snapshot.opcodes), uploadInt(snapshot.opArgs), uploadInt(snapshot.opAux),
                    uploadFloat(snapshot.opMins), uploadFloat(snapshot.opMaxes), uploadInt(snapshot.targetMatches)
            });
            deviceSnapshots.add(created);
            while (deviceSnapshots.size() > MAX_DEVICE_SNAPSHOTS) deviceSnapshots.remove(0).release();
            return created;
        }

        private final class DeviceSnapshot {
            final WeakReference<BiolithGpuReplacement.Snapshot> source;
            final long[] buffers;
            DeviceSnapshot(BiolithGpuReplacement.Snapshot source, long[] buffers) {
                this.source = new WeakReference<>(source); this.buffers = buffers;
            }
            void release() { for (long buffer : buffers) if (buffer != NULL) clReleaseMemObject(buffer); }
        }

        private long uploadLong(long[] values) {
            LongBuffer buffer = memAllocLong(Math.max(1, values.length));
            try { if (values.length > 0) buffer.put(values); else buffer.put(0L); buffer.flip();
                return upload(CL_MEM_READ_ONLY, (long)buffer.capacity()*Long.BYTES, buffer); }
            finally { memFree(buffer); }
        }
        private long uploadInt(int[] values) {
            IntBuffer buffer = memAllocInt(Math.max(1, values.length));
            try { if (values.length > 0) buffer.put(values); else buffer.put(0); buffer.flip();
                return upload(CL_MEM_READ_ONLY, (long)buffer.capacity()*Integer.BYTES, buffer); }
            finally { memFree(buffer); }
        }
        private long uploadFloat(float[] values) {
            FloatBuffer buffer = memAllocFloat(Math.max(1, values.length));
            try { if (values.length > 0) buffer.put(values); else buffer.put(0.0f); buffer.flip();
                return upload(CL_MEM_READ_ONLY, (long)buffer.capacity()*Float.BYTES, buffer); }
            finally { memFree(buffer); }
        }
        private long uploadDouble(double[] values) {
            DoubleBuffer buffer = memAllocDouble(Math.max(1, values.length));
            try { if (values.length > 0) buffer.put(values); else buffer.put(0.0); buffer.flip();
                return upload(CL_MEM_READ_ONLY, (long)buffer.capacity()*Double.BYTES, buffer); }
            finally { memFree(buffer); }
        }
        private long upload(long flags, long bytes, LongBuffer data) { long mem=createBuffer(flags,bytes,BufferUtils.createIntBuffer(1)); writeBuffer(mem,data); return mem; }
        private long upload(long flags, long bytes, IntBuffer data) { long mem=createBuffer(flags,bytes,BufferUtils.createIntBuffer(1)); writeBuffer(mem,data); return mem; }
        private long upload(long flags, long bytes, FloatBuffer data) { long mem=createBuffer(flags,bytes,BufferUtils.createIntBuffer(1)); writeBuffer(mem,data); return mem; }
        private long upload(long flags, long bytes, DoubleBuffer data) { long mem=createBuffer(flags,bytes,BufferUtils.createIntBuffer(1)); writeBuffer(mem,data); return mem; }

        private long createBuffer(long flags, long bytes, IntBuffer error) {
            error.put(0, CL_SUCCESS); long mem=clCreateBuffer(context,flags,bytes,error);
            checkHandle(mem,error.get(0),"clCreateBuffer"); return mem;
        }
        private void writeBuffer(long mem, LongBuffer data) {
            int byteCount = Math.multiplyExact(data.remaining(), Long.BYTES);
            ByteBuffer bytes = memByteBuffer(memAddress(data), byteCount);
            int r = clEnqueueWriteBuffer(queue, mem, true, 0, bytes, null, null);
            if (r != CL_SUCCESS) throw new IllegalStateException("write long buffer=" + r);
        }
        private void writeBuffer(long mem, IntBuffer data) { int r=clEnqueueWriteBuffer(queue,mem,true,0,data,null,null); if(r!=CL_SUCCESS) throw new IllegalStateException("write int buffer="+r); }
        private void writeBuffer(long mem, FloatBuffer data) { int r=clEnqueueWriteBuffer(queue,mem,true,0,data,null,null); if(r!=CL_SUCCESS) throw new IllegalStateException("write float buffer="+r); }
        private void writeBuffer(long mem, DoubleBuffer data) { int r=clEnqueueWriteBuffer(queue,mem,true,0,data,null,null); if(r!=CL_SUCCESS) throw new IllegalStateException("write double buffer="+r); }
        private void setMemArg(int index,long value) { int r=clSetKernelArg1p(kernel,index,value); if(r!=CL_SUCCESS) throw new IllegalStateException("clSetKernelArg1p("+index+")="+r); }
        private void setIntArg(int index,int value) { int r=clSetKernelArg1i(kernel,index,value); if(r!=CL_SUCCESS) throw new IllegalStateException("clSetKernelArg1i("+index+")="+r); }

        private static void checkHandle(long handle, int error, String function) {
            if (handle == NULL || error != CL_SUCCESS) throw new IllegalStateException(function+" failed, error="+error+", handle="+handle);
        }
        private static String buildLog(long program, long device) {
            try {
                PointerBuffer sizeRet = BufferUtils.createPointerBuffer(1);
                int code = clGetProgramBuildInfo(
                        program, device, CL_PROGRAM_BUILD_LOG, (ByteBuffer) null, sizeRet);
                if (code != CL_SUCCESS) return "(build log query failed: " + code + ")";
                int size = (int) Math.max(1L, sizeRet.get(0));
                ByteBuffer buffer = memAlloc(size);
                try {
                    int readCode = clGetProgramBuildInfo(
                            program, device, CL_PROGRAM_BUILD_LOG, buffer, null);
                    if (readCode != CL_SUCCESS) return "(build log read failed: " + readCode + ")";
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
