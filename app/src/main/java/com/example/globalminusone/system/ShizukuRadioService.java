package com.example.globalminusone.system;

import android.content.Context;
import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.os.Process;
import android.os.RemoteException;
import androidx.annotation.Keep;
import java.io.File;
import java.io.IOException;
import java.util.function.IntSupplier;
import java.util.function.LongConsumer;
import java.util.function.LongSupplier;

/** Shell identity, six fixed radio operations only; no caller-supplied commands. */
@Keep
public final class ShizukuRadioService extends Binder {
    static final String DESCRIPTOR = "com.example.globalminusone.Radio.v1";
    static final int MAX_OUTPUT_BYTES = 128 * 1024;
    static final int RADIO_TIMEOUT_SEC = 5;
    private final int ownerUid;
    private final IntSupplier callingUidSupplier;
    private final IntSupplier selfUidSupplier;
    private final Runnable exitAction;
    private final ShizukuShellService.ProcessStarter processStarter;
    private final LongSupplier clearIdentityAction;
    private final LongConsumer restoreIdentityAction;
    private final RadioParcelCodec parcelCodec;

    interface RadioParcelCodec {
        int readAction(Parcel data);
        void writeResult(Parcel reply, RadioRunResult result);
        void writeError(Parcel reply, Exception error);
    }

    private static final RadioParcelCodec DEFAULT_PARCEL_CODEC = new RadioParcelCodec() {
        @Override public int readAction(Parcel data) {
            data.enforceInterface(DESCRIPTOR);
            int action = data.readInt();
            if (data.dataAvail() != 0) {
                throw new SecurityException("Unexpected radio payload");
            }
            return action;
        }

        @Override public void writeResult(Parcel reply, RadioRunResult result) {
            reply.writeNoException();
            reply.writeInt(result.exitCode);
            reply.writeString(result.output);
        }

        @Override public void writeError(Parcel reply, Exception error) {
            reply.writeException(error);
        }
    };

    @Keep
    public ShizukuRadioService(Context context) {
        this(
            context.getApplicationInfo().uid,
            Binder::getCallingUid,
            Process::myUid,
            () -> System.exit(0),
            (command, timeoutSec, useTimeoutBin) ->
                ShizukuShellService.buildShellProcessBuilder(command, timeoutSec, useTimeoutBin)
                    .redirectErrorStream(true)
                    .start(),
            Binder::clearCallingIdentity,
            Binder::restoreCallingIdentity
        );
    }

    ShizukuRadioService(
        int ownerUid,
        IntSupplier callingUidSupplier,
        IntSupplier selfUidSupplier,
        Runnable exitAction,
        ShizukuShellService.ProcessStarter processStarter
    ) {
        this(ownerUid, callingUidSupplier, selfUidSupplier, exitAction, processStarter, () -> 0L, id -> {}, DEFAULT_PARCEL_CODEC);
    }

    ShizukuRadioService(
        int ownerUid,
        IntSupplier callingUidSupplier,
        IntSupplier selfUidSupplier,
        Runnable exitAction,
        ShizukuShellService.ProcessStarter processStarter,
        RadioParcelCodec parcelCodec
    ) {
        this(ownerUid, callingUidSupplier, selfUidSupplier, exitAction, processStarter, () -> 0L, id -> {}, parcelCodec);
    }

    ShizukuRadioService(
        int ownerUid,
        IntSupplier callingUidSupplier,
        IntSupplier selfUidSupplier,
        Runnable exitAction,
        ShizukuShellService.ProcessStarter processStarter,
        LongSupplier clearIdentityAction,
        LongConsumer restoreIdentityAction
    ) {
        this(ownerUid, callingUidSupplier, selfUidSupplier, exitAction, processStarter, clearIdentityAction, restoreIdentityAction, DEFAULT_PARCEL_CODEC);
    }

    ShizukuRadioService(
        int ownerUid,
        IntSupplier callingUidSupplier,
        IntSupplier selfUidSupplier,
        Runnable exitAction,
        ShizukuShellService.ProcessStarter processStarter,
        LongSupplier clearIdentityAction,
        LongConsumer restoreIdentityAction,
        RadioParcelCodec parcelCodec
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

    static String resolveCommandForAction(int action) {
        switch (action) {
            case 0: return "svc wifi enable";
            case 1: return "svc wifi disable";
            case 2: return "svc bluetooth enable";
            case 3: return "svc bluetooth disable";
            case 4: return "cmd wifi status";
            case 5: return "dumpsys bluetooth_manager";
            default: throw new SecurityException("Unknown radio operation");
        }
    }

    static boolean isReadOnlyStatusAction(int action) {
        return action == 4 || action == 5;
    }

    static final class RadioRunResult {
        final int exitCode;
        final String output;
        final boolean truncated;

        RadioRunResult(int exitCode, String output, boolean truncated) {
            this.exitCode = exitCode;
            this.output = output;
            this.truncated = truncated;
        }
    }

    static RadioRunResult executeRadioProcess(
        java.lang.Process process,
        int action,
        int timeoutSec,
        int maxOutputBytes,
        boolean usedTimeoutBinary,
        LongSupplier nanoTimeSource
    ) throws IOException, InterruptedException {
        try {
            ShizukuShellService.ProcessRunResult result = ShizukuShellService.executeProcess(
                process, timeoutSec, maxOutputBytes, usedTimeoutBinary, nanoTimeSource
            );
            if (result.timedOut) {
                throw new IllegalStateException("Radio command timed out");
            }
            int replyExitCode = (result.truncated && isReadOnlyStatusAction(action)) ? 0 : result.exitCode;
            return new RadioRunResult(replyExitCode, result.text, result.truncated);
        } finally {
            if (process != null) {
                process.destroyForcibly();
            }
        }
    }

    @Override
    protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
        if (code == INTERFACE_TRANSACTION) {
            reply.writeString(DESCRIPTOR);
            return true;
        }
        int callingUid = callingUidSupplier.getAsInt();
        if (callingUid != ownerUid && callingUid != selfUidSupplier.getAsInt()) {
            throw new SecurityException("Not this radio session owner");
        }
        if (code == ShizukuShellService.SHUTDOWN_TRANSACTION_CODE) {
            exitAction.run();
            return true;
        }
        if (code != IBinder.FIRST_CALL_TRANSACTION) {
            return super.onTransact(code, data, reply, flags);
        }
        int action = parcelCodec.readAction(data);
        executeRadioAction(
            action,
            result -> parcelCodec.writeResult(reply, result),
            error -> parcelCodec.writeError(reply, error)
        );
        return true;
    }

    void executeRadioAction(
        int action,
        ShizukuShellService.ResultCallback<RadioRunResult> onResult,
        ShizukuShellService.ErrorCallback onError
    ) {
        String command = resolveCommandForAction(action);
        java.lang.Process process = null;
        long identity = clearIdentityAction.getAsLong();
        try {
            boolean useTimeoutBin = new File("/system/bin/timeout").canExecute();
            process = processStarter.start(command, RADIO_TIMEOUT_SEC, useTimeoutBin);
            RadioRunResult result = executeRadioProcess(
                process, action, RADIO_TIMEOUT_SEC, MAX_OUTPUT_BYTES, useTimeoutBin, System::nanoTime
            );
            onResult.onResult(result);
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            onError.onError(new IllegalStateException("Shizuku radio operation interrupted", error));
        } catch (Exception error) {
            onError.onError(new IllegalStateException("Shizuku radio operation failed", error));
        } finally {
            if (process != null) {
                process.destroyForcibly();
            }
            restoreIdentityAction.accept(identity);
        }
    }
}
