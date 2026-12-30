package com.example.globalminusone.service.overlay

import android.content.Context
import android.graphics.Canvas
import android.view.Choreographer
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import com.example.globalminusone.data.GestureAction
import com.example.globalminusone.data.PanelAnchor
import com.example.globalminusone.data.ShowSideMode
import com.example.globalminusone.data.SuspensionBallConfig
import com.example.globalminusone.data.TriggerConfig
import com.example.globalminusone.data.TriggerSide
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.data.isOpenPanelAction
import com.example.globalminusone.data.policy.SuspensionBallInteractionMode
import com.example.globalminusone.data.policy.TriggerModeProfilePolicy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlin.math.hypot
import kotlin.math.roundToInt
import com.example.globalminusone.service.accessibility.AccessibilityMousePolicy

/** Service-owned operations needed by the suspension ball, read or invoked at use time. */
internal interface SuspensionBallHost {
    val suspensionBallConfig: SuspensionBallConfig
    val triggerConfig: TriggerConfig
    val destroying: Boolean
    val mouseActive: Boolean?
    fun enterMouse(view: View): Boolean?
    fun exitMouse()
    fun onMouseTouch(event: MotionEvent): Boolean?
    fun launchIdleFade(block: suspend CoroutineScope.() -> Unit): Job
    fun savePosition(xPercent: Float, yPercent: Float)
    fun getScreenSize(): Pair<Int, Int>
    fun performTickHaptic(useSystemVibrate: Boolean = false)
    fun executeGestureAction(
        action: GestureAction,
        defaultPanelSide: TriggerSide = TriggerSide.RIGHT,
        onOpenPanelAnchor: ((PanelAnchor) -> Unit)? = null,
        onOpenPanelSide: (TriggerSide) -> Unit
    ): Boolean
    fun animateOpenPanel(side: TriggerSide)
    fun animateOpenPanelAnchor(anchor: PanelAnchor) = animateOpenPanel(anchor.toLegacyTriggerSide())
    fun updateBallLayout(view: View, params: WindowManager.LayoutParams)
}

/**
 * 自定义悬浮球 View
 */
internal class SuspensionBallView(context: Context, private val host: SuspensionBallHost) : View(context) {

    private val renderer = SuspensionBallRenderer()
    private val feedback = BallFeedbackAnimator(this)

    private var downRawX = 0f
    private var downRawY = 0f
    private var downLpX = 0
    private var downLpY = 0

    private val gestureState = SuspensionBallGestureState()
    private var idleFadeJob: Job? = null
    private val snapController = SuspensionBallSnapController(this, host)
    private var velocityTracker: VelocityTracker? = null
    private var pendingDragLp: WindowManager.LayoutParams? = null
    private var pendingDragX = 0
    private var pendingDragY = 0
    private var dragFramePending = false

    private val dragLayoutFrameCallback = Choreographer.FrameCallback {
        dragFramePending = false
        flushPendingDragLayout()
    }

    private fun scheduleDragLayoutUpdate(lp: WindowManager.LayoutParams, newX: Int, newY: Int) {
        pendingDragLp = lp
        pendingDragX = newX
        pendingDragY = newY
        if (!dragFramePending) {
            dragFramePending = true
            Choreographer.getInstance().postFrameCallback(dragLayoutFrameCallback)
        }
    }

    private fun flushPendingDragLayout() {
        if (dragFramePending) {
            dragFramePending = false
            runCatching { Choreographer.getInstance().removeFrameCallback(dragLayoutFrameCallback) }
        }
        val lp = pendingDragLp ?: return
        pendingDragLp = null
        if (!isAttachedToWindow) return
        if (lp.x != pendingDragX || lp.y != pendingDragY) {
            lp.x = pendingDragX
            lp.y = pendingDragY
            if (!updateBallLayoutSafely(lp, "BALL_DRAG_LAYOUT_FAIL")) cancelMouseEntry()
        }
    }

