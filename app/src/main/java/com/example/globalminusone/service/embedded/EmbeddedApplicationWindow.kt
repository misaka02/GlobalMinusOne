package com.example.globalminusone.service.embedded

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.SystemClock
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import com.example.globalminusone.browser.ChromeSurfaceView
import com.example.globalminusone.browser.EmbeddedApplicationTarget
import com.example.globalminusone.browser.EmbeddedContentViewport
import com.example.globalminusone.browser.EmbeddedRenderSurfaceMode
import com.example.globalminusone.browser.EmbeddedWindowRenderConfig
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.core.ports.OverlayMountHandle
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.data.style.OverlayChromeRadiiDp
import com.example.globalminusone.data.style.ResolvedPanelStyle
import com.example.globalminusone.service.overlay.EmbeddedAppPanelMountSpec
import com.example.globalminusone.service.overlay.OverlayComposeLifecycleOwner
import com.example.globalminusone.service.overlay.dispatchWithCallFallbackGuard
import com.example.globalminusone.service.overlay.requireOverlayHostBridge
import com.example.globalminusone.system.privilege.UserRootSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

internal class EmbeddedDisplayGestureMetrics(
    val fullWidth: Int,
    val fullHeight: Int,
    val leftGesturePx: Int,
    val rightGesturePx: Int,
    val topSystemPx: Int,
    val bottomGesturePx: Int,
    val imeBottomPx: Int
)

internal interface EmbeddedWindowHostCallbacks {
    val context: Context
    val themedContext: Context
    val repository: MinusOneRepository
    val scope: CoroutineScope
    val windowManager: WindowManager
    val density: Float
    val geometryStore: ApplicationWindowGeometryStore
    val contentViewportStore: ApplicationContentViewportStore
    val pendingRemovals: PendingWindowRemovalQueue

    fun displayBounds(): Rect
    fun currentDisplayGestureMetrics(): EmbeddedDisplayGestureMetrics
    fun currentRenderConfig(): EmbeddedWindowRenderConfig
    fun updateRenderConfig(transform: (EmbeddedWindowRenderConfig) -> EmbeddedWindowRenderConfig)
    fun isAuthorizationUiHidden(): Boolean
    fun isActiveWindow(window: EmbeddedApplicationWindow): Boolean
    fun setActiveWindow(window: EmbeddedApplicationWindow?)
    fun fallbackActiveWindow(excluding: EmbeddedApplicationWindow): EmbeddedApplicationWindow?
    fun isPointInsideOtherVisibleWindow(exclude: EmbeddedApplicationWindow, rawX: Float, rawY: Float): Boolean
    fun onAuthorizationPendingChanged()
    fun onWindowClosed(window: EmbeddedApplicationWindow)
    fun schedulePendingRemovalDrain()
}

/**
 * Single floating embedded application window (`小窗`) managed by [EmbeddedApplicationWindowHost].
 * Owns its WindowManager root view, Compose host mount handle, minimized icon view, placement
 * state, and drag/resize/recovery lifecycle.
 */
