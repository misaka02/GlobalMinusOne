package com.example.globalminusone.browser;

import android.app.ActivityManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import android.view.Display;
import android.view.WindowManager;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Set;

/** Display, task-discovery, and OEM-safe fallback helpers for generic embedded app windows. */
final class EmbeddedAppDisplaySupport {
    private static final String TAG = "GmoEmbeddedDisplay";
    static final int TASK_NONE = -1;
    static final int TASK_UNSAFE_OR_AMBIGUOUS = -2;
    private static final int WINDOWING_MODE_FULLSCREEN = 1;
    private static final int WINDOWING_MODE_MULTI_WINDOW = 6;
    private static final String CHROME_TABBED = "org.chromium.chrome.browser.ChromeTabbedActivity";

    private EmbeddedAppDisplaySupport() {}

    static boolean isActivityResizable(ActivityInfo info) {
        try {
            int resizeMode = info.getClass().getField("resizeMode").getInt(info);
            return Boolean.TRUE.equals(info.getClass().getMethod("isResizeableMode", int.class).invoke(null, resizeMode));
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            return true;
        }
    }

    static boolean matchesPackage(ActivityManager.RunningTaskInfo task, String pkg) {
        if (task == null || pkg == null || task.numActivities <= 0) return false;
        if (task.baseActivity != null && pkg.equals(task.baseActivity.getPackageName())) return true;
        return task.topActivity != null && pkg.equals(task.topActivity.getPackageName());
    }

    static int readDisplayId(ActivityManager.RunningTaskInfo task) {
        if (task == null) return -1;
        try {
            return task.getClass().getField("displayId").getInt(task);
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            return -1;
        }
    }

    private static boolean isTopLevelUnnestedTask(ActivityManager.RunningTaskInfo task) {
        int id = EmbeddedTaskInfo.taskId(task);
        int windowingMode = 0;
        try {
            Object config = task.getClass().getField("configuration").get(task);
            if (config != null) {
                Object winCfg = config.getClass().getField("windowConfiguration").get(config);
                if (winCfg != null) {
                    windowingMode = (Integer) winCfg.getClass().getMethod("getWindowingMode").invoke(winCfg);
                    if (windowingMode == WINDOWING_MODE_MULTI_WINDOW) return false;
                }
            }
        } catch (ReflectiveOperationException | RuntimeException err) {
            Log.d(TAG, "windowConfiguration probe unavailable: " + err.getClass().getSimpleName());
        }
        try {
            int parentId = task.getClass().getField("parentTaskId").getInt(task);
            if (parentId > 0 && parentId != id && windowingMode != WINDOWING_MODE_FULLSCREEN) return false;
        } catch (ReflectiveOperationException | RuntimeException err) {
            Log.d(TAG, "parentTaskId probe unavailable: " + err.getClass().getSimpleName());
        }
        return true;
    }

    private static ComponentName resolveTargetActivity(Context context, ComponentName requested) {
        try {
            ActivityInfo info = context.getPackageManager().getActivityInfo(requested, 0);
            if (info.targetActivity == null || info.targetActivity.isEmpty()) return null;
            String cls = info.targetActivity;
            if (cls.startsWith(".")) cls = info.packageName + cls;
            else if (cls.indexOf('.') < 0) cls = info.packageName + "." + cls;
            return new ComponentName(info.packageName, cls);
        } catch (Exception ignored) {
            return null;
        }
    }

    private static boolean matchesRequestedComponent(
            ActivityManager.RunningTaskInfo task, ComponentName requested, ComponentName aliasTarget) {
        if (task.baseActivity != null &&
                (requested.equals(task.baseActivity) || (aliasTarget != null && aliasTarget.equals(task.baseActivity)))) {
            return true;
        }
        Intent baseIntent = EmbeddedTaskInfo.baseIntent(task);
        ComponentName intentComp = baseIntent == null ? null : baseIntent.getComponent();
        return requested.equals(intentComp) || (aliasTarget != null && aliasTarget.equals(intentComp));
    }

