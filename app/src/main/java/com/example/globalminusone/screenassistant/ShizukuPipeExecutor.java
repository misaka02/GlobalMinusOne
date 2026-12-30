package com.example.globalminusone.screenassistant;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Executes short-lived privileged pipe commands with background stderr draining and a bounded
 * wall-clock watchdog so hung subcommands cannot block Binder threads indefinitely.
 */
public final class ShizukuPipeExecutor {
    private ShizukuPipeExecutor() {}

    public static int executePipe(
            String[] command,
            OutputStream out,
            long timeoutMs,
            int maxBytes
    ) throws Exception {
        long safeTimeoutMs = Math.max(1000L, timeoutMs);
        long deadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(safeTimeoutMs);
        Process proc = new ProcessBuilder(command).start();
        final Process runningProc = proc;
        AtomicBoolean timedOut = new AtomicBoolean(false);
        AtomicBoolean overflowed = new AtomicBoolean(false);
        CountDownLatch finishedLatch = new CountDownLatch(1);

        Thread stderrDrainer = new Thread(() -> drainStreamQuietly(runningProc.getErrorStream()), "gmo-shizuku-stderr");
        stderrDrainer.setDaemon(true);
        stderrDrainer.start();

        Thread watchdog = new Thread(() -> {
            try {
                if (!finishedLatch.await(safeTimeoutMs, TimeUnit.MILLISECONDS)) {
                    timedOut.set(true);
                    destroyProcess(runningProc);
                }
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        }, "gmo-shizuku-timeout");
        watchdog.setDaemon(true);
        watchdog.start();

        int exit = -1;
        try {
            byte[] buf = new byte[16384];
            int total = 0;
            try (InputStream in = proc.getInputStream()) {
                int n;
                while ((n = in.read(buf)) >= 0) {
                    if (n == 0) continue;
                    total += n;
                    if (total > maxBytes) {
                        overflowed.set(true);
                        destroyProcess(proc);
                        break;
                    }
                    out.write(buf, 0, n);
                }
            }
            out.flush();
            if (!timedOut.get() && !overflowed.get()) {
                long remainingMs = Math.max(100L, TimeUnit.NANOSECONDS.toMillis(deadlineNanos - System.nanoTime()));
                if (proc.waitFor(remainingMs, TimeUnit.MILLISECONDS)) {
                    exit = proc.exitValue();
                } else {
                    timedOut.set(true);
                    destroyProcess(proc);
                }
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            destroyProcess(proc);
            throw interrupted;
        } finally {
            finishedLatch.countDown();
            destroyProcess(proc);
            try {
                stderrDrainer.join(200L);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        }
        return (timedOut.get() || overflowed.get()) ? -1 : exit;
    }

    private static void drainStreamQuietly(InputStream err) {
        if (err == null) return;
        byte[] discard = new byte[4096];
        try (InputStream s = err) {
            while (s.read(discard) >= 0) {
                // Drain stderr asynchronously to prevent 64 KiB pipe buffer deadlock.
            }
        } catch (IOException ignored) {
        }
    }

    private static void destroyProcess(Process proc) {
        if (proc == null) return;
        try {
            proc.destroy();
            if (proc.isAlive()) {
                proc.destroyForcibly();
                proc.waitFor(200L, TimeUnit.MILLISECONDS);
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (Exception ignored) {
        }
    }
}
