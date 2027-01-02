package com.example.globalminusone.system;

import android.content.Context;
import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.os.Process;
import android.os.RemoteException;
import androidx.annotation.Keep;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.IntSupplier;
import java.util.function.LongConsumer;
import java.util.function.LongSupplier;

/**
 * Shizuku UserService (ADB shell UID) exclusively for explicit user-configured Shell Command cards.
 * Restricted strictly to ownerUid callers and bounded by timeout & output cap.
 */
@Keep
public final class ShizukuShellService extends Binder {
    static final String DESCRIPTOR = "com.example.globalminusone.ShellCard.v1";
    static final int SHUTDOWN_TRANSACTION_CODE = 16777115;
    private static final int MAX_OUTPUT_BYTES = 64 * 1024;
    private static final long TIMEOUT_EXIT_MIN_TOLERANCE_MS = 250L;
    private final int ownerUid;
    private final IntSupplier callingUidSupplier;
    private final IntSupplier selfUidSupplier;
    private final Runnable exitAction;
    private final ProcessStarter processStarter;
    private final LongSupplier clearIdentityAction;
    private final LongConsumer restoreIdentityAction;
    private final ShellParcelCodec parcelCodec;

    interface ProcessStarter {
        java.lang.Process start(String command, int timeoutSec, boolean useTimeoutBin) throws IOException;
    }

    static final class ShellRequestPayload {
        final String command;
        final int timeoutSec;

        ShellRequestPayload(String command, int timeoutSec) {
            this.command = command;
            this.timeoutSec = timeoutSec;
        }
    }

    interface ShellParcelCodec {
        ShellRequestPayload readRequest(Parcel data);
        void writeResult(Parcel reply, ProcessRunResult result);
        void writeError(Parcel reply, Exception error);
    }

    private static final ShellParcelCodec DEFAULT_PARCEL_CODEC = new ShellParcelCodec() {
        @Override public ShellRequestPayload readRequest(Parcel data) {
            data.enforceInterface(DESCRIPTOR);
            String command = data.readString();
            int rawTimeoutSec = data.readInt();
            if (data.dataAvail() != 0) {
                throw new SecurityException("Unexpected shell payload");
            }
            return new ShellRequestPayload(command, rawTimeoutSec);
        }

        @Override public void writeResult(Parcel reply, ProcessRunResult result) {
            reply.writeNoException();
            reply.writeInt(result.timedOut ? 1 : 0);
            reply.writeInt(result.exitCode);
            reply.writeString(result.text);
            reply.writeInt(result.truncated ? 1 : 0);
        }

        @Override public void writeError(Parcel reply, Exception error) {
            reply.writeException(error);
        }
    };

    @Keep
    public ShizukuShellService(Context context) {
        this(
            context.getApplicationInfo().uid,
            Binder::getCallingUid,
            Process::myUid,
            () -> System.exit(0),
            (command, timeoutSec, useTimeoutBin) ->
                buildShellProcessBuilder(command, timeoutSec, useTimeoutBin).redirectErrorStream(true).start(),
            Binder::clearCallingIdentity,
            Binder::restoreCallingIdentity
        );
    }

    ShizukuShellService(
        int ownerUid,
        IntSupplier callingUidSupplier,
        IntSupplier selfUidSupplier,
        Runnable exitAction,
        ProcessStarter processStarter
    ) {
        this(ownerUid, callingUidSupplier, selfUidSupplier, exitAction, processStarter, () -> 0L, id -> {}, DEFAULT_PARCEL_CODEC);
    }

    ShizukuShellService(
        int ownerUid,
        IntSupplier callingUidSupplier,
        IntSupplier selfUidSupplier,
        Runnable exitAction,
        ProcessStarter processStarter,
        ShellParcelCodec parcelCodec
    ) {
        this(ownerUid, callingUidSupplier, selfUidSupplier, exitAction, processStarter, () -> 0L, id -> {}, parcelCodec);
    }

    ShizukuShellService(
        int ownerUid,
        IntSupplier callingUidSupplier,
        IntSupplier selfUidSupplier,
        Runnable exitAction,
        ProcessStarter processStarter,
        LongSupplier clearIdentityAction,
        LongConsumer restoreIdentityAction
    ) {
        this(ownerUid, callingUidSupplier, selfUidSupplier, exitAction, processStarter, clearIdentityAction, restoreIdentityAction, DEFAULT_PARCEL_CODEC);
    }

