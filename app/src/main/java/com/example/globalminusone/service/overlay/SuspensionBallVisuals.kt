package com.example.globalminusone.service.overlay

import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.Bundle
import android.view.View
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.DecelerateInterpolator
import com.example.globalminusone.data.policy.BALL_POS_MAX_PERCENT
import com.example.globalminusone.data.policy.BALL_POS_MIN_PERCENT
import com.example.globalminusone.data.policy.BallSwipeDirection
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

internal const val BALL_HALO_PADDING_DP = 10f

internal class BallWindowGeometry(
    val windowSizePx: Int,
    val padPx: Int,
    val visualSizePx: Int,
    val windowX: Int,
    val windowY: Int
)

internal class BallRenderState(
    var visualRadiusPx: Float,
    var baseAlpha: Int,
    var breatheScale: Float,
    var pressProgress: Float,
    var dragProgress: Float,
    var pulseProgress: Float,
    var offsetX: Float,
    var offsetY: Float,
    var swipeDir: BallSwipeDirection?,
    var swipeThresholdReached: Boolean,
    var showIcon: Boolean,
    var mouseActive: Boolean
)

/**
 * Computes padded overlay window dimensions & top-left coordinates while preserving exact
 * visual edge alignment on screen.
 */
internal fun computeBallWindowGeometry(
    screenWidth: Int,
    screenHeight: Int,
    radiusDp: Int,
    density: Float,
    posXPercent: Float,
    posYPercent: Float
): BallWindowGeometry {
    val safeDensity = density.takeIf { it.isFinite() && it > 0f } ?: 1f
    val safeW = screenWidth.coerceAtLeast(1)
    val safeH = screenHeight.coerceAtLeast(1)
    val safeX = if (posXPercent.isFinite()) posXPercent.coerceIn(0f, 1f) else 0.5f
    val safeY = if (posYPercent.isFinite()) posYPercent.coerceIn(0f, 1f) else 0.5f
    val visualSizePx = (radiusDp.coerceAtLeast(1) * 2 * safeDensity).roundToInt().coerceAtLeast(1)
    val padPx = (BALL_HALO_PADDING_DP * safeDensity).roundToInt().coerceAtLeast(0)
    val windowSizePx = visualSizePx + padPx * 2
    val availW = (safeW - visualSizePx).coerceAtLeast(0)
    val availH = (safeH - visualSizePx).coerceAtLeast(0)
    val visualX = (availW * safeX).roundToInt().coerceIn(0, availW)
    val visualY = (availH * safeY).roundToInt().coerceIn(0, availH)
    return BallWindowGeometry(
        windowSizePx = windowSizePx,
        padPx = padPx,
        visualSizePx = visualSizePx,
        windowX = visualX - padPx,
        windowY = visualY - padPx
    )
}

/** Inverse mapping from padded window top-left coordinates to clamped screen-edge percentages. */
internal fun computeBallPercentFromWindowOrigin(
    windowX: Int,
    windowY: Int,
    screenWidth: Int,
    screenHeight: Int,
    radiusDp: Int,
    density: Float
): Pair<Float, Float> {
    val safeDensity = density.takeIf { it.isFinite() && it > 0f } ?: 1f
    val safeRadiusDp = radiusDp.coerceAtLeast(1)
    val visualSizePx = (safeRadiusDp * 2 * safeDensity).roundToInt().coerceAtLeast(1)
    val padPx = (BALL_HALO_PADDING_DP * safeDensity).roundToInt().coerceAtLeast(0)
    val maxX = (screenWidth - visualSizePx).coerceAtLeast(1).toFloat()
    val maxY = (screenHeight - visualSizePx).coerceAtLeast(1).toFloat()
    val visualX = (windowX + padPx).toFloat()
    val visualY = (windowY + padPx).toFloat()
    val xPct = (visualX / maxX).takeIf { it.isFinite() }?.coerceIn(BALL_POS_MIN_PERCENT, BALL_POS_MAX_PERCENT) ?: 0.5f
    val yPct = (visualY / maxY).takeIf { it.isFinite() }?.coerceIn(BALL_POS_MIN_PERCENT, BALL_POS_MAX_PERCENT) ?: 0.5f
    return xPct to yPct
}

/** Smooth hyperbolic rubber-band displacement for pre-release directional gesture feedback. */
internal fun computeRubberBandOffset(deltaPx: Float, maxOffsetPx: Float): Float {
    if (maxOffsetPx <= 0f || deltaPx == 0f) return 0f
    return maxOffsetPx * (deltaPx / (abs(deltaPx) + maxOffsetPx * 1.6f))
}