    /**
     * Finds a unique top-level task matching [requested] on the default display.
     * Returns [TASK_NONE] if none exist, or [TASK_UNSAFE_OR_AMBIGUOUS] if moving could disturb
     * split-screen children, sibling document tasks, or multiple instances.
     */
    static int findExistingTopLevelTaskId(Context context, ComponentName requested) {
        if (requested == null) return TASK_NONE;
        ActivityManager am = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
        if (am == null) return TASK_NONE;
        ComponentName aliasTarget = resolveTargetActivity(context, requested);
        String pkg = requested.getPackageName();
        int pkgTasksOnDefault = 0;
        int exactMatchedId = TASK_NONE;
        int singleFullscreenId = TASK_NONE;
        List<ActivityManager.RunningTaskInfo> running = am.getRunningTasks(MAX_RUNNING_TASKS);
        boolean complete = running.size() < MAX_RUNNING_TASKS;
        for (ActivityManager.RunningTaskInfo task : running) {
            if (!matchesPackage(task, pkg) || readDisplayId(task) != Display.DEFAULT_DISPLAY) continue;
            pkgTasksOnDefault++;
            if (isTopLevelUnnestedTask(task)) {
                int id = EmbeddedTaskInfo.taskId(task);
                singleFullscreenId = id;
                if (matchesRequestedComponent(task, requested, aliasTarget)) exactMatchedId = id;
            }
        }
        if (pkgTasksOnDefault == 0) return complete ? TASK_NONE : TASK_UNSAFE_OR_AMBIGUOUS;
        if (pkgTasksOnDefault == 1) {
            if (exactMatchedId > 0) return exactMatchedId;
            if (singleFullscreenId > 0) return singleFullscreenId;
        }
        return TASK_UNSAFE_OR_AMBIGUOUS;
    }

    static ChromeTaskAnchor createAnchorForWindow(
            int displayId, int width, int height, boolean strictAnchor, boolean tryAnchor) throws Exception {
        if (strictAnchor) {
            ChromeTaskAnchor anchor = new ChromeTaskAnchor(displayId);
            anchor.configureCanvasBounds(width, height);
            return anchor;
        }
        if (!tryAnchor) return null;
        ChromeTaskAnchor anchor = null;
        try {
            anchor = new ChromeTaskAnchor(displayId);
            anchor.configureCanvasBounds(width, height);
            return anchor;
        } catch (Exception anchorFailure) {
            if (anchor != null) {
                try { anchor.close(); }
                catch (Exception closeErr) {
                    Log.w(TAG, "Failed to close abandoned task anchor: " + PrivilegedChromeEngine.failureMessage(closeErr));
                }
            }
            return null;
        }
    }

    static int detectPreexistingTaskOnDisplay(
            Context context, int displayId, String pkg, Set<Integer> preexistingTaskIds) {
        if (pkg == null) return -1;
        ActivityManager.RunningTaskInfo direct = findTaskOnDisplay(context, displayId, pkg);
        if (direct == null) return -1;
        int id = EmbeddedTaskInfo.taskId(direct);
        return preexistingTaskIds.contains(id) ? id : -1;
    }

    static ActivityManager.RunningTaskInfo findTaskOnDisplay(Context context, int displayId, String pkg) {
        ActivityManager am = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
        if (am == null) return null;
        for (ActivityManager.RunningTaskInfo task : am.getRunningTasks(128)) {
            if (matchesPackage(task, pkg) && readDisplayId(task) == displayId) return task;
        }
        return null;
    }

    static Object activityTaskManagerService() throws Exception {
        Class<?> manager = Class.forName(Build.VERSION.SDK_INT >= 29
                ? "android.app.ActivityTaskManager" : "android.app.ActivityManager");
        return manager.getMethod("getService").invoke(null);
    }

    static int findTopTaskIdOnDefaultDisplay(Context context, int excludeTaskId) {
        ActivityManager am = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
        if (am == null) return TASK_NONE;
        List<ActivityManager.RunningTaskInfo> running = am.getRunningTasks(MAX_RUNNING_TASKS);
        int firstFallbackId = TASK_NONE;
        for (ActivityManager.RunningTaskInfo task : running) {
            if (task == null || task.numActivities <= 0) continue;
            if (readDisplayId(task) != Display.DEFAULT_DISPLAY) continue;
            int id = EmbeddedTaskInfo.taskId(task);
            if (id <= 0 || id == excludeTaskId) continue;
            if (firstFallbackId == TASK_NONE) firstFallbackId = id;
            try {
                if (Boolean.TRUE.equals(task.getClass().getField("isVisible").get(task))) return id;
            } catch (ReflectiveOperationException | RuntimeException ignored) {
                return id;
            }
        }
        return firstFallbackId;
    }

