package com.example.globalminusone.browser;

/** Native task semantics accepted by the generic route; never reuses/moves a personal task. */
public final class EmbeddedAppLaunchPlan {
    private EmbeddedAppLaunchPlan() {}
    public static void requireTargetDisplay(int displayId, boolean rootVerified) {
        if (displayId <= 0 || !rootVerified)
            throw new IllegalStateException("未确认本次应用的独立显示器根任务；未启动应用");
    }
    public static int flags(int sdk, int launchMode, int documentMode, boolean exported, boolean resizable) {
        if (sdk < 31 || sdk > 37 || !exported || !resizable || documentMode != 0 ||
                !(launchMode == 0 || launchMode == 1 || launchMode == 4))
            throw new IllegalStateException("此组件不支持独立可调整大小的新任务；未启动外部应用");
        return 0x10000000 | 0x08000000 | 0x00800000; // NEW_TASK | MULTIPLE_TASK | EXCLUDE_FROM_RECENTS.
    }
    public static boolean supportsIsolatedTask(int launchMode, int documentMode, boolean resizable) {
        return resizable && documentMode == 0 && (launchMode == 0 || launchMode == 1 || launchMode == 4);
    }
    /**
     * Launch flags for generic app windows. Non-isolated modes (singleTask/singleInstance/document/non-resizable)
     * must move a verified existing top-level task without relaunching its launcher when already running.
     */
    public static int genericFlags(int sdk, int launchMode, int documentMode, boolean exported, boolean resizable) {
        if (sdk < 31 || sdk > 37) {
            throw new IllegalStateException("需 Android 12–17 系统；未启动应用小窗");
        }
        if (!exported) {
            throw new IllegalStateException("应用入口未导出，无法以小窗启动");
        }
        if (supportsIsolatedTask(launchMode, documentMode, resizable)) {
            return 0x10000000 | 0x08000000 | 0x00800000; // NEW_TASK | MULTIPLE_TASK | EXCLUDE_FROM_RECENTS
        }
        return 0x10000000 | 0x00800000; // NEW_TASK | EXCLUDE_FROM_RECENTS (singleTask/singleInstance/non-resizable safe route)
    }
}
