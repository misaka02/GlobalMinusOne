package com.example.globalminusone.system;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.os.IBinder;
import android.os.Parcel;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.Test;

public class ShizukuServiceConcurrencyAndTruncationTest {

    private static java.lang.Process streamingProcess(
        final byte[] payload,
        final int exitCode,
        final AtomicBoolean destroyedForcibly
    ) {
        final ByteArrayInputStream input = new ByteArrayInputStream(payload);
        final CountDownLatch exited = new CountDownLatch(1);
        return new java.lang.Process() {
            @Override public OutputStream getOutputStream() { return new ByteArrayOutputStream(); }
            @Override public InputStream getInputStream() {
                return new InputStream() {
                    @Override public int read() {
                        if (destroyedForcibly.get()) return -1;
                        int v = input.read();
                        if (v == -1) exited.countDown();
                        return v;
                    }
                    @Override public int read(byte[] b, int off, int len) {
                        if (destroyedForcibly.get()) return -1;
                        int n = input.read(b, off, Math.min(len, 4096));
                        if (n == -1) exited.countDown();
                        return n;
                    }
                };
            }
            @Override public InputStream getErrorStream() { return new ByteArrayInputStream(new byte[0]); }
            @Override public int waitFor() throws InterruptedException {
                exited.await(5, TimeUnit.SECONDS);
                return destroyedForcibly.get() ? 137 : exitCode;
            }
            @Override public boolean waitFor(long timeout, TimeUnit unit) throws InterruptedException {
                return exited.await(timeout, unit);
            }
            @Override public int exitValue() {
                if (exited.getCount() > 0 && !destroyedForcibly.get()) {
                    throw new IllegalThreadStateException("still running");
                }
                return destroyedForcibly.get() ? 137 : exitCode;
            }
            @Override public void destroy() {
                exited.countDown();
            }
            @Override public java.lang.Process destroyForcibly() {
                destroyedForcibly.set(true);
                exited.countDown();
                return this;
            }
        };
    }

