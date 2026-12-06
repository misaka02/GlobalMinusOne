package com.example.globalminusone.service.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.os.Build
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.example.globalminusone.data.GestureAction
import com.example.globalminusone.data.TriggerConfig
import com.example.globalminusone.data.TriggerPosition
import com.example.globalminusone.data.TriggerSide
import com.example.globalminusone.data.TriggerWay
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/** Service-owned operations needed by an edge trigger, with configuration read at use time. */
internal interface EdgeTriggerHost {
    val triggerConfig: TriggerConfig
    val panelWidthPercent: Int
    val forceSecondSlide: Boolean get() = false
    val foregroundPackage: String get() = ""
    var activeSide: TriggerSide
    fun setOpenProgress(progress: Float)
    fun getScreenSize(): Pair<Int, Int>
    fun resolveTriggerOpenSide(position: TriggerPosition, action: GestureAction? = null): TriggerSide
    fun preparePanelForDragging()
    fun animateOpenPanel(side: TriggerSide, initialVelocity: Float = 0f)
    fun animateClosePanel(initialVelocity: Float = 0f)
    fun performTickHaptic(useSystemVibrate: Boolean = false)
    fun executeGestureAction(action: GestureAction, onOpenPanelSide: (TriggerSide) -> Unit): Boolean
    fun getTriggerLayoutParams(
        position: TriggerPosition,
        screenWidth: Int,
        screenHeight: Int,
        config: TriggerConfig,
        callbackInsets: WindowInsetsCompat? = null
    ): WindowManager.LayoutParams
    fun updateTriggerLayout(view: View, params: WindowManager.LayoutParams)
}

private enum class GestureMode {
    IDLE,
    SECOND_SLIDE_PRIMING,
    CLICK_WAITING,
    FOLLOW_PANEL_DRAG,
    SWIPE_ACTION_PENDING,
    SWIPE_ACTION_TRIGGERED,
    IGNORED
}

internal fun resolveEdgeTriggerAlpha(
    touchVisible: Boolean,
    touchAlpha: Float,
    isTouched: Boolean,
    isSecondSlideHighlighted: Boolean
): Float {
    if (!touchVisible) return 0f
    val visibleAlpha = touchAlpha.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
    return when {
        isSecondSlideHighlighted -> 1.0f
        isTouched -> visibleAlpha
        else -> visibleAlpha
    }
}

/**
 * 自定义边缘手势触发条 View
 */