    static boolean moveTaskToDisplay(int taskId, int targetDisplayId) {
        return moveTaskToDisplay(taskId, targetDisplayId, true);
    }

    static boolean moveTaskToDisplay(int taskId, int targetDisplayId, boolean onTop) {
        if (taskId <= 0) return false;
        Exception lastFailure = null;
        try {
            Object service = activityTaskManagerService();
            String[] names = new String[]{"moveRootTaskToDisplay", "moveStackToDisplay", "moveTaskToDisplay"};
            if (!onTop && invokeMoveTaskWithOnTop(service, names, taskId, targetDisplayId, false)) {
                return true;
            }
            for (String name : names) {
                for (Method m : service.getClass().getMethods()) {
                    if (!name.equals(m.getName())) continue;
                    Class<?>[] p = m.getParameterTypes();
                    try {
                        m.setAccessible(true);
                        if (p.length == 2 && p[0] == int.class && p[1] == int.class) {
                            m.invoke(service, taskId, targetDisplayId);
                            return true;
                        }
                        if (onTop && p.length == 3 && p[0] == int.class && p[1] == int.class && p[2] == boolean.class) {
                            m.invoke(service, taskId, targetDisplayId, true);
                            return true;
                        }
                    } catch (Exception invokeErr) {
                        lastFailure = invokeErr;
                    }
                }
            }
        } catch (Exception serviceErr) {
            lastFailure = serviceErr;
        }
        if (lastFailure != null) {
            Log.w(TAG, "moveTaskToDisplay(" + taskId + " -> " + targetDisplayId + ") failed: "
                    + PrivilegedChromeEngine.failureMessage(lastFailure));
        }
        return false;
    }

    private static boolean invokeMoveTaskWithOnTop(
            Object service, String[] names, int taskId, int targetDisplayId, boolean onTop) {
        Exception lastFailure = null;
        for (String name : names) {
            for (Method m : service.getClass().getMethods()) {
                if (!name.equals(m.getName())) continue;
                Class<?>[] p = m.getParameterTypes();
                if (p.length != 3 || p[0] != int.class || p[1] == null || p[1] != int.class || p[2] != boolean.class) continue;
                try {
                    m.setAccessible(true);
                    m.invoke(service, taskId, targetDisplayId, onTop);
                    return true;
                } catch (Exception invokeErr) {
                    lastFailure = invokeErr;
                }
            }
        }
        if (lastFailure != null) {
            Log.d(TAG, "moveTaskToDisplay(onTop=" + onTop + ") fallback probe failed: "
                    + PrivilegedChromeEngine.failureMessage(lastFailure));
        }
        return false;
    }

    private static void restoreMainDisplayForegroundBestEffort(
            Context context, int borrowedTaskId, int previousTopTaskId) {
        if (findTopTaskIdOnDefaultDisplay(context, -1) != borrowedTaskId) return;
        try {
            Object service = activityTaskManagerService();
            for (Method m : service.getClass().getMethods()) {
                if (!"moveTaskToBack".equals(m.getName())) continue;
                Class<?>[] p = m.getParameterTypes();
                if (p.length == 1 && p[0] == int.class) {
                    m.setAccessible(true);
                    m.invoke(service, borrowedTaskId);
                    break;
                }
            }
        } catch (Exception backErr) {
            Log.w(TAG, "moveTaskToBack best-effort failed: " + PrivilegedChromeEngine.failureMessage(backErr));
        }
        if (previousTopTaskId <= 0 || findTopTaskIdOnDefaultDisplay(context, -1) != borrowedTaskId) return;
        try {
            Object service = activityTaskManagerService();
            for (Method m : service.getClass().getMethods()) {
                if (!"moveTaskToFront".equals(m.getName())) continue;
                Class<?>[] p = m.getParameterTypes();
                if (p.length == 5 && p[1] == String.class && p[2] == int.class && p[3] == int.class && p[4] == Bundle.class) {
                    m.setAccessible(true);
                    m.invoke(service, null, "com.android.shell", previousTopTaskId, 0, null);
                    return;
                }
            }
        } catch (Exception frontErr) {
            Log.w(TAG, "ATM.moveTaskToFront best-effort failed: " + PrivilegedChromeEngine.failureMessage(frontErr));
        }
        try {
            ActivityManager am = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
            if (am != null) {
                Method moveFront = ActivityManager.class.getMethod("moveTaskToFront", int.class, int.class);
                moveFront.invoke(am, previousTopTaskId, 0);
            }
        } catch (Exception fallbackErr) {
            Log.w(TAG, "AM.moveTaskToFront best-effort failed: " + PrivilegedChromeEngine.failureMessage(fallbackErr));
        }
    }

