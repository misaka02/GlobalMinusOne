package com.example.globalminusone.service.embedded

import android.content.ComponentName
import android.content.Context
import android.graphics.Rect
import android.os.Build
import android.view.ContextThemeWrapper
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.Toast
import com.example.globalminusone.browser.EmbeddedAppTargets
import com.example.globalminusone.browser.EmbeddedApplicationTarget
import com.example.globalminusone.browser.EmbeddedWindowRegistry
import com.example.globalminusone.browser.EmbeddedWindowRenderConfig
import com.example.globalminusone.browser.EmbeddedWindowRenderConfigStore
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.data.storage.AppPrefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Multi-window coordinator for independent floating application windows (`小窗`) hosted in
 * `WindowManager`. Manages window registry slots, active focus & Back routing, display/gesture
 * metrics, and deferred WindowManager removal draining.
 */
internal class EmbeddedApplicationWindowHost(
    override val context: Context,
    override val repository: MinusOneRepository,
    override val scope: CoroutineScope,
    private val onAuthorizationPending: (Boolean) -> Unit
) : EmbeddedWindowHostCallbacks {
    override val windowManager: WindowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    override val themedContext: Context = ContextThemeWrapper(context, android.R.style.Theme_Material_Light_NoActionBar)
    override val density: Float = context.resources.displayMetrics.density
    private fun dp(value: Int) = (value * density).roundToInt()

    override val geometryStore = ApplicationWindowGeometryStore(
        AppPrefs.open(context, AppPrefs.EMBEDDED_APP_WINDOW)
    )
    override val contentViewportStore = ApplicationContentViewportStore(
        AppPrefs.open(context, AppPrefs.EMBEDDED_APP_WINDOW)
    )
    private val renderConfigLock = Any()
    private val renderConfigStore = EmbeddedWindowRenderConfigStore(
        AppPrefs.open(context, AppPrefs.EMBEDDED_APP_WINDOW)
    )
    @Volatile
    private var renderConfig: EmbeddedWindowRenderConfig = renderConfigStore.load()

    override fun currentRenderConfig(): EmbeddedWindowRenderConfig = renderConfig

    override fun updateRenderConfig(transform: (EmbeddedWindowRenderConfig) -> EmbeddedWindowRenderConfig) {
        val next = synchronized(renderConfigLock) {
            val candidate = transform(renderConfig).sanitized()
            if (candidate == renderConfig) return
            renderConfig = candidate
            renderConfigStore.save(candidate)
        }
        windows.values().forEach { it.applyRenderConfig(next) }
    }
    private val windows = EmbeddedWindowRegistry<ComponentName, EmbeddedApplicationWindow>()
    override val pendingRemovals = PendingWindowRemovalQueue()
    private var pendingRemovalJob: Job? = null
    private var activeWindow: EmbeddedApplicationWindow? = null
    private var destroyed = false
    private var authorizationUiHidden = false

    override fun isAuthorizationUiHidden(): Boolean = authorizationUiHidden
    override fun isActiveWindow(window: EmbeddedApplicationWindow): Boolean = activeWindow === window
    override fun onAuthorizationPendingChanged() {
        onAuthorizationPending(windows.values().any { it.authorizationPending() })
    }

    override fun schedulePendingRemovalDrain() {
        if (pendingRemovals.pendingCount() == 0 || pendingRemovalJob?.isActive == true) return
        pendingRemovalJob = scope.launch {
            var attempt = 1
            while (attempt <= 5 && pendingRemovals.drain() > 0) {
                delay(300L * attempt)
                attempt++
            }
        }
    }

    fun open(component: ComponentName, label: String) =
        open(EmbeddedApplicationTarget(component, label))

    fun open(requested: EmbeddedApplicationTarget) {
        if (destroyed) return
        pendingRemovals.drain()
        val target = requested.copy(component = EmbeddedAppTargets.canonical(requested.component))
        windows[target.component]?.let { existing ->
            activateExistingWindowIfRestored(
                existing = existing,
                restore = EmbeddedApplicationWindow::restore,
                isVisible = EmbeddedApplicationWindow::isVisibleWindow,
                setActive = ::setActiveWindow
            )
            return
        }
        val existingVisibleRects = windows.values()
            .filter { it.isVisibleWindow() }
            .map { it.currentWindowRect() }
        val next = windows.add(target.component) { slot ->
            EmbeddedApplicationWindow(this, target, slot, existingVisibleRects)
        }
        if (next == null) {
            Toast.makeText(context, "最多同时保留6个应用小窗，请先关闭一个", Toast.LENGTH_LONG).show()
            return
        }
        runCatchingCancellable {
            next.attach()
            setActiveWindow(next)
        }.onFailure { err ->
            AppRuntimeLogStore.warn(
                RuntimeLogCategory.EMBEDDED,
                "EMBEDDED_WINDOW_ATTACH_FAIL",
                "${target.component.packageName}: ${err.javaClass.simpleName}: ${err.message.orEmpty().take(120)}"
            )
            if (activeWindow === next) activeWindow = null
            windows.remove(target.component, next)
            next.dispose()
            Toast.makeText(context, "无法创建应用小窗，请检查悬浮窗权限", Toast.LENGTH_LONG).show()
        }
    }

    /**
     * Routes GlobalMinusOne's own edge/ball Back gesture to the currently focused `小窗`
     * whenever the user is operating inside a `小窗`; returns `false` when unfocused.
     */
    fun performBackOnActiveWindow(): Boolean {
        val focused = activeWindow ?: return false
        if (!focused.isVisibleWindow()) return false
        return focused.dispatchBackAction()
    }

    override fun setActiveWindow(window: EmbeddedApplicationWindow?) {
        val validNext = window?.takeIf { !it.isDisposed() && it.isVisibleWindow() }
        val previous = activeWindow
        if (previous === validNext) {
            validNext?.refreshFocusAndOutline()
            return
        }
        activeWindow = validNext
        previous?.refreshFocusAndOutline()
        validNext?.refreshFocusAndOutline()
    }

    override fun fallbackActiveWindow(excluding: EmbeddedApplicationWindow): EmbeddedApplicationWindow? =
        windows.values().lastOrNull { it !== excluding && it.isVisibleWindow() }

    override fun isPointInsideOtherVisibleWindow(
        exclude: EmbeddedApplicationWindow,
        rawX: Float,
        rawY: Float
    ): Boolean = windows.values().any { other ->
        other !== exclude && other.isVisibleWindow() && other.containsScreenPoint(rawX, rawY)
    }

    override fun onWindowClosed(window: EmbeddedApplicationWindow) {
        if (windows.remove(window.target.component, window) && activeWindow === window) {
            setActiveWindow(windows.values().lastOrNull { it.isVisibleWindow() })
        }
    }

    fun onConfigurationChanged() {
        windows.values().forEach { it.reconfigure() }
    }

    fun setAuthorizationUiHidden(hidden: Boolean) {
        if (destroyed || authorizationUiHidden == hidden) return
        authorizationUiHidden = hidden
        if (hidden) setActiveWindow(null)
        windows.values().forEach { it.refreshVisibility() }
    }

    fun close() {
        activeWindow = null
        windows.clear().forEach { it.dispose() }
        if (pendingRemovals.drain() > 0) schedulePendingRemovalDrain()
    }

    fun destroy() {
        destroyed = true
        pendingRemovalJob?.cancel()
        pendingRemovalJob = null
        close()
    }

    override fun displayBounds(): Rect = if (Build.VERSION.SDK_INT >= 30) {
        val metrics = windowManager.currentWindowMetrics
        val insets = metrics.windowInsets.getInsetsIgnoringVisibility(
            WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
        )
        Rect(insets.left, insets.top, metrics.bounds.width() - insets.right, metrics.bounds.height() - insets.bottom)
    } else {
        @Suppress("DEPRECATION")
        val metrics = context.resources.displayMetrics
        Rect(0, dp(24), metrics.widthPixels, metrics.heightPixels - dp(24))
    }

    override fun currentDisplayGestureMetrics(): EmbeddedDisplayGestureMetrics {
        if (Build.VERSION.SDK_INT >= 30) {
            val metrics = windowManager.currentWindowMetrics
            val bounds = metrics.bounds
            val wi = metrics.windowInsets
            val sysGestures = wi.getInsetsIgnoringVisibility(WindowInsets.Type.systemGestures())
            val sysBars = wi.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars())
            val ime = wi.getInsets(WindowInsets.Type.ime())
            return EmbeddedDisplayGestureMetrics(
                fullWidth = bounds.width().coerceAtLeast(1),
                fullHeight = bounds.height().coerceAtLeast(1),
                leftGesturePx = maxOf(dp(36), sysGestures.left, sysBars.left),
                rightGesturePx = maxOf(dp(36), sysGestures.right, sysBars.right),
                topSystemPx = maxOf(dp(36), sysBars.top, sysGestures.top),
                bottomGesturePx = maxOf(dp(40), sysGestures.bottom, sysBars.bottom),
                imeBottomPx = ime.bottom.coerceAtLeast(0)
            )
        }
        @Suppress("DEPRECATION")
        val dm = context.resources.displayMetrics
        return EmbeddedDisplayGestureMetrics(
            fullWidth = dm.widthPixels.coerceAtLeast(1),
            fullHeight = dm.heightPixels.coerceAtLeast(1),
            leftGesturePx = dp(36),
            rightGesturePx = dp(36),
            topSystemPx = dp(36),
            bottomGesturePx = dp(40),
            imeBottomPx = 0
        )
    }
}