    private fun cancelPendingDragLayout() {
        if (dragFramePending) {
            dragFramePending = false
            runCatching { Choreographer.getInstance().removeFrameCallback(dragLayoutFrameCallback) }
        }
        pendingDragLp = null
    }

    val isSnapAnimating: Boolean get() = snapController.isAnimating
    val isManuallyDragging: Boolean get() = gestureState.isDragging
    private var edgeDwell: Runnable? = null
    private var edgeAnchorX = 0f
    private var edgeAnchorY = 0f
    private var screenInteractive = true

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

    init {
        configureSuspensionBallAccessibility(this, { host.mouseActive == true }, host::exitMouse)
    }

    override fun performClick(): Boolean {
        val superHandled = super.performClick()
        if (host.mouseActive == true) {
            host.exitMouse()
            return true
        }
        val act = host.suspensionBallConfig.singleTapAction
        if (act == GestureAction.NONE) return superHandled
        if (host.suspensionBallConfig.vibrate) host.performTickHaptic(host.suspensionBallConfig.useSystemVibrate)
        executeBallGesture(act)
        return true
    }

    private fun syncDragFeedback() {
        feedback.setDragging(gestureState.isDragging)
    }

    private fun updateBallLayoutSafely(lp: WindowManager.LayoutParams, errorCode: String): Boolean {
        val failure = runCatching { host.updateBallLayout(this, lp) }.exceptionOrNull() ?: return true
        if (failure is Error) throw failure
        if (failure !is IllegalArgumentException) {
            AppRuntimeLogStore.warn(
                RuntimeLogCategory.OVERLAY,
                errorCode,
                "${failure.javaClass.simpleName}: ${failure.message.orEmpty().take(120)}"
            )
        }
        return false
    }

    private fun executeBallGesture(action: GestureAction) {
        feedback.triggerPulse()
        val sb = host.suspensionBallConfig
        val resolvedAnchor = TriggerModeProfilePolicy.resolveBallOpenAnchor(sb)
        val resolvedSide = resolvedAnchor.toLegacyTriggerSide(TriggerSide.LEFT)
        if (action.isOpenPanelAction() &&
            (sb.interactionMode == SuspensionBallInteractionMode.SIMPLE_TAP || sb.defaultShowSide != ShowSideMode.FOLLOW_TRIGGER)
        ) {
            host.animateOpenPanelAnchor(resolvedAnchor)
            return
        }
        host.executeGestureAction(
            action = action,
            defaultPanelSide = resolvedSide,
            onOpenPanelAnchor = { anchor -> host.animateOpenPanelAnchor(anchor) },
            onOpenPanelSide = { side -> host.animateOpenPanel(side) }
        )
    }

