package com.example.globalminusone.screenassistant;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Bounded stderr drainer and timeout-guarded line reader for the native OCR daemon.
 */
final class ShizukuOcrProcessSupport {
    private static final int STDERR_RING_LIMIT = 4096;

    private ShizukuOcrProcessSupport() {
    }

    static Thread startStderrDrainer(final Process process, final StringBuilder stderrRing) {
        Thread drainer = new Thread(() -> {
            byte[] buf = new byte[1024];
            try (InputStream err = process.getErrorStream()) {
                int n;
                while ((n = err.read(buf)) >= 0) {
                    if (n <= 0) continue;
                    String chunk = new String(buf, 0, n, StandardCharsets.UTF_8);
                    synchronized (stderrRing) {
                        stderrRing.append(chunk);
                        if (stderrRing.length() > STDERR_RING_LIMIT) {
                            stderrRing.delete(0, stderrRing.length() - STDERR_RING_LIMIT);
                        }
                    }
                }
            } catch (IOException ignored) {
            }
        }, "gmo-ocr-stderr");
        drainer.setDaemon(true);
        drainer.start();
        return drainer;
    }

    static String snapshotStderr(StringBuilder stderrRing) {
        synchronized (stderrRing) {
            return stderrRing.toString().trim();
        }
    }

    static ExecutorService newReadExecutor() {
        return Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "gmo-ocr-read");
            t.setDaemon(true);
            return t;
        });
    }

    private static final int MAX_REPLY_CHARS = 2 * 1024 * 1024;

    static String readLineWithTimeout(ExecutorService executor, final BufferedReader reader, long timeoutMs)
            throws Exception {
        Future<String> future = executor.submit(() -> readBoundedLine(reader));
        try {
            return future.get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException timeout) {
            future.cancel(true);
            throw new IllegalStateException("Native OCR timed out after " + timeoutMs + "ms", timeout);
        } catch (ExecutionException exec) {
            Throwable cause = exec.getCause();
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
}