internal class EmbeddedApplicationWindow(
    private val host: EmbeddedWindowHostCallbacks,
    val target: EmbeddedApplicationTarget,
    slot: Int,
    existingVisibleRects: List<ApplicationWindowRect>
) {
    private val context: Context get() = host.context
    private val themed: Context get() = host.themedContext
    private val wm: WindowManager get() = host.windowManager
    private val density: Float get() = host.density
    private fun dp(value: Int) = (value * density).roundToInt()

    private var safe = host.displayBounds()
    private var userUnlockedAspectRatio = false
    private val loadedSavedState = host.geometryStore.load(target.component.packageName)
    private val placement = ApplicationWindowPlacement(safe.width(), safe.height(), density).apply {
        if (loadedSavedState != null) {
            userUnlockedAspectRatio = loadedSavedState.userUnlockedAspectRatio
            restoreSavedWindow(loadedSavedState.toRect(safe.width(), safe.height()))
        }
        cascadeIfOverlapping(existingVisibleRects, dp(22))
        moveIcon(iconX, dp(24 + slot * 64))
        restore()
    }
    private var minimized by mutableStateOf(false)
    private var attached = false
    private var disposed = false
    private var updateFailed = false
    // Keep the view/composition and remote session, but own no WM surface while parked.
    private val rootRegistration = ApplicationWindowRegistration()
    private val iconRegistration = ApplicationWindowRegistration()
    private val rootParked: Boolean get() = !rootRegistration.registered
    private val rootUpdateGate = RootUpdateReentrancyGate()
    private var lastAppliedLayoutSnapshot: WindowLayoutSnapshot? = null
    private val dragSession = EmbeddedWindowDragSession()
    private var rollingBackIcon = false
    private var awaitingAuthorization = false
    private var inputAllowed = true
    private var contentBack: (() -> Boolean)? = null
    private var native: ChromeSurfaceView? = null
    private var contentViewport = host.contentViewportStore.load(target.component.packageName)
    private var movingContent = false
    private var geometryGestureActive = false
    private var contentHintLabel: TextView? = null
    private var confirmedParams: WindowManager.LayoutParams? = null
    private var confirmedMode = ApplicationWindowMode.WINDOW
    private var confirmedRect = placement.window
    private var iconJob: Job? = null
    private var windowRetry: Job? = null
    private var recoveryAttempts = 0
    private var iconUpdateWarningShown = false
    private var popup: PopupWindow? = null
    private var mountHandle: OverlayMountHandle? = null
    private var latestPanelStyle: ResolvedPanelStyle? = null
    private var chromeRefs: FloatingChromeViewRefs? = null
    private var pendingAnimatedLayoutSync = false
    private val animatedLayoutSync = Runnable {
        pendingAnimatedLayoutSync = false
        if (!disposed && !updateFailed && !isHidden()) {
            applyWindowBounds()
            updateRoot()
        }
    }
    private var lastBackHandledUptimeMs = 0L

    private val owner = OverlayComposeLifecycleOwner()
    private val params = WindowManager.LayoutParams(
        1,
        1,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
        PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.TOP or Gravity.LEFT
        windowAnimations = 0
        @Suppress("DEPRECATION")
        softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
    }

    private val root = object : FrameLayout(themed) {
        override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (!isHidden() && !host.isActiveWindow(this@EmbeddedApplicationWindow)) {
                        host.setActiveWindow(this@EmbeddedApplicationWindow)
                    }
                }
                MotionEvent.ACTION_OUTSIDE -> {
                    if (host.isActiveWindow(this@EmbeddedApplicationWindow) && !isHidden()) {
                        val gm = host.currentDisplayGestureMetrics()
                        val hitOther = host.isPointInsideOtherVisibleWindow(
                            this@EmbeddedApplicationWindow,
                            ev.rawX,
                            ev.rawY
                        )
                        if (shouldOutsideTouchDefocusWindow(
                                rawX = ev.rawX,
                                rawY = ev.rawY,
                                fullDisplayWidth = gm.fullWidth,
                                fullDisplayHeight = gm.fullHeight,
                                leftGestureEdgePx = gm.leftGesturePx,
                                rightGestureEdgePx = gm.rightGesturePx,
                                topSystemEdgePx = gm.topSystemPx,
                                bottomGestureEdgePx = gm.bottomGesturePx,
                                imeBottomPx = gm.imeBottomPx,
                                insideAnotherVisibleWindow = hitOther
                            )
                        ) {
                            popup?.dismiss()
                            host.setActiveWindow(null)
                        }
                    }
                    return false
                }
            }
            return super.dispatchTouchEvent(ev)
        }

        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            if (event.keyCode == KeyEvent.KEYCODE_BACK && !isHidden() && isFocusedWindow()) {
                if (event.action == KeyEvent.ACTION_DOWN) return true
                if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) {
                    dispatchBackAction()
                    return true
                }
            }
            return dispatchWithCallFallbackGuard(Build.VERSION.SDK_INT, event.keyCode, event.action) {
                super.dispatchKeyEvent(event)
            }
        }
    }

    private val compose = ComposeView(themed).apply {
        setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        clipChildren = true
        clipToPadding = true
        outlineProvider = ViewOutlineProvider.BOUNDS
        clipToOutline = true
    }

    private val icon = EmbeddedFloatingIconView(
        themed = themed,
        density = density,
        label = target.label,
        modeProvider = { placement.mode },
        panelStyleProvider = { latestPanelStyle },
        boundsProvider = { placement.iconBounds() },
        onRestore = { restore() },
        onShowMenu = { showMenu(it) },
        onMoveIcon = { x, y ->
            placement.moveIcon(x, y)
            updateIcon()
        },
        onFinishIconMove = {
            placement.finishIconMove()
            updateIcon()
        }
    )

    private val iconParams = WindowManager.LayoutParams(
        1,
        1,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
        PixelFormat.TRANSLUCENT
    ).apply { gravity = Gravity.TOP or Gravity.LEFT }

    private val rootAuthorizer = ChromeSurfaceView.RootAuthorizer { done ->
        host.scope.launch {
            var delivered = false
            try {
                if (disposed) {
                    delivered = true
                    done.accept(false)
                    return@launch
                }
                val granted = UserRootSession.authorizedEpoch() != null ||
                    runCatchingCancellable { UserRootSession.requestAuthorization().succeeded }.getOrDefault(false)
                delivered = true
                done.accept(!disposed && granted)
            } finally {
                if (!delivered) done.accept(false)
            }
        }
    }

    fun isDisposed(): Boolean = disposed
    private fun isHidden(): Boolean = minimized || awaitingAuthorization || host.isAuthorizationUiHidden()
    fun isVisibleWindow(): Boolean = isWindowVisiblyHosted(disposed, updateFailed, isHidden(), rootRegistration.registered)
    private fun isFocusedWindow(): Boolean = host.isActiveWindow(this) && isVisibleWindow()
    fun currentWindowRect(): ApplicationWindowRect = placement.window
    fun authorizationPending(): Boolean = awaitingAuthorization && !disposed

    fun containsScreenPoint(rawX: Float, rawY: Float): Boolean {
        if (!isVisibleWindow()) return false
        val left = safe.left + placement.window.x
        val top = safe.top + placement.window.y
        val right = left + placement.window.width
        val bottom = top + placement.window.height
        return rawX >= left && rawX <= right && rawY >= top && rawY <= bottom
    }

    fun dispatchBackAction(): Boolean {
        if (disposed || isHidden()) return false
        val now = SystemClock.uptimeMillis()
        if (now - lastBackHandledUptimeMs < 65L) return true
        lastBackHandledUptimeMs = now
        if (movingContent) {
            setMovingContent(false)
            return true
        }
        if (contentBack?.invoke() != true) minimize()
        return true
    }

    private fun saveCurrentGeometry() {
        if (disposed || safe.width() <= 0 || safe.height() <= 0) return
        host.geometryStore.save(
            target.component.packageName,
            SavedApplicationWindowState.fromRect(
                rect = placement.window,
                screenWidth = safe.width(),
                screenHeight = safe.height(),
                userUnlockedAspectRatio = userUnlockedAspectRatio
            )
        )
    }

    private fun fixedChromeWidthPx(): Int = dp(OverlayChromeRadiiDp.FLOATING_WINDOW_BORDER) * 2
    private fun fixedChromeHeightPx(): Int =
        dp(OverlayChromeRadiiDp.FLOATING_WINDOW_BORDER) * 2 + dp(HEADER_HEIGHT_DP) + dp(RESIZE_BAR_HEIGHT_DP)

    private fun syncLockedCanvasAspectRatio() {
        if (disposed || updateFailed) return
        val view = native ?: return
        val (canvasW, canvasH) = (if (userUnlockedAspectRatio) view.canvasSize()
        else view.fullPhoneCanvasSize() ?: view.canvasSize()) ?: return
        val liveChromeW = if (view.width > 0) (placement.window.width - view.width).coerceAtLeast(0) else fixedChromeWidthPx()
        val liveChromeH = if (view.height > 0) (placement.window.height - view.height).coerceAtLeast(0) else fixedChromeHeightPx()
        if (userUnlockedAspectRatio) {
            placement.updateChromeInsets(liveChromeW, liveChromeH, snapWindowIfLocked = false)
            return
        }
        val before = placement.window
        placement.lockContentAspectRatio(canvasW, canvasH, liveChromeW, liveChromeH, snapWindow = false)
        if (!minimized && placement.window != before) {
            applyWindowBounds()
            updateRoot()
            saveCurrentGeometry()
        }
    }

    private fun updateVisualChrome() {
        val refs = chromeRefs ?: return
        applyFloatingWindowChromeStyle(
            refs = refs,
            panelStyle = latestPanelStyle,
            focused = isFocusedWindow(),
            hidden = isHidden(),
            appLabel = target.label,
            density = density
        )
        icon.invalidate()
    }

    fun refreshFocusAndOutline() {
        if (disposed || updateFailed) return
        updateVisualChrome()
        applyWindowFlags()
    }

    fun refreshVisibility() {
        updateVisualChrome()
        applyWindowFlags()
    }

    fun attach() {
        buildChromeHierarchy()
        owner.onCreate()
        owner.attachToView(root)
        owner.attachToView(compose)
        owner.onStart()
        owner.onResume()

        mountHandle = context.requireOverlayHostBridge().mountEmbeddedAppPanel(
            composeView = compose,
            spec = EmbeddedAppPanelMountSpec(
                repository = host.repository,
                component = target.component,
                minimizedProvider = { minimized },
                rootAuthorizer = rootAuthorizer,
                onPanelStyleChanged = { panelStyle ->
                    latestPanelStyle = panelStyle
                    updateVisualChrome()
                },
                onNativeViewChanged = ::bindNativeSurfaceView,
                onConnectionChanged = { connected ->
                    if (connected) syncLockedCanvasAspectRatio()
                },
                onHostInputAllowed = { allowed ->
                    if (inputAllowed != allowed) {
                        inputAllowed = allowed
                        if (attached) applyWindowFlags()
                    }
                },
                onExternalAuthorization = { pending ->
                    if (!disposed && awaitingAuthorization != pending) {
                        awaitingAuthorization = pending
                        if (attached) applyWindowFlags()
                        host.onAuthorizationPendingChanged()
                    }
                },
                onBackHandlerChanged = { contentBack = it }
            )
        )
        val initialHidden = isHidden()
        val initialFocused = !initialHidden
        updateVisualChrome()
        prepareWindowLayoutParams(initialHidden, initialFocused)
        applyRootVisibility(initialHidden, initialFocused)
        attached = true
        updateRoot(initialAttach = true)
        iconJob = host.scope.launch {
            val drawable = withContext(Dispatchers.IO) {
                runCatchingCancellable { context.packageManager.getActivityIcon(target.component) }.getOrNull()
            }
            if (!disposed) {
                icon.drawable = drawable
                icon.invalidate()
            }
        }
    }

    private fun buildChromeHierarchy() {
        val frame = GradientDrawable().apply { cornerRadius = dp(OverlayChromeRadiiDp.FLOATING_WINDOW_CORNER).toFloat() }
        val border = GradientDrawable().apply {
            cornerRadius = dp(OverlayChromeRadiiDp.FLOATING_WINDOW_CORNER).toFloat()
            setColor(Color.TRANSPARENT)
        }
        root.background = frame
        root.foreground = border
        root.outlineProvider = ViewOutlineProvider.BACKGROUND
        root.clipToOutline = true
        root.clipChildren = true
        val bPx = dp(OverlayChromeRadiiDp.FLOATING_WINDOW_BORDER)
        root.setPadding(bPx, bPx, bPx, bPx)

        val column = LinearLayout(themed).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = true
            clipToPadding = true
            outlineProvider = ViewOutlineProvider.BOUNDS
            clipToOutline = true
        }
        val header = LinearLayout(themed).apply {
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = true
            clipToPadding = true
        }
        val buttons = mutableListOf<ImageView>()
        fun addHeaderBtn(iconKind: FloatingChromeIcon, wDp: Int, desc: String, click: (View) -> Unit) =
            createFloatingChromeButton(themed, density, iconKind, wDp, HEADER_HEIGHT_DP, desc) {
                host.setActiveWindow(this)
                click(it)
            }.also { buttons += it; header.addView(it) }

        val handleView = createFloatingHeaderHandle(themed, density)
        header.addView(handleView)
        addHeaderBtn(FloatingChromeIcon.BACK, 34, "小窗内返回") { dispatchBackAction() }
        val label = TextView(themed).apply {
            text = target.label
            textSize = 13f
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), 0, dp(4), 0)
            contentDescription = "拖动${target.label}小窗"
        }
        header.addView(label, LinearLayout.LayoutParams(0, dp(HEADER_HEIGHT_DP), 1f))
        installDrag(handleView, resizeMode = RESIZE_MODE_MOVE)
        installDrag(label, resizeMode = RESIZE_MODE_MOVE)
        addHeaderBtn(FloatingChromeIcon.MINIMIZE, 34, "缩成悬浮图标") { minimize() }
        addHeaderBtn(FloatingChromeIcon.MORE, 34, "小窗操作") { showMenu(it) }
        addHeaderBtn(FloatingChromeIcon.CLOSE, 34, "关闭${target.label}小窗") { closeThis() }

        val headerDiv = View(themed)
        val footerDiv = View(themed)
        column.addView(header, LinearLayout.LayoutParams(-1, dp(HEADER_HEIGHT_DP)))
        column.addView(headerDiv, LinearLayout.LayoutParams(-1, (1f * density).roundToInt().coerceAtLeast(1)))
        column.addView(compose, LinearLayout.LayoutParams(-1, 0, 1f))
        column.addView(footerDiv, LinearLayout.LayoutParams(-1, (1f * density).roundToInt().coerceAtLeast(1)))

        val footerBar = FrameLayout(themed)
        val resizeLeft = ImageView(themed).apply {
            setImageDrawable(FloatingChromeIconDrawable(FloatingChromeIcon.RESIZE_GRIP_LEFT, density))
            scaleType = ImageView.ScaleType.FIT_START
            setPadding(dp(10), dp(5), dp(14), dp(5))
            contentDescription = "左下角拖动调整小窗大小"
        }
        installDrag(resizeLeft, resizeMode = RESIZE_MODE_LEFT)
        val hintLabel = TextView(themed).apply {
            textSize = 10.5f
            gravity = Gravity.CENTER
            setPadding(dp(4), 0, dp(4), 0)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setOnClickListener { if (movingContent) setMovingContent(false) }
        }
        contentHintLabel = hintLabel
        installDrag(hintLabel, resizeMode = RESIZE_MODE_MOVE, enabled = { !movingContent })
        updateContentHint()
        val resize = ImageView(themed).apply {
            setImageDrawable(FloatingChromeIconDrawable(FloatingChromeIcon.RESIZE_GRIP, density))
            scaleType = ImageView.ScaleType.FIT_END
            setPadding(dp(14), dp(5), dp(10), dp(5))
            contentDescription = "右下角拖动调整小窗大小"
        }
        installDrag(resize, resizeMode = RESIZE_MODE_RIGHT)
        val hintLp = FrameLayout.LayoutParams(-1, -1, Gravity.CENTER).apply {
            leftMargin = dp(48)
            rightMargin = dp(48)
        }
        footerBar.addView(resizeLeft, FrameLayout.LayoutParams(dp(48), -1, Gravity.START or Gravity.CENTER_VERTICAL))
        footerBar.addView(hintLabel, hintLp)
        footerBar.addView(resize, FrameLayout.LayoutParams(dp(48), -1, Gravity.END or Gravity.CENTER_VERTICAL))
        column.addView(footerBar, LinearLayout.LayoutParams(-1, dp(RESIZE_BAR_HEIGHT_DP)))

        chromeRefs = FloatingChromeViewRefs(
            root, frame, border, column, header, handleView,
            label, buttons, headerDiv, footerBar, footerDiv, hintLabel, resizeLeft, resize
        )
        root.addView(column, FrameLayout.LayoutParams(-1, -1))
        root.isFocusable = false
        root.isFocusableInTouchMode = false
    }

    private fun bindNativeSurfaceView(view: ChromeSurfaceView?) {
        native?.setContentViewportListener(null)
        native?.setContentPanModeListener(null)
        native?.setCanvasSizeListener(null)
        native = view
        view?.setRenderConfig(host.currentRenderConfig())
        view?.setHostGeometryChanging(geometryGestureActive)
        view?.setContentReflowEnabled(userUnlockedAspectRatio)
        view?.setCanvasSizeListener { syncLockedCanvasAspectRatio() }
        view?.setContentViewport(contentViewport)
        view?.setContentViewportListener { changed ->
            contentViewport = changed
            host.contentViewportStore.save(target.component.packageName, changed)
            updateContentHint()
        }
        view?.setContentPanModeListener { moving ->
            movingContent = moving
            updateContentHint()
        }
        view?.setHostPresentationVisible(!isHidden() && !rootParked)
    }

    private fun scheduleCoalescedLayoutSync() {
        if (isHidden()) return
        applyWindowBounds()
        if (pendingAnimatedLayoutSync || disposed || updateFailed) return
        pendingAnimatedLayoutSync = true
        root.postOnAnimation(animatedLayoutSync)
    }

    private fun cancelCoalescedLayoutSync() {
        root.removeCallbacks(animatedLayoutSync)
        pendingAnimatedLayoutSync = false
    }

    private fun flushCoalescedLayoutSync() {
        cancelCoalescedLayoutSync()
        applyWindowBounds()
        updateRoot()
    }

    private fun syncLiveChromeInsetsForResize() {
        val live = native
        if (live != null && live.width > 0 && live.height > 0) {
            placement.updateChromeInsets(
                (placement.window.width - live.width).coerceAtLeast(0),
                (placement.window.height - live.height).coerceAtLeast(0),
                snapWindowIfLocked = false
            )
        } else {
            placement.updateChromeInsets(fixedChromeWidthPx(), fixedChromeHeightPx(), snapWindowIfLocked = false)
        }
    }

    private fun abortActiveDragGesture() {
        cancelCoalescedLayoutSync()
        dragSession.abort()
        if (geometryGestureActive) {
            geometryGestureActive = false
            native?.setHostGeometryChanging(false)
        }
    }

    private fun finishDragGesture(commit: Boolean, start: ApplicationWindowRect?) {
        if (start != null) {
            if (!commit) placement.moveWindow(start, 0, 0)
            flushCoalescedLayoutSync()
            if (commit) saveCurrentGeometry()
        }
        geometryGestureActive = false
        native?.setHostGeometryChanging(false)
    }

    private fun installDrag(view: View, resizeMode: Int, enabled: () -> Boolean = { true }) {
        var gestureToken = 0L
        val isResize = resizeMode != RESIZE_MODE_MOVE
        view.setOnTouchListener { _, event ->
            if (!enabled()) return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    host.setActiveWindow(this)
                    popup?.dismiss()
                    recoveryAttempts = 0
                    if (isResize) syncLiveChromeInsetsForResize()
                    gestureToken = dragSession.begin(event.rawX, event.rawY, placement.window, resizeMode)
                    geometryGestureActive = true
                    native?.setHostGeometryChanging(true)
                }
                MotionEvent.ACTION_MOVE -> dragSession.deltaFor(gestureToken, event.rawX, event.rawY)?.let { (s, dx, dy) ->
                    when (resizeMode) {
                        RESIZE_MODE_RIGHT -> placement.resizeWindow(s, dx, dy)
                        RESIZE_MODE_LEFT -> placement.resizeWindowFromLeft(s, dx, dy)
                        else -> placement.moveWindow(s, dx, dy)
                    }
                    scheduleCoalescedLayoutSync()
                }
                MotionEvent.ACTION_UP -> {
                    val current = dragSession.finish(gestureToken)
                    gestureToken = 0L
                    if (current != null) finishDragGesture(commit = true, start = current)
                }
                MotionEvent.ACTION_CANCEL -> {
                    val current = dragSession.finish(gestureToken)
                    gestureToken = 0L
                    if (current != null) finishDragGesture(commit = false, start = current)
                }
            }
            true
        }
    }

    private fun applyWindowBounds() {
        val rect = placement.window
        params.x = safe.left + rect.x
        params.y = safe.top + rect.y
        params.width = rect.width
        params.height = rect.height
    }

    private fun prepareWindowLayoutParams(
        hidden: Boolean,
        focused: Boolean,
        renderConfig: EmbeddedWindowRenderConfig = host.currentRenderConfig().sanitized()
    ) {
        applyWindowBounds()
        params.alpha = if (hidden) 0f else renderConfig.windowAlpha
        params.flags = applicationWindowFocusFlags(
            current = params.flags,
            hidden = hidden,
            remoteInput = !inputAllowed,
            windowFocused = focused
        )
    }

    private fun currentLayoutSnapshot(): WindowLayoutSnapshot = WindowLayoutSnapshot(
        x = params.x,
        y = params.y,
        width = params.width,
        height = params.height,
        flags = params.flags,
        alpha = params.alpha
    )

    private fun updateRoot(initialAttach: Boolean = false) {
        if (disposed || updateFailed) return
        rootUpdateGate.run(
            shouldPropagateFailure = {
                shouldPropagateInitialAttachFailure(initialAttach, rootRegistration.registered)
            },
            body = {
                if (isHidden()) {
                    if (rootRegistration.registered) {
                        rootRegistration.hide { wm.removeViewImmediate(root) }
                    }
                    lastAppliedLayoutSnapshot = null
                    rememberAppliedWindow()
                    return@run
                }
                val wasParked = rootParked
                val targetSnapshot = currentLayoutSnapshot()
                if (!wasParked && targetSnapshot.matches(lastAppliedLayoutSnapshot)) {
                    return@run
                }
                if (wasParked) {
                    root.visibility = View.VISIBLE
                    root.alpha = 1f
                    chromeRefs?.columnLayout?.visibility = View.VISIBLE
                }
                host.pendingRemovals.cancelPending(rootRegistration)
                rootRegistration.show(add = { wm.addView(root, params) }, update = { wm.updateViewLayout(root, params) })
                lastAppliedLayoutSnapshot = targetSnapshot
                if (wasParked) native?.setHostPresentationVisible(true)
                rememberAppliedWindow()
                windowRetry?.cancel()
                windowRetry = null
                recoveryAttempts = 0
            },
            onFailure = { err ->
                AppRuntimeLogStore.warn(
                    RuntimeLogCategory.EMBEDDED,
                    "EMBEDDED_WINDOW_UPDATE_FAIL",
                    "${target.component.packageName}: ${err.javaClass.simpleName}: ${err.message.orEmpty().take(120)}"
                )
                handleUpdateRootFailure()
            }
        )
    }

    private fun restoreConfirmedPlacementState() {
        placement.restore()
        placement.moveWindow(confirmedRect, 0, 0)
        if (confirmedMode != ApplicationWindowMode.WINDOW) applyPlacementMode(placement, confirmedMode)
        minimized = confirmedMode != ApplicationWindowMode.WINDOW
        native?.setHostPresentationVisible(!isHidden() && !rootParked)
    }

    private fun handleUpdateRootFailure() {
        if (isHidden() || rootParked) {
            lastAppliedLayoutSnapshot = null
            native?.setHostPresentationVisible(false)
            root.alpha = 0f
            root.visibility = View.GONE
            if (isHidden()) {
                params.alpha = 0f
                params.flags = applicationWindowFocusFlags(params.flags, true, false, false)
                runCatchingCancellable { rootRegistration.updateIfRegistered { wm.updateViewLayout(root, params) } }
            }
            scheduleWindowRecovery()
            return
        }
        val previous = confirmedParams
        val hostPermissionValid = android.provider.Settings.canDrawOverlays(context)
        if (previous != null && hostPermissionValid) {
            params.copyFrom(previous)
            if (runCatchingCancellable { wm.updateViewLayout(root, params) }.isSuccess) {
                lastAppliedLayoutSnapshot = currentLayoutSnapshot()
                restoreConfirmedPlacementState()
                if (recoveryAttempts == 0) {
                    Toast.makeText(context, "窗口更新未完成，已保留应用并恢复原尺寸", Toast.LENGTH_SHORT).show()
                }
                return
            }
        }
        if (hostPermissionValid) {
            restoreConfirmedPlacementState()
            if (minimized && !rollingBackIcon) updateIcon(allowWindowRollback = true)
            if (recoveryAttempts == 0) {
                Toast.makeText(context, "窗口更新暂未完成，应用会话仍保留", Toast.LENGTH_SHORT).show()
            }
            scheduleWindowRecovery()
            return
        }
        updateFailed = true
        root.visibility = View.GONE
        native?.stop()
        removeIcon()
        host.scope.launch {
            closeThis()
            Toast.makeText(context, "小窗状态更新失败，已关闭本次窗口", Toast.LENGTH_SHORT).show()
        }
    }

    private fun scheduleWindowRecovery() {
        if (disposed || updateFailed || windowRetry != null) return
        if (recoveryAttempts >= 3) {
            if (!isHidden() && rootParked) {
                updateFailed = true
                host.scope.launch {
                    closeThis()
                    Toast.makeText(context, "小窗恢复失败，已关闭占位窗口", Toast.LENGTH_SHORT).show()
                }
            }
            return
        }
        val attempt = ++recoveryAttempts
        windowRetry = host.scope.launch {
            delay(250L * attempt)
            windowRetry = null
            updateRoot()
        }
    }

    private fun rememberAppliedWindow() {
        confirmedParams = WindowManager.LayoutParams().apply { copyFrom(params) }
        confirmedMode = placement.mode
        confirmedRect = placement.window
    }

    private fun applyRootVisibility(hidden: Boolean, focused: Boolean) {
        if (hidden) {
            root.alpha = 0f
            root.elevation = 0f
            chromeRefs?.columnLayout?.visibility = View.GONE
            if (root.visibility != View.GONE) root.visibility = View.GONE
            root.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        } else {
            chromeRefs?.columnLayout?.visibility = View.VISIBLE
            if (root.visibility != View.VISIBLE) root.visibility = View.VISIBLE
            root.alpha = 1f
            root.elevation = dp(if (focused) 12 else 4).toFloat()
            root.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        }
    }

    private fun applyWindowFlags(configOverride: EmbeddedWindowRenderConfig? = null) {
        if (!attached || disposed || updateFailed) return
        val hidden = isHidden()
        val cfg = (configOverride ?: host.currentRenderConfig()).sanitized()
        if (hidden) {
            abortActiveDragGesture()
            setMovingContent(false)
            prepareWindowLayoutParams(hidden = true, focused = false, renderConfig = cfg)
            // Detach from WindowManager while the view hierarchy is still intact so SurfaceFlinger
            // drops the window atomically in one frame instead of flashing a blank/GONE frame first.
            updateRoot()
            native?.setHostPresentationVisible(false)
            applyRootVisibility(hidden = true, focused = false)
        } else {
            val focused = host.isActiveWindow(this)
            prepareWindowLayoutParams(hidden = false, focused = focused, renderConfig = cfg)
            applyRootVisibility(hidden = false, focused = focused)
            updateRoot()
            native?.setHostPresentationVisible(!rootParked)
        }
        if (awaitingAuthorization || host.isAuthorizationUiHidden()) removeIcon()
        else if (minimized && !rollingBackIcon) updateIcon()
    }

    fun minimize() {
        if (disposed || updateFailed || awaitingAuthorization || host.isAuthorizationUiHidden()) return
        saveCurrentGeometry()
        popup?.dismiss()
        (context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
            .hideSoftInputFromWindow(root.windowToken, 0)
        placement.minimize()
        minimized = true
        if (host.isActiveWindow(this)) {
            host.setActiveWindow(host.fallbackActiveWindow(this))
        }
        root.clearFocus()
        updateVisualChrome()
        applyWindowFlags()
    }

    fun restore(): Boolean {
        if (disposed || updateFailed || awaitingAuthorization || host.isAuthorizationUiHidden()) return false
        val wasMinimized = minimized
        val previousMode = placement.mode
        recoveryAttempts = 0
        popup?.dismiss()
        placement.restore()
        minimized = false
        updateVisualChrome()
        applyWindowFlags()
        if (!rootRegistration.registered) {
            if (wasMinimized) {
                applyPlacementMode(placement, previousMode)
                minimized = true
                native?.setHostPresentationVisible(false)
                if (host.isActiveWindow(this)) host.setActiveWindow(host.fallbackActiveWindow(this))
                updateIcon(allowWindowRollback = false)
            }
            return false
        }
        host.setActiveWindow(this)
        removeIcon()
        return isVisibleWindow()
    }

    private fun dock(left: Boolean) {
        if (disposed || updateFailed || awaitingAuthorization || host.isAuthorizationUiHidden()) return
        saveCurrentGeometry()
        popup?.dismiss()
        (context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
            .hideSoftInputFromWindow(root.windowToken, 0)
        placement.dock(left)
        minimized = true
        if (host.isActiveWindow(this)) {
            host.setActiveWindow(host.fallbackActiveWindow(this))
        }
        root.clearFocus()
        updateVisualChrome()
        applyWindowFlags()
    }

    private fun closeThis() {
        saveCurrentGeometry()
        dispose()
        host.onWindowClosed(this)
    }

    fun applyRenderConfig(config: EmbeddedWindowRenderConfig) {
        if (!attached || disposed || updateFailed) return
        val safeConfig = config.sanitized()
        native?.setRenderConfig(safeConfig)
        updateContentHint(safeConfig)
        applyWindowFlags(configOverride = safeConfig)
    }

    private fun updateContentHint(configOverride: EmbeddedWindowRenderConfig? = null) {
        val cfg = (configOverride ?: host.currentRenderConfig()).sanitized()
        val scalePct = (cfg.renderScale * 100).roundToInt()
        val engineTag = if (cfg.effectiveSurfaceMode(contentViewport.zoom) == EmbeddedRenderSurfaceMode.SURFACE_VIEW) {
            "零拷贝"
        } else {
            "兼容"
        }
        contentHintLabel?.text = if (movingContent) "退出移动"
        else "$engineTag ${scalePct}% · ${if (contentViewport.zoom == 1f) "适配" else "${(contentViewport.zoom * 100).roundToInt()}%"}"
        contentHintLabel?.contentDescription = if (movingContent) "正在移动画面，拖动调整位置，点按返回应用操作"
        else "左右底角可缩放窗口，渲染与透明度在小窗菜单调整"
    }

    private fun setMovingContent(moving: Boolean) {
        val allowed = moving && contentViewport.zoom > 1f && !isHidden()
        movingContent = allowed
        native?.setContentPanMode(allowed)
        updateContentHint()
    }

    private fun setContentZoom(zoom: Float) {
        setMovingContent(false)
        contentViewport = if (zoom == 1f) EmbeddedContentViewport()
        else contentViewport.copy(zoom = zoom).sanitized()
        native?.setContentViewport(contentViewport)
        host.contentViewportStore.save(target.component.packageName, contentViewport)
        updateContentHint()
    }

    private fun openFullscreenAndClose() {
        val comp = target.component
        closeThis()
        val launch = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER)
            .setComponent(comp)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        val started = runCatchingCancellable { context.startActivity(launch); true }.getOrDefault(false)
        if (!started) {
            runCatchingCancellable {
                context.startActivity(Intent(Intent.ACTION_MAIN).setComponent(comp).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }.onFailure { err ->
                AppRuntimeLogStore.warn(
                    RuntimeLogCategory.EMBEDDED,
                    "EMBEDDED_FULLSCREEN_LAUNCH_FAIL",
                    "${comp.flattenToShortString()}: ${err.javaClass.simpleName}: ${err.message.orEmpty().take(120)}"
                )
            }
        }
    }

    private fun toggleAspectRatioLock() {
        val lockNow = !placement.aspectRatioLocked
        userUnlockedAspectRatio = !lockNow
        val view = native
        if (lockNow && view != null) {
            val fullCanvas = view.fullPhoneCanvasSize() ?: view.canvasSize()
            if (fullCanvas != null) {
                placement.lockContentAspectRatio(
                    fullCanvas.first, fullCanvas.second,
                    if (view.width > 0) (placement.window.width - view.width).coerceAtLeast(0) else fixedChromeWidthPx(),
                    if (view.height > 0) (placement.window.height - view.height).coerceAtLeast(0) else fixedChromeHeightPx(),
                    snapWindow = false
                )
            }
        }
        placement.setAspectRatioLocked(lockNow, snapWindow = lockNow)
        native?.setContentReflowEnabled(!lockNow)
        if (lockNow) {
            applyWindowBounds()
            updateRoot()
        }
        saveCurrentGeometry()
    }

    private fun handleMenuAction(action: Int, value: Float, canToggleRatio: Boolean) {
        if (handleRenderMenuAction(action, value)) return
        when (action) {
            MENU_ACTION_TOGGLE_MINIMIZE -> if (minimized) restore() else minimize()
            MENU_ACTION_OPEN_FULLSCREEN -> openFullscreenAndClose()
            MENU_ACTION_SELECT_ZOOM -> setContentZoom(value)
            MENU_ACTION_TOGGLE_PAN -> setMovingContent(!movingContent)
            MENU_ACTION_TOGGLE_RATIO -> if (canToggleRatio) toggleAspectRatioLock()
            MENU_ACTION_FLOAT_ICON -> if (minimized) { placement.floatIcon(); updateIcon() } else minimize()
            MENU_ACTION_DOCK_LEFT -> dock(true)
            MENU_ACTION_DOCK_RIGHT -> dock(false)
            MENU_ACTION_CLOSE_WINDOW -> closeThis()
        }
    }

    private fun handleRenderMenuAction(action: Int, value: Float): Boolean {
        when (action) {
            MENU_ACTION_SELECT_RENDER_MODE -> {
                val mode = if (value < 0.5f) EmbeddedRenderSurfaceMode.SURFACE_VIEW else EmbeddedRenderSurfaceMode.TEXTURE_VIEW
                host.updateRenderConfig { it.copy(surfaceMode = mode) }
            }
            MENU_ACTION_SELECT_RENDER_SCALE -> host.updateRenderConfig { it.copy(renderScale = value) }
            MENU_ACTION_SELECT_WINDOW_ALPHA -> host.updateRenderConfig { it.copy(windowAlpha = value) }
            else -> return false
        }
        return true
    }

    private fun showMenu(anchor: View) {
        popup?.dismiss()
        val canToggleRatio = !minimized && (placement.hasContentAspectRatio || native?.canvasSize() != null)
        val menuState = FloatingMenuState(
            appLabel = target.label,
            minimized = minimized,
            mode = placement.mode,
            currentZoom = contentViewport.zoom,
            movingContent = movingContent,
            showAspectRatioToggle = canToggleRatio,
            aspectRatioLocked = placement.aspectRatioLocked,
            renderConfig = host.currentRenderConfig()
        )
        val menuHandler = FloatingMenuHandler { action, value -> handleMenuAction(action, value, canToggleRatio) }
        popup = showFloatingWindowActionMenu(themed, anchor, density, latestPanelStyle, menuState, menuHandler)?.apply {
            setOnDismissListener { if (popup === this) popup = null }
        }
    }

    private fun canDisplayIcon(): Boolean =
        !disposed && !updateFailed && minimized && !awaitingAuthorization && !host.isAuthorizationUiHidden()

    private fun updateIcon(allowWindowRollback: Boolean = true) {
        if (!canDisplayIcon()) return
        val bounds = placement.iconBounds()
        iconParams.x = safe.left + bounds.x
        iconParams.y = safe.top + bounds.y
        iconParams.width = bounds.width
        iconParams.height = bounds.height
        icon.contentDescription = "${target.label}小窗，点按还原，长按管理，拖到边缘贴边"
        icon.alpha = 1f
        icon.visibility = View.VISIBLE
        val iconShowResult = runCatchingCancellable {
            host.pendingRemovals.cancelPending(iconRegistration)
            iconRegistration.show(
                add = { wm.addView(icon, iconParams) },
                update = { wm.updateViewLayout(icon, iconParams) }
            )
            icon.invalidate()
            iconUpdateWarningShown = false
        }
        val err = iconShowResult.exceptionOrNull() ?: return
        AppRuntimeLogStore.warn(
            RuntimeLogCategory.EMBEDDED,
            "EMBEDDED_ICON_UPDATE_FAIL",
            "${target.component.packageName}: ${err.javaClass.simpleName}: ${err.message.orEmpty().take(120)}"
        )
        if (iconRegistration.registered) {
            if (!iconUpdateWarningShown) {
                iconUpdateWarningShown = true
                Toast.makeText(context, "图标位置暂未更新，保留原收纳状态", Toast.LENGTH_SHORT).show()
            }
            return
        }
        val iconCleared = runCatchingCancellable {
            wm.removeViewImmediate(icon)
            true
        }.getOrElse { removeErr ->
            removeErr is IllegalArgumentException && icon.parent == null
        }
        if (!iconCleared || !allowWindowRollback || rollingBackIcon) {
            icon.alpha = 0f
            icon.visibility = View.GONE
            Toast.makeText(context, "悬浮图标暂不可用，应用会话与收纳状态仍保留", Toast.LENGTH_SHORT).show()
            return
        }
        recoverFromFailedIconAdd()
    }

    private fun recoverFromFailedIconAdd() {
        val previousMode = placement.mode
        rollingBackIcon = true
        val restored = try {
            rollbackFailedIconToWindow(
                previousMode = previousMode,
                isVisiblyHosted = { isVisibleWindow() },
                restoreToWindow = {
                    placement.restore()
                    minimized = false
                    applyWindowFlags()
                },
                activateWindow = {
                    host.setActiveWindow(this)
                    native?.setHostPresentationVisible(!isHidden() && !rootParked)
                },
                revertToMinimized = { mode ->
                    if (!disposed && !updateFailed) {
                        applyPlacementMode(placement, mode)
                        minimized = true
                        native?.setHostPresentationVisible(false)
                        if (host.isActiveWindow(this)) {
                            host.setActiveWindow(host.fallbackActiveWindow(this))
                        }
                        icon.alpha = 0f
                        icon.visibility = View.GONE
                    }
                }
            )
        } finally {
            rollingBackIcon = false
        }
        if (restored) {
            icon.alpha = 1f
            icon.visibility = View.VISIBLE
            Toast.makeText(context, "悬浮图标无法显示，已还原小窗", Toast.LENGTH_SHORT).show()
        } else if (!disposed && !updateFailed) {
            Toast.makeText(context, "悬浮图标与小窗暂不可用，应用会话仍保留", Toast.LENGTH_SHORT).show()
        }
    }

    private fun removeIcon() {
        if (!host.pendingRemovals.enqueueOrRemove(
                iconRegistration,
                { wm.removeViewImmediate(icon) },
                { icon.alpha = 0f; icon.visibility = View.GONE }
            )
        ) {
            host.schedulePendingRemovalDrain()
        }
    }

    fun reconfigure() {
        if (disposed) return
        abortActiveDragGesture()
        recoveryAttempts = 0
        popup?.dismiss()
        safe = host.displayBounds()
        placement.reconfigure(safe.width(), safe.height())
        applyWindowBounds()
        updateRoot()
        if (minimized) updateIcon()
    }

    fun dispose() {
        if (disposed) return
        disposed = true
        abortActiveDragGesture()
        placement.close()
        popup?.dismiss()
        popup = null
        iconJob?.cancel()
        windowRetry?.cancel()
        windowRetry = null
        if (awaitingAuthorization) {
            awaitingAuthorization = false
            host.onAuthorizationPendingChanged()
        }
        lastAppliedLayoutSnapshot = null
        // Remove the WindowManager views first so the window disappears in one atomic frame
        // before tearing down native surfaces and Compose children inside it.
        if (!host.pendingRemovals.enqueueOrRemove(
                rootRegistration,
                { wm.removeViewImmediate(root) },
                { root.alpha = 0f; root.visibility = View.GONE }
            )
        ) {
            host.schedulePendingRemovalDrain()
        }
        removeIcon()
        native?.release()
        native?.setContentViewportListener(null)
        native?.setContentPanModeListener(null)
        native?.setCanvasSizeListener(null)
        mountHandle?.dispose()
        mountHandle = null
        runCatchingCancellable { compose.disposeComposition() }
        owner.onPause()
        owner.onStop()
        owner.onDestroy()
        contentBack = null
        native = null
        icon.drawable = null
    }

    companion object {
        private const val HEADER_HEIGHT_DP = 44
        private const val RESIZE_BAR_HEIGHT_DP = 28
        private const val RESIZE_MODE_MOVE = 0
        private const val RESIZE_MODE_RIGHT = 1
        private const val RESIZE_MODE_LEFT = 2
    }
}
