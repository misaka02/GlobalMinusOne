package com.example.globalminusone.browser;

import android.app.ActivityManager;
import android.content.Context;
import android.os.Build;
import android.util.Log;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Snapshot/revalidation/removal port backing [EmbeddedTaskCloseState] inside the
 * privileged display engine process.
 */
final class EmbeddedTaskCleanupPort implements EmbeddedTaskCloseState.Port {
    interface ContextSupplier {
        Context get() throws Exception;
    }

    private static final String TAG = "GmoTaskCleanupPort";
    private static final int SNAPSHOT_LIMIT = 4096;
    private static final int REVALIDATE_LIMIT = 128;

    private final ContextSupplier displayContextSupplier;
    private final String sessionExtraKey;
    private final Set<Integer> preexistingTaskIds;
    private final ChromeTaskAnchor taskAnchor;
    private Object service;

    EmbeddedTaskCleanupPort(
            ContextSupplier displayContextSupplier,
            String sessionExtraKey,
            Set<Integer> preexistingTaskIds,
            ChromeTaskAnchor taskAnchor) {
        this.displayContextSupplier = displayContextSupplier;
        this.sessionExtraKey = sessionExtraKey;
        this.preexistingTaskIds = preexistingTaskIds;
        this.taskAnchor = taskAnchor;
    }

    @Override
    public EmbeddedTaskCloseState.Snapshot snapshot() throws Exception {
        Map<Integer, EmbeddedTaskCloseState.Evidence> tasks = new HashMap<>();
        boolean complete = true;
        Context context = displayContextSupplier.get();
        Class<?> manager = Class.forName(Build.VERSION.SDK_INT >= 29
                ? "android.app.ActivityTaskManager" : "android.app.ActivityManager");
        service = manager.getMethod("getService").invoke(null);
        try {
            List<ActivityManager.RunningTaskInfo> running =
                    ((ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE)).getRunningTasks(SNAPSHOT_LIMIT);
            if (running.size() >= SNAPSHOT_LIMIT) complete = false;
            for (ActivityManager.RunningTaskInfo task : running) {
                recordClosingTask(tasks, task, false);
            }
        } catch (Exception failure) {
            complete = false;
            Log.w(TAG, "Running task snapshot incomplete: " + PrivilegedChromeEngine.failureMessage(failure));
        }
        try {
            Method recent = service.getClass().getMethod("getRecentTasks", int.class, int.class, int.class);
            recent.setAccessible(true);
            Object slice = recent.invoke(service, SNAPSHOT_LIMIT, ActivityManager.RECENT_WITH_EXCLUDED, 0);
            Method getList = slice.getClass().getMethod("getList");
            getList.setAccessible(true);
            Object items = getList.invoke(slice);
            if (!(items instanceof List)) throw new IllegalStateException("Unknown recent task snapshot");
            if (((List<?>) items).size() >= SNAPSHOT_LIMIT) complete = false;
            for (Object item : (List<?>) items) {
                if (!(item instanceof ActivityManager.RecentTaskInfo)) {
                    complete = false;
                    continue;
                }
                ActivityManager.RecentTaskInfo task = (ActivityManager.RecentTaskInfo) item;
                int id = EmbeddedTaskInfo.taskId(task);
                if (!tasks.containsKey(id)) {
                    tasks.put(id, recentTaskEvidence(task));
                }
            }
        } catch (Exception failure) {
            complete = false;
            Log.w(TAG, "Recent task snapshot incomplete: " + PrivilegedChromeEngine.failureMessage(failure));
        }
        try {
            if (taskAnchor != null) {
                for (ActivityManager.RunningTaskInfo task : taskAnchor.children()) {
                    recordClosingTask(tasks, task, true);
                }
            }
        } catch (Exception failure) {
            complete = false;
            Log.w(TAG, "Task anchor child snapshot incomplete: " + PrivilegedChromeEngine.failureMessage(failure));
        }
        return new EmbeddedTaskCloseState.Snapshot(tasks, complete);
    }

