package com.example.globalminusone.screenassistant;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Bounded stderr drainer and timeout-guarded line reader for the native OCR daemon.
 */
final class ShizukuOcrProcessSupport {
    private static final int STDERR_RING_LIMIT = 4096;
    private static final int MAX_REPLY_CHARS = 2 * 1024 * 1024;
    private static final long CLEANUP_JOIN_MS = 500L;

    private ShizukuOcrProcessSupport() {
    }

    static final class BoundedTextRing {
        private final Object lock = new Object();
        private final StringBuilder buffer = new StringBuilder();

        void append(String chunk) {
            synchronized (lock) {
                buffer.append(chunk);
                if (buffer.length() > STDERR_RING_LIMIT) {
                    buffer.delete(0, buffer.length() - STDERR_RING_LIMIT);
                }
            }
        }

        void clear() {
            synchronized (lock) {
                buffer.setLength(0);
            }
        }

        String snapshot() {
            synchronized (lock) {
                return buffer.toString().trim();
            }
        }
    }

    static Thread startStderrDrainer(final Process process, final BoundedTextRing stderrRing) {
        Thread drainer = new Thread(() -> {
            byte[] buf = new byte[1024];
            try (InputStream err = process.getErrorStream()) {
                int n;
                while ((n = err.read(buf)) >= 0) {
                    if (n <= 0) continue;
                    String chunk = new String(buf, 0, n, StandardCharsets.UTF_8);
                    stderrRing.append(chunk);
                }
            } catch (IOException ignored) {
            }
        }, "gmo-ocr-stderr");
        drainer.setDaemon(true);
        drainer.start();
        return drainer;
    }

    static String snapshotStderr(BoundedTextRing stderrRing) {
        return stderrRing.snapshot();
    }