    ShizukuShellService(
        int ownerUid,
        IntSupplier callingUidSupplier,
        IntSupplier selfUidSupplier,
        Runnable exitAction,
        ProcessStarter processStarter,
        LongSupplier clearIdentityAction,
        LongConsumer restoreIdentityAction,
        ShellParcelCodec parcelCodec
    ) {
        this.ownerUid = ownerUid;
        this.callingUidSupplier = callingUidSupplier;
        this.selfUidSupplier = selfUidSupplier;
        this.exitAction = exitAction;
        this.processStarter = processStarter;
        this.clearIdentityAction = clearIdentityAction;
        this.restoreIdentityAction = restoreIdentityAction;
        this.parcelCodec = parcelCodec;
    }

    @Override
    protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
        if (code == INTERFACE_TRANSACTION) {
            reply.writeString(DESCRIPTOR);
            return true;
        }
        int callingUid = callingUidSupplier.getAsInt();
        if (callingUid != ownerUid && callingUid != selfUidSupplier.getAsInt()) {
            throw new SecurityException("Not shell card session owner");
        }
        if (code == SHUTDOWN_TRANSACTION_CODE) {
            exitAction.run();
            return true;
        }
        if (code != IBinder.FIRST_CALL_TRANSACTION) {
            return super.onTransact(code, data, reply, flags);
        }