    private val gestureDetector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
            val sb = host.suspensionBallConfig
            val act = sb.singleTapAction
            val allowed = gestureState.canFireDetectorSingleTap(
                mouseActive = host.mouseActive == true,
                immediateSingleTapMode = isImmediateSingleTapBallMode(sb)
            ) && act != GestureAction.NONE
            if (!allowed) return false
            gestureState.markSingleTapConfirmed()
            super@SuspensionBallView.performClick()
            if (sb.vibrate) host.performTickHaptic(sb.useSystemVibrate)
            executeBallGesture(act)
            return true
        }
        override fun onDoubleTap(e: MotionEvent): Boolean {
            val sb = host.suspensionBallConfig
            if (!gestureState.canFireDetectorDoubleTap(mouseActive = host.mouseActive == true)) return false
            if (sb.interactionMode != SuspensionBallInteractionMode.CUSTOM_GESTURES) return false
            val act = sb.doubleTapAction
            if (act == GestureAction.NONE) return false
            gestureState.markDoubleTapConsumed()
            if (sb.vibrate) host.performTickHaptic(sb.useSystemVibrate)
            executeBallGesture(act)
            return true
        }
        override fun onLongPress(e: MotionEvent) {
            val sb = host.suspensionBallConfig
            when (gestureState.onLongPress(mouseActive = host.mouseActive == true, positionLocked = sb.positionLocked)) {
                BallLongPressTransition.IGNORED -> Unit
                BallLongPressTransition.EXECUTE_LOCKED_ACTION -> {
                    val lockedAct = TriggerModeProfilePolicy.resolveBallLongPressOutcome(sb, dragged = false)
                    if (lockedAct != null) {
                        if (sb.vibrate) host.performTickHaptic(sb.useSystemVibrate)
                        executeBallGesture(lockedAct)
                    }
                }
                BallLongPressTransition.START_DRAGGING -> {
                    if (sb.vibrate) host.performTickHaptic(sb.useSystemVibrate)
                    syncDragFeedback()
                    invalidate()
                }
            }
        }
    })

    private fun cancelSnapAnimation(flushPendingSave: Boolean = false) {
        snapController.cancel(flushPendingSave)
    }

    private fun recycleVelocityTracker() { velocityTracker?.recycle(); velocityTracker = null }

    private fun addRawMovement(event: MotionEvent) {
        val tracker = velocityTracker ?: return
        val raw = MotionEvent.obtain(event)
        try {
            raw.offsetLocation(event.rawX - event.x, event.rawY - event.y)
            tracker.addMovement(raw)
        } finally {
            raw.recycle()
        }
    }

    private fun startSpringSnap(
        lp: WindowManager.LayoutParams,
        startX: Int,
        targetX: Int,
        initialVelocityPxPerSec: Float,
        onSettled: () -> Unit
    ) {
        snapController.start(lp, startX, targetX, initialVelocityPxPerSec, onSettled)
    }

    fun cleanup() {
        cancelMouseEntry()
        cancelPendingDragLayout()
        host.exitMouse()
        cancelSnapAnimation(flushPendingSave = true)
        recycleVelocityTracker()
        gestureState.resetForCleanup()
        syncDragFeedback()
        animate().cancel()
        alpha = 1.0f
        feedback.cleanup()
        idleFadeJob?.cancel()
        idleFadeJob = null
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        updateBreatheMode(host.suspensionBallConfig.breatheMode)
        if (visibility == View.VISIBLE) scheduleIdleFade()
    }

    override fun onDetachedFromWindow() {
        cleanup()
        super.onDetachedFromWindow()
    }

    fun setScreenInteractive(interactive: Boolean) {
        if (screenInteractive == interactive) return
        screenInteractive = interactive
        updateBreatheMode(host.suspensionBallConfig.breatheMode)
    }

    fun updateBreatheMode(enabled: Boolean) {
        val active = enabled && screenInteractive && isAttachedToWindow && visibility == View.VISIBLE && host.mouseActive != true
        feedback.updateBreathe(active, host.suspensionBallConfig.breatheFrequencySeconds)
    }

    private fun resetIdleFadeTimer() {
        idleFadeJob?.cancel()
        idleFadeJob = null
        animate().cancel()
        if (alpha < 1.0f) {
            alpha = 1.0f
        }
    }

    fun scheduleIdleFade() {
        idleFadeJob?.cancel()
        val sbConfig = host.suspensionBallConfig
        if (sbConfig.autoFadeSeconds > 0 && host.mouseActive != true) {
            idleFadeJob = host.launchIdleFade {
                delay(sbConfig.autoFadeSeconds * 1000L)
                if (!isAttachedToWindow || visibility != View.VISIBLE || host.mouseActive == true) return@launchIdleFade
                animate().alpha(0.4f).setDuration(260L).start()
            }
        }
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        // View's constructor can dispatch this before Kotlin fields initialize.
        if (!isAttachedToWindow) return
        updateBreatheMode(host.suspensionBallConfig.breatheMode)
        if (visibility == View.VISIBLE) scheduleIdleFade() else {
            idleFadeJob?.cancel()
            animate().cancel()
        }
    }

    fun onMouseModeChanged(active: Boolean) {
        cancelMouseEntry()
        cancelPendingDragLayout()
        cancelSnapAnimation(flushPendingSave = true)
        recycleVelocityTracker()
        gestureState.onMouseModeChanged(active)
        syncDragFeedback()
        val cancel = MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_CANCEL, 0f, 0f, 0)
        try { gestureDetector.onTouchEvent(cancel) } finally { cancel.recycle() }
        resetIdleFadeTimer()
        updateBreatheMode(host.suspensionBallConfig.breatheMode)
        contentDescription = if (active) "鼠标触控球，滑动移动指针，短点点击，双指或长按退出" else "悬浮球"
        if (!active && !host.destroying) {
            val config = host.suspensionBallConfig
            val (screenWidth, screenHeight) = host.getScreenSize()
            val geom = computeBallWindowGeometry(
                screenWidth, screenHeight, config.radiusDp, resources.displayMetrics.density, config.posXPercent, config.posYPercent
            )
            (layoutParams as? WindowManager.LayoutParams)?.let { lp ->
                lp.x = geom.windowX
                lp.y = geom.windowY
                updateBallLayoutSafely(lp, "BALL_MOUSE_RESTORE_LAYOUT_FAIL")
            }
            scheduleIdleFade()
        }
        invalidate()
    }

    private fun cancelMouseEntry() { edgeDwell?.let { removeCallbacks(it) }; edgeDwell = null }

    private fun scheduleMouseEntry(lp: WindowManager.LayoutParams, screenWidth: Int, screenHeight: Int) {
        val config = host.suspensionBallConfig
        val density = resources.displayMetrics.density
        val edgeMargin = (12 * density).roundToInt()
        val padPx = (BALL_HALO_PADDING_DP * density).roundToInt()
        val visualSizePx = (config.radiusDp * 2 * density).roundToInt()
        val eligible = config.mouseMode && !gestureState.mouseEntryAttempted && gestureState.isDragging && gestureState.hasMoved
        if (!eligible || !AccessibilityMousePolicy.atEdge(lp.x + padPx, lp.y + padPx, visualSizePx, screenWidth, screenHeight, edgeMargin)) {
            cancelMouseEntry()
            return
        }
        if (edgeDwell != null && AccessibilityMousePolicy.dwellStillValid(
                edgeAnchorX, edgeAnchorY, lp.x.toFloat(), lp.y.toFloat(), touchSlop.toFloat())) return
        cancelMouseEntry()
        edgeAnchorX = lp.x.toFloat()
        edgeAnchorY = lp.y.toFloat()
        edgeDwell = Runnable {
            edgeDwell = null
            val current = layoutParams as? WindowManager.LayoutParams ?: return@Runnable
            val dragActive = gestureState.isTouched && gestureState.isDragging
            if (!isAttachedToWindow || visibility != View.VISIBLE || !dragActive || !host.suspensionBallConfig.mouseMode) {
                return@Runnable
            }
            val (width, height) = host.getScreenSize()
            if (!AccessibilityMousePolicy.atEdge(current.x + padPx, current.y + padPx, visualSizePx, width, height, edgeMargin)) {
                return@Runnable
            }
            gestureState.markMouseEntryAttempted()
            host.enterMouse(this) // Temporary edge control position does not replace the saved normal ball position.
        }.also { postDelayed(it, AccessibilityMousePolicy.EDGE_DWELL_MS) }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val sb = host.suspensionBallConfig
        feedback.render(
            canvas, width, height, sb.radiusDp, sb.alpha, resources.displayMetrics.density,
            sb.showIcon, host.mouseActive == true, gestureState.isTouched || gestureState.isDragging, renderer
        )
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        resetIdleFadeTimer()
        val isUpOrCancel = event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL
        if (host.mouseActive == true) {
            gestureState.onMouseTouchEvent(isUpOrCancel)
            return host.onMouseTouch(event) ?: true
        }
        if (gestureState.handleSuppressedEvent(isDown = event.actionMasked == MotionEvent.ACTION_DOWN, isUpOrCancel = isUpOrCancel)) {
            return true
        }
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            gestureState.onDown()
            syncDragFeedback()
            cancelSnapAnimation()
            recycleVelocityTracker()
            cancelMouseEntry()
        }
        gestureDetector.onTouchEvent(event)

        val density = resources.displayMetrics.density
        val sbConfig = host.suspensionBallConfig

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downRawX = event.rawX
                downRawY = event.rawY
                val lp = layoutParams as? WindowManager.LayoutParams
                downLpX = lp?.x ?: 0
                downLpY = lp?.y ?: 0
                feedback.onDown()
                velocityTracker = VelocityTracker.obtain()
                addRawMovement(event)
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                addRawMovement(event)
                val dx = event.rawX - downRawX
                val dy = event.rawY - downRawY
                val dist = hypot(dx, dy)
                val moveSlop = if (gestureState.isDragging) touchSlop.toFloat() else maxOf(touchSlop.toFloat(), 12f * density)
                gestureState.onMove(dist > moveSlop)

                if (gestureState.isDragging) {
                    val lp = layoutParams as? WindowManager.LayoutParams
                    if (lp != null) {
                        val (screenWidth, screenHeight) = host.getScreenSize()
                        val geom = computeBallWindowGeometry(
                            screenWidth, screenHeight, sbConfig.radiusDp, density, sbConfig.posXPercent, sbConfig.posYPercent
                        )
                        val minX = -geom.padPx
                        val minY = -geom.padPx
                        val maxX = (screenWidth - geom.visualSizePx - geom.padPx).coerceAtLeast(minX)
                        val maxY = (screenHeight - geom.visualSizePx - geom.padPx).coerceAtLeast(minY)
                        val newX = (downLpX + dx).roundToInt().coerceIn(minX, maxX)
                        val newY = (downLpY + dy).roundToInt().coerceAtLeast(minY).coerceAtMost(maxY)
                        scheduleDragLayoutUpdate(lp, newX, newY)
                        if (isAttachedToWindow) {
                            val mouseErr = runCatching { scheduleMouseEntry(lp, screenWidth, screenHeight) }.exceptionOrNull()
                            if (mouseErr is Error) throw mouseErr
                            if (mouseErr != null) {
                                cancelMouseEntry()
                                AppRuntimeLogStore.warn(
                                    RuntimeLogCategory.OVERLAY,
                                    "BALL_MOUSE_ENTRY_FAIL",
                                    "${mouseErr.javaClass.simpleName}: ${mouseErr.message.orEmpty().take(120)}"
                                )
                            }
                        }
                    }
                } else if (gestureState.canFireSwipeOrImmediateTap() &&
                    sbConfig.interactionMode == SuspensionBallInteractionMode.CUSTOM_GESTURES
                ) {
                    val maxShift = BALL_HALO_PADDING_DP * 0.78f * density
                    val reached = TriggerGesturePolicy.reachesSwipeDistance(dist, host.triggerConfig.minimumSwipeDistanceDp, density)
                    if (feedback.onCustomSwipeMove(dx, dy, dist, touchSlop, maxShift, reached) && sbConfig.vibrate) {
                        val dir = feedback.activeSwipeDir
                        if (dir != null && TriggerModeProfilePolicy.resolveBallSwipeAction(sbConfig, dir) != GestureAction.NONE) {
                            host.performTickHaptic(sbConfig.useSystemVibrate)
                        }
                    }
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                cancelMouseEntry()
                flushPendingDragLayout()
                feedback.onRelease(cancelOnly = false)
                val vxPxPerSec = velocityTracker?.let {
                    it.computeCurrentVelocity(1000, 6000f)
                    it.xVelocity
                } ?: 0f
                recycleVelocityTracker()
                val dx = event.rawX - downRawX
                val dy = event.rawY - downRawY
                val dist = hypot(dx, dy)
                val wasDragging = gestureState.isDragging
                val hadMoved = gestureState.hasMoved
                val allowTapOrSwipe = gestureState.canFireSwipeOrImmediateTap()

                if (wasDragging) {
                    gestureState.finishGesture()
                    syncDragFeedback()
                    if (hadMoved || dist > touchSlop) {
                        val (screenWidth, screenHeight) = host.getScreenSize()
                        val geom = computeBallWindowGeometry(
                            screenWidth, screenHeight, sbConfig.radiusDp, density, sbConfig.posXPercent, sbConfig.posYPercent
                        )
                        val lp = layoutParams as? WindowManager.LayoutParams
                        val (rawPosX, newPosY) = computeBallPercentFromWindowOrigin(
                            lp?.x ?: 0, lp?.y ?: 0, screenWidth, screenHeight, sbConfig.radiusDp, density
                        )
                        val maxVisualX = (screenWidth - geom.visualSizePx).coerceAtLeast(1).toFloat()
                        val newPosX = OverlayVisibilityPolicy.snapSuspensionBallXPercentWithVelocity(
                            posXPercent = rawPosX,
                            velocityXFractionPerSec = vxPxPerSec / maxVisualX,
                            snapToEdge = sbConfig.snapToEdge
                        )
                        val targetX = if (sbConfig.snapToEdge && lp != null) {
                            computeBallWindowGeometry(
                                screenWidth, screenHeight, sbConfig.radiusDp, density, newPosX, newPosY
                            ).windowX
                        } else {
                            lp?.x ?: 0
                        }
                        if (sbConfig.snapToEdge && lp != null && lp.x != targetX) {
                            // 延迟至弹簧贴边结算后再落盘，避免仓库回推立刻 updateViewLayout 打断贴边动画
                            startSpringSnap(lp, lp.x, targetX, vxPxPerSec) {
                                host.savePosition(newPosX, newPosY)
                            }
                        } else {
                            snapController.clearPendingSave()
                            host.savePosition(newPosX, newPosY)
                        }
                    } else {
                        snapController.flushPendingSaveIfNeeded()
                    }
                } else {
                    snapController.flushPendingSaveIfNeeded()
                    if (allowTapOrSwipe && TriggerGesturePolicy.reachesSwipeDistance(
                            dist, host.triggerConfig.minimumSwipeDistanceDp, density
                        )
                    ) {
                        val act = TriggerModeProfilePolicy.resolveBallSwipeAction(sbConfig, resolveBallSwipeDirection(dx, dy))
                        if (act != GestureAction.NONE) {
                            if (sbConfig.vibrate) host.performTickHaptic(sbConfig.useSystemVibrate)
                            executeBallGesture(act)
                        }
                        gestureState.finishGesture()
                    } else if (allowTapOrSwipe &&
                        isImmediateSingleTapBallMode(sbConfig) &&
                        sbConfig.singleTapAction != GestureAction.NONE &&
                        TriggerGesturePolicy.isTap(hadMoved, dist, touchSlop.toFloat())
                    ) {
                        gestureState.markImmediateSingleTapConsumed()
                        super.performClick()
                        if (sbConfig.vibrate) host.performTickHaptic(sbConfig.useSystemVibrate)
                        executeBallGesture(sbConfig.singleTapAction)
                        gestureState.finishGesture()
                    } else if (allowTapOrSwipe &&
                        !isImmediateSingleTapBallMode(sbConfig) &&
                        !hadMoved &&
                        dist <= touchSlop
                    ) {
                        // Keep state alive for ~300ms GestureDetector.onSingleTapConfirmed when double-tap is enabled.
                        gestureState.onUpAwaitingSingleTapConfirm()
                    } else {
                        gestureState.finishGesture()
                    }
                    syncDragFeedback()
                }
                invalidate()
                scheduleIdleFade()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                cancelMouseEntry()
                cancelPendingDragLayout()
                recycleVelocityTracker()
                gestureState.finishGesture()
                syncDragFeedback()
                snapController.flushPendingSaveIfNeeded()
                feedback.onRelease(cancelOnly = true)
                invalidate()
                scheduleIdleFade()
                return true
            }
        }
        return super.onTouchEvent(event)
    }
}

internal fun isImmediateSingleTapBallMode(config: SuspensionBallConfig): Boolean =
    config.interactionMode == SuspensionBallInteractionMode.SIMPLE_TAP ||
        config.doubleTapAction == GestureAction.NONE