    static ExecutorService newIoExecutor(final String threadName) {
        return Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, threadName);
            t.setDaemon(true);
            return t;
        });
    }

    static ExecutorService newReadExecutor() {
        return newIoExecutor("gmo-ocr-read");
    }

    static long remainingMillis(long deadlineNanos, String phase) {
        long rem = TimeUnit.NANOSECONDS.toMillis(deadlineNanos - System.nanoTime());
        if (rem <= 0L) {
            throw new IllegalStateException("Native OCR " + phase + " timed out");
        }
        return rem;
    }

    static long copyBoundedWithTimeout(
            ExecutorService ioExec,
            final InputStream in,
            final File dest,
            final long maxBytes,
            final long deadlineNanos
    ) throws Exception {
        long timeoutMs = remainingMillis(deadlineNanos, "frame copy");
        final CountDownLatch workerDone = new CountDownLatch(1);
        final AtomicReference<FileOutputStream> activeOut = new AtomicReference<>();
        final AtomicBoolean committed = new AtomicBoolean(false);
        Future<Long> future = ioExec.submit(() -> {
            byte[] buf = new byte[65536];
            long total = 0L;
            try {
                try (InputStream src = in; FileOutputStream out = new FileOutputStream(dest)) {
                    activeOut.set(out);
                    int n;
                    while ((n = src.read(buf)) >= 0) {
                        if (Thread.currentThread().isInterrupted()) {
                            throw new IOException("Interrupted during frame copy");
                        }
                        if (n == 0) continue;
                        total += n;
                        if (total > maxBytes) {
                            throw new IllegalStateException("Frame exceeds limit");
                        }
                        out.write(buf, 0, n);
                    }
                    committed.set(true);
                    return total;
                } finally {
                    activeOut.set(null);
                    if (!committed.get() && dest.exists()) {
                        dest.delete();
                    }
                }
            } finally {
                workerDone.countDown();
            }
        });
        try {
            return future.get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException timeout) {
            abortCopyWorkerAndCleanup(future, in, activeOut, workerDone, dest);
            throw new IllegalStateException("Native OCR frame copy timed out after " + timeoutMs + "ms", timeout);
        } catch (InterruptedException interrupted) {
            abortCopyWorkerAndCleanup(future, in, activeOut, workerDone, dest);
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Native OCR frame copy interrupted", interrupted);
        } catch (ExecutionException exec) {
            awaitWorkerDoneQuietly(workerDone);
            if (dest.exists()) dest.delete();
            Throwable cause = exec.getCause();
            if (cause instanceof Error) throw (Error) cause;
            if (cause instanceof Exception) throw (Exception) cause;
            throw new IllegalStateException("Native OCR frame copy failed", cause);
        }
    }

    private static void abortCopyWorkerAndCleanup(
            Future<?> future,
            InputStream in,
            AtomicReference<FileOutputStream> activeOut,
            CountDownLatch workerDone,
            File dest
    ) {
        future.cancel(true);
        closeQuietly(in);
        closeQuietly(activeOut.getAndSet(null));
        awaitWorkerDoneQuietly(workerDone);
        if (dest.exists()) dest.delete();
    }

    private static void awaitWorkerDoneQuietly(CountDownLatch latch) {
        boolean interrupted = Thread.interrupted();
        try {
            latch.await(CLEANUP_JOIN_MS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            interrupted = true;
        } finally {
            if (interrupted) Thread.currentThread().interrupt();
        }
    }

    static void writeLineWithTimeout(
            ExecutorService ioExec,
            final BufferedWriter writer,
            final String line,
            final long deadlineNanos
    ) throws Exception {
        long timeoutMs = remainingMillis(deadlineNanos, "command write");
        Future<Void> future = ioExec.submit(() -> {
            writer.write(line);
            writer.write('\n');
            writer.flush();
            return null;
        });
        try {
            future.get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException timeout) {
            future.cancel(true);
            throw new IllegalStateException("Native OCR command write timed out after " + timeoutMs + "ms", timeout);
        } catch (InterruptedException interrupted) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Native OCR command write interrupted", interrupted);
        } catch (ExecutionException exec) {
            Throwable cause = exec.getCause();
            if (cause instanceof Error) throw (Error) cause;
            if (cause instanceof Exception) throw (Exception) cause;
            throw new IllegalStateException("Native OCR command write failed", cause);
        }
    }

    static String readLineBeforeDeadline(
            ExecutorService executor,
            final BufferedReader reader,
            final long deadlineNanos,
            final String phase
    ) throws Exception {
        long timeoutMs = remainingMillis(deadlineNanos, phase);
        try {
            return readLineWithTimeout(executor, reader, timeoutMs);
        } catch (IllegalStateException err) {
            if (err.getCause() instanceof TimeoutException) {
                throw new IllegalStateException("Native OCR " + phase + " timed out after " + timeoutMs + "ms", err.getCause());
            }
            throw err;
        }
    }

    static String readLineWithTimeout(ExecutorService executor, final BufferedReader reader, long timeoutMs)
            throws Exception {
        Future<String> future = executor.submit(() -> readBoundedLine(reader));
        try {
            return future.get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException timeout) {
            future.cancel(true);
            throw new IllegalStateException("Native OCR timed out after " + timeoutMs + "ms", timeout);
        } catch (InterruptedException interrupted) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Native OCR read interrupted", interrupted);
        } catch (ExecutionException exec) {
            Throwable cause = exec.getCause();
            if (cause instanceof Error) throw (Error) cause;
            if (cause instanceof Exception) throw (Exception) cause;
            throw new IllegalStateException("Native OCR read failed", cause);
        }
    }

    private static String readBoundedLine(BufferedReader reader) throws IOException {
        StringBuilder sb = new StringBuilder(256);
        int ch;
        while ((ch = reader.read()) >= 0) {
            if (ch == '\n') {
                int len = sb.length();
                if (len > 0 && sb.charAt(len - 1) == '\r') sb.setLength(len - 1);
                return sb.toString();
            }
            if (sb.length() >= MAX_REPLY_CHARS) {
                throw new IllegalStateException("Native OCR reply exceeds size limit");
            }
            sb.append((char) ch);
        }
        return sb.length() == 0 ? null : sb.toString();
    }

    static void shutdownDaemon(
            final Process process,
            final BufferedWriter writer,
            final ExecutorService readExec,
            final boolean graceful
    ) {
        if (graceful && writer != null) {
            ExecutorService byeExec = newIoExecutor("gmo-ocr-bye");
            Future<Void> byeFuture = byeExec.submit(() -> {
                writer.write("{\"id\":\"bye\",\"cmd\":\"quit\"}\n");
                writer.flush();
                return null;
            });
            try {
                byeFuture.get(150L, TimeUnit.MILLISECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                byeFuture.cancel(true);
            } catch (Exception ignored) {
                byeFuture.cancel(true);
            } finally {
                byeExec.shutdownNow();
            }
            if (process != null && isProcessAlive(process)) {
                try {
                    process.waitFor(200L, TimeUnit.MILLISECONDS);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                } catch (Exception ignored) {
                }
            }
        }
        if (process != null) {
            try {
                process.destroyForcibly();
                process.waitFor(200L, TimeUnit.MILLISECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            } catch (Exception ignored) {
            }
            closeQuietly(process.getOutputStream());
            closeQuietly(process.getInputStream());
            closeQuietly(process.getErrorStream());
        }
        if (readExec != null) {
            readExec.shutdownNow();
        }
    }

    private static void closeQuietly(java.io.Closeable closeable) {
        if (closeable == null) return;
        try {
            closeable.close();
        } catch (IOException ignored) {
        }
    }

    private static boolean isProcessAlive(Process process) {
        try {
            process.exitValue();
            return false;
        } catch (IllegalThreadStateException alive) {
            return true;
        }
    }
}