internal fun computeEffectiveBallScale(
    breatheScale: Float,
    pressProgress: Float,
    dragProgress: Float,
    pulseProgress: Float
): Float {
    val pressFactor = 1f - 0.11f * pressProgress.coerceIn(0f, 1f)
    val dragFactor = 1f + 0.10f * dragProgress.coerceIn(0f, 1f)
    val p = pulseProgress.coerceIn(0f, 1f)
    val pulsePop = if (p > 0f && p < 1f) 0.09f * sin(PI * p).toFloat() else 0f
    return (breatheScale * pressFactor * dragFactor + pulsePop).coerceIn(0.75f, 1.32f)
}

internal class SuspensionBallRenderer {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val cuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val arcBounds = RectF()

    fun draw(canvas: Canvas, widthPx: Int, heightPx: Int, density: Float, state: BallRenderState) {
        val cx = widthPx / 2f + state.offsetX
        val cy = heightPx / 2f + state.offsetY
        val maxBoundR = min(widthPx, heightPx) / 2f
        val r = state.visualRadiusPx.coerceAtMost(maxBoundR)
        val scale = computeEffectiveBallScale(state.breatheScale, state.pressProgress, state.dragProgress, state.pulseProgress)

        drawActionRipple(canvas, cx, cy, r, maxBoundR, density, state)

        canvas.save()
        canvas.scale(scale, scale, cx, cy)

        val glowAlpha = (state.baseAlpha * (0.24f + 0.24f * state.pressProgress + 0.26f * state.dragProgress))
            .roundToInt().coerceIn(0, 255)
        val glowRadius = r * (0.96f + 0.10f * state.dragProgress + 0.06f * state.pressProgress)
        glowPaint.color = if (state.mouseActive) 0xFF26A69A.toInt() else 0xFF42A5F5.toInt()
        glowPaint.alpha = glowAlpha
        canvas.drawCircle(cx, cy, glowRadius, glowPaint)

        paint.color = when {
            state.mouseActive -> 0xFF00695C.toInt()
            else -> blendArgb(0xFF2B303B.toInt(), 0xFF1976D2.toInt(), state.dragProgress.coerceIn(0f, 1f))
        }
        paint.alpha = state.baseAlpha
        canvas.drawCircle(cx, cy, r * 0.82f, paint)

        ringPaint.style = Paint.Style.STROKE
        ringPaint.strokeWidth = (2.0f + 0.8f * state.pressProgress + 0.8f * state.dragProgress) * density
        ringPaint.color = if (state.dragProgress > 0.4f) 0xFF90CAF9.toInt() else 0xFF64B5F6.toInt()
        ringPaint.alpha = (state.baseAlpha * (0.70f + 0.28f * maxOf(state.pressProgress, state.dragProgress)))
            .roundToInt().coerceIn(0, 255)
        canvas.drawCircle(cx, cy, r * 0.55f, ringPaint)

        drawCenterIndicator(canvas, cx, cy, density, state)
        drawSwipeDirectionCue(canvas, cx, cy, r, density, state)

        canvas.restore()
    }

    private fun drawActionRipple(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        r: Float,
        maxBoundR: Float,
        density: Float,
        state: BallRenderState
    ) {
        val p = state.pulseProgress
        if (p <= 0f || p >= 1f) return
        val rippleR = (r * 0.80f + (maxBoundR - r * 0.72f).coerceAtLeast(4f * density) * p)
            .coerceAtMost(maxBoundR - 1f)
        cuePaint.color = if (state.mouseActive) 0xFF4DB6AC.toInt() else 0xFF64B5F6.toInt()
        cuePaint.strokeWidth = (2.5f * (1f - 0.5f * p)) * density
        cuePaint.alpha = (state.baseAlpha * 0.85f * (1f - p)).roundToInt().coerceIn(0, 255)
        canvas.drawCircle(cx, cy, rippleR, cuePaint)
    }

    private fun drawCenterIndicator(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        density: Float,
        state: BallRenderState
    ) {
        ringPaint.style = Paint.Style.FILL
        ringPaint.color = Color.WHITE
        ringPaint.alpha = state.baseAlpha
        if (state.showIcon) {
            val dotOffset = 3.6f * density
            val dotRadius = 2.0f * density
            canvas.drawCircle(cx - dotOffset, cy - dotOffset, dotRadius, ringPaint)
            canvas.drawCircle(cx + dotOffset, cy - dotOffset, dotRadius, ringPaint)
            canvas.drawCircle(cx - dotOffset, cy + dotOffset, dotRadius, ringPaint)
            canvas.drawCircle(cx + dotOffset, cy + dotOffset, dotRadius, ringPaint)
        } else {
            canvas.drawCircle(cx, cy, 3f * density, ringPaint)
        }
    }

