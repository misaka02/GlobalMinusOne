package com.example.globalminusone.browser;

import android.app.ActivityManager;
import android.app.ActivityOptions;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.net.Uri;
import android.os.Build;
import android.os.Process;
import android.os.SystemClock;
import android.util.Log;
import android.view.InputDevice;
import android.view.InputEvent;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.Surface;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/** Runs the installed browser on an owned display. Browser storage always stays inside Chrome. */
public final class PrivilegedChromeEngine {
    private static final Set<String> CHROME = new HashSet<>(Arrays.asList(
            "com.android.chrome", "com.chrome.beta", "com.chrome.dev", "com.chrome.canary"));
    private final EmbeddedLaunchGate launchGate = new EmbeddedLaunchGate();
    private final Context ownerContext;
    private final boolean privileged;
    private VirtualDisplay virtualDisplay;
    private Surface surface;
    private ChromeParkingSurface parkingSurface;
    private boolean outputSuspended;
    private boolean geometryUncertain;
    private String chromePackage;
    private android.content.ComponentName appComponent;
    private boolean chromeRoute;
    private boolean chromeNativeHome;
    private boolean appIsolatedTask = true;
    private int borrowedTaskId = -1;
    private int appFlags;
    private String lastError = "";
    private Context shellContext;
    private int width, height;
    private int canvasDensity;
    private long lastContact;
    private long openedAt;
    private final EmbeddedTaskPresence taskPresence = new EmbeddedTaskPresence();
    private static final String SESSION_EXTRA = "com.example.globalminusone.CHROME_SESSION";
    private String launchSession;
    private final Set<Integer> preexistingTaskIds = new HashSet<>();
    private final EmbeddedOwnedTasks ownedTasks = new EmbeddedOwnedTasks();
    private ChromeTaskAnchor taskAnchor;
    private EmbeddedTaskCloseState closingTasks;
    private final java.util.List<EmbeddedTaskCloseState.Result> unconfirmedCloses = new java.util.ArrayList<>();
    private static final int MAX_UNCONFIRMED_CLOSES = 16;
    private static final String TASK_CLEANUP_PENDING = "本次窗口任务/最近任务回收尚未确认；已保留会话归属记录";
    private long truncatedUnconfirmedCloses;
    private final EmbeddedExternalOverlayMonitor externalOverlays = new EmbeddedExternalOverlayMonitor();
    private int targetUid = -1;
    public PrivilegedChromeEngine(Context context, boolean privileged) {
        this.ownerContext = context;
        this.privileged = privileged;
    }
    private static int optionalFlag(String name) {
        try { return DisplayManager.class.getField(name).getInt(null); }
        catch (ReflectiveOperationException ignored) { return 0; }
    }
    private Context displayContext() throws Exception {
        if (!privileged) return ownerContext;
        if (shellContext != null) return shellContext;
        // createPackageContext alone inherits the app's base/op package; Android then
        // correctly rejects that package for this shell-UID process. Build a fresh
        // context from the actual Shell LoadedApk instead of changing/bypassing a UID.
        Context packaged = ownerContext.createPackageContext("com.android.shell", Context.CONTEXT_IGNORE_SECURITY);
        Class<?> impl = Class.forName("android.app.ContextImpl");
        java.lang.reflect.Field packageInfo = impl.getDeclaredField("mPackageInfo");
        packageInfo.setAccessible(true);
        Class<?> threadType = Class.forName("android.app.ActivityThread");
        Object thread = threadType.getMethod("currentActivityThread").invoke(null);
        Method create = impl.getDeclaredMethod("createAppContext", threadType, packageInfo.getType());
        create.setAccessible(true);
        shellContext = (Context) create.invoke(null, thread, packageInfo.get(packaged));
        if (!"com.android.shell".equals(shellContext.getPackageName()))
            throw new SecurityException("Shell context attribution could not be established");
        return shellContext;
    }
    private static void size(int width, int height, int density) {
        if (width < 64 || height < 64 || width > 4096 || height > 4096 || (long) width * height > 8_388_608 || density < 72 || density > 640)
            throw new IllegalArgumentException("Display size or density exceeds the supported range");
    }
    static String checkedUrl(String value) {
        if (value == null || value.trim().isEmpty()) return "about:blank";
        if (value.length() > 8192 || value.chars().anyMatch(c -> c < 32 || c == 127)) throw new IllegalArgumentException("Invalid URL");
        Uri uri = Uri.parse(value);
        String scheme = uri.getScheme();
        if (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme) && !"about:blank".equals(value))
            throw new IllegalArgumentException("Only http, https and about:blank can be opened");
        return value;
    }
    @FunctionalInterface
    interface OpenSurfaceBody<S> {
        String run(java.util.function.Consumer<S> adoptSurface) throws Exception;
    }

    /** Enforces single-owner Surface consumption across validation, adoption, and failure paths. */
    static <S> String consumeOpenSurface(
            S target,
            java.util.function.Consumer<S> release,
            OpenSurfaceBody<S> body) throws Exception {
        try (EmbeddedSurfaceInput<S> incoming = new EmbeddedSurfaceInput<>(target, release)) {
            return body.run(adopted -> {
                if (adopted != target) throw new IllegalArgumentException("Unexpected surface adopted");
                incoming.transfer();
            });
        }
    }

    public synchronized String open(Surface target, int width, int height, int density, String pkg, String url) throws Exception {
        return consumeOpenSurface(target, Surface::release, adopt -> {
            if (!CHROME.contains(pkg)) throw new SecurityException("Only an installed Chrome channel may be embedded");
            adopt.accept(target);
            return openWindow(target, width, height, density, pkg, url, null);
        });
    }
    public synchronized String openApp(Surface target, int width, int height, int density, android.content.ComponentName component) throws Exception {
        return consumeOpenSurface(target, Surface::release, adopt -> {
            if (component == null) throw new IllegalArgumentException("Missing explicit app component");
            android.content.ComponentName resolved = CHROME.contains(component.getPackageName())
                    ? new android.content.ComponentName(component.getPackageName(), "org.chromium.chrome.browser.ChromeTabbedActivity")
                    : component;
            adopt.accept(target);
            return openWindow(target, width, height, density, resolved.getPackageName(), "about:blank", resolved);
        });
    }
    private synchronized String openWindow(Surface target, int width, int height, int density, String pkg, String url,
            android.content.ComponentName component) throws Exception {
        return consumeOpenSurface(target, Surface::release, adopt -> {
            size(width, height, density); checkedUrl(url);
            if (target == null || !target.isValid()) throw new IllegalArgumentException("Browser surface is unavailable");
            if (ownerContext.getApplicationInfo().uid / 100000 != 0) throw new IllegalStateException("This backend has not yet verified work-profile browser isolation");
            if (!privileged) throw new SecurityException("应用小窗需要已授权的 Shizuku 或 Root；未启动外部应用");
            if (launchGate.isOpening()) throw new IllegalStateException("Window launch is already in progress");
            close();
            if (taskAnchor != null || borrowedTaskId > 0) throw new IllegalStateException("上次小窗或借用任务回收尚未确认；未再次启动应用");
            closingTasks = null;
            long attempt = launchGate.begin();
            this.chromePackage = pkg; this.width = width; this.height = height; this.canvasDensity = density;
            this.chromeRoute = CHROME.contains(pkg);
            this.chromeNativeHome = chromeRoute && component != null;
            this.appComponent = chromeRoute ? null : component;
            this.borrowedTaskId = -1;
            this.appIsolatedTask = true;
            launchSession = java.util.UUID.randomUUID().toString();
            try {
                Context context = displayContext();
                android.content.ComponentName tabbed = chromeRoute ? new android.content.ComponentName(chromePackage,
                        "org.chromium.chrome.browser.ChromeTabbedActivity") : appComponent;
                android.content.pm.ActivityInfo info = context.getPackageManager().getActivityInfo(tabbed, 0);
                targetUid = info.applicationInfo.uid;
                boolean resizable = EmbeddedAppDisplaySupport.isActivityResizable(info);
                if (chromeRoute && chromeNativeHome && !EmbeddedAppDisplaySupport.isChromeAppRouteSupported(context, chromePackage, info, resizable)) {
                    chromeRoute = false; chromeNativeHome = false; appComponent = component;
                    info = context.getPackageManager().getActivityInfo(component, 0);
                    resizable = EmbeddedAppDisplaySupport.isActivityResizable(info);
                }
                if (chromeRoute && !chromeNativeHome) {
                    int major = EmbeddedBrowserVersion.major(context.getPackageManager().getPackageInfo(chromePackage, 0).versionName);
                    ChromeLaunchPlan.requireBrowser(Build.VERSION.SDK_INT, major, info.launchMode, info.enabled && info.exported, resizable);
                } else if (!chromeRoute) {
                    appIsolatedTask = EmbeddedAppLaunchPlan.supportsIsolatedTask(info.launchMode, info.documentLaunchMode, resizable);
                    appFlags = EmbeddedAppLaunchPlan.genericFlags(Build.VERSION.SDK_INT, info.launchMode, info.documentLaunchMode, info.enabled && info.exported, resizable);
                }
                if (!context.getPackageManager().hasSystemFeature(PackageManager.FEATURE_ACTIVITIES_ON_SECONDARY_DISPLAYS))
                    throw new IllegalStateException("Device does not support activities on secondary displays");
                // The API-only probe uses a private display. Authorized embedding must also
                // admit the user's IME UID; PUBLIC therefore needs explicit destroy-on-close.
                int flags = DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY;
                if (privileged) {
                    int trusted = optionalFlag("VIRTUAL_DISPLAY_FLAG_TRUSTED");
                    if (trusted == 0) throw new IllegalStateException("Trusted secondary display API is unavailable");
                    int destroy = optionalFlag("VIRTUAL_DISPLAY_FLAG_DESTROY_CONTENT_ON_REMOVAL");
                    if (destroy == 0) throw new IllegalStateException("Safe browser display removal API is unavailable");
                    flags |= trusted | DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC | destroy;
                    // Preserve the remote focused editor while a physical touch first
                    // passes through the host display on its way to this surface.
                    flags |= optionalFlag("VIRTUAL_DISPLAY_FLAG_OWN_FOCUS");
                }
                adopt.accept(target);
                surface = target;
                virtualDisplay = ((DisplayManager) context.getSystemService(Context.DISPLAY_SERVICE)).createVirtualDisplay(
                        "GlobalMinusOne-Chrome-" + Process.myPid(), width, height, density, target, flags);
                if (virtualDisplay == null) throw new IllegalStateException("Android did not create the browser display");
                // Server links the owner's lifetime Binder. Time without a host
                // heartbeat is not permission loss and must not retire this task.
                openedAt = lastContact = SystemClock.elapsedRealtime();
                int displayId = virtualDisplay.getDisplay().getDisplayId();
                EmbeddedAppDisplaySupport.configureImeBestEffort(displayId);
                taskAnchor = EmbeddedAppDisplaySupport.createAnchorForWindow(
                        displayId, width, height, chromeRoute && !chromeNativeHome, chromeRoute || appIsolatedTask);
                EmbeddedAppDisplaySupport.collectPreexistingTasks(context, preexistingTaskIds, chromeRoute && !chromeNativeHome);
                if (!launchGate.isCurrent(attempt)) throw new IllegalStateException("Window launch was cancelled");
                int existingTask = (!chromeRoute && !appIsolatedTask)
                        ? EmbeddedAppDisplaySupport.findExistingTopLevelTaskId(context, appComponent)
                        : EmbeddedAppDisplaySupport.TASK_NONE;
                if (existingTask == EmbeddedAppDisplaySupport.TASK_UNSAFE_OR_AMBIGUOUS)
                    throw new IllegalStateException("该应用当前在主屏有多个任务或处于分屏中，暂不支持无损切入小窗");
                if (existingTask > 0) {
                    borrowedTaskId = existingTask;
                    if (!EmbeddedAppDisplaySupport.moveTaskToDisplay(existingTask, displayId)) {
                        borrowedTaskId = -1;
                        throw new IllegalStateException("系统未允许将现有应用任务移入小窗，未改动原窗口");
                    }
                } else launch(checkedUrl(url), true);
                long deadline = SystemClock.elapsedRealtime() + 8_000;
                ActivityManager.RunningTaskInfo task;
                while (true) {
                    if (!launchGate.isCurrent(attempt)) throw new IllegalStateException("Window launch was cancelled");
                    task = findOwnedTask(context);
                    if (task != null || SystemClock.elapsedRealtime() >= deadline) break;
                    if (((chromeRoute && !chromeNativeHome) || appIsolatedTask) && hasEscapedLaunch(context)) {
                        throw new IllegalStateException("应用未进入面板显示区域，已结束本次窗口；没有外部启动回退");
                    }
                    wait(100);
                }
                if (task == null) throw new IllegalStateException(chromeRoute
                        ? "Chrome 未提供可用新窗口，可能达到其多实例上限（部分版本为20个窗口）。请检查 Chrome 自身窗口列表；未删除旧窗口或个人数据"
                        : "未确认应用小窗任务；已释放本次显示区域，请检查应用兼容性");
                lastError = "";
                launchGate.finish(attempt);
                return status();
            } catch (Exception failure) {
                String originalFailure = failureMessage(failure);
                if (launchGate.isCurrent(attempt)) { lastError = originalFailure; close(); }
                if (failure instanceof InterruptedException) Thread.currentThread().interrupt();
                throw new IllegalStateException(originalFailure, failure);
            } finally { launchGate.finish(attempt); }
        });
    }
    private void launch(String url, boolean initial) throws Exception {
        if (virtualDisplay == null) throw new IllegalStateException("Chrome display is closed");
        Context context = displayContext();
        int displayId = virtualDisplay.getDisplay().getDisplayId();
        ActivityManager.RunningTaskInfo owned = initial ? null : findOwnedTask(context);
        boolean rootVerified = taskAnchor != null && taskAnchor.verified();
        boolean chromeDirectApp = chromeRoute && chromeNativeHome && taskAnchor == null;
        ChromeLaunchPlan plan = null;
        if (chromeRoute && !chromeDirectApp) plan = chromeNativeHome
                ? ChromeLaunchPlan.forAppWindow(initial, displayId, owned == null ? -1 : EmbeddedTaskInfo.taskId(owned), rootVerified)
                : ChromeLaunchPlan.create(initial, displayId, owned == null ? -1 : EmbeddedTaskInfo.taskId(owned), rootVerified);
        else EmbeddedAppLaunchPlan.requireTargetDisplay(displayId, true);
        Intent intent = chromeDirectApp
                ? EmbeddedAppDisplaySupport.buildChromeDirectAppIntent(context, chromePackage, ownerContext.getPackageName(), SESSION_EXTRA, launchSession)
                : chromeRoute ? (plan.nativeHome ? new Intent() :
                new Intent(Intent.ACTION_VIEW, Uri.parse(url)).setPackage(chromePackage)
                        .addCategory(Intent.CATEGORY_BROWSABLE))
                : EmbeddedAppDisplaySupport.buildAppLaunchIntent(context, appComponent, appFlags, SESSION_EXTRA, launchSession);
        if (chromeRoute && !chromeDirectApp) intent.putExtra(SESSION_EXTRA, launchSession);
        if (privileged && chromeRoute && !chromeDirectApp) {
            android.content.ComponentName tabbed = new android.content.ComponentName(chromePackage,
                    "org.chromium.chrome.browser.ChromeTabbedActivity");
            android.content.pm.ActivityInfo info = context.getPackageManager().getActivityInfo(tabbed, 0);
            if (!info.enabled || !info.exported || info.launchMode != 4)
                throw new IllegalStateException("This Chrome version does not expose an isolated multi-instance tabbed activity");
            intent.setComponent(tabbed);
        }
        int resolveFlags = (chromeRoute && !chromeDirectApp) ? PackageManager.MATCH_DEFAULT_ONLY : 0;
        if (context.getPackageManager().resolveActivity(intent, resolveFlags) == null) {
            throw new IllegalStateException((chromeRoute && !chromeDirectApp)
                    ? "The selected Chrome application cannot handle this URL"
                    : "应用入口不可启动，请检查应用是否已停用");
        }
        if (chromeRoute && plan != null) {
            intent.setFlags(plan.flags);
            intent.putExtra(ChromeLaunchPlan.PREFER_NEW, plan.preferNew);
            intent.putExtra(ChromeLaunchPlan.CREATE_NEW_TAB, plan.createNewTab);
            intent.putExtra(android.provider.Browser.EXTRA_APPLICATION_ID, ownerContext.getPackageName());
            if (initial) intent.putExtra(ChromeLaunchPlan.WINDOW_ID, -1);
        }
        if (chromeRoute && !chromeNativeHome && Build.VERSION.SDK_INT >= 29
                && !((ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE)).isActivityStartAllowedOnDisplay(context, displayId, intent))
            throw new SecurityException("Android/Chrome refused cross-app display embedding; no full-screen fallback was launched");
        ActivityOptions launchOptions = ActivityOptions.makeBasic().setLaunchDisplayId(displayId);
        if (taskAnchor != null) taskAnchor.bind(launchOptions);
        if (privileged && chromeRoute && !initial) {
            if (owned == null) throw new IllegalStateException("The owned Chrome task is no longer available");
            Method selectTask = ActivityOptions.class.getMethod("setLaunchTaskId", int.class);
            selectTask.setAccessible(true); selectTask.invoke(launchOptions, plan.taskId);
        }
        android.os.Bundle options = launchOptions.toBundle();
        EmbeddedAppDisplaySupport.startFromAuthorizedProcess(intent, options);
        lastContact = SystemClock.elapsedRealtime();
    }
    private ActivityManager.RunningTaskInfo findOwnedTask(Context context) throws Exception {
        if (virtualDisplay == null) return null;
        int displayId = virtualDisplay.getDisplay().getDisplayId();
        if (taskAnchor != null) {
            for (ActivityManager.RunningTaskInfo task : taskAnchor.children()) {
                int taskDisplay = EmbeddedAppDisplaySupport.readDisplayId(task);
                if (!preexistingTaskIds.contains(EmbeddedTaskInfo.taskId(task)) && taskDisplay == displayId) {
                    ownedTasks.observe(EmbeddedTaskInfo.taskId(task), false, true, false);
                    if (EmbeddedAppDisplaySupport.matchesPackage(task, chromePackage)) return task;
                }
            }
        }
        if (!chromeRoute || chromeNativeHome) {
            ActivityManager.RunningTaskInfo direct = EmbeddedAppDisplaySupport.findTaskOnDisplay(context, displayId, chromePackage);
            if (direct != null) {
                int id = EmbeddedTaskInfo.taskId(direct);
                if (!preexistingTaskIds.contains(id)) {
                    ownedTasks.observe(id, false, taskAnchor != null, false);
                } else {
                    borrowedTaskId = id;
                }
                return direct;
            }
        }
        return null;
    }
    private boolean hasEscapedLaunch(Context context) {
        int expected = virtualDisplay.getDisplay().getDisplayId();
        ActivityManager am = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
        if (am == null) return false;
        java.util.List<ActivityManager.RunningTaskInfo> tasks = am.getRunningTasks(128);
        if (tasks == null) return false;
        boolean escaped = false;
        for (ActivityManager.RunningTaskInfo task : tasks) {
            if (isMarkedTask(task)) {
                int taskDisplay = EmbeddedAppDisplaySupport.readDisplayId(task);
                if (taskDisplay >= 0 && taskDisplay != expected) escaped = true;
            }
        }
        return escaped;
    }
    private boolean isMarkedTask(ActivityManager.RunningTaskInfo task) {
        return ChromeTaskOwnership.belongsToSession(launchSession,
                EmbeddedTaskInfo.baseIntent(task) == null ? null : EmbeddedTaskInfo.baseIntent(task).getStringExtra(SESSION_EXTRA), preexistingTaskIds.contains(EmbeddedTaskInfo.taskId(task)),
                chromePackage, task.baseActivity == null ? null : task.baseActivity.getPackageName());
    }
    private void removeOwnedTasks() {
        if (!privileged || launchSession == null) return;
        if (closingTasks == null) closingTasks = new EmbeddedTaskCloseState(
                launchSession, chromePackage, preexistingTaskIds, ownedTasks.snapshot());
        EmbeddedTaskCloseState.Result result = closingTasks.verify(
                new EmbeddedTaskCleanupPort(this::displayContext, SESSION_EXTRA, preexistingTaskIds, taskAnchor));
        if (!result.confirmed() && (lastError.isEmpty() || TASK_CLEANUP_PENDING.equals(lastError)))
            lastError = TASK_CLEANUP_PENDING;
        else if (TASK_CLEANUP_PENDING.equals(lastError)) lastError = "";
    }
    /** Immutable evidence survives display release and subsequent independent launches. */
    public synchronized java.util.List<EmbeddedTaskCloseState.Result> unconfirmedTaskCloses() {
        return java.util.Collections.unmodifiableList(new java.util.ArrayList<>(unconfirmedCloses));
    }
    public synchronized long truncatedUnconfirmedTaskCloses() { return truncatedUnconfirmedCloses; }
    public synchronized EmbeddedTaskCloseState.Result closeResult() {
        return closingTasks == null ? null : closingTasks.result();
    }
    /** Verify the original child, then hide its owned organizer root without moving the child. */
    private void setOwnTaskHidden(boolean hidden) throws Exception {
        ActivityManager.RunningTaskInfo task = findOwnedTask(displayContext());
        if (task == null) throw new IllegalStateException("本次应用任务已退出");
        if (taskAnchor == null) return;
        try {
            taskAnchor.setPresentationHidden(hidden);
        } catch (Exception anchorFailure) {
            lastError = "根任务隐藏状态切换降级：" + failureMessage(anchorFailure);
        }
    }
    /** Change presentation only; never relaunches, reparents or removes the owned app task. */
    private void replaceOutput(Surface target, boolean hidden) throws Exception {
        EmbeddedOutputTransition.replace(target, hidden, new EmbeddedOutputTransition.Port<Surface>() {
            @Override public void setTaskHidden(boolean value) throws Exception {
                setOwnTaskHidden(value);
                outputSuspended = value;
            }
            @Override public void installOutput(Surface output) {
                virtualDisplay.setSurface(output);
                // Record the accepted output before unhide can fail. Even on an
                // operation error, close/retry still owns the actual VD Surface.
                Surface previous = surface;
                surface = hidden ? null : output;
                if (previous != null && previous != output) previous.release();
            }
        });
    }
    public synchronized String outputSurface(Surface target, int width, int height, int density) throws Exception {
        // Calling this method consumes the input, even when validation or a later
        // unhide fails. Only an output actually accepted by the VD stays owned.
        try (EmbeddedSurfaceInput<Surface> incoming = new EmbeddedSurfaceInput<>(target, Surface::release)) {
            try {
                if (virtualDisplay == null) throw new IllegalStateException("应用显示区域已关闭");
                if (target == null) {
                    if (parkingSurface != null && !parkingSurface.matchesSize(this.width, this.height)) {
                        try { parkingSurface.close(); }
                        catch (Exception closeErr) {
                            Log.w("GmoChromeEngine", "Parking surface close failed: " + failureMessage(closeErr));
                        }
                        parkingSurface = null;
                    }
                    if (parkingSurface == null) parkingSurface = new ChromeParkingSurface(this.width, this.height);
                    // Keep the same display powered at identical buffer dimensions while parked.
                    replaceOutput(parkingSurface.surface(), true);
                } else {
                    size(width, height, density);
                    if (geometryUncertain) restoreCommittedGeometry();
                    if (!target.isValid()) throw new IllegalArgumentException("恢复的 Surface 尚不可用");
                    if (width != this.width || height != this.height || density != canvasDensity)
                        throw new IllegalArgumentException("输出尺寸与已确认画布不同，请先完成画布调整");
                    replaceOutput(target, false);
                }
                lastContact = SystemClock.elapsedRealtime(); return status();
            } finally {
                // installOutput records this before unhide can throw. The Binder
                // receiver must not release that accepted Surface on an error reply.
                if (target != null && surface == target) incoming.transfer();
            }
        }
    }
    /** Same VD/task/token. Android delivers its ordinary size/configuration change. */
    public synchronized String resize(int width, int height, int density) throws Exception {
        size(width, height, density);
        if (virtualDisplay == null || (taskAnchor != null && !taskAnchor.verified()))
            throw new IllegalStateException("本次应用显示区域暂不可用，连接仍保留");
        if (geometryUncertain) restoreCommittedGeometry();
        final int oldWidth = this.width, oldHeight = this.height, oldDensity = canvasDensity;
        if (width == oldWidth && height == oldHeight && density == oldDensity) return geometryStatus();
        geometryUncertain = true;
        try {
            EmbeddedDisplayResizeTransaction.replace(
                    new EmbeddedDisplayResizeTransaction.Geometry(oldWidth, oldHeight, oldDensity),
                    new EmbeddedDisplayResizeTransaction.Geometry(width, height, density),
                    new EmbeddedDisplayResizeTransaction.Port() {
                        @Override public void resizeDisplay(EmbeddedDisplayResizeTransaction.Geometry geometry) {
                            virtualDisplay.resize(geometry.width, geometry.height, geometry.density);
                            awaitDisplayGeometry(geometry.width, geometry.height, geometry.density);
                        }
                        @Override public void resizeRoot(EmbeddedDisplayResizeTransaction.Geometry geometry) throws Exception {
                            if (taskAnchor != null) taskAnchor.configureCanvasBounds(geometry.width, geometry.height);
                        }
                    });
            this.width = width; this.height = height; canvasDensity = density;
            geometryUncertain = false;
            lastContact = SystemClock.elapsedRealtime();
            return geometryStatus();
        } catch (EmbeddedDisplayResizeTransaction.Failure failure) {
            geometryUncertain = !failure.rollbackConfirmed;
            throw new IllegalStateException(geometryUncertain
                    ? "画布调整及回退暂未确认，已暂停输入并保留会话；请重试显示"
                    : "画布调整未完成，已恢复原尺寸并保留会话", failure);
        }
    }
    private String geometryStatus() {
        return "display=" + virtualDisplay.getDisplay().getDisplayId() + "; size=" + width + "x" + height + "; density=" + canvasDensity;
    }
    private void restoreCommittedGeometry() throws Exception {
        geometryUncertain = true;
        virtualDisplay.resize(width, height, canvasDensity);
        awaitDisplayGeometry(width, height, canvasDensity);
        if (taskAnchor != null) taskAnchor.configureCanvasBounds(width, height);
        geometryUncertain = false;
    }
    @SuppressWarnings("deprecation")
    private void awaitDisplayGeometry(int width, int height, int density) {
        long deadline = SystemClock.uptimeMillis() + 800;
        android.util.DisplayMetrics actual = new android.util.DisplayMetrics();
        do {
            virtualDisplay.getDisplay().getRealMetrics(actual);
            if (actual.widthPixels == width && actual.heightPixels == height && actual.densityDpi == density) return;
            SystemClock.sleep(20);
        } while (SystemClock.uptimeMillis() < deadline);
        throw new IllegalStateException("系统尚未确认新的显示器尺寸");
    }
    private static final int INJECT_MODE_WAIT_FOR_RESULT = 1;
    private static final int INJECT_MODE_WAIT_FOR_FINISH = 2;
    private Method cachedSetDisplayId;
    private Object cachedInputManager;
    private Method cachedInjectInputEvent;

    private void ensureInputInjectionHandles() throws Exception {
        if (cachedSetDisplayId == null) {
            cachedSetDisplayId = InputEvent.class.getMethod("setDisplayId", int.class);
        }
        if (cachedInputManager == null || cachedInjectInputEvent == null) {
            Class<?> type;
            try { type = Class.forName("android.hardware.input.InputManagerGlobal"); }
            catch (ClassNotFoundException ignored) { type = Class.forName("android.hardware.input.InputManager"); }
            cachedInputManager = type.getMethod("getInstance").invoke(null);
            cachedInjectInputEvent = type.getMethod("injectInputEvent", InputEvent.class, int.class);
        }
    }

    static int resolveInjectMode(int actionMasked, boolean isMotionEvent) {
        // Continuous ACTION_MOVE uses WAIT_FOR_RESULT (still verifies channel acceptance without
        // stalling the Binder thread on full target-app draw); discrete & key events wait for finish.
        return (isMotionEvent && actionMasked == MotionEvent.ACTION_MOVE)
                ? INJECT_MODE_WAIT_FOR_RESULT
                : INJECT_MODE_WAIT_FOR_FINISH;
    }

    private void inject(InputEvent event) throws Exception {
        if (!privileged) throw new SecurityException("Direct input requires an explicitly authorized Shizuku or Root backend");
        if (virtualDisplay == null) throw new IllegalStateException("Chrome display is closed");
        ensureInputInjectionHandles();
        cachedSetDisplayId.invoke(event, virtualDisplay.getDisplay().getDisplayId());
        int mode = (event instanceof MotionEvent)
                ? resolveInjectMode(((MotionEvent) event).getActionMasked(), true)
                : INJECT_MODE_WAIT_FOR_FINISH;
        boolean accepted = (Boolean) cachedInjectInputEvent.invoke(cachedInputManager, event, mode);
        if (!accepted) throw new IllegalStateException("Android rejected input for the owned Chrome display");
        lastContact = SystemClock.elapsedRealtime();
    }
    public synchronized String touch(MotionEvent event) throws Exception {
        if (event == null) throw new IllegalArgumentException("Missing browser touch event");
        if (geometryUncertain) throw new IllegalStateException("画布尺寸尚待确认，未向应用发送触摸");
        int action = event.getActionMasked();
        if (event.getPointerCount() < 1 || event.getPointerCount() > 5 || !(action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_MOVE ||
                action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_POINTER_DOWN || action == MotionEvent.ACTION_POINTER_UP || action == MotionEvent.ACTION_CANCEL))
            throw new IllegalArgumentException("Unsupported browser touch event");
        for (int i = 0; i < event.getPointerCount(); i++) {
            if (!Float.isFinite(event.getX(i)) || !Float.isFinite(event.getY(i)) || event.getX(i) < -1 || event.getY(i) < -1 || event.getX(i) > width + 1 || event.getY(i) > height + 1)
                throw new IllegalArgumentException("Touch is outside the owned browser surface");
        }
        event.setSource(InputDevice.SOURCE_TOUCHSCREEN); inject(event); return "accepted";
    }
    public synchronized String back() throws Exception {
        long now = SystemClock.uptimeMillis();
        KeyEvent down = new KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK, 0);
        down.setSource(InputDevice.SOURCE_KEYBOARD);
        KeyEvent up = new KeyEvent(now, now, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK, 0);
        up.setSource(InputDevice.SOURCE_KEYBOARD);
        inject(down);
        inject(up); return "accepted";
    }
    public synchronized String command(ChromeCommand command) throws Exception {
        if (!chromeRoute) throw new IllegalStateException("此应用仅支持原生触摸与返回，不发送 Chrome 快捷键");
        if (findOwnedTask(displayContext()) == null) throw new IllegalStateException("本次 Chrome 窗口已退出；未向其它任务发送按键");
        long now = SystemClock.uptimeMillis();
        inject(new KeyEvent(now, now, KeyEvent.ACTION_DOWN, command.keyCode, 0, command.metaState));
        inject(new KeyEvent(now, now, KeyEvent.ACTION_UP, command.keyCode, 0, command.metaState));
        return "accepted";
    }
    public synchronized String navigate(String url) throws Exception {
        if (!chromeRoute) throw new IllegalStateException("通用应用窗口没有网址导航接口");
        launch(checkedUrl(url), false); return status();
    }
    public synchronized String status() {
        return status(false);
    }
    public synchronized String heartbeatStatus() { return status(true); }
    private String status(boolean heartbeat) {
        if (launchGate.isOpening()) return "opening";
        if (geometryUncertain && virtualDisplay != null)
            return "output_unavailable: 画布回退尚待确认，输入已暂停，会话仍保留；请重试显示";
        if (privileged && virtualDisplay != null && SystemClock.elapsedRealtime() - openedAt > 2_000) {
            try {
                boolean escaped = (taskAnchor != null && !taskAnchor.verified())
                        || (taskAnchor == null && chromeRoute && !chromeNativeHome)
                        || (((chromeRoute && !chromeNativeHome) || appIsolatedTask) && hasEscapedLaunch(displayContext()));
                if (escaped) {
                    return "output_unavailable: 暂不能确认原任务归属，已保留会话；请重试显示或明确关闭";
                }
                boolean missing = findOwnedTask(displayContext()) == null;
                long now = SystemClock.elapsedRealtime();
                // A resize can recreate Chrome's Activity while its owned root
                // remains valid. Require persistent absence before classing it as exit.
                if (taskPresence.observe(!missing, heartbeat, now)) {
                    return "output_unavailable: 暂未找到原应用画面，已保留会话；请重试显示或明确关闭";
                }
            } catch (Exception failure) {
                taskPresence.reset();
                // An IPC/snapshot failure is not proof that the task or grant died.
                // Keep the session; a later status read or explicit exit can resolve it.
                lastContact = SystemClock.elapsedRealtime();
                return "任务状态暂未确认，连接已保留：" + failureMessage(failure);
            }
        }
        if (privileged && virtualDisplay != null) {
            if (heartbeat && !outputSuspended)
                externalOverlays.sample(chromePackage, targetUid, virtualDisplay.getDisplay().getDisplayId());
            if (externalOverlays.hasPrimaryOverlay()) {
                lastContact = SystemClock.elapsedRealtime();
                return "external_overlay: 检测到当前应用在主屏另建了独立悬浮窗，无法无损移入小窗，也不会随小窗收纳";
            }
        }
        lastContact = SystemClock.elapsedRealtime();
        if (borrowedTaskId > 0 && lastError.startsWith("原应用任务")) return "closed: " + lastError;
        return virtualDisplay == null ? "closed" + (lastError.isEmpty() ? "" : ": " + lastError) +
                (unconfirmedCloses.isEmpty() && truncatedUnconfirmedCloses == 0 ? "" :
                        "; cleanup_unconfirmed=" + unconfirmedCloses.size() + "; cleanup_history_truncated=" + truncatedUnconfirmedCloses) :
                "display=" + virtualDisplay.getDisplay().getDisplayId() + "; uid=" + Process.myUid() + "; package=" + chromePackage + "; size=" + width + "x" + height;
    }
    /** Permanently prevent a late Binder OPEN from reviving a retired session. */
    public void retire() { launchGate.retire(); close(); }
    public synchronized void close() {
        launchGate.cancel(); notifyAll();
        externalOverlays.close(); targetUid = -1;
        outputSuspended = false;
        geometryUncertain = false;
        if (borrowedTaskId <= 0 && (!chromeRoute || chromeNativeHome) && virtualDisplay != null) {
            try {
                borrowedTaskId = EmbeddedAppDisplaySupport.detectPreexistingTaskOnDisplay(
                        displayContext(), virtualDisplay.getDisplay().getDisplayId(), chromePackage, preexistingTaskIds);
            } catch (Exception detectErr) {
                Log.w("GmoChromeEngine", "Preexisting task detection failed on close: " + failureMessage(detectErr));
            }
        }
        if (borrowedTaskId > 0 && virtualDisplay != null) {
            boolean restored = false;
            String restoreFailure = null;
            try {
                restored = EmbeddedAppDisplaySupport.restoreBorrowedTaskToDefaultDisplay(
                        displayContext(), borrowedTaskId, virtualDisplay.getDisplay().getDisplayId());
            } catch (Exception restoreErr) {
                restoreFailure = failureMessage(restoreErr);
                Log.w("GmoChromeEngine", "Borrowed task restore failed: " + restoreFailure);
            }
            if (!restored) {
                if (surface != null) {
                    try { virtualDisplay.setSurface(null); surface.release(); }
                    catch (Exception detachErr) {
                        Log.w("GmoChromeEngine", "Surface detach during borrowed-task retention failed: " + failureMessage(detachErr));
                    }
                    surface = null;
                }
                lastError = "原应用任务尚未确认迁回主屏，已保留显示区域以防关闭应用；请重试关闭"
                        + (restoreFailure == null ? "" : "（" + restoreFailure + "）");
                return;
            }
        }
        borrowedTaskId = -1;
        appIsolatedTask = true;
        removeOwnedTasks();
        if (taskAnchor != null) {
            try { taskAnchor.close(); taskAnchor = null; }
            catch (Exception failure) { lastError = "本次 Chrome 根任务回收未确认：" + failureMessage(failure); }
        }
        VirtualDisplay ownedDisplay = virtualDisplay; virtualDisplay = null;
        Surface ownedSurface = surface; surface = null;
        taskPresence.reset();
        appComponent = null;
        chromeNativeHome = false;
        try { if (ownedDisplay != null) ownedDisplay.release(); }
        catch (Exception failure) { lastError = "应用显示区域释放未确认：" + failureMessage(failure); }
        finally {
            // Destroy-on-removal may now have removed a root whose first delete
            // was temporarily rejected. Keep its token until removal is confirmed.
            if (taskAnchor != null) {
                try { taskAnchor.close(); taskAnchor = null; }
                catch (Exception failure) { lastError = "本次 Chrome 根任务回收仍未确认：" + failureMessage(failure); }
            }
            try { if (ownedSurface != null) ownedSurface.release(); }
            catch (Exception failure) { lastError = "应用 Surface 释放未确认：" + failureMessage(failure); }
            ChromeParkingSurface parked = parkingSurface; parkingSurface = null;
            try { if (parked != null) parked.close(); }
            catch (Exception failure) { lastError = "应用隐藏输出释放未确认：" + failureMessage(failure); }
            // Re-read running and retained recent tasks after destroy-on-removal.
            // Reused IDs require fresh ownership proof before another remove.
            removeOwnedTasks();
            if (closingTasks != null && !closingTasks.result().confirmed()) {
                EmbeddedTaskCloseState.Result result = closingTasks.result();
                boolean recorded = false;
                for (EmbeddedTaskCloseState.Result old : unconfirmedCloses)
                    if (old.session.equals(result.session)) { recorded = true; break; }
                if (!recorded) {
                    if (unconfirmedCloses.size() == MAX_UNCONFIRMED_CLOSES) {
                        // Diagnostic eviction does not confirm removal or authorize later retries.
                        unconfirmedCloses.remove(0); truncatedUnconfirmedCloses++;
                    }
                    unconfirmedCloses.add(result);
                }
            }
            preexistingTaskIds.clear(); ownedTasks.clear(); launchSession = null; chromePackage = null;
        }
    }
    static String failureMessage(Throwable error) {
        while (error instanceof InvocationTargetException && error.getCause() != null) error = error.getCause();
        String message = error.getMessage();
        return error.getClass().getSimpleName() + (message == null ? "" : ": " + message.substring(0, Math.min(800, message.length())));
    }
}
