package com.example.globalminusone.browser;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/** Resource releases follow Binder transfers on one owner queue. Only finish() shuts it down. */
public final class EmbeddedSerialCleanup {
    private static final ScheduledExecutorService TIMEOUT_SCHEDULER =
            Executors.newSingleThreadScheduledExecutor(action -> {
                Thread thread = new Thread(action, "GmoBoundedReleaseTimer");
                thread.setDaemon(true);
                return thread;
            });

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

    /**
     * Releases on worker if responsive, otherwise runs fallback once after timeoutMs so blocked
     * Binder calls cannot wedge cleanup. Uses a shared single daemon timer without spin-polling.
     */
    public static void releaseBounded(ExecutorService worker, Runnable release, long timeoutMs) {
        final AtomicBoolean done = new AtomicBoolean(false);
        final AtomicReference<ScheduledFuture<?>> fallbackTask = new AtomicReference<>();
        Runnable once = () -> {
            if (done.compareAndSet(false, true)) {
                ScheduledFuture<?> pending = fallbackTask.getAndSet(null);
                if (pending != null) pending.cancel(false);
                release.run();
            }
        };
        if (worker == null || worker.isShutdown() || timeoutMs <= 0L) { once.run(); return; }
        fallbackTask.set(TIMEOUT_SCHEDULER.schedule(once, timeoutMs, TimeUnit.MILLISECONDS));
        try {
            worker.execute(once);
        } catch (RejectedExecutionException ended) {
            once.run();
        }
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
            } catch (RuntimeException closeErr) {
                logWarning("Embedded close action failed", closeErr);
            } finally {
                if (finalizeAction != null) {
                    try { finalizeAction.run(); }
                    catch (RuntimeException finalizeErr) {
                        logWarning("Embedded finalize action failed", finalizeErr);
                    }
                }
            }
        }, "GmoEmbeddedClose");
        closer.setDaemon(true);
        closer.start();
    }

    private static void logWarning(String message, RuntimeException error) {
        try {
            android.util.Log.w("GmoSerialCleanup", message + ": " + error.getMessage(), error);
        } catch (RuntimeException ignoredStub) {
            // Pure-JVM unit tests run against unmocked android.jar stubs.
        }
    }
}