    @Override
    public EmbeddedTaskCloseState.Evidence revalidate(int id) throws Exception {
        if (preexistingTaskIds.contains(id)) return null;
        try {
            if (taskAnchor != null) {
                for (ActivityManager.RunningTaskInfo task : taskAnchor.children()) {
                    if (EmbeddedTaskInfo.taskId(task) == id) {
                        return new EmbeddedTaskCloseState.Evidence(
                                true,
                                EmbeddedTaskInfo.baseIntent(task) == null ? null : EmbeddedTaskInfo.baseIntent(task).getStringExtra(sessionExtraKey),
                                task.baseActivity == null ? null : task.baseActivity.getPackageName());
                    }
                }
            }
        } catch (Exception unknownRoot) {
            Log.d(TAG, "Root child revalidation fallback for task " + id + ": " + PrivilegedChromeEngine.failureMessage(unknownRoot));
        }
        try {
            List<ActivityManager.RunningTaskInfo> running =
                    ((ActivityManager) displayContextSupplier.get().getSystemService(Context.ACTIVITY_SERVICE))
                            .getRunningTasks(REVALIDATE_LIMIT);
            if (running.size() >= REVALIDATE_LIMIT) return null;
            for (ActivityManager.RunningTaskInfo task : running) {
                if (EmbeddedTaskInfo.taskId(task) != id) continue;
                if (task.getClass().getField("userId").getInt(task) != 0) return null;
                return new EmbeddedTaskCloseState.Evidence(
                        false,
                        EmbeddedTaskInfo.baseIntent(task) == null ? null : EmbeddedTaskInfo.baseIntent(task).getStringExtra(sessionExtraKey),
                        task.baseActivity == null ? null : task.baseActivity.getPackageName());
            }
            if (service == null) return null;
            Method recent = service.getClass().getMethod("getRecentTasks", int.class, int.class, int.class);
            recent.setAccessible(true);
            Object slice = recent.invoke(service, REVALIDATE_LIMIT, ActivityManager.RECENT_WITH_EXCLUDED, 0);
            Method getList = slice.getClass().getMethod("getList");
            getList.setAccessible(true);
            Object items = getList.invoke(slice);
            if (!(items instanceof List) || ((List<?>) items).size() >= REVALIDATE_LIMIT) return null;
            for (Object item : (List<?>) items) {
                if (!(item instanceof ActivityManager.RecentTaskInfo)) return null;
                ActivityManager.RecentTaskInfo task = (ActivityManager.RecentTaskInfo) item;
                if (EmbeddedTaskInfo.taskId(task) != id) continue;
                return recentTaskEvidence(task);
            }
        } catch (Exception unknownTask) {
            Log.d(TAG, "Task revalidation unconfirmed for task " + id + ": " + PrivilegedChromeEngine.failureMessage(unknownTask));
        }
        return null;
    }

    @Override
    public boolean remove(int id) throws Exception {
        if (service == null) return false;
        Method remove = service.getClass().getMethod("removeTask", int.class);
        remove.setAccessible(true);
        return Boolean.TRUE.equals(remove.invoke(service, id));
    }

    private void recordClosingTask(
            Map<Integer, EmbeddedTaskCloseState.Evidence> tasks,
            ActivityManager.RunningTaskInfo task,
            boolean currentRoot) {
        tasks.put(EmbeddedTaskInfo.taskId(task), new EmbeddedTaskCloseState.Evidence(
                currentRoot,
                EmbeddedTaskInfo.baseIntent(task) == null ? null : EmbeddedTaskInfo.baseIntent(task).getStringExtra(sessionExtraKey),
                task.baseActivity == null ? null : task.baseActivity.getPackageName()));
    }

    private EmbeddedTaskCloseState.Evidence recentTaskEvidence(ActivityManager.RecentTaskInfo task) {
        String pkg = Build.VERSION.SDK_INT >= 29 && task.baseActivity != null
                ? task.baseActivity.getPackageName()
                : (task.baseIntent != null && task.baseIntent.getComponent() != null
                        ? task.baseIntent.getComponent().getPackageName() : null);
        return new EmbeddedTaskCloseState.Evidence(
                false,
                task.baseIntent == null ? null : task.baseIntent.getStringExtra(sessionExtraKey),
                pkg);
    }
}
