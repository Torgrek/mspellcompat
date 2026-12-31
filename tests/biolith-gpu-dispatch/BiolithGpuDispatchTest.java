package com.misp.mspellcompat.compat.biolith;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** Standalone regression test for the shared Biolith dispatcher and timeout circuit. */
public final class BiolithGpuDispatchTest {
    private BiolithGpuDispatchTest() {}

    public static void main(String[] args) throws Exception {
        if (!BiolithGpuDispatch.shouldAttemptGpu()) {
            throw new AssertionError("GPU dispatch must start enabled");
        }

        for (int i = 0; i < 8; i++) {
            BiolithGpuDispatch.recordTimeout("test", true);
        }
        if (BiolithGpuDispatch.shouldAttemptGpu()) {
            throw new AssertionError("Repeated timeouts must open the CPU-fallback circuit");
        }

        // Expire the cooldown deterministically. Only one caller must be admitted as a probe.
        var suspendedField = BiolithGpuDispatch.class.getDeclaredField("suspendedUntilNanos");
        suspendedField.setAccessible(true);
        suspendedField.setLong(null, System.nanoTime() - 1L);
        if (!BiolithGpuDispatch.shouldAttemptGpu()) {
            throw new AssertionError("One half-open probe should be admitted after cooldown");
        }
        if (BiolithGpuDispatch.shouldAttemptGpu()) {
            throw new AssertionError("Half-open cooldown must not release a worker herd");
        }
        BiolithGpuDispatch.recordQuerySuccess();
        if (!BiolithGpuDispatch.shouldAttemptGpu()) {
            throw new AssertionError("A successful half-open probe must close the circuit");
        }

        AtomicInteger active = new AtomicInteger();
        AtomicInteger maxActive = new AtomicInteger();
        CountDownLatch finished = new CountDownLatch(2);
        Runnable task = () -> {
            int current = active.incrementAndGet();
            maxActive.accumulateAndGet(current, Math::max);
            try {
                Thread.sleep(25L);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new AssertionError("Dispatcher test task was interrupted", interrupted);
            } finally {
                active.decrementAndGet();
                finished.countDown();
            }
        };

        BiolithGpuDispatch.schedule(task, 0, TimeUnit.MILLISECONDS);
        BiolithGpuDispatch.schedule(task, 0, TimeUnit.MILLISECONDS);
        if (!finished.await(2, TimeUnit.SECONDS)) {
            throw new AssertionError("Shared dispatcher did not execute both tasks");
        }
        if (maxActive.get() != 1) {
            throw new AssertionError("OpenCL dispatch tasks overlapped; max active=" + maxActive.get());
        }
        if (!BiolithGpuDispatch.statusSummary().contains("circuitTrips=1")) {
            throw new AssertionError("Dispatch summary must report the circuit trip: "
                    + BiolithGpuDispatch.statusSummary());
        }

        System.out.println("Biolith shared dispatcher serialization and CPU-fallback circuit: passed");
    }
}
