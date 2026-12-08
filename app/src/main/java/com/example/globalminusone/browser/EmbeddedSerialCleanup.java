package com.example.globalminusone.browser;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** Resource releases follow Binder transfers on one owner queue. Only finish() shuts it down. */
public final class EmbeddedSerialCleanup {
    private EmbeddedSerialCleanup() { }
    public static void release(ExecutorService worker, Runnable release) {
        if (worker == null) { release.run(); return; }
        try { worker.execute(release); }
        catch (RejectedExecutionException ended) {
            // finish's terminal item already passed all transfers. Late TextureView
            // destruction still owns a release, even after the queue has terminated.
            if (!worker.isShutdown()) throw ended;
            release.run();
        }
    }
    public static void finish(ExecutorService worker) {
        if (worker != null) worker.execute(worker::shutdown);
    }

    /** Releases on worker if responsive, otherwise runs fallback once after timeoutMs so blocked Binder calls cannot wedge cleanup. */
    public static void releaseBounded(ExecutorService worker, Runnable release, long timeoutMs) {
        final AtomicBoolean done = new AtomicBoolean(false);
        Runnable once = () -> { if (done.compareAndSet(false, true)) release.run(); };
        if (worker == null || worker.isShutdown()) { once.run(); return; }
        try { worker.execute(once); } catch (RejectedExecutionException ended) { once.run(); return; }
        if (timeoutMs <= 0L) return;
        Thread guard = new Thread(() -> {
            long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
            while (!done.get()) {
                long remMs = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime());
                if (remMs <= 0L) break;
                try { Thread.sleep(Math.min(remMs, 40L)); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); break; }
            }
            once.run();
        }, "GmoBoundedRelease");
        guard.setDaemon(true);
        guard.start();
    }

    /** Shuts down worker, waits up to drainTimeoutMs (forcing shutdownNow on wedge), runs closeAction and always runs finalizeAction. */
    public static void closeAndFinish(
            ExecutorService worker, Runnable closeAction, Runnable finalizeAction, long drainTimeoutMs) {
        Thread closer = new Thread(() -> {
            try {
                if (worker != null) {
                    worker.shutdown();
                    boolean drained = false;
                    try { drained = worker.awaitTermination(Math.max(0L, drainTimeoutMs), TimeUnit.MILLISECONDS); }
                    catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
                    if (!drained) worker.shutdownNow();
                }
                if (closeAction != null) closeAction.run();
            } finally {
                if (finalizeAction != null) finalizeAction.run();
            }
        }, "GmoEmbeddedClose");
        closer.setDaemon(true);
        closer.start();
    }
}
