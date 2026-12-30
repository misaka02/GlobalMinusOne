package com.example.globalminusone.screenassistant;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.UiAutomation;
import android.content.Context;
import android.graphics.Rect;
import android.os.Binder;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.ParcelFileDescriptor;
import android.os.Process;
import android.os.RemoteException;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import androidx.annotation.Keep;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.regex.Pattern;

/**
 * Single Shizuku UserService binder handling screen capture, in-process UiAutomation true-bounds tree dump,
 * and native OCR RPC.
 */
@Keep
public final class ShizukuPrivilegedService extends Binder {
    public static final String DESCRIPTOR = "com.example.globalminusone.screenassistant.IShizukuPrivilegedService";
    public static final int OP_CAPTURE_SCREEN = 1;
    public static final int OP_DUMP_UI_TREE = 9;
    public static final int OP_DUMP_XML = 3;
    public static final int OP_OCR_HAS_FILE = 5;
    public static final int OP_OCR_SYNC_FILE = 6;
    public static final int OP_OCR_RPC = 7;
    public static final int OP_OCR_SHUTDOWN = 8;

    public static final int MAX_CAPTURE_BYTES = 24 * 1024 * 1024;

    private static final int MAX_UI_NODES = 1600;
    private static final int MAX_UI_DEPTH = 48;
    private static final String SELF_PKG = com.example.globalminusone.BuildConfig.APPLICATION_ID;
    private static final String SYSTEMUI_PKG = "com.android.systemui";
    private static final String WORK_ROOT = "/data/local/tmp/gmo-ocr-v1";
    private static final Pattern SAFE_NAME = Pattern.compile("^[a-zA-Z0-9._-]{1,96}$");
    private static final Pattern SAFE_SHA = Pattern.compile("^[a-f0-9]{64}$");

    private static final long OCR_HANDSHAKE_TIMEOUT_MS = 10_000L;
    private static final long OCR_RPC_TIMEOUT_MS = 30_000L;
    private final int ownerUid;
    private final ReentrantLock ocrQueueLock = new ReentrantLock(true);
    private final Object ocrLock = new Object();
    private final ShizukuOcrProcessSupport.BoundedTextRing ocrStderrRing = new ShizukuOcrProcessSupport.BoundedTextRing();
    private volatile java.lang.Process ocrDaemon;
    private volatile ExecutorService ocrReadExecutor;
    private BufferedWriter ocrWriter;
    private BufferedReader ocrReader;

    @Keep
    public ShizukuPrivilegedService() {
        this.ownerUid = Process.myUid();
    }

    @Keep
    public ShizukuPrivilegedService(Context context) {
        this.ownerUid = context.getApplicationInfo().uid;
    }

    @Keep
    public static void main(String[] args) {
        if (args != null && args.length > 0 && "--dump-ui".equals(args[0])) {
            try {
                dumpUiAutomationToStream(System.out);
                System.out.flush();
                System.exit(0);
                return;
            } catch (Throwable err) {
                System.err.println(err.toString());
                System.exit(1);
                return;
            }
        }
        System.exit(2);
    }

    public void destroy() {
        stopOcrDaemon(true);
        System.exit(0);
    }

