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
import com.example.globalminusone.data.isOpenPanelAction
import com.example.globalminusone.data.policy.SuspensionBallInteractionMode
import com.example.globalminusone.data.policy.TriggerModeProfilePolicy
import com.example.globalminusone.ui.motion.SpringPhysics1D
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

    private var isDragging = false
    private var hasMoved = false
    private var isTouched = false
    private var longPressHandled = false
    private var idleFadeJob: Job? = null
    private var snapFrameCallback: Choreographer.FrameCallback? = null
    private var velocityTracker: VelocityTracker? = null
    private var edgeDwell: Runnable? = null
    private var edgeAnchorX = 0f
    private var edgeAnchorY = 0f
    private var mouseEntryAttempted = false
    private var suppressNormalUntilUp = false
    private var immediateSingleTapConsumed = false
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

    private fun setBallDragging(dragging: Boolean) {
        if (isDragging == dragging) return
        isDragging = dragging
        feedback.setDragging(dragging)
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

    private fun shouldIgnoreTapGesture(): Boolean =
        host.mouseActive == true || suppressNormalUntilUp || isDragging || hasMoved || longPressHandled

    private val gestureDetector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
            val sb = host.suspensionBallConfig
            val act = sb.singleTapAction
            val blocked = shouldIgnoreTapGesture() ||
                immediateSingleTapConsumed ||
                isImmediateSingleTapBallMode(sb) ||
                act == GestureAction.NONE
            if (blocked) return false
            super@SuspensionBallView.performClick()
            if (sb.vibrate) host.performTickHaptic(sb.useSystemVibrate)
            executeBallGesture(act)
            return true
        }
        override fun onDoubleTap(e: MotionEvent): Boolean {
            val sb = host.suspensionBallConfig
            if (shouldIgnoreTapGesture()) return false
            if (sb.interactionMode != SuspensionBallInteractionMode.CUSTOM_GESTURES) return false
            val act = sb.doubleTapAction
            if (act == GestureAction.NONE) return false
            if (sb.vibrate) host.performTickHaptic(sb.useSystemVibrate)
            executeBallGesture(act)
            return true
        }
        override fun onLongPress(e: MotionEvent) {
            val sb = host.suspensionBallConfig
            if (host.mouseActive != true && !suppressNormalUntilUp && !hasMoved) {
                val lockedAct = TriggerModeProfilePolicy.resolveBallLongPressOutcome(sb, dragged = false)
                if (sb.positionLocked) {
                    longPressHandled = true
                    if (lockedAct != null) {
                        if (sb.vibrate) host.performTickHaptic(sb.useSystemVibrate)
                        executeBallGesture(lockedAct)
                    }
                } else {
                    if (sb.vibrate) host.performTickHaptic(sb.useSystemVibrate)
                    setBallDragging(true)
                    invalidate()
                }
            }
        }
    })

    private fun cancelSnapAnimation() { snapFrameCallback?.let(Choreographer.getInstance()::removeFrameCallback); snapFrameCallback = null }

    private fun recycleVelocityTracker() { velocityTracker?.recycle(); velocityTracker = null }

    private fun addRawMovement(event: MotionEvent) {
        val tracker = velocityTracker ?: return
        val raw = MotionEvent.obtain(event)
        raw.offsetLocation(event.rawX - event.x, event.rawY - event.y)
        tracker.addMovement(raw)
        raw.recycle()
    }

    private fun startSpringSnap(lp: WindowManager.LayoutParams, startX: Int, targetX: Int, initialVelocityPxPerSec: Float) {
        cancelSnapAnimation()
        if (startX == targetX) return
        val spring = SpringPhysics1D(angularFrequency = 30f, positionTolerance = 0.5f, velocityTolerance = 10f)
        val clampedVelocity = initialVelocityPxPerSec.coerceIn(-3200f, 3200f)
        var startFrameNanos = -1L
        val callback = object : Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                if (snapFrameCallback !== this) return
                if (!isAttachedToWindow || host.destroying) { snapFrameCallback = null; return }
                if (startFrameNanos < 0L) startFrameNanos = frameTimeNanos
                val elapsedSec = ((frameTimeNanos - startFrameNanos) / 1_000_000_000f).coerceAtLeast(0f)
                val sample = spring.sample(startX.toFloat(), targetX.toFloat(), clampedVelocity, elapsedSec)
                val nextX = if (sample.settled) targetX else sample.position.roundToInt()
                if (lp.x != nextX) {
                    lp.x = nextX
                    runCatching { host.updateBallLayout(this@SuspensionBallView, lp) }
                }
                if (sample.settled) snapFrameCallback = null else Choreographer.getInstance().postFrameCallback(this)
            }
        }
        snapFrameCallback = callback
        Choreographer.getInstance().postFrameCallback(callback)
    }

    fun cleanup() {
        cancelMouseEntry()
        host.exitMouse()
        cancelSnapAnimation()
        recycleVelocityTracker()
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
        cancelSnapAnimation()
        recycleVelocityTracker()
        if (!active && isTouched) suppressNormalUntilUp = true
        immediateSingleTapConsumed = false
        longPressHandled = false
        setBallDragging(false)
        hasMoved = true
        val cancel = MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_CANCEL, 0f, 0f, 0)
        gestureDetector.onTouchEvent(cancel)
        cancel.recycle()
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
                runCatching { host.updateBallLayout(this, lp) }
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
        val eligible = config.mouseMode && !mouseEntryAttempted && isDragging && hasMoved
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
            if (!isAttachedToWindow || visibility != View.VISIBLE || !isTouched || !isDragging ||
                !host.suspensionBallConfig.mouseMode) return@Runnable
            val (width, height) = host.getScreenSize()
            if (!AccessibilityMousePolicy.atEdge(current.x + padPx, current.y + padPx, visualSizePx, width, height, edgeMargin)) {
                return@Runnable
            }
            mouseEntryAttempted = true
            host.enterMouse(this) // Temporary edge control position does not replace the saved normal ball position.
        }.also { postDelayed(it, AccessibilityMousePolicy.EDGE_DWELL_MS) }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val sb = host.suspensionBallConfig
        feedback.render(
            canvas, width, height, sb.radiusDp, sb.alpha, resources.displayMetrics.density,
            sb.showIcon, host.mouseActive == true, isTouched || isDragging, renderer
        )
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        resetIdleFadeTimer()
        if (host.mouseActive == true) {
            isTouched = event.actionMasked != MotionEvent.ACTION_UP && event.actionMasked != MotionEvent.ACTION_CANCEL
            return host.onMouseTouch(event) ?: true
        }
        if (suppressNormalUntilUp) {
            if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL ||
                event.actionMasked == MotionEvent.ACTION_DOWN) {
                suppressNormalUntilUp = false
                isTouched = false
            }
            // A new DOWN starts a genuinely new gesture; residual MOVE/UP stay consumed.
            if (event.actionMasked != MotionEvent.ACTION_DOWN) return true
        }
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            hasMoved = false
            longPressHandled = false
            immediateSingleTapConsumed = false
            isDragging = false
            mouseEntryAttempted = false
            cancelSnapAnimation()
            recycleVelocityTracker()
            cancelMouseEntry()
        }
        gestureDetector.onTouchEvent(event)

        val (screenWidth, screenHeight) = host.getScreenSize()
        val density = resources.displayMetrics.density
        val sbConfig = host.suspensionBallConfig
        val geom = computeBallWindowGeometry(
            screenWidth, screenHeight, sbConfig.radiusDp, density, sbConfig.posXPercent, sbConfig.posYPercent
        )

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downRawX = event.rawX
                downRawY = event.rawY
                val lp = layoutParams as? WindowManager.LayoutParams
                downLpX = lp?.x ?: 0
                downLpY = lp?.y ?: 0
                setBallDragging(false)
                hasMoved = false
                isTouched = true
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
                if (dist > touchSlop) hasMoved = true

                if (isDragging) {
                    val lp = layoutParams as? WindowManager.LayoutParams
                    if (lp != null) {
                        val minX = -geom.padPx
                        val minY = -geom.padPx
                        val maxX = (screenWidth - geom.visualSizePx - geom.padPx).coerceAtLeast(minX)
                        val maxY = (screenHeight - geom.visualSizePx - geom.padPx).coerceAtLeast(minY)
                        val newX = (downLpX + dx).roundToInt().coerceIn(minX, maxX)
                        val newY = (downLpY + dy).roundToInt().coerceIn(minY, maxY)
                        if (lp.x != newX || lp.y != newY) {
                            lp.x = newX
                            lp.y = newY
                            try {
                                host.updateBallLayout(this, lp)
                            } catch (_: Exception) { cancelMouseEntry() }
                        }
                        if (isAttachedToWindow) {
                            runCatching { scheduleMouseEntry(lp, screenWidth, screenHeight) }
                                .onFailure { cancelMouseEntry() }
                        }
                    }
                } else if (!longPressHandled && sbConfig.interactionMode == SuspensionBallInteractionMode.CUSTOM_GESTURES) {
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
                isTouched = false
                feedback.onRelease(cancelOnly = false)
                addRawMovement(event)
                val vxPxPerSec = velocityTracker?.let {
                    it.computeCurrentVelocity(1000, 6000f)
                    it.xVelocity
                } ?: 0f
                recycleVelocityTracker()
                val dx = event.rawX - downRawX
                val dy = event.rawY - downRawY
                val dist = hypot(dx, dy)

                if (isDragging) {
                    setBallDragging(false)
                    if (hasMoved || dist > touchSlop) {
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
                        if (sbConfig.snapToEdge && lp != null) {
                            val targetX = computeBallWindowGeometry(
                                screenWidth, screenHeight, sbConfig.radiusDp, density, newPosX, newPosY
                            ).windowX
                            startSpringSnap(lp, lp.x, targetX, vxPxPerSec)
                        }
                        host.savePosition(newPosX, newPosY)
                    }
                } else if (!longPressHandled && TriggerGesturePolicy.reachesSwipeDistance(
                        dist, host.triggerConfig.minimumSwipeDistanceDp, density
                    )
                ) {
                    val act = TriggerModeProfilePolicy.resolveBallSwipeAction(sbConfig, resolveBallSwipeDirection(dx, dy))
                    if (act != GestureAction.NONE) {
                        if (sbConfig.vibrate) host.performTickHaptic(sbConfig.useSystemVibrate)
                        executeBallGesture(act)
                    }
                } else if (!longPressHandled) {
                    if (isImmediateSingleTapBallMode(sbConfig) &&
                        sbConfig.singleTapAction != GestureAction.NONE &&
                        TriggerGesturePolicy.isTap(hasMoved, dist, touchSlop.toFloat())
                    ) {
                        immediateSingleTapConsumed = true
                        super.performClick()
                        if (sbConfig.vibrate) host.performTickHaptic(sbConfig.useSystemVibrate)
                        executeBallGesture(sbConfig.singleTapAction)
                    }
                }
                longPressHandled = false
                invalidate()
                scheduleIdleFade()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                cancelMouseEntry()
                recycleVelocityTracker()
                longPressHandled = false
                immediateSingleTapConsumed = false
                setBallDragging(false)
                isTouched = false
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