    private static final int MAX_RUNNING_TASKS = 4096;

    private static final class TaskLookup {
        final ActivityManager.RunningTaskInfo task;
        final boolean complete;

        TaskLookup(ActivityManager.RunningTaskInfo task, boolean complete) {
            this.task = task;
            this.complete = complete;
        }
    }

    private static TaskLookup lookupTaskById(ActivityManager am, int taskId) {
        List<ActivityManager.RunningTaskInfo> running = am.getRunningTasks(MAX_RUNNING_TASKS);
        boolean complete = running.size() < MAX_RUNNING_TASKS;
        for (ActivityManager.RunningTaskInfo task : running) {
            if (EmbeddedTaskInfo.taskId(task) == taskId) return new TaskLookup(task, true);
        }
        return new TaskLookup(null, complete);
    }

    private static boolean isConfirmedOffVirtualDisplay(TaskLookup lookup, int virtualDisplayId) {
        if (lookup.task == null) return lookup.complete;
        int display = readDisplayId(lookup.task);
        return display >= 0 && display != virtualDisplayId;
    }

    static boolean restoreBorrowedTaskToDefaultDisplay(Context context, int taskId, int virtualDisplayId) {
        if (taskId <= 0) return true;
        try {
            ActivityManager am = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
            if (am == null) return false;
            TaskLookup current = lookupTaskById(am, taskId);
            if (isConfirmedOffVirtualDisplay(current, virtualDisplayId)) return true;
            int previousTopTaskId = findTopTaskIdOnDefaultDisplay(context, taskId);
            if (!moveTaskToDisplay(taskId, Display.DEFAULT_DISPLAY, false)) return false;
            long deadline = SystemClock.uptimeMillis() + 600;
            boolean restored = false;
            while (SystemClock.uptimeMillis() < deadline) {
                TaskLookup latest = lookupTaskById(am, taskId);
                if (isConfirmedOffVirtualDisplay(latest, virtualDisplayId)) {
                    restored = true;
                    break;
                }
                SystemClock.sleep(20);
            }
            if (!restored) restored = isConfirmedOffVirtualDisplay(lookupTaskById(am, taskId), virtualDisplayId);
            if (restored) restoreMainDisplayForegroundBestEffort(context, taskId, previousTopTaskId);
            return restored;
        } catch (Exception ignored) {
            return false;
        }
    }

    static String configureImeBestEffort(int displayId) {
        try {
            Object wm = Class.forName("android.view.WindowManagerGlobal")
                    .getMethod("getWindowManagerService").invoke(null);
            Method method = wm.getClass().getMethod("setDisplayImePolicy", int.class, int.class);
            method.setAccessible(true);
            int fallback = WindowManager.class.getField("DISPLAY_IME_POLICY_FALLBACK_DISPLAY").getInt(null);
            method.invoke(wm, displayId, fallback);
            Method read = wm.getClass().getMethod("getDisplayImePolicy", int.class);
            read.setAccessible(true);
            return Integer.valueOf(fallback).equals(read.invoke(wm, displayId))
                    ? null : "ROM 未确认主显示器系统键盘策略，输入法可能随小窗显示";
        } catch (Exception failure) {
            return "系统键盘策略设置降级：" + PrivilegedChromeEngine.failureMessage(failure);
        }
    }