    private fun drawSwipeDirectionCue(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        r: Float,
        density: Float,
        state: BallRenderState
    ) {
        val dir = state.swipeDir ?: return
        val sweepStart = when (dir) {
            BallSwipeDirection.RIGHT -> -35f
            BallSwipeDirection.DOWN -> 55f
            BallSwipeDirection.LEFT -> 145f
            BallSwipeDirection.UP -> 235f
        }
        val arcR = r * 0.90f
        arcBounds.set(cx - arcR, cy - arcR, cx + arcR, cy + arcR)
        cuePaint.color = if (state.swipeThresholdReached) 0xFF40C4FF.toInt() else 0xFFB3E5FC.toInt()
        cuePaint.strokeWidth = (if (state.swipeThresholdReached) 3.0f else 2.2f) * density
        cuePaint.alpha = (state.baseAlpha * (if (state.swipeThresholdReached) 0.95f else 0.60f))
            .roundToInt().coerceIn(0, 255)
        canvas.drawArc(arcBounds, sweepStart, 70f, false, cuePaint)
    }
}

private fun blendArgb(from: Int, to: Int, fraction: Float): Int {
    val t = fraction.coerceIn(0f, 1f)
    val a = ((Color.alpha(from) + (Color.alpha(to) - Color.alpha(from)) * t)).roundToInt()
    val r = ((Color.red(from) + (Color.red(to) - Color.red(from)) * t)).roundToInt()
    val g = ((Color.green(from) + (Color.green(to) - Color.green(from)) * t)).roundToInt()
    val b = ((Color.blue(from) + (Color.blue(to) - Color.blue(from)) * t)).roundToInt()
    return Color.argb(a, r, g, b)
}

internal fun resolveBallSwipeDirection(dx: Float, dy: Float): BallSwipeDirection {
    val absDx = abs(dx)
    val absDy = abs(dy)
    return when {
        dy < 0 && absDy > absDx * 1.2f -> BallSwipeDirection.UP
        dy > 0 && absDy > absDx * 1.2f -> BallSwipeDirection.DOWN
        dx < 0 -> BallSwipeDirection.LEFT
        else -> BallSwipeDirection.RIGHT
    }
}

internal class BallFeedbackAnimator(private val hostView: View) {
    private var breatheAnimator: ValueAnimator? = null
    private var pressAnimator: ValueAnimator? = null
    private var dragAnimator: ValueAnimator? = null
    private var pulseAnimator: ValueAnimator? = null
    private var springBackAnimator: ValueAnimator? = null

    var breatheScale = 1.0f
    var pressProgress = 0f
    var dragProgress = 0f
    var pulseProgress = 0f
    var swipeOffsetX = 0f
    var swipeOffsetY = 0f
    var activeSwipeDir: BallSwipeDirection? = null
    var swipeThresholdReached = false
    var swipeThresholdHapticDone = false

    private fun animateValue(cur: ValueAnimator?, from: Float, to: Float, ms: Long, onStep: (Float) -> Unit): ValueAnimator {
        cur?.cancel()
        return ValueAnimator.ofFloat(from, to).apply {
            duration = ms
            interpolator = DecelerateInterpolator()
            addUpdateListener { onStep(it.animatedValue as Float); hostView.invalidate() }
            start()
        }
    }

    fun updateBreathe(active: Boolean, freqSec: Int) {
        val hadAnimator = breatheAnimator != null
        breatheAnimator?.cancel()
        breatheAnimator = null
        if (active) {
            breatheAnimator = ValueAnimator.ofFloat(0.93f, 1.05f).apply {
                duration = freqSec.coerceIn(1, 10) * 700L
                repeatMode = ValueAnimator.REVERSE
                repeatCount = ValueAnimator.INFINITE
                interpolator = AccelerateDecelerateInterpolator()
                addUpdateListener { breatheScale = it.animatedValue as Float; hostView.invalidate() }
                start()
            }
        } else if (hadAnimator || breatheScale != 1.0f) {
            breatheScale = 1.0f
            hostView.invalidate()
        }
    }

    fun onDown() {
        swipeThresholdReached = false
        swipeThresholdHapticDone = false
        activeSwipeDir = null
        springBackAnimator?.cancel()
        swipeOffsetX = 0f
        swipeOffsetY = 0f
        pressAnimator = animateValue(pressAnimator, pressProgress, 1f, 90L) { pressProgress = it }
    }

    fun setDragging(dragging: Boolean) {
        if (dragging) {
            swipeOffsetX = 0f
            swipeOffsetY = 0f
            activeSwipeDir = null
            swipeThresholdReached = false
        }
        dragAnimator = animateValue(dragAnimator, dragProgress, if (dragging) 1f else 0f, 140L) { dragProgress = it }
    }