    private static java.lang.Process blockingProcess(final CountDownLatch started, final CountDownLatch release) {
        return new java.lang.Process() {
            private final AtomicBoolean done = new AtomicBoolean(false);
            @Override public OutputStream getOutputStream() { return new ByteArrayOutputStream(); }
            @Override public InputStream getInputStream() {
                return new InputStream() {
                    private int blockOnce() {
                        started.countDown();
                        try { release.await(5, TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
                        done.set(true);
                        return -1;
                    }
                    @Override public int read() { return blockOnce(); }
                    @Override public int read(byte[] b, int off, int len) { return blockOnce(); }
                };
            }
            @Override public InputStream getErrorStream() { return new ByteArrayInputStream(new byte[0]); }
            @Override public int waitFor() throws InterruptedException {
                release.await(5, TimeUnit.SECONDS);
                done.set(true);
                return 0;
            }
            @Override public boolean waitFor(long timeout, TimeUnit unit) throws InterruptedException {
                boolean ok = release.await(timeout, unit);
                if (ok) done.set(true);
                return ok;
            }
            @Override public int exitValue() {
                if (!done.get()) throw new IllegalThreadStateException("still running");
                return 0;
            }
            @Override public void destroy() {
                done.set(true);
                release.countDown();
            }
            @Override public java.lang.Process destroyForcibly() {
                destroy();
                return this;
            }
        };
    }

    @Test
    public void radioServiceTruncatesOversizedBluetoothDumpSafelyAndPreservesHeader() throws Exception {
        StringBuilder dump = new StringBuilder("Bluetooth Status\n  enabled: true\n  state: ON\n");
        while (dump.length() < 180 * 1024) {
            dump.append("  bond_log_entry_line_0123456789abcdef\n");
        }
        AtomicBoolean forciblyDestroyed = new AtomicBoolean(false);
        java.lang.Process proc = streamingProcess(
            dump.toString().getBytes(StandardCharsets.UTF_8), 0, forciblyDestroyed
        );
        ShizukuRadioService.RadioRunResult result = ShizukuRadioService.executeRadioProcess(
            proc, 5, 5, ShizukuRadioService.MAX_OUTPUT_BYTES, true, System::nanoTime
        );
        assertTrue("Oversized dumpsys must be truncated rather than throwing", result.truncated);
        assertEquals("Truncated read-only status query must return exitCode 0 for parser", 0, result.exitCode);
        assertTrue(result.output.contains("state: ON"));
        assertTrue(result.output.contains("（输出已截断）"));
        assertTrue("Process must be forcibly destroyed on cleanup", forciblyDestroyed.get());
    }

    @Test
    public void radioServiceAndShellServiceDoNotBlockShutdownOrConcurrentTransact() throws Exception {
        CountDownLatch radioStarted = new CountDownLatch(1);
        CountDownLatch radioRelease = new CountDownLatch(1);
        AtomicInteger radioExitCalls = new AtomicInteger(0);
        AtomicInteger radioProcessSeq = new AtomicInteger(0);
        AtomicInteger radioResultsWritten = new AtomicInteger(0);
        AtomicBoolean radioError = new AtomicBoolean(false);
        ShizukuRadioService radioService = new ShizukuRadioService(
            1000,
            () -> 1000,
            () -> 1000,
            radioExitCalls::incrementAndGet,
            (cmd, timeoutSec, useTimeout) -> radioProcessSeq.getAndIncrement() == 0
                ? blockingProcess(radioStarted, radioRelease)
                : streamingProcess("state: ON\n".getBytes(StandardCharsets.UTF_8), 0, new AtomicBoolean(false)),
            new ShizukuRadioService.RadioParcelCodec() {
                @Override public int readAction(Parcel data) { return 5; }
                @Override public void writeResult(Parcel reply, ShizukuRadioService.RadioRunResult result) {
                    radioResultsWritten.incrementAndGet();
                }
                @Override public void writeError(Parcel reply, Exception error) {
                    radioError.set(true);
                }
            }
        );

        AtomicBoolean slowRadioTransactFailed = new AtomicBoolean(false);
        Thread slowRadio = new Thread(() -> {
            try {
                assertTrue(radioService.onTransact(IBinder.FIRST_CALL_TRANSACTION, null, null, 0));
            } catch (Throwable ignored) {
                slowRadioTransactFailed.set(true);
            }
        });
        slowRadio.start();
        assertTrue(radioStarted.await(2, TimeUnit.SECONDS));

        AtomicBoolean radioShutdownReturned = new AtomicBoolean(false);
        Thread shutdownRadio = new Thread(() -> {
            try {
                assertTrue(radioService.onTransact(ShizukuShellService.SHUTDOWN_TRANSACTION_CODE, null, null, 0));
                radioShutdownReturned.set(true);
            } catch (Throwable ignored) {
            }
        });
        shutdownRadio.start();
        shutdownRadio.join(1000L);

        AtomicBoolean concurrentRadioReturned = new AtomicBoolean(false);
        Thread fastRadio = new Thread(() -> {
            try {
                assertTrue(radioService.onTransact(IBinder.FIRST_CALL_TRANSACTION, null, null, 0));
                concurrentRadioReturned.set(true);
            } catch (Throwable ignored) {
            }
        });
        fastRadio.start();
        fastRadio.join(1000L);

        radioRelease.countDown();
        slowRadio.join(2000L);
        assertTrue("Radio shutdown code 16777115 must not block on slow onTransact", radioShutdownReturned.get());
        assertTrue("Concurrent Radio onTransact must not block on slow onTransact", concurrentRadioReturned.get());
        assertFalse("Slow Radio onTransact should not throw", slowRadioTransactFailed.get());
        assertFalse("Radio action should complete without error", radioError.get());
        assertEquals(2, radioResultsWritten.get());
        assertEquals(1, radioExitCalls.get());

        CountDownLatch shellStarted = new CountDownLatch(1);
        CountDownLatch shellRelease = new CountDownLatch(1);
        AtomicInteger shellExitCalls = new AtomicInteger(0);
        AtomicInteger shellProcessSeq = new AtomicInteger(0);
        AtomicInteger shellResultsWritten = new AtomicInteger(0);
        AtomicBoolean shellError = new AtomicBoolean(false);
        ShizukuShellService shellService = new ShizukuShellService(
            1000,
            () -> 1000,
            () -> 1000,
            shellExitCalls::incrementAndGet,
            (cmd, timeoutSec, useTimeout) -> shellProcessSeq.getAndIncrement() == 0
                ? blockingProcess(shellStarted, shellRelease)
                : streamingProcess("ok\n".getBytes(StandardCharsets.UTF_8), 0, new AtomicBoolean(false)),
            new ShizukuShellService.ShellParcelCodec() {
                @Override public ShizukuShellService.ShellRequestPayload readRequest(Parcel data) {
                    return new ShizukuShellService.ShellRequestPayload("sleep 60", 60);
                }
                @Override public void writeResult(Parcel reply, ShizukuShellService.ProcessRunResult result) {
                    shellResultsWritten.incrementAndGet();
                }
                @Override public void writeError(Parcel reply, Exception error) {
                    shellError.set(true);
                }
            }
        );

        AtomicBoolean slowShellTransactFailed = new AtomicBoolean(false);
        Thread slowShell = new Thread(() -> {
            try {
                assertTrue(shellService.onTransact(IBinder.FIRST_CALL_TRANSACTION, null, null, 0));
            } catch (Throwable ignored) {
                slowShellTransactFailed.set(true);
            }
        });
        slowShell.start();
        assertTrue(shellStarted.await(2, TimeUnit.SECONDS));

        AtomicBoolean shellShutdownReturned = new AtomicBoolean(false);
        Thread shutdownShell = new Thread(() -> {
            try {
                assertTrue(shellService.onTransact(ShizukuShellService.SHUTDOWN_TRANSACTION_CODE, null, null, 0));
                shellShutdownReturned.set(true);
            } catch (Throwable ignored) {
            }
        });
        shutdownShell.start();
        shutdownShell.join(1000L);

        AtomicBoolean concurrentShellReturned = new AtomicBoolean(false);
        Thread fastShell = new Thread(() -> {
            try {
                assertTrue(shellService.onTransact(IBinder.FIRST_CALL_TRANSACTION, null, null, 0));
                concurrentShellReturned.set(true);
            } catch (Throwable ignored) {
            }
        });
        fastShell.start();
        fastShell.join(1000L);

        shellRelease.countDown();
        slowShell.join(2000L);
        assertTrue("Shell shutdown code 16777115 must not block on slow onTransact", shellShutdownReturned.get());
        assertTrue("Concurrent Shell onTransact must not block on slow onTransact", concurrentShellReturned.get());
        assertFalse("Slow Shell onTransact should not throw", slowShellTransactFailed.get());
        assertFalse("Shell action should complete without error", shellError.get());
        assertEquals(2, shellResultsWritten.get());
        assertEquals(1, shellExitCalls.get());
    }

    @Test
    public void shellProcessBuilderOmitsTimeoutBinaryWhenUnavailable() {
        List<String> withoutTimeout = ShizukuShellService.buildShellProcessBuilder("cmd wifi status", 5, false).command();
        assertEquals("/system/bin/sh", withoutTimeout.get(0));
        assertFalse(withoutTimeout.contains("/system/bin/timeout"));

        List<String> withTimeout = ShizukuShellService.buildShellProcessBuilder("cmd wifi status", 5, true).command();
        assertEquals("/system/bin/timeout", withTimeout.get(0));
    }

    @Test
    public void shellServiceTrimsIncompleteMultibyteUtf8OnTruncation() throws Exception {
        // "A" (1 byte) + "中" (3 bytes: E4 B8 AD) + "文" (3 bytes) = 7 bytes.
        // Truncating at 2 or 3 bytes splits "中"; decoded prefix must be "A" with zero U+FFFD.
        byte[] chinese = "A中文".getBytes(StandardCharsets.UTF_8);
        ShizukuShellService.ProcessRunResult splitAt2 = ShizukuShellService.executeProcess(
            streamingProcess(chinese, 0, new AtomicBoolean(false)), 5, 2, false, System::nanoTime
        );
        assertTrue(splitAt2.truncated);
        assertFalse("Must not emit replacement char U+FFFD", splitAt2.text.contains("\uFFFD"));
        assertTrue(splitAt2.text.startsWith("A\n"));

        ShizukuShellService.ProcessRunResult splitAt3 = ShizukuShellService.executeProcess(
            streamingProcess(chinese, 0, new AtomicBoolean(false)), 5, 3, false, System::nanoTime
        );
        assertTrue(splitAt3.truncated);
        assertFalse("Must not emit replacement char U+FFFD", splitAt3.text.contains("\uFFFD"));
        assertTrue(splitAt3.text.startsWith("A\n"));

        // 4-byte emoji: "X" (1 byte) + "😀" (4 bytes) + "Y" (1 byte)
        byte[] emoji = "X\uD83D\uDE00Y".getBytes(StandardCharsets.UTF_8);
        for (int cap = 2; cap <= 4; cap++) {
            ShizukuShellService.ProcessRunResult res = ShizukuShellService.executeProcess(
                streamingProcess(emoji, 0, new AtomicBoolean(false)), 5, cap, false, System::nanoTime
            );
            assertTrue(res.truncated);
            assertFalse("Cap " + cap + " must not emit U+FFFD", res.text.contains("\uFFFD"));
            assertTrue(res.text.startsWith("X\n"));
        }
    }

    @Test
    public void shellServiceDoesNotMisclassifyFastExit124Or137AsTimeout() throws Exception {
        byte[] okBytes = "out".getBytes(StandardCharsets.UTF_8);
        // 1) Without /system/bin/timeout, exit 124 / 137 is never classified as timeout.
        ShizukuShellService.ProcessRunResult noTimeout124 = ShizukuShellService.executeProcess(
            streamingProcess(okBytes, 124, new AtomicBoolean(false)), 10, 1024, false, System::nanoTime
        );
        assertFalse(noTimeout124.timedOut);
        assertEquals(124, noTimeout124.exitCode);

        ShizukuShellService.ProcessRunResult noTimeout137 = ShizukuShellService.executeProcess(
            streamingProcess(okBytes, 137, new AtomicBoolean(false)), 10, 1024, false, System::nanoTime
        );
        assertFalse(noTimeout137.timedOut);
        assertEquals(137, noTimeout137.exitCode);

        // 2) With /system/bin/timeout, immediate exit 124/137 (50ms << 10s) is NOT timeout (e.g. OOM or explicit exit 124).
        AtomicLong fastClock = new AtomicLong(1_000_000_000L);
        ShizukuShellService.ProcessRunResult fast137 = ShizukuShellService.executeProcess(
            streamingProcess(okBytes, 137, new AtomicBoolean(false)),
            10,
            1024,
            true,
            () -> fastClock.getAndAdd(TimeUnit.MILLISECONDS.toNanos(50L))
        );
        assertFalse("Fast OOM exit 137 must not be misclassified as timeout", fast137.timedOut);
        assertEquals(137, fast137.exitCode);

        // 3) With /system/bin/timeout and elapsed >= timeoutSec, exit 124 IS classified as timeout.
        AtomicLong timeoutClock = new AtomicLong(1_000_000_000L);
        ShizukuShellService.ProcessRunResult realTimeout124 = ShizukuShellService.executeProcess(
            streamingProcess(okBytes, 124, new AtomicBoolean(false)),
            5,
            1024,
            true,
            () -> timeoutClock.getAndAdd(TimeUnit.SECONDS.toNanos(5L))
        );
        assertTrue("Real timeout binary exit 124 after 5s must be classified as timeout", realTimeout124.timedOut);
    }
}