    static void collectPreexistingTasks(Context context, Set<Integer> preexistingTaskIds, boolean strict) throws Exception {
        try {
            Object service = activityTaskManagerService();
            Method recent = service.getClass().getMethod("getRecentTasks", int.class, int.class, int.class);
            recent.setAccessible(true);
            Object slice = recent.invoke(service, 4096, ActivityManager.RECENT_WITH_EXCLUDED, 0);
            if (slice == null) throw new IllegalStateException("无法核实已有最近任务；未启动应用小窗");
            Method getList = slice.getClass().getMethod("getList");
            getList.setAccessible(true);
            Object items = getList.invoke(slice);
            if (!(items instanceof List) || ((List<?>) items).size() >= 4096) {
                throw new IllegalStateException("最近任务基线不完整；未启动应用小窗");
            }
            for (Object item : (List<?>) items) {
                if (!(item instanceof ActivityManager.RecentTaskInfo)) {
                    throw new IllegalStateException("最近任务格式无法核实；未启动应用小窗");
                }
                preexistingTaskIds.add(EmbeddedTaskInfo.taskId((ActivityManager.RecentTaskInfo) item));
            }
        } catch (Exception failure) {
            if (strict) throw failure;
        }
        ActivityManager am = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
        if (am != null) {
            for (ActivityManager.RunningTaskInfo existing : am.getRunningTasks(4096)) {
                preexistingTaskIds.add(EmbeddedTaskInfo.taskId(existing));
            }
        }
    }

    static boolean isChromeAppRouteSupported(Context context, String chromePackage, ActivityInfo info, boolean resizable) {
        try {
            int major = EmbeddedBrowserVersion.major(
                    context.getPackageManager().getPackageInfo(chromePackage, 0).versionName);
            ChromeLaunchPlan.requireBrowser(
                    Build.VERSION.SDK_INT, major, info.launchMode, info.enabled && info.exported, resizable);
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }

    static Intent buildChromeDirectAppIntent(
            Context context, String chromePackage, String ownerPackage, String sessionExtra, String sessionId) {
        ComponentName tabbed = new ComponentName(chromePackage, CHROME_TABBED);
        Intent primary = new Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .setComponent(tabbed);
        if (context.getPackageManager().resolveActivity(primary, 0) == null) {
            Intent launch = context.getPackageManager().getLaunchIntentForPackage(chromePackage);
            if (launch != null && launch.getComponent() != null) primary.setComponent(launch.getComponent());
        }
        return primary.setFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK
                        | Intent.FLAG_ACTIVITY_MULTIPLE_TASK
                        | Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
                .putExtra(ChromeLaunchPlan.PREFER_NEW, true)
                .putExtra(ChromeLaunchPlan.WINDOW_ID, -1)
                .putExtra(android.provider.Browser.EXTRA_APPLICATION_ID, ownerPackage)
                .putExtra(sessionExtra, sessionId);
    }

    static Intent buildAppLaunchIntent(
            Context context, ComponentName component, int flags, String sessionExtra, String sessionId) {
        Intent primary = new Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .setComponent(component)
                .setFlags(flags)
                .putExtra(sessionExtra, sessionId);
        if (context.getPackageManager().resolveActivity(primary, 0) != null) return primary;
        return new Intent(Intent.ACTION_MAIN)
                .setComponent(component)
                .setFlags(flags)
                .putExtra(sessionExtra, sessionId);
    }

    static void startFromAuthorizedProcess(Intent intent, Bundle options) throws Exception {
        Object service = activityTaskManagerService();
        for (Method method : service.getClass().getMethods()) {
            Class<?>[] p = method.getParameterTypes();
            if (!method.getName().equals("startActivityAsUser") || (p.length != 11 && p.length != 12)) continue;
            int at = p.length == 12 ? 3 : 2;
            if (p[at] != Intent.class || p[p.length - 2] != Bundle.class) continue;
            Object[] values = new Object[p.length];
            values[1] = "com.android.shell";
            values[at] = intent;
            values[at + 4] = -1;
            values[at + 5] = 0;
            values[at + 7] = options;
            values[at + 8] = 0;
            method.setAccessible(true);
            int result = (Integer) method.invoke(service, values);
            if (result < 0 || result >= 100) throw new IllegalStateException("Chrome start was rejected, code=" + result);
            return;
        }
        throw new IllegalStateException("Authorized secondary-display launch API is unavailable");
    }
}