    fun triggerPulse() {
        pulseAnimator = animateValue(pulseAnimator, 0f, 1f, 320L) { pulseProgress = it }
    }

    fun onCustomSwipeMove(dx: Float, dy: Float, dist: Float, touchSlop: Int, maxShift: Float, reached: Boolean): Boolean {
        swipeOffsetX = computeRubberBandOffset(dx, maxShift)
        swipeOffsetY = computeRubberBandOffset(dy, maxShift)
        swipeThresholdReached = reached
        activeSwipeDir = if (dist > touchSlop) resolveBallSwipeDirection(dx, dy) else null
        hostView.invalidate()
        val fireHaptic = reached && !swipeThresholdHapticDone
        if (fireHaptic) swipeThresholdHapticDone = true
        return fireHaptic
    }

    fun onRelease(cancelOnly: Boolean) {
        val sx = swipeOffsetX
        val sy = swipeOffsetY
        activeSwipeDir = null
        swipeThresholdReached = false
        swipeThresholdHapticDone = false
        if (!cancelOnly && (sx != 0f || sy != 0f)) {
            springBackAnimator = animateValue(springBackAnimator, 1f, 0f, 180L) { f ->
                swipeOffsetX = sx * f
                swipeOffsetY = sy * f
            }
        } else {
            swipeOffsetX = 0f
            swipeOffsetY = 0f
        }
        pressAnimator = animateValue(pressAnimator, pressProgress, 0f, 180L) { pressProgress = it }
    }

    fun cleanup() {
        listOfNotNull(breatheAnimator, pressAnimator, dragAnimator, pulseAnimator, springBackAnimator).forEach { it.cancel() }
        breatheAnimator = null; pressAnimator = null; dragAnimator = null; pulseAnimator = null; springBackAnimator = null
        breatheScale = 1.0f; pressProgress = 0f; dragProgress = 0f; pulseProgress = 0f
        swipeOffsetX = 0f; swipeOffsetY = 0f; activeSwipeDir = null; swipeThresholdReached = false
    }

    private val renderState = BallRenderState(
        visualRadiusPx = 0f,
        baseAlpha = 255,
        breatheScale = 1f,
        pressProgress = 0f,
        dragProgress = 0f,
        pulseProgress = 0f,
        offsetX = 0f,
        offsetY = 0f,
        swipeDir = null,
        swipeThresholdReached = false,
        showIcon = true,
        mouseActive = false
    )

    fun render(
        canvas: Canvas,
        width: Int,
        height: Int,
        radiusDp: Int,
        alpha: Float,
        density: Float,
        showIcon: Boolean,
        mouse: Boolean,
        busy: Boolean,
        renderer: SuspensionBallRenderer
    ) {
        renderState.visualRadiusPx = radiusDp * density
        renderState.baseAlpha = (alpha * 255).roundToInt().coerceIn(0, 255)
        renderState.breatheScale = if (busy) 1.0f else breatheScale
        renderState.pressProgress = pressProgress
        renderState.dragProgress = dragProgress
        renderState.pulseProgress = pulseProgress
        renderState.offsetX = swipeOffsetX
        renderState.offsetY = swipeOffsetY
        renderState.swipeDir = activeSwipeDir
        renderState.swipeThresholdReached = swipeThresholdReached
        renderState.showIcon = showIcon
        renderState.mouseActive = mouse
        renderer.draw(canvas, width, height, density, renderState)
    }
}

internal const val ACTION_ID_BALL_EXIT_MOUSE = 0x5F01

internal fun configureSuspensionBallAccessibility(
    view: View,
    isMouseActive: () -> Boolean,
    onExitMouse: () -> Unit
) {
    view.isClickable = true
    view.isFocusable = true
    view.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
    view.contentDescription = "悬浮球"
    ViewCompat.setAccessibilityDelegate(view, object : AccessibilityDelegateCompat() {
        override fun onInitializeAccessibilityNodeInfo(hostView: View, info: AccessibilityNodeInfoCompat) {
            super.onInitializeAccessibilityNodeInfo(hostView, info)
            info.isClickable = true
            val mouse = isMouseActive()
            info.addAction(
                AccessibilityActionCompat(
                    AccessibilityNodeInfoCompat.ACTION_CLICK,
                    if (mouse) "退出鼠标模式" else "触发悬浮球动作"
                )
            )
            if (mouse) info.addAction(AccessibilityActionCompat(ACTION_ID_BALL_EXIT_MOUSE, "退出鼠标模式"))
        }

        override fun performAccessibilityAction(hostView: View, action: Int, args: Bundle?): Boolean {
            if (action == ACTION_ID_BALL_EXIT_MOUSE && isMouseActive()) {
                onExitMouse()
                return true
            }
            return super.performAccessibilityAction(hostView, action, args)
        }
    })
}
