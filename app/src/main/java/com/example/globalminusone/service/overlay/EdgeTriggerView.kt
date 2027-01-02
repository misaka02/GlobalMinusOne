package com.example.globalminusone.service.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import androidx.core.view.WindowInsetsCompat
import com.example.globalminusone.data.GestureAction
import com.example.globalminusone.data.PanelAnchor
import com.example.globalminusone.data.TriggerConfig
import com.example.globalminusone.data.TriggerPosition
import com.example.globalminusone.data.TriggerSide
import com.example.globalminusone.data.TriggerWay
import com.example.globalminusone.data.policy.DEFAULT_TOUCH_ALPHA
import com.example.globalminusone.data.policy.MAX_SECOND_SLIDE_TIMEOUT_MS
import com.example.globalminusone.data.policy.MAX_TOUCH_ALPHA
import com.example.globalminusone.data.policy.MIN_SECOND_SLIDE_TIMEOUT_MS
import com.example.globalminusone.data.policy.MIN_TOUCH_ALPHA
import com.example.globalminusone.data.policy.sanitizeFiniteIn
import kotlin.math.hypot
import kotlin.math.roundToInt

/** Service-owned operations needed by an edge trigger, with configuration read at use time. */
internal interface EdgeTriggerHost {
    val triggerConfig: TriggerConfig
    val panelWidthPercent: Int
    val forceSecondSlide: Boolean get() = false
    val foregroundPackage: String get() = ""
    val isDestroying: Boolean get() = false
    var activeSide: TriggerSide
    var activeAnchor: PanelAnchor
        get() = PanelAnchor.fromTriggerSide(activeSide)
        set(value) { activeSide = value.toLegacyTriggerSide(activeSide) }
    fun setOpenProgress(progress: Float)
    fun getScreenSize(): Pair<Int, Int>
    fun resolveTriggerOpenSide(position: TriggerPosition, action: GestureAction? = null): TriggerSide
    fun resolveTriggerOpenAnchor(position: TriggerPosition, action: GestureAction? = null): PanelAnchor =
        PanelAnchor.fromTriggerSide(resolveTriggerOpenSide(position, action))
    fun resolveFollowPanelDimensions(): Pair<Float, Float> {
        val (screenW, screenH) = getScreenSize()
        return (screenW.toFloat() * (panelWidthPercent / 100f).coerceIn(0.3f, 1f)) to (screenH.toFloat() * 0.7f)
    }
    fun preparePanelForDragging(): Boolean
    fun onEdgeDragFinished() {}
    fun animateOpenPanel(side: TriggerSide, initialVelocity: Float = 0f)
    fun animateOpenPanelAnchor(anchor: PanelAnchor, initialVelocity: Float = 0f) =
        animateOpenPanel(anchor.toLegacyTriggerSide(activeSide), initialVelocity)
    fun animateClosePanel(initialVelocity: Float = 0f)
    fun performTickHaptic(useSystemVibrate: Boolean = false)
    fun executeGestureAction(
        action: GestureAction,
        defaultPanelSide: TriggerSide = TriggerSide.RIGHT,
        onOpenPanelAnchor: ((PanelAnchor) -> Unit)? = null,
        onOpenPanelSide: (TriggerSide) -> Unit
    ): Boolean
    fun getTriggerLayoutParams(
        position: TriggerPosition,
        screenWidth: Int,
        screenHeight: Int,
        config: TriggerConfig,
        callbackInsets: WindowInsetsCompat? = null
    ): WindowManager.LayoutParams
    fun updateTriggerLayout(view: View, params: WindowManager.LayoutParams)
}

internal fun resolveActionDownInterruptedTermination(
    gestureMode: GestureMode,
    isTouched: Boolean,
    activePointerId: Int,
    position: TriggerPosition,
    lastFollowProgress: Float
): EdgeDragTermination? {
    val hadActivePointer = activePointerId != TrackedPointerEvent.INVALID_POINTER_ID
    if (gestureMode == GestureMode.IDLE && !isTouched && !hadActivePointer) return null
    return resolveEdgeDragTermination(gestureMode, position, lastFollowProgress, "missed_cancel_before_down")
}