    @Override
    protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
        if (code == INTERFACE_TRANSACTION) {
            reply.writeString(DESCRIPTOR);
            return true;
        }
        int callingUid = Binder.getCallingUid();
        if (callingUid != ownerUid && callingUid != Process.myUid()) {
            throw new SecurityException("Unauthorized Shizuku caller");
        }
        if (code == 16777115) {
            destroy();
            return true;
        }
        if (code != IBinder.FIRST_CALL_TRANSACTION) {
            return super.onTransact(code, data, reply, flags);
        }
        data.enforceInterface(DESCRIPTOR);
        if (data.dataAvail() < 4) {
            throw new SecurityException("Truncated Shizuku operation code");
        }
        int op = data.readInt();
        long identity = Binder.clearCallingIdentity();
        try {
            switch (op) {
                case OP_CAPTURE_SCREEN:
                    handlePipeCommand(data, reply, new String[]{"/system/bin/screencap", "-p"}, 6000L, MAX_CAPTURE_BYTES);
                    return true;
                case OP_DUMP_UI_TREE:
                    handleDumpUiTree(data, reply);
                    return true;
                case OP_DUMP_XML: {
                    if (data.dataAvail() > 0) {
                        ParcelFileDescriptor xmlOut = ParcelFileDescriptor.CREATOR.createFromParcel(data);
                        if (xmlOut != null) xmlOut.close();
                    }
                    reply.writeNoException();
                    reply.writeInt(0);
                    return true;
                }
                case OP_OCR_HAS_FILE:
                    handleHasFile(data, reply);
                    return true;
                case OP_OCR_SYNC_FILE:
                    handleSyncFile(data, reply);
                    return true;
                case OP_OCR_RPC:
                    handleOcrRpc(data, reply);
                    return true;
                case OP_OCR_SHUTDOWN:
                    stopOcrDaemon(true);
                    reply.writeNoException();
                    return true;
                default:
                    throw new SecurityException("Unknown Shizuku operation: " + op);
            }
        } catch (Exception err) {
            if ((flags & IBinder.FLAG_ONEWAY) == 0) {
                reply.writeException(new IllegalStateException(err.getMessage() != null ? err.getMessage() : "Shizuku IPC failed"));
            }
            return true;
        } finally {
            Binder.restoreCallingIdentity(identity);
        }
    }

    private void handlePipeCommand(
            Parcel data,
            Parcel reply,
            String[] command,
            long timeoutMs,
            int maxBytes
    ) throws Exception {
        if (data.dataAvail() <= 0) {
            throw new IllegalArgumentException("Missing output pipe descriptor");
        }
        ParcelFileDescriptor outPfd = ParcelFileDescriptor.CREATOR.createFromParcel(data);
        if (outPfd == null) {
            throw new IllegalArgumentException("Null output pipe descriptor");
        }
        int exit;
        try (OutputStream out = new ParcelFileDescriptor.AutoCloseOutputStream(outPfd)) {
            exit = ShizukuPipeExecutor.executePipe(command, out, timeoutMs, maxBytes);
        }
        reply.writeNoException();
        reply.writeInt(exit);
    }

    private void handleDumpUiTree(Parcel data, Parcel reply) throws Exception {
        if (data.dataAvail() <= 0) {
            throw new IllegalArgumentException("Missing UI dump pipe descriptor");
        }
        ParcelFileDescriptor outPfd = ParcelFileDescriptor.CREATOR.createFromParcel(data);
        if (outPfd == null) {
            throw new IllegalArgumentException("Null UI dump pipe descriptor");
        }
        try (OutputStream out = new ParcelFileDescriptor.AutoCloseOutputStream(outPfd)) {
            int count = dumpUiAutomationToStream(out);
            reply.writeNoException();
            reply.writeInt(count);
        }
    }

    @android.annotation.SuppressLint({"SoonBlockedPrivateApi", "PrivateApi", "DiscouragedPrivateApi"})
    static int dumpUiAutomationToStream(OutputStream out) throws Exception {
        StringBuilder sb = new StringBuilder(65536);
        sb.append("GMOU1\n");
        int[] emitted = new int[]{0};
        HandlerThread ht = new HandlerThread("gmo-uiauto");
        ht.start();
        Object uaObj = null;
        try {
            Class<?> connCls = Class.forName("android.app.UiAutomationConnection");
            Constructor<?> connCtor = connCls.getDeclaredConstructor();
            connCtor.setAccessible(true);
            Object conn = connCtor.newInstance();
            Class<?> iConnCls = Class.forName("android.app.IUiAutomationConnection");
            Constructor<UiAutomation> uaCtor = UiAutomation.class.getDeclaredConstructor(Looper.class, iConnCls);
            uaCtor.setAccessible(true);
            UiAutomation ua = uaCtor.newInstance(ht.getLooper(), conn);
            uaObj = ua;
            int flagDontSuppress = 1;
            try {
                flagDontSuppress = UiAutomation.class.getField("FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES").getInt(null);
            } catch (Throwable ignored) {
            }
            Method connectInt = UiAutomation.class.getDeclaredMethod("connect", int.class);
            connectInt.setAccessible(true);
            connectInt.invoke(ua, flagDontSuppress);
            AccessibilityServiceInfo info = ua.getServiceInfo();
            if (info != null) {
                info.flags |= AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS
                        | AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
                        | AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;
                ua.setServiceInfo(info);
            }

            List<AccessibilityNodeInfo> roots = new ArrayList<>();
            List<AccessibilityWindowInfo> windows = ua.getWindows();
            int activeLayer = 0;
            int maxWinW = 0;
            int maxWinH = 0;
            if (windows != null) {
                Rect wRect = new Rect();
                for (AccessibilityWindowInfo win : windows) {
                    if (win == null) continue;
                    win.getBoundsInScreen(wRect);
                    if (wRect.width() > maxWinW) maxWinW = wRect.width();
                    if (wRect.height() > maxWinH) maxWinH = wRect.height();
                    if (win.getType() == AccessibilityWindowInfo.TYPE_APPLICATION && win.getLayer() > activeLayer) {
                        activeLayer = win.getLayer();
                    }
                }
                long maxArea = (long) maxWinW * (long) maxWinH;
                for (AccessibilityWindowInfo win : windows) {
                    if (win == null) continue;
                    int type = win.getType();
                    if (type == AccessibilityWindowInfo.TYPE_APPLICATION) {
                        AccessibilityNodeInfo wRoot = win.getRoot();
                        if (wRoot != null) {
                            CharSequence pkgCs = wRoot.getPackageName();
                            String wPkg = pkgCs != null ? pkgCs.toString() : "";
                            if (SELF_PKG.equals(wPkg) || SYSTEMUI_PKG.equals(wPkg)) {
                                recycleNodeSafely(wRoot);
                            } else {
                                roots.add(wRoot);
                            }
                        }
                        if (win.getLayer() <= activeLayer) continue;
                    }
                    boolean isOverlay = type == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY
                            || type == AccessibilityWindowInfo.TYPE_SYSTEM
                            || (type == AccessibilityWindowInfo.TYPE_APPLICATION && win.getLayer() > activeLayer);
                    if (isOverlay) {
                        AccessibilityNodeInfo ovRoot = win.getRoot();
                        String ovPkg = "";
                        if (ovRoot != null) {
                            CharSequence ovCs = ovRoot.getPackageName();
                            if (ovCs != null) ovPkg = ovCs.toString();
                            recycleNodeSafely(ovRoot);
                        }
                        if (SELF_PKG.equals(ovPkg) || SYSTEMUI_PKG.equals(ovPkg)) continue;
                        win.getBoundsInScreen(wRect);
                        long area = (long) Math.max(0, wRect.width()) * (long) Math.max(0, wRect.height());
                        boolean sizeOk = (maxWinW <= 0 || wRect.width() <= (maxWinW * 75) / 100)
                                && (maxArea <= 0L || area <= (maxArea * 25L) / 100L);
                        if (wRect.width() >= 24 && wRect.height() >= 24 && sizeOk) {
                            sb.append("O\t").append(wRect.left).append('\t').append(wRect.top)
                                    .append('\t').append(wRect.right).append('\t').append(wRect.bottom).append('\n');
                        }
                    }
                }
            }
            if (roots.isEmpty()) {
                AccessibilityNodeInfo active = ua.getRootInActiveWindow();
                if (active != null) roots.add(active);
            }
            Rect scratchRect = new Rect();
            for (AccessibilityNodeInfo root : roots) {
                try {
                    walkUiNode(root, 0, scratchRect, emitted, sb);
                } finally {
                    recycleNodeSafely(root);
                }
            }
        } catch (Exception err) {
            System.err.println("dumpUiAutomationToStream failed: " + err.getMessage());
            emitted[0] = 0;
        } finally {
            if (uaObj != null) {
                try {
                    Method disconnect = UiAutomation.class.getDeclaredMethod("disconnect");
                    disconnect.setAccessible(true);
                    disconnect.invoke(uaObj);
                } catch (Exception ignored) {
                }
            }
            ht.quitSafely();
        }
        if (emitted[0] > 0) {
            byte[] payload = sb.toString().getBytes(StandardCharsets.UTF_8);
            out.write(payload);
            out.flush();
            return emitted[0];
        }
        return 0;
    }

    private static void walkUiNode(
            AccessibilityNodeInfo node,
            int depth,
            Rect rect,
            int[] emitted,
            StringBuilder sb
    ) {
        if (node == null || depth > MAX_UI_DEPTH || emitted[0] >= MAX_UI_NODES) return;
        CharSequence pkgCs = node.getPackageName();
        String pkg = pkgCs != null ? cleanField(pkgCs.toString(), 128) : "";
        if (SELF_PKG.equals(pkg) || SYSTEMUI_PKG.equals(pkg)) return;
        if (!node.isVisibleToUser()) return;
        node.getBoundsInScreen(rect);
        if (rect.width() > 0 && rect.height() > 0) {
            int childCount = node.getChildCount();
            CharSequence clsCs = node.getClassName();
            String cls = clsCs != null ? cleanField(clsCs.toString(), 160) : "";
            String viewId = cleanField(node.getViewIdResourceName(), 160);
            CharSequence txtCs = node.getText();
            String text = txtCs != null ? cleanField(txtCs.toString(), 240) : "";
            CharSequence descCs = node.getContentDescription();
            String desc = descCs != null ? cleanField(descCs.toString(), 240) : "";
            sb.append("N\t")
                    .append(depth).append('\t')
                    .append(childCount).append('\t')
                    .append(rect.left).append('\t')
                    .append(rect.top).append('\t')
                    .append(rect.right).append('\t')
                    .append(rect.bottom).append('\t')
                    .append(pkg).append('\t')
                    .append(cls).append('\t')
                    .append(viewId).append('\t')
                    .append(text).append('\t')
                    .append(desc).append('\n');
            emitted[0]++;
        }
        int limit = Math.min(node.getChildCount(), 128);
        for (int i = 0; i < limit; i++) {
            if (emitted[0] >= MAX_UI_NODES) break;
            AccessibilityNodeInfo child = null;
            try {
                child = node.getChild(i);
                if (child != null) walkUiNode(child, depth + 1, rect, emitted, sb);
            } catch (Exception ignored) {
            } finally {
                if (child != null) recycleNodeSafely(child);
            }
        }
    }

    private static String cleanField(String raw, int maxLen) {
        if (raw == null || raw.isEmpty()) return "";
        String cleaned = raw.replace('\t', ' ').replace('\r', ' ').replace('\n', ' ').trim();
        return cleaned.length() > maxLen ? cleaned.substring(0, maxLen) : cleaned;
    }

    @SuppressWarnings("deprecation")
    private static void recycleNodeSafely(AccessibilityNodeInfo node) {
        try {
            node.recycle();
        } catch (Throwable ignored) {
        }
    }

    private void handleHasFile(Parcel data, Parcel reply) throws Exception {
        synchronized (ocrLock) {
            if (data.dataAvail() <= 0) throw new IllegalArgumentException("Truncated OCR file query");
            String subDir = data.readString();
            if (data.dataAvail() <= 0) throw new IllegalArgumentException("Truncated OCR file name");
            String name = data.readString();
            if (data.dataAvail() <= 0) throw new IllegalArgumentException("Truncated OCR file digest");
            String sha = data.readString();
            File target = resolveSafeOcrTarget(subDir, name);
            boolean ok = SAFE_SHA.matcher(sha != null ? sha : "").matches() && matchesFileSha(target, sha);
            reply.writeNoException();
            reply.writeInt(ok ? 1 : 0);
        }
    }

    private void handleSyncFile(Parcel data, Parcel reply) throws Exception {
        synchronized (ocrLock) {
            if (data.dataAvail() <= 0) throw new IllegalArgumentException("Truncated OCR sync payload");
            String subDir = data.readString();
            String name = data.dataAvail() > 0 ? data.readString() : null;
            String sha = data.dataAvail() > 0 ? data.readString() : null;
            if (data.dataAvail() < 4) throw new IllegalArgumentException("Truncated OCR executable flag");
            boolean executable = data.readInt() == 1;
            if (data.dataAvail() <= 0) throw new IllegalArgumentException("Missing OCR sync file descriptor");
            ParcelFileDescriptor pfd = ParcelFileDescriptor.CREATOR.createFromParcel(data);
            if (pfd == null) throw new IllegalArgumentException("Null OCR sync file descriptor");
            File target;
            try {
                target = resolveSafeOcrTarget(subDir, name);
            } catch (Exception err) {
                pfd.close();
                throw err;
            }
            if (!SAFE_SHA.matcher(sha != null ? sha : "").matches()) {
                pfd.close();
                throw new IllegalArgumentException("Invalid SHA-256");
            }
            File parent = target.getParentFile();
            if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
                pfd.close();
                throw new IllegalStateException("Failed to create OCR stage directory");
            }
            File tmp = new File(parent, target.getName() + ".tmp");
            try (InputStream in = new ParcelFileDescriptor.AutoCloseInputStream(pfd);
                 FileOutputStream out = new FileOutputStream(tmp)) {
                MessageDigest md = MessageDigest.getInstance("SHA-256");
                byte[] buf = new byte[65536];
                long total = 0L;
                int n;
                while ((n = in.read(buf)) >= 0) {
                    if (n == 0) continue;
                    total += n;
                    if (total > 128L * 1024L * 1024L) {
                        throw new IllegalStateException("File exceeds limit");
                    }
                    out.write(buf, 0, n);
                    md.update(buf, 0, n);
                }
                out.getFD().sync();
                String actual = toHex(md.digest());
                if (!actual.equals(sha)) {
                    throw new SecurityException("Synced file SHA-256 mismatch");
                }
            } catch (Exception t) {
                tmp.delete();
                throw t;
            }
            if (!tmp.renameTo(target)) {
                tmp.delete();
                throw new IllegalStateException("Failed to commit OCR asset");
            }
            target.setReadable(true, false);
            target.setExecutable(executable, false);
            target.setWritable(false, false);
            reply.writeNoException();
        }
    }

    private void handleOcrRpc(Parcel data, Parcel reply) throws Exception {
        final long deadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(OCR_RPC_TIMEOUT_MS);
        if (data.dataAvail() < 4) {
            throw new IllegalArgumentException("Truncated OCR RPC header");
        }
        boolean hasFrame = data.readInt() == 1;
        ParcelFileDescriptor framePfd = null;
        boolean locked = false;
        ExecutorService ioExec = null;
        File reqFile = null;
        try {
            if (hasFrame) {
                if (data.dataAvail() <= 0) throw new IllegalArgumentException("Missing OCR frame descriptor");
                framePfd = ParcelFileDescriptor.CREATOR.createFromParcel(data);
            }
            String jsonLine = data.dataAvail() >= 4 ? data.readString() : null;
            if (jsonLine == null || jsonLine.indexOf('\n') >= 0 || jsonLine.indexOf('\r') >= 0) {
                throw new IllegalArgumentException("Invalid JSON-Line request");
            }
            long waitMs = ShizukuOcrProcessSupport.remainingMillis(deadlineNanos, "queue wait");
            locked = ocrQueueLock.tryLock(waitMs, TimeUnit.MILLISECONDS);
            if (!locked) {
                throw new IllegalStateException("Native OCR queue wait timed out after " + waitMs + "ms");
            }
            ioExec = ShizukuOcrProcessSupport.newIoExecutor("gmo-ocr-io");
            if (framePfd != null) {
                reqFile = new File(WORK_ROOT, "req.raw");
                ParcelFileDescriptor handoff = framePfd;
                framePfd = null;
                ShizukuOcrProcessSupport.copyBoundedWithTimeout(
                        ioExec,
                        new ParcelFileDescriptor.AutoCloseInputStream(handoff),
                        reqFile,
                        32L * 1024L * 1024L,
                        deadlineNanos
                );
            }
            final BufferedWriter writer;
            final BufferedReader reader;
            final ExecutorService readExec;
            synchronized (ocrLock) {
                ensureOcrDaemonStarted(ioExec, deadlineNanos);
                writer = ocrWriter;
                reader = ocrReader;
                readExec = ocrReadExecutor;
            }
            String responseLine;
            try {
                ShizukuOcrProcessSupport.writeLineWithTimeout(ioExec, writer, jsonLine, deadlineNanos);
                responseLine = ShizukuOcrProcessSupport.readLineBeforeDeadline(readExec, reader, deadlineNanos, "execution");
            } catch (Exception ioErr) {
                stopOcrDaemon(false);
                throw ioErr;
            }
            if (responseLine == null) {
                stopOcrDaemon(false);
                throw new IllegalStateException("gmo-ocr-native daemon exited unexpectedly");
            }
            reply.writeNoException();
            reply.writeString(responseLine);
        } finally {
            if (framePfd != null) {
                try { framePfd.close(); } catch (Exception ignored) {}
            }
            if (ioExec != null) {
                ioExec.shutdownNow();
            }
            if (reqFile != null && reqFile.exists()) {
                reqFile.delete();
            }
            if (locked) ocrQueueLock.unlock();
        }
    }

    private void ensureOcrDaemonStarted(ExecutorService ioExec, long deadlineNanos) throws Exception {
        if (ocrDaemon != null && isProcessAlive(ocrDaemon) && ocrWriter != null && ocrReader != null && ocrReadExecutor != null) {
            return;
        }
        stopOcrDaemon(false);
        File exec = new File(WORK_ROOT, "gmo-ocr-native");
        File ort = new File(WORK_ROOT, "libonnxruntime.so");
        if (!exec.isFile() || !ort.isFile()) throw new IllegalStateException("Native OCR binaries missing in " + WORK_ROOT);
        exec.setExecutable(true, false);
        ocrStderrRing.clear();
        ProcessBuilder pb = new ProcessBuilder(exec.getAbsolutePath());
        pb.directory(new File(WORK_ROOT));
        pb.environment().put("LD_LIBRARY_PATH", WORK_ROOT);
        pb.redirectErrorStream(false);
        ocrDaemon = pb.start();
        ShizukuOcrProcessSupport.startStderrDrainer(ocrDaemon, ocrStderrRing);
        ocrReadExecutor = ShizukuOcrProcessSupport.newReadExecutor();
        ocrWriter = new BufferedWriter(new OutputStreamWriter(ocrDaemon.getOutputStream(), StandardCharsets.UTF_8));
        ocrReader = new BufferedReader(new InputStreamReader(ocrDaemon.getInputStream(), StandardCharsets.UTF_8));
        long handshakeDeadline = Math.min(deadlineNanos, System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(OCR_HANDSHAKE_TIMEOUT_MS));
        String pong = null;
        try {
            ShizukuOcrProcessSupport.writeLineWithTimeout(ioExec, ocrWriter, "{\"id\":\"boot\",\"cmd\":\"ping\"}", handshakeDeadline);
            pong = ShizukuOcrProcessSupport.readLineBeforeDeadline(ocrReadExecutor, ocrReader, handshakeDeadline, "handshake");
        } catch (Exception ignored) {
        }
        if (pong == null || (!pong.contains("\"pong\"") && !pong.contains("\"ok\":true") && !pong.contains("\"ok\": true"))) {
            String err = ShizukuOcrProcessSupport.snapshotStderr(ocrStderrRing);
            stopOcrDaemon(false);
            throw new IllegalStateException("Native OCR handshake failed" + (err.isEmpty() ? "" : ": " + err));
        }
    }

    private void stopOcrDaemon(boolean graceful) {
        final java.lang.Process proc;
        final BufferedWriter writer;
        final ExecutorService exec;
        synchronized (ocrLock) {
            proc = ocrDaemon;
            writer = ocrWriter;
            exec = ocrReadExecutor;
            ocrReadExecutor = null;
            ocrDaemon = null;
            ocrWriter = null;
            ocrReader = null;
        }
        ShizukuOcrProcessSupport.shutdownDaemon(proc, writer, exec, graceful);
    }

    static File resolveSafeOcrTarget(String subDir, String name) {
        return resolveSafeOcrTarget(new File(WORK_ROOT), subDir, name);
    }

    static File resolveSafeOcrTarget(File workRoot, String subDir, String name) {
        String cleanSub = subDir == null ? "" : subDir.trim();
        if (!cleanSub.isEmpty()) {
            if (".".equals(cleanSub) || "..".equals(cleanSub) || cleanSub.contains("..") ||
                    !SAFE_NAME.matcher(cleanSub).matches()) {
                throw new SecurityException("Invalid OCR sub-directory");
            }
        }
        String cleanName = name == null ? "" : name.trim();
        if (cleanName.isEmpty() || ".".equals(cleanName) || "..".equals(cleanName) ||
                cleanName.contains("..") || !SAFE_NAME.matcher(cleanName).matches()) {
            throw new SecurityException("Invalid OCR file name");
        }
        File dir = cleanSub.isEmpty() ? workRoot : new File(workRoot, cleanSub);
        File target = new File(dir, cleanName);
        try {
            String rootCanonical = workRoot.getCanonicalPath();
            String targetCanonical = target.getCanonicalPath();
            String rootPrefix = rootCanonical.endsWith(File.separator) ? rootCanonical : rootCanonical + File.separator;
            if (!targetCanonical.startsWith(rootPrefix)) {
                throw new SecurityException("OCR target path escapes work root");
            }
        } catch (java.io.IOException e) {
            throw new SecurityException("Cannot verify canonical OCR target path", e);
        }
        return target;
    }

    private static boolean matchesFileSha(File file, String expectedSha) {
        if (!file.isFile()) return false;
        try (FileInputStream in = new FileInputStream(file)) {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) >= 0) {
                if (n > 0) md.update(buf, 0, n);
            }
            return toHex(md.digest()).equals(expectedSha);
        } catch (Exception ignored) {
            return false;
        }
    }

    private static String toHex(byte[] digest) {
        StringBuilder sb = new StringBuilder(digest.length * 2);
        for (byte b : digest) {
            sb.append(String.format(Locale.US, "%02x", b & 0xFF));
        }
        return sb.toString();
    }

    private static boolean isProcessAlive(java.lang.Process p) {
        try { p.exitValue(); return false; } catch (IllegalThreadStateException alive) { return true; }
    }
}