        ShellRequestPayload payload = parcelCodec.readRequest(data);
        executeShellRequest(
            payload.command,
            payload.timeoutSec,
            result -> parcelCodec.writeResult(reply, result),
            error -> parcelCodec.writeError(reply, error)
        );
        return true;
    }

    interface ResultCallback<T> {
        void onResult(T result);
    }

    interface ErrorCallback {
        void onError(Exception error);
    }

    void executeShellRequest(
        String command,
        int rawTimeoutSec,
        ResultCallback<ProcessRunResult> onResult,
        ErrorCallback onError
    ) {
        if (command == null || command.trim().isEmpty() || command.length() > 4096) {
            throw new IllegalArgumentException("Shell command must be 1..4096 chars");
        }
        int timeoutSec = Math.max(2, Math.min(60, rawTimeoutSec));

        java.lang.Process process = null;
        long identity = clearIdentityAction.getAsLong();
        try {
            boolean useTimeoutBin = new File("/system/bin/timeout").canExecute();
            process = processStarter.start(command, timeoutSec, useTimeoutBin);
            ProcessRunResult result = executeProcess(process, timeoutSec, MAX_OUTPUT_BYTES, useTimeoutBin);
            onResult.onResult(result);
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            onError.onError(new IllegalStateException("Shizuku shell card interrupted", error));
        } catch (Exception error) {
            onError.onError(new IllegalStateException("Shizuku shell card failed: " + error.getMessage(), error));
        } finally {
            if (process != null) {
                process.destroyForcibly();
            }
            restoreIdentityAction.accept(identity);
        }
    }

    static ProcessBuilder buildShellProcessBuilder(String command, int timeoutSec, boolean useTimeoutBin) {
        return useTimeoutBin
            ? new ProcessBuilder("/system/bin/timeout", "-k", "1s", timeoutSec + "s", "/system/bin/sh", "-c", command)
            : new ProcessBuilder("/system/bin/sh", "-c", command);
    }

    public static final class ProcessRunResult {
        public final boolean timedOut;
        public final boolean truncated;
        public final int exitCode;
        public final String text;

        ProcessRunResult(boolean timedOut, boolean truncated, int exitCode, String text) {
            this.timedOut = timedOut;
            this.truncated = truncated;
            this.exitCode = exitCode;
            this.text = text;
        }
    }

    public static ProcessRunResult executeProcess(
        final java.lang.Process process,
        int timeoutSec,
        int maxOutputBytes
    ) throws IOException, InterruptedException {
        return executeProcess(process, timeoutSec, maxOutputBytes, false, System::nanoTime);
    }

    public static ProcessRunResult executeProcess(
        final java.lang.Process process,
        int timeoutSec,
        int maxOutputBytes,
        boolean usedTimeoutBinary
    ) throws IOException, InterruptedException {
        return executeProcess(process, timeoutSec, maxOutputBytes, usedTimeoutBinary, System::nanoTime);
    }

    static ProcessRunResult executeProcess(
        final java.lang.Process process,
        int timeoutSec,
        int maxOutputBytes,
        boolean usedTimeoutBinary,
        LongSupplier nanoTimeSource
    ) throws IOException, InterruptedException {
        long startNanos = nanoTimeSource.getAsLong();
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        final AtomicBoolean truncated = new AtomicBoolean(false);
        final AtomicBoolean closingStdout = new AtomicBoolean(false);
        final IOException[] readError = new IOException[] { null };
        final InputStream stdout = process.getInputStream();
        Thread reader = new Thread(() -> {
            try (InputStream in = stdout) {
                byte[] buffer = new byte[4096];
                int count;
                while ((count = in.read(buffer)) != -1) {
                    boolean hitCap = false;
                    synchronized (output) {
                        int remaining = maxOutputBytes - output.size();
                        if (remaining <= 0) {
                            truncated.set(true);
                            hitCap = true;
                        } else {
                            int toWrite = Math.min(count, remaining);
                            output.write(buffer, 0, toWrite);
                            if (toWrite < count) {
                                truncated.set(true);
                                hitCap = true;
                            }
                        }
                    }
                    if (hitCap) {
                        closingStdout.set(true);
                        process.destroyForcibly();
                        break;
                    }
                }
            } catch (IOException error) {
                if (!closingStdout.get()) {
                    readError[0] = error;
                }
            }
        }, "gmo-shizuku-shell-read");
        reader.setDaemon(true);
        reader.start();

        long waitSeconds = usedTimeoutBinary ? timeoutSec + 2L : timeoutSec;
        boolean finished = process.waitFor(waitSeconds, TimeUnit.SECONDS);
        boolean wasTruncated = truncated.get();
        boolean timedOut = !finished && !wasTruncated;
        if (timedOut || wasTruncated) {
            process.destroyForcibly();
        }
        reader.join(500L);
        if (reader.isAlive()) {
            truncated.set(true);
            closingStdout.set(true);
            reader.interrupt();
            try {
                stdout.close();
            } catch (Exception ignored) {
            }
            reader.join(200L);
        }
        wasTruncated = truncated.get();
        timedOut = !finished && !wasTruncated;
        if (!timedOut && !wasTruncated && readError[0] != null) {
            throw readError[0];
        }
        int exitCode;
        if (timedOut) {
            exitCode = -1;
        } else {
            try {
                exitCode = process.exitValue();
            } catch (IllegalThreadStateException notExitedYet) {
                exitCode = -1;
            }
        }
        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(Math.max(0L, nanoTimeSource.getAsLong() - startNanos));
        long minTimeoutElapsedMs = Math.max(0L, timeoutSec * 1000L - TIMEOUT_EXIT_MIN_TOLERANCE_MS);
        if (usedTimeoutBinary && !wasTruncated && (exitCode == 124 || exitCode == 137) && elapsedMs >= minTimeoutElapsedMs) {
            timedOut = true;
        }
        final byte[] capturedBytes;
        synchronized (output) {
            capturedBytes = output.toByteArray();
        }
        String capturedText = decodeBoundedUtf8(capturedBytes, wasTruncated);
        String text = capturedText + (wasTruncated ? "\n（输出已截断）" : "");
        return new ProcessRunResult(timedOut, wasTruncated, exitCode, text);
    }

    static String decodeBoundedUtf8(byte[] bytes, boolean truncated) {
        int safeLen = truncated ? trimIncompleteTrailingUtf8Length(bytes, bytes.length) : bytes.length;
        return new String(bytes, 0, safeLen, StandardCharsets.UTF_8);
    }

    static int trimIncompleteTrailingUtf8Length(byte[] bytes, int length) {
        if (bytes == null || length <= 0) {
            return 0;
        }
        int i = length - 1;
        int continuations = 0;
        while (i >= 0 && continuations < 3 && (bytes[i] & 0xC0) == 0x80) {
            continuations++;
            i--;
        }
        if (i < 0) {
            return length;
        }
        int lead = bytes[i] & 0xFF;
        int expectedLen;
        if ((lead & 0x80) == 0x00) {
            expectedLen = 1;
        } else if ((lead & 0xE0) == 0xC0) {
            expectedLen = 2;
        } else if ((lead & 0xF0) == 0xE0) {
            expectedLen = 3;
        } else if ((lead & 0xF8) == 0xF0) {
            expectedLen = 4;
        } else {
            return length;
        }
        int available = length - i;
        return (expectedLen > 1 && available < expectedLen) ? i : length;
    }
}