internal class EdgeTriggerView(
    context: Context,
    val position: TriggerPosition,
    private val host: EdgeTriggerHost
) : View(context) {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var downRawX = 0f
    private var downRawY = 0f
    private var isTouched = false
    private var hasVibrated = false
    private var hasMoved = false
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

    private var gestureMode = GestureMode.IDLE; private var pendingSwipeAction = GestureAction.NONE
    private var followDirection = TriggerSwipeDirection.RIGHT; private var dragStartProjectedPx = 0f
    private var dragStartDx = 0f; private var velocityTracker: VelocityTracker? = null
    private val secondSlideGuard = SecondSlideGuard()
    private var isSecondSlideHighlighted = false; private var secondSlideResetRunnable: Runnable? = null

    private fun clearSecondSlideHighlight() {
        secondSlideResetRunnable?.let { removeCallbacks(it) }; secondSlideResetRunnable = null
        if (isSecondSlideHighlighted) { isSecondSlideHighlighted = false; invalidate() }
    }

    private val gestureDetector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
            if (hasMoved || (gestureMode != GestureMode.IDLE && gestureMode != GestureMode.CLICK_WAITING)) return false
            val config = host.triggerConfig
            if (config.triggerWay == TriggerWay.SIDE_PULLDOWN) return false
            val act = config.singleTapAction
            if (act != GestureAction.NONE) {
                if (config.vibrate) host.performTickHaptic(config.useSystemVibrate)
                host.executeGestureAction(act) { side -> host.animateOpenPanel(side) }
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
                host.executeGestureAction(act) { side -> host.animateOpenPanel(side) }
                return true
            }
            return false
        }

        override fun onLongPress(e: MotionEvent) {
            if (hasMoved || (gestureMode != GestureMode.CLICK_WAITING && gestureMode != GestureMode.IDLE)) return
            val config = host.triggerConfig
            if (config.triggerWay == TriggerWay.SIDE_PULLDOWN) return
            val act = config.longPressAction
            if (act != GestureAction.NONE) {
                gestureMode = GestureMode.IGNORED
                if (config.vibrate) host.performTickHaptic(config.useSystemVibrate)
                host.executeGestureAction(act) { side -> host.animateOpenPanel(side) }
            }
        }
    })

    private fun obtainVelocityTracker(event: MotionEvent) {
        velocityTracker?.clear() ?: run { velocityTracker = VelocityTracker.obtain() }
        velocityTracker?.addMovement(event)
    }
    private fun recycleVelocityTracker() { velocityTracker?.recycle(); velocityTracker = null }
    private fun physicalTriggerSide(): TriggerSide =
        if (position == TriggerPosition.RIGHT) TriggerSide.RIGHT else TriggerSide.LEFT
    private fun updateSidePullProgress(dx: Float, dy: Float) {
        val (screenW, screenH) = host.getScreenSize()
        val panelW = screenW.toFloat() * (host.panelWidthPercent / 100f).coerceIn(0.3f, 1f)
        val inward = SidePullTriggerPolicy.inwardDeltaPx(physicalTriggerSide(), dx, dragStartDx)
        host.setOpenProgress(
            SidePullTriggerPolicy.followProgressWithInward(dy, dragStartProjectedPx, inward, screenH, panelW)
        )
    }
    private fun settleSidePullFollow(dx: Float, dy: Float, vx: Float, vy: Float, density: Float) {
        val config = host.triggerConfig
        val (screenW, screenH) = host.getScreenSize()
        val panelW = screenW.toFloat() * (host.panelWidthPercent / 100f).coerceIn(0.3f, 1f)
        val triggerEdge = physicalTriggerSide()
        val inward = SidePullTriggerPolicy.inwardDeltaPx(triggerEdge, dx, dragStartDx)
        val prog = SidePullTriggerPolicy.followProgressWithInward(dy, dragStartProjectedPx, inward, screenH, panelW)
        val vProg = SidePullTriggerPolicy.releaseVelocityProgressPerSec(triggerEdge, vx, vy, screenH, panelW)
        if (SidePullTriggerPolicy.shouldSettleOpen(prog, vProg, dy, dragStartProjectedPx, inward, config.minimumSwipeDistanceDp, density)) {
            if (config.vibrate && !hasVibrated) host.performTickHaptic(config.useSystemVibrate)
            host.animateOpenPanel(host.activeSide, vProg)
        } else {
            host.animateClosePanel(vProg)
        }
    }

    override fun onDetachedFromWindow() {
        secondSlideGuard.cancel()
        clearSecondSlideHighlight()
        recycleVelocityTracker()
        super.onDetachedFromWindow()
    }

    fun updateGestureExclusion(enabled: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val exclusion = triggerEdgeExclusions(width, height, resources.displayMetrics.density,
                enabled && visibility == View.VISIBLE && host.triggerConfig.triggerWay != TriggerWay.SIDE_PULLDOWN,
                position == TriggerPosition.LEFT || position == TriggerPosition.RIGHT)
                .map { Rect(it.left, it.top, it.right, it.bottom) }
            ViewCompat.setSystemGestureExclusionRects(this, exclusion)
        }
    }

    override fun onApplyWindowInsets(insets: android.view.WindowInsets): android.view.WindowInsets {
        val applied = super.onApplyWindowInsets(insets)
        val config = host.triggerConfig
        val needsInsetUpdate = (config.triggerWay == TriggerWay.SIDE_PULLDOWN && SidePullTriggerPolicy.supports(position)) ||
            (config.avoidInputMethod && (position == TriggerPosition.LEFT || position == TriggerPosition.RIGHT))
        if (needsInsetUpdate) {
            val (screenWidth, screenHeight) = host.getScreenSize()
            val compatInsets = WindowInsetsCompat.toWindowInsetsCompat(insets, this)
            val target = host.getTriggerLayoutParams(position, screenWidth, screenHeight, config, compatInsets)
            val currentLp = layoutParams as? WindowManager.LayoutParams
            if (currentLp?.x != target.x || currentLp.y != target.y || currentLp.height != target.height) post {
                val latest = host.triggerConfig
                if (isAttachedToWindow) {
                    val (width, height) = host.getScreenSize()
                    runCatching { host.updateTriggerLayout(this, host.getTriggerLayoutParams(position, width, height, latest, compatInsets)) }
                }
            }
        }
        return applied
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
        paint.color = config.touchColorHex.toInt(); paint.alpha = (effectiveAlpha * 255).roundToInt().coerceIn(0, 255)
        val w = width.toFloat(); val h = height.toFloat(); val r = minOf(w, h) / 2f
        canvas.drawRoundRect(0f, 0f, w, h, r, r, paint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val config = host.triggerConfig
        val density = resources.displayMetrics.density
        val sidePull = config.triggerWay == TriggerWay.SIDE_PULLDOWN

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val now = android.os.SystemClock.elapsedRealtime()

                // 二次滑动防误触判定：首段须先完成有效向内滑动才布防，取消即清状态
                if (config.triggerWay == TriggerWay.SECOND_SLIDE || host.forceSecondSlide) {
                    val timeoutMs = config.secondSlideTimeoutMs.coerceIn(400, 3000).toLong()
                    val consumed = secondSlideGuard.tryConsumeArmed(
                        event.rawX, event.rawY, host.foregroundPackage, now, timeoutMs, 48f * density
                    )
                    clearSecondSlideHighlight()
                    if (!consumed) {
                        secondSlideGuard.beginPriming(event.rawX, event.rawY)
                        recycleVelocityTracker()
                        gestureMode = GestureMode.SECOND_SLIDE_PRIMING
                        return true
                    }
                } else {
                    secondSlideGuard.cancel()
                    clearSecondSlideHighlight()
                }

                obtainVelocityTracker(event)
                downRawX = event.rawX
                downRawY = event.rawY
                dragStartProjectedPx = 0f
                dragStartDx = 0f
                isTouched = true
                hasVibrated = false
                hasMoved = false
                gestureMode = GestureMode.CLICK_WAITING
                pendingSwipeAction = GestureAction.NONE

                if (!sidePull) gestureDetector.onTouchEvent(event)
                invalidate()
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (gestureMode == GestureMode.SECOND_SLIDE_PRIMING) {
                    if (secondSlideGuard.updatePriming(
                            event.rawX, event.rawY, position, config.minimumSwipeDistanceDp, density
                        )
                    ) {
                        isSecondSlideHighlighted = true; invalidate()
                        if (config.vibrate) host.performTickHaptic(config.useSystemVibrate)
                    }
                    return true
                }
                velocityTracker?.addMovement(event)

                if (sidePull) {
                    if (gestureMode == GestureMode.IGNORED) return true
                    val dx = event.rawX - downRawX
                    val dy = event.rawY - downRawY
                    if (hypot(dx, dy) > touchSlop) hasMoved = true
                    if (gestureMode != GestureMode.FOLLOW_PANEL_DRAG) {
                        val recognition = SidePullTriggerPolicy.sidePullRecognition(
                            dx, dy, touchSlop.toFloat(), config.minimumSwipeDistanceDp, density
                        )
                        if (!SidePullTriggerPolicy.supports(position) || recognition == SidePullRecognition.CANCEL) {
                            gestureMode = GestureMode.IGNORED; hasMoved = true
                            return true
                        }
                        if (recognition == SidePullRecognition.FOLLOW) {
                            host.activeSide = host.resolveTriggerOpenSide(position)
                            dragStartProjectedPx = dy.coerceAtLeast(0f)
                            dragStartDx = dx
                            gestureMode = GestureMode.FOLLOW_PANEL_DRAG
                            host.preparePanelForDragging()
                            host.setOpenProgress(0f)
                            if (config.vibrate && !hasVibrated) { host.performTickHaptic(config.useSystemVibrate); hasVibrated = true }
                        }
                    }
                    if (gestureMode == GestureMode.FOLLOW_PANEL_DRAG) updateSidePullProgress(dx, dy)
                    return true
                }

                gestureDetector.onTouchEvent(event)

                val dx = event.rawX - downRawX
                val dy = event.rawY - downRawY
                val absDx = abs(dx)
                val absDy = abs(dy)

                val distance = hypot(dx, dy)
                if (distance > touchSlop) hasMoved = true
                if (gestureMode == GestureMode.CLICK_WAITING && distance > touchSlop) {
                    val dir = when {
                        dy < 0 && absDy > absDx * 1.2f -> TriggerSwipeDirection.UP
                        dy > 0 && absDy > absDx * 1.2f -> TriggerSwipeDirection.DOWN
                        dx < 0 && absDx >= absDy -> TriggerSwipeDirection.LEFT
                        else -> TriggerSwipeDirection.RIGHT
                    }
                    val action = when (dir) {
                        TriggerSwipeDirection.UP -> config.swipeUpAction
                        TriggerSwipeDirection.DOWN -> config.swipeDownAction
                        TriggerSwipeDirection.LEFT -> config.swipeLeftAction
                        TriggerSwipeDirection.RIGHT -> config.swipeRightAction
                    }

                    if (action == GestureAction.LEFT_OPEN_NOS || action == GestureAction.RIGHT_OPEN_NOS) {
                        val side = host.resolveTriggerOpenSide(position, action)
                        host.activeSide = side
                        followDirection = dir
                        dragStartProjectedPx = TriggerGesturePolicy.projectedDistance(dir, dx, dy).coerceAtLeast(0f)
                        gestureMode = GestureMode.FOLLOW_PANEL_DRAG
                        host.preparePanelForDragging()
                        host.setOpenProgress(0f)
                        if (config.vibrate && !hasVibrated) {
                            host.performTickHaptic(config.useSystemVibrate)
                            hasVibrated = true
                        }
                    } else if (TriggerGesturePolicy.reachesSwipeDistance(distance, config.minimumSwipeDistanceDp, density)) {
                        if (action != GestureAction.NONE) {
                            gestureMode = GestureMode.SWIPE_ACTION_PENDING
                            pendingSwipeAction = action
                        } else {
                            gestureMode = GestureMode.IGNORED
                        }
                    }
                }

                when (gestureMode) {
                    GestureMode.FOLLOW_PANEL_DRAG -> {
                        val (screenWidth, screenHeight) = host.getScreenSize()
                        val panelFraction = (host.panelWidthPercent / 100f).coerceIn(0.3f, 1f)
                        val panelWidth = screenWidth.toFloat() * panelFraction

                        val progress = TriggerGesturePolicy.followProgressFromOffset(
                            followDirection, dx, dy, dragStartProjectedPx, panelWidth, screenHeight.toFloat()
                        )
                        host.setOpenProgress(progress)
                    }
                    GestureMode.SWIPE_ACTION_PENDING -> {
                        val dist = hypot(dx, dy)
                        if (TriggerGesturePolicy.reachesSwipeDistance(dist, config.minimumSwipeDistanceDp, density)) {
                            gestureMode = GestureMode.SWIPE_ACTION_TRIGGERED
                            if (config.vibrate) {
                                host.performTickHaptic(config.useSystemVibrate)
                            }
                            host.executeGestureAction(pendingSwipeAction) { side ->
                                host.animateOpenPanel(side)
                            }
                        }
                    }
                    else -> {}
                }
                return true
            }

            MotionEvent.ACTION_UP -> {
                isTouched = false
                invalidate()

                if (gestureMode == GestureMode.SECOND_SLIDE_PRIMING) {
                    val timeoutMs = config.secondSlideTimeoutMs.coerceIn(400, 3000).toLong()
                    val result = secondSlideGuard.finishPriming(
                        event.rawX, event.rawY, host.foregroundPackage, position,
                        config.minimumSwipeDistanceDp, density, android.os.SystemClock.elapsedRealtime()
                    )
                    clearSecondSlideHighlight()
                    if (result == SecondSlideStrokeResult.ARMED) {
                        isSecondSlideHighlighted = true; invalidate()
                        val resetRunnable = Runnable { secondSlideGuard.clearArmed(); isSecondSlideHighlighted = false; invalidate() }
                        secondSlideResetRunnable = resetRunnable
                        postDelayed(resetRunnable, timeoutMs)
                    }
                    recycleVelocityTracker(); gestureMode = GestureMode.IDLE; return true
                }

                velocityTracker?.addMovement(event)
                velocityTracker?.computeCurrentVelocity(1000)
                val vx = velocityTracker?.xVelocity ?: 0f
                val vy = velocityTracker?.yVelocity ?: 0f
                recycleVelocityTracker()

                if (sidePull) {
                    val dx = event.rawX - downRawX
                    val dy = event.rawY - downRawY
                    if (gestureMode == GestureMode.FOLLOW_PANEL_DRAG) {
                        settleSidePullFollow(dx, dy, vx, vy, density)
                    } else {
                        val shouldOpen = gestureMode != GestureMode.IGNORED && SidePullTriggerPolicy.supports(position) &&
                            SidePullTriggerPolicy.sidePullRecognition(
                                dx, dy, touchSlop.toFloat(), config.minimumSwipeDistanceDp, density
                            ) == SidePullRecognition.FOLLOW
                        if (shouldOpen) {
                            if (config.vibrate && !hasVibrated) host.performTickHaptic(config.useSystemVibrate)
                            host.animateOpenPanel(host.resolveTriggerOpenSide(position))
                        }
                    }
                    gestureMode = GestureMode.IDLE
                    return true
                }

                when (gestureMode) {
                    GestureMode.FOLLOW_PANEL_DRAG -> {
                        val dx = event.rawX - downRawX
                        val dy = event.rawY - downRawY
                        val (screenWidth, screenHeight) = host.getScreenSize()
                        val panelFraction = (host.panelWidthPercent / 100f).coerceIn(0.3f, 1f)
                        val panelWidth = screenWidth.toFloat() * panelFraction
                        val inwardDistance = TriggerGesturePolicy.projectedDistance(followDirection, dx, dy)
                        val progress = TriggerGesturePolicy.followProgressFromOffset(
                            followDirection, dx, dy, dragStartProjectedPx, panelWidth, screenHeight.toFloat()
                        )
                        val vProg = TriggerGesturePolicy.velocityToProgressPerSec(
                            followDirection, vx, vy, panelWidth, screenHeight.toFloat()
                        )
                        if (TriggerGesturePolicy.shouldSettleOpen(progress, vProg, inwardDistance, config.minimumSwipeDistanceDp, density)) {
                            host.animateOpenPanel(host.activeSide, vProg)
                        } else {
                            host.animateClosePanel(vProg)
                        }
                    }
                    GestureMode.CLICK_WAITING -> {
                        val dx = event.rawX - downRawX
                        val dy = event.rawY - downRawY
                        val dist = hypot(dx, dy)
                        if (TriggerGesturePolicy.isTap(hasMoved, dist, touchSlop.toFloat()) && config.doubleTapAction == GestureAction.NONE && config.singleTapAction != GestureAction.NONE) {
                            if (config.vibrate) {
                                host.performTickHaptic(config.useSystemVibrate)
                            }
                            host.executeGestureAction(config.singleTapAction) { side ->
                                host.animateOpenPanel(side)
                            }
                        } else {
                            gestureDetector.onTouchEvent(event)
                        }
                    }
                    else -> {
                        gestureDetector.onTouchEvent(event)
                    }
                }

                gestureMode = GestureMode.IDLE
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                isTouched = false
                if (gestureMode == GestureMode.SECOND_SLIDE_PRIMING) {
                    secondSlideGuard.cancel()
                    clearSecondSlideHighlight()
                }
                recycleVelocityTracker()
                invalidate()
                if (gestureMode == GestureMode.FOLLOW_PANEL_DRAG) {
                    host.animateClosePanel()
                }
                gestureMode = GestureMode.IDLE
                return true
            }
        }
        return super.onTouchEvent(event)
    }
}