internal const val DEFAULT_EDGE_TRIGGER_COLOR_HEX: Long = 0xFFDFDFDDL

internal fun resolveEdgeTriggerColorInt(touchColorHex: Long): Int {
    val resolved = if (touchColorHex == 0L) DEFAULT_EDGE_TRIGGER_COLOR_HEX else touchColorHex
    return ((resolved and 0x00FFFFFFL) or 0xFF000000L).toInt()
}

internal fun resolveEdgeTriggerAlpha(
    touchVisible: Boolean,
    touchAlpha: Float,
    isTouched: Boolean,
    isSecondSlideHighlighted: Boolean
): Float {
    if (isSecondSlideHighlighted) return if (touchVisible) 1.0f else 0.85f
    if (!touchVisible) return 0f
    val visibleAlpha = touchAlpha.sanitizeFiniteIn(MIN_TOUCH_ALPHA, MAX_TOUCH_ALPHA, DEFAULT_TOUCH_ALPHA)
    return if (isTouched) maxOf(visibleAlpha, (visibleAlpha + 0.25f).coerceAtMost(1f)) else visibleAlpha
}

/**
 * 自定义边缘手势触发条 View
 */
internal class EdgeTriggerView(
    context: Context,
    val position: TriggerPosition,
    private val host: EdgeTriggerHost
) : View(context), IntentionalDetachAware {
    @Volatile
    private var intentionalRemove = false
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var downRawX = 0f; private var downRawY = 0f
    private val pointerTracker = EdgeTriggerPointerTracker()
    private var isTouched = false; private var hasVibrated = false; private var hasMoved = false
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var gestureMode = GestureMode.IDLE; private var pendingSwipeAction = GestureAction.NONE
    private var pendingSwipeDirection = TriggerSwipeDirection.RIGHT
    private var followDirection = TriggerSwipeDirection.RIGHT; private var dragStartProjectedPx = 0f
    private var lastFollowProgress = 0f
    private var dragStartDx = 0f; private var velocityTracker: VelocityTracker? = null
    private var hasMoveVelocitySample = false
    private val secondSlideGuard = SecondSlideGuard()
    private var isSecondSlideHighlighted = false; private var secondSlideResetRunnable: Runnable? = null
    private var pendingImeRefreshRunnable: Runnable? = null
    val isDraggingPanel: Boolean get() = gestureMode == GestureMode.FOLLOW_PANEL_DRAG
    override fun markIntentionalRemove() { intentionalRemove = true }
    internal fun scheduleImeLayoutRefresh(action: () -> Unit) {
        pendingImeRefreshRunnable?.let { removeCallbacks(it) }
        val runnable = Runnable {
            pendingImeRefreshRunnable = null
            action()
        }
        pendingImeRefreshRunnable = runnable
        post(runnable)
    }
    private fun clearPendingImeLayoutRefresh() {
        pendingImeRefreshRunnable?.let { removeCallbacks(it) }
        pendingImeRefreshRunnable = null
    }
    private fun clearSecondSlideHighlight() {
        secondSlideResetRunnable?.let { removeCallbacks(it) }; secondSlideResetRunnable = null
        if (isSecondSlideHighlighted) { isSecondSlideHighlighted = false; invalidate() }
    }
    private fun invalidateIfVisible(config: TriggerConfig) {
        if (config.touchVisible || isSecondSlideHighlighted) invalidate()
    }

    private fun executeEdgeGesture(action: GestureAction) {
        val defaultSide = host.resolveTriggerOpenSide(position, action)
        host.executeGestureAction(
            action = action,
            defaultPanelSide = defaultSide,
            onOpenPanelAnchor = { anchor -> host.animateOpenPanelAnchor(anchor) },
            onOpenPanelSide = { side -> host.animateOpenPanel(side) }
        )
    }

    private val gestureDetector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
            if (hasMoved || (gestureMode != GestureMode.IDLE && gestureMode != GestureMode.CLICK_WAITING)) return false
            val config = host.triggerConfig
            if (config.triggerWay == TriggerWay.SIDE_PULLDOWN) return false
            val act = config.singleTapAction
            if (act != GestureAction.NONE) {
                if (config.vibrate) host.performTickHaptic(config.useSystemVibrate)
                executeEdgeGesture(act)
                return true
            }
            return false
        }

        override fun onDoubleTap(e: MotionEvent): Boolean {
            if (hasMoved || (gestureMode != GestureMode.IDLE && gestureMode != GestureMode.CLICK_WAITING)) return false
            val config = host.triggerConfig
            if (config.triggerWay == TriggerWay.SIDE_PULLDOWN) return false
            val act = config.doubleTapAction
            if (act != GestureAction.NONE) {
                if (config.vibrate) host.performTickHaptic(config.useSystemVibrate)
                executeEdgeGesture(act)
                return true
            }
            return false
        }

        override fun onLongPress(e: MotionEvent) {
            val config = host.triggerConfig
            val act = config.longPressAction
            if (!TriggerGesturePolicy.shouldTriggerEdgeLongPress(
                    isAttachedToWindow, isTouched, hasMoved, gestureMode, config.triggerWay, act
                )
            ) {
                return
            }
            gestureMode = GestureMode.IGNORED
            if (config.vibrate) host.performTickHaptic(config.useSystemVibrate)
            executeEdgeGesture(act)
        }
    })

    private fun cancelGestureDetector() {
        val cancel = MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_CANCEL, 0f, 0f, 0)
        try { gestureDetector.onTouchEvent(cancel) } finally { cancel.recycle() }
    }

    private fun pointerRawX(event: MotionEvent, pointerIndex: Int): Float =
        event.getX(pointerIndex) + (event.rawX - event.x)

    private fun pointerRawY(event: MotionEvent, pointerIndex: Int): Float =
        event.getY(pointerIndex) + (event.rawY - event.y)

    private fun addRawVelocityMovement(event: MotionEvent) {
        val tracker = velocityTracker ?: return
        val raw = MotionEvent.obtain(event)
        try {
            raw.offsetLocation(event.rawX - event.x, event.rawY - event.y)
            tracker.addMovement(raw)
        } finally {
            raw.recycle()
        }
    }

    private fun obtainVelocityTracker(event: MotionEvent) {
        velocityTracker?.clear() ?: run { velocityTracker = VelocityTracker.obtain() }
        addRawVelocityMovement(event)
    }
    private fun recycleVelocityTracker() { velocityTracker?.recycle(); velocityTracker = null }
    private fun physicalTriggerSide(): TriggerSide =
        if (position == TriggerPosition.RIGHT) TriggerSide.RIGHT else TriggerSide.LEFT

    private fun updateSidePullProgress(dx: Float, dy: Float) {
        val (panelW, _) = TriggerGesturePolicy.resolveFollowDimensions(host)
        val screenH = host.getScreenSize().second
        val inward = SidePullTriggerPolicy.inwardDeltaPx(physicalTriggerSide(), dx, dragStartDx)
        lastFollowProgress = SidePullTriggerPolicy.followProgressWithInward(dy, dragStartProjectedPx, inward, screenH, panelW)
        host.setOpenProgress(lastFollowProgress)
    }

    private fun settleSidePullFollow(dx: Float, dy: Float, vx: Float, vy: Float, density: Float) {
        val config = host.triggerConfig
        val (panelW, _) = TriggerGesturePolicy.resolveFollowDimensions(host)
        val screenH = host.getScreenSize().second
        val triggerEdge = physicalTriggerSide()
        val inward = SidePullTriggerPolicy.inwardDeltaPx(triggerEdge, dx, dragStartDx)
        val prog = SidePullTriggerPolicy.followProgressWithInward(
            dy, dragStartProjectedPx, inward, screenH, panelW
        )
        val vProg = SidePullTriggerPolicy.releaseVelocityProgressPerSec(
            triggerEdge, vx, vy, screenH, panelW
        )
        val shouldOpen = SidePullTriggerPolicy.shouldSettleOpen(
            prog, vProg, dy, dragStartProjectedPx, inward, config.minimumSwipeDistanceDp, density
        )
        if (shouldOpen) {
            if (config.vibrate && !hasVibrated) host.performTickHaptic(config.useSystemVibrate)
            host.animateOpenPanelAnchor(host.activeAnchor, vProg)
        } else {
            host.animateClosePanel(vProg)
        }
    }

    private fun applyTermination(reason: String): EdgeDragTermination =
        resolveEdgeDragTermination(gestureMode, position, lastFollowProgress, reason).also { term ->
            pointerTracker.reset()
            isTouched = term.nextTouched; gestureMode = term.nextMode
            lastFollowProgress = term.nextProgress; pendingSwipeAction = term.nextPendingSwipeAction
        }

    override fun onDetachedFromWindow() {
        val wasIntentional = intentionalRemove; intentionalRemove = false
        val term = applyTermination("detach")
        clearPendingImeLayoutRefresh()
        cancelGestureDetector(); secondSlideGuard.cancel(); clearSecondSlideHighlight(); recycleVelocityTracker()
        super.onDetachedFromWindow(); dispatchEdgeDragTermination(term, host)
        EdgeTriggerDetachRecovery.handleDetach(position, wasIntentional, host.isDestroying)
    }

    override fun onAttachedToWindow() {
        intentionalRemove = false; super.onAttachedToWindow()
        if (visibility == View.VISIBLE) updateGestureExclusion(true)
    }

    fun updateGestureExclusion(enabled: Boolean) {
        applyEdgeTriggerGestureExclusion(this, host, enabled)
    }

    override fun onApplyWindowInsets(insets: android.view.WindowInsets): android.view.WindowInsets {
        val applied = super.onApplyWindowInsets(insets)
        refreshEdgeTriggerImeLayout(this, host, WindowInsetsCompat.toWindowInsetsCompat(insets, this))
        return applied
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (!isAttachedToWindow) return
        if (visibility == VISIBLE) refreshEdgeTriggerImeLayout(this, host, null)
        updateGestureExclusion(visibility == VISIBLE)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        if (visibility == View.VISIBLE) updateGestureExclusion(true)
    }
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val config = host.triggerConfig
        val effectiveAlpha = resolveEdgeTriggerAlpha(config.touchVisible, config.touchAlpha, isTouched, isSecondSlideHighlighted)
        if (effectiveAlpha <= 0.001f) return
        paint.color = resolveEdgeTriggerColorInt(config.touchColorHex); paint.alpha = (effectiveAlpha * 255).roundToInt().coerceIn(0, 255)
        val w = width.toFloat(); val h = height.toFloat(); val r = minOf(w, h) / 2f
        canvas.drawRoundRect(0f, 0f, w, h, r, r, paint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val config = host.triggerConfig
        val density = resources.displayMetrics.density
        val sidePull = config.triggerWay == TriggerWay.SIDE_PULLDOWN

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                settleStaleGestureBeforeActionDown(config)
                val tracked = pointerTracker.onActionDown(event.getPointerId(0), 0)
                if (tracked.action != TrackedPointerAction.START) return true
                handlePrimaryPointerDown(event, tracked.pointerIndex, config, density, sidePull)
                return true
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                pointerTracker.onActionPointerDown()
                cancelGestureDetector()
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                val tracked = pointerTracker.onActionMove { id -> event.findPointerIndex(id) }
                if (tracked.action != TrackedPointerAction.MOVE) return true
                handlePrimaryPointerMove(event, tracked.pointerIndex, config, density, sidePull)
                return true
            }

            MotionEvent.ACTION_POINTER_UP -> {
                val actionIndex = event.actionIndex
                val tracked = pointerTracker.onActionPointerUp(event.getPointerId(actionIndex), actionIndex)
                when (tracked.action) {
                    TrackedPointerAction.END ->
                        handlePrimaryPointerUp(event, tracked.pointerId, tracked.pointerIndex, config, density, sidePull)
                    TrackedPointerAction.CANCEL -> handleCancelEvent(config)
                    else -> Unit
                }
                return true
            }

            MotionEvent.ACTION_UP -> {
                val tracked = pointerTracker.onActionUp { id -> event.findPointerIndex(id) }
                when (tracked.action) {
                    TrackedPointerAction.END ->
                        handlePrimaryPointerUp(event, tracked.pointerId, tracked.pointerIndex, config, density, sidePull)
                    TrackedPointerAction.CANCEL -> handleCancelEvent(config)
                    else -> Unit
                }
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                pointerTracker.onCancel()
                handleCancelEvent(config)
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun handlePrimaryPointerDown(
        event: MotionEvent,
        pointerIndex: Int,
        config: TriggerConfig,
        density: Float,
        sidePull: Boolean
    ) {
        val rawX = pointerRawX(event, pointerIndex)
        val rawY = pointerRawY(event, pointerIndex)
        val now = android.os.SystemClock.elapsedRealtime()

        // 二次滑动防误触判定：首段须先完成有效向内滑动才布防，取消即清状态
        if (config.triggerWay == TriggerWay.SECOND_SLIDE || host.forceSecondSlide) {
            val timeoutMs = config.secondSlideTimeoutMs
                .coerceIn(MIN_SECOND_SLIDE_TIMEOUT_MS, MAX_SECOND_SLIDE_TIMEOUT_MS).toLong()
            val consumed = secondSlideGuard.tryConsumeArmed(
                rawX, rawY, host.foregroundPackage, now, timeoutMs, 48f * density
            )
            clearSecondSlideHighlight()
            if (!consumed) {
                secondSlideGuard.beginPriming(rawX, rawY)
                recycleVelocityTracker()
                gestureMode = GestureMode.SECOND_SLIDE_PRIMING
                return
            }
        } else {
            secondSlideGuard.cancel()
            clearSecondSlideHighlight()
        }

        obtainVelocityTracker(event)
        downRawX = rawX
        downRawY = rawY
        dragStartProjectedPx = 0f
        dragStartDx = 0f
        lastFollowProgress = 0f
        isTouched = true
        hasVibrated = false
        hasMoved = false
        hasMoveVelocitySample = false
        gestureMode = GestureMode.CLICK_WAITING
        pendingSwipeAction = GestureAction.NONE

        if (!sidePull) gestureDetector.onTouchEvent(event)
        invalidateIfVisible(config)
    }

    private fun handlePrimaryPointerMove(
        event: MotionEvent,
        pointerIndex: Int,
        config: TriggerConfig,
        density: Float,
        sidePull: Boolean
    ) {
        val rawX = pointerRawX(event, pointerIndex)
        val rawY = pointerRawY(event, pointerIndex)
        if (gestureMode == GestureMode.SECOND_SLIDE_PRIMING) {
            if (secondSlideGuard.updatePriming(rawX, rawY, position, config.minimumSwipeDistanceDp, density)) {
                isSecondSlideHighlighted = true; invalidate()
                if (config.vibrate) host.performTickHaptic(config.useSystemVibrate)
            }
            return
        }
        addRawVelocityMovement(event)
        hasMoveVelocitySample = true

        val dx = rawX - downRawX
        val dy = rawY - downRawY
        if (sidePull) {
            handleSidePullMove(dx, dy, config, density)
            return
        }

        if (event.pointerCount == 1) gestureDetector.onTouchEvent(event)

        val distance = hypot(dx, dy)
        if (distance > touchSlop) hasMoved = true

        when (gestureMode) {
            GestureMode.CLICK_WAITING,
            GestureMode.SWIPE_ACTION_PENDING -> {
                val step = TriggerGesturePolicy.stepEdgeSwipeMove(
                    currentMode = gestureMode,
                    pendingDirection = pendingSwipeDirection,
                    pendingAction = pendingSwipeAction,
                    position = position,
                    config = config,
                    dx = dx,
                    dy = dy,
                    touchSlopPx = touchSlop.toFloat(),
                    density = density
                )
                gestureMode = step.nextMode
                pendingSwipeDirection = step.pendingDirection
                pendingSwipeAction = step.pendingAction
                when (val effect = step.effect) {
                    is EdgeSwipeStepEffect.StartFollowPanel ->
                        beginFollowPanelDrag(config, effect.direction, effect.action, dx, dy)
                    is EdgeSwipeStepEffect.TriggerAction -> {
                        if (config.vibrate) host.performTickHaptic(config.useSystemVibrate)
                        executeEdgeGesture(effect.action)
                    }
                    EdgeSwipeStepEffect.None -> Unit
                }
            }
            GestureMode.FOLLOW_PANEL_DRAG -> {
                val (panelWidth, panelHeight) = TriggerGesturePolicy.resolveFollowDimensions(host)
                val progress = TriggerGesturePolicy.followProgressFromOffset(
                    followDirection, dx, dy, dragStartProjectedPx, panelWidth, panelHeight, panelHeight
                )
                lastFollowProgress = progress
                host.setOpenProgress(progress)
            }
            else -> {}
        }
    }

    private fun handleSidePullMove(dx: Float, dy: Float, config: TriggerConfig, density: Float) {
        if (gestureMode == GestureMode.IGNORED) return
        if (hypot(dx, dy) > touchSlop) hasMoved = true
        if (gestureMode != GestureMode.FOLLOW_PANEL_DRAG) {
            val recognition = SidePullTriggerPolicy.sidePullRecognition(
                dx, dy, touchSlop.toFloat(), config.minimumSwipeDistanceDp, density
            )
            if (!SidePullTriggerPolicy.supports(position) || recognition == SidePullRecognition.CANCEL) {
                gestureMode = GestureMode.IGNORED; hasMoved = true
                return
            }
            if (recognition == SidePullRecognition.FOLLOW) {
                host.activeAnchor = host.resolveTriggerOpenAnchor(position)
                dragStartProjectedPx = SidePullTriggerPolicy.resolveInitialSidePullStartDy(
                    dy = dy,
                    minimumDistanceDp = config.minimumSwipeDistanceDp,
                    density = density,
                    touchSlopPx = touchSlop.toFloat()
                )
                dragStartDx = dx
                if (!host.preparePanelForDragging()) {
                    gestureMode = GestureMode.IGNORED
                    return
                }
                gestureMode = GestureMode.FOLLOW_PANEL_DRAG
                if (config.vibrate && !hasVibrated) {
                    host.performTickHaptic(config.useSystemVibrate)
                    hasVibrated = true
                }
            }
        }
        if (gestureMode == GestureMode.FOLLOW_PANEL_DRAG) updateSidePullProgress(dx, dy)
    }

    private fun beginFollowPanelDrag(
        config: TriggerConfig,
        direction: TriggerSwipeDirection,
        action: GestureAction,
        dx: Float,
        dy: Float
    ) {
        host.activeAnchor = host.resolveTriggerOpenAnchor(position, action)
        followDirection = direction
        val projected = TriggerGesturePolicy.projectedDistance(direction, dx, dy)
        dragStartProjectedPx = TriggerGesturePolicy.resolveInitialDragStartProjectedPx(projected, touchSlop.toFloat())
        if (!host.preparePanelForDragging()) {
            gestureMode = GestureMode.IGNORED
            return
        }
        gestureMode = GestureMode.FOLLOW_PANEL_DRAG
        val (panelWidth, panelHeight) = TriggerGesturePolicy.resolveFollowDimensions(host)
        val initialProgress = TriggerGesturePolicy.followProgressFromOffset(
            followDirection, dx, dy, dragStartProjectedPx, panelWidth, panelHeight, panelHeight
        )
        lastFollowProgress = initialProgress
        host.setOpenProgress(initialProgress)
        if (config.vibrate && !hasVibrated) {
            host.performTickHaptic(config.useSystemVibrate)
            hasVibrated = true
        }
    }

    private fun handlePrimaryPointerUp(
        event: MotionEvent,
        pointerId: Int,
        pointerIndex: Int,
        config: TriggerConfig,
        density: Float,
        sidePull: Boolean
    ) {
        val rawX = pointerRawX(event, pointerIndex)
        val rawY = pointerRawY(event, pointerIndex)
        isTouched = false
        invalidateIfVisible(config)

        if (gestureMode == GestureMode.SECOND_SLIDE_PRIMING) {
            finishSecondSlidePrimingUp(rawX, rawY, config, density)
            return
        }

        // Do not feed ACTION_UP into VelocityTracker when MOVE samples already exist:
        // capacitive thumb-lift roll-back on UP injects phantom negative velocity spikes.
        if (!hasMoveVelocitySample) addRawVelocityMovement(event)
        velocityTracker?.computeCurrentVelocity(1000)
        val vx = velocityTracker?.getXVelocity(pointerId) ?: 0f
        val vy = velocityTracker?.getYVelocity(pointerId) ?: 0f
        recycleVelocityTracker()

        val dx = rawX - downRawX
        val dy = rawY - downRawY
        if (sidePull) {
            finishSidePullUp(dx, dy, vx, vy, config, density)
            return
        }

        val wasDragging = gestureMode == GestureMode.FOLLOW_PANEL_DRAG
        val prevMode = gestureMode
        val prevPendingDir = pendingSwipeDirection
        val prevPendingAction = pendingSwipeAction
        gestureMode = GestureMode.IDLE
        pendingSwipeAction = GestureAction.NONE
        lastFollowProgress = 0f
        when (prevMode) {
            GestureMode.FOLLOW_PANEL_DRAG -> {
                cancelGestureDetector()
                TriggerGesturePolicy.settleFollowDrag(
                    host, followDirection, dragStartProjectedPx, dx, dy, vx, vy, density
                )
            }
            GestureMode.CLICK_WAITING,
            GestureMode.SWIPE_ACTION_PENDING -> finishPendingOrClickWaitingUp(
                event = event,
                prevMode = prevMode,
                prevPendingDir = prevPendingDir,
                prevPendingAction = prevPendingAction,
                dx = dx,
                dy = dy,
                vx = vx,
                vy = vy,
                config = config,
                density = density
            )
            else -> cancelGestureDetector()
        }

        if (wasDragging) host.onEdgeDragFinished()
    }

    private fun finishPendingOrClickWaitingUp(
        event: MotionEvent,
        prevMode: GestureMode,
        prevPendingDir: TriggerSwipeDirection,
        prevPendingAction: GestureAction,
        dx: Float,
        dy: Float,
        vx: Float,
        vy: Float,
        config: TriggerConfig,
        density: Float
    ) {
        val upStep = TriggerGesturePolicy.stepEdgeSwipeMove(
            currentMode = prevMode,
            pendingDirection = prevPendingDir,
            pendingAction = prevPendingAction,
            position = position,
            config = config,
            dx = dx,
            dy = dy,
            touchSlopPx = touchSlop.toFloat(),
            density = density
        )
        when (val effect = upStep.effect) {
            is EdgeSwipeStepEffect.TriggerAction -> {
                cancelGestureDetector()
                if (config.vibrate) host.performTickHaptic(config.useSystemVibrate)
                executeEdgeGesture(effect.action)
            }
            is EdgeSwipeStepEffect.StartFollowPanel -> settleFastFlickOpenOnUp(
                effect.direction, effect.action, dx, dy, vx, vy, config, density
            )
            EdgeSwipeStepEffect.None -> {
                if (prevMode == GestureMode.CLICK_WAITING) {
                    finishClickWaitingUp(event, dx, dy, config)
                } else {
                    cancelGestureDetector()
                }
            }
        }
    }

    private fun settleFastFlickOpenOnUp(
        direction: TriggerSwipeDirection,
        action: GestureAction,
        dx: Float,
        dy: Float,
        vx: Float,
        vy: Float,
        config: TriggerConfig,
        density: Float
    ) {
        cancelGestureDetector()
        host.activeAnchor = host.resolveTriggerOpenAnchor(position, action)
        val (panelWidth, panelHeight) = TriggerGesturePolicy.resolveFollowDimensions(host)
        val screenHeight = host.getScreenSize().second.toFloat()
        val inwardDistance = TriggerGesturePolicy.projectedDistance(direction, dx, dy)
        val vProg = TriggerGesturePolicy.velocityToProgressPerSec(
            direction, vx, vy, panelWidth, screenHeight, panelHeight
        )
        val prog = TriggerGesturePolicy.followProgress(
            direction, dx, dy, panelWidth, screenHeight, panelHeight
        )
        if (TriggerGesturePolicy.shouldSettleOpen(prog, vProg, inwardDistance, config.minimumSwipeDistanceDp, density) ||
            TriggerGesturePolicy.reachesSwipeDistance(inwardDistance, config.minimumSwipeDistanceDp, density)
        ) {
            if (config.vibrate) host.performTickHaptic(config.useSystemVibrate)
            host.animateOpenPanelAnchor(host.activeAnchor, vProg.coerceAtLeast(0f))
        }
    }

    private fun finishSecondSlidePrimingUp(rawX: Float, rawY: Float, config: TriggerConfig, density: Float) {
        val timeoutMs = config.secondSlideTimeoutMs
            .coerceIn(MIN_SECOND_SLIDE_TIMEOUT_MS, MAX_SECOND_SLIDE_TIMEOUT_MS).toLong()
        val result = secondSlideGuard.finishPriming(
            rawX, rawY, host.foregroundPackage, position,
            config.minimumSwipeDistanceDp, density, android.os.SystemClock.elapsedRealtime()
        )
        clearSecondSlideHighlight()
        if (result == SecondSlideStrokeResult.ARMED) {
            isSecondSlideHighlighted = true; invalidate()
            val resetRunnable = Runnable {
                secondSlideGuard.clearArmed(); isSecondSlideHighlighted = false; invalidate()
            }
            secondSlideResetRunnable = resetRunnable
            postDelayed(resetRunnable, timeoutMs)
        }
        recycleVelocityTracker(); cancelGestureDetector(); gestureMode = GestureMode.IDLE
    }

    private fun finishClickWaitingUp(event: MotionEvent, dx: Float, dy: Float, config: TriggerConfig) {
        val singlePointerUp = event.actionMasked == MotionEvent.ACTION_UP && event.pointerCount == 1
        if (!singlePointerUp) {
            cancelGestureDetector()
            return
        }
        val dist = hypot(dx, dy)
        val directTap = TriggerGesturePolicy.isTap(hasMoved, dist, touchSlop.toFloat()) &&
            config.doubleTapAction == GestureAction.NONE && config.singleTapAction != GestureAction.NONE
        if (directTap) {
            cancelGestureDetector()
            if (config.vibrate) host.performTickHaptic(config.useSystemVibrate)
            executeEdgeGesture(config.singleTapAction)
        } else {
            gestureDetector.onTouchEvent(event)
        }
    }

    private fun finishSidePullUp(
        dx: Float,
        dy: Float,
        vx: Float,
        vy: Float,
        config: TriggerConfig,
        density: Float
    ) {
        val wasDragging = gestureMode == GestureMode.FOLLOW_PANEL_DRAG
        val prevMode = gestureMode
        gestureMode = GestureMode.IDLE
        lastFollowProgress = 0f
        if (wasDragging) {
            settleSidePullFollow(dx, dy, vx, vy, density)
        } else {
            val shouldOpen = prevMode != GestureMode.IGNORED && SidePullTriggerPolicy.supports(position) &&
                SidePullTriggerPolicy.sidePullRecognition(
                    dx, dy, touchSlop.toFloat(), config.minimumSwipeDistanceDp, density
                ) == SidePullRecognition.FOLLOW
            if (shouldOpen) {
                if (config.vibrate && !hasVibrated) host.performTickHaptic(config.useSystemVibrate)
                host.animateOpenPanel(host.resolveTriggerOpenSide(position))
            }
        }
        cancelGestureDetector()
        if (wasDragging) host.onEdgeDragFinished()
    }

    private fun settleStaleGestureBeforeActionDown(config: TriggerConfig) {
        val term = resolveActionDownInterruptedTermination(
            gestureMode = gestureMode,
            isTouched = isTouched,
            activePointerId = pointerTracker.activePointerId,
            position = position,
            lastFollowProgress = lastFollowProgress
        ) ?: return
        cancelGestureDetector()
        if (gestureMode == GestureMode.SECOND_SLIDE_PRIMING) {
            secondSlideGuard.cancel()
            clearSecondSlideHighlight()
        }
        pointerTracker.reset()
        isTouched = term.nextTouched
        gestureMode = term.nextMode
        lastFollowProgress = term.nextProgress
        pendingSwipeAction = term.nextPendingSwipeAction
        recycleVelocityTracker()
        invalidateIfVisible(config)
        dispatchEdgeDragTermination(term, host)
    }

    private fun handleCancelEvent(config: TriggerConfig) {
        cancelGestureDetector()
        if (gestureMode == GestureMode.SECOND_SLIDE_PRIMING) {
            secondSlideGuard.cancel(); clearSecondSlideHighlight()
        }
        val term = applyTermination("action_cancel")
        recycleVelocityTracker(); invalidateIfVisible(config); dispatchEdgeDragTermination(term, host)
    }
}
