package com.example.globalminusone.service.overlay

import android.view.Choreographer
import com.example.globalminusone.core.motion.SpringPhysics1D
import com.example.globalminusone.core.motion.SpringSample
import com.example.globalminusone.core.motion.panelSpringAngularFrequency
import com.example.globalminusone.core.motion.panelSpringMaxSettleSeconds
import kotlin.math.abs

internal data class PanelMotionFrame(
    val progress: Float,
    val velocity: Float,
    val settled: Boolean
)

/**
 * Resolves the launch velocity for [PanelMotionController.animateTo]:
 * - Explicit non-zero [initialVelocity] (e.g. finger release flick) is always honored.
 * - Explicit `0f` NEVER inherits stale velocity after a prior `cancel()` or idle state.
 * - During a live mid-flight interruption (`isAnimating == true`) with `initialVelocity == 0f`,
 *   only same-direction velocity is carried so reversing open -> close never bounces backwards.
 */
internal fun resolveMotionStartVelocity(
    initialVelocity: Float,
    isAnimating: Boolean,
    currentVelocity: Float,
    startPos: Float,
    targetPos: Float,
    maxVelocity: Float = 24f
): Float {
    val explicit = initialVelocity.takeIf { it.isFinite() } ?: 0f
    if (explicit != 0f) return explicit.coerceIn(-maxVelocity, maxVelocity)
    if (!isAnimating) return 0f
    val live = currentVelocity.takeIf { it.isFinite() } ?: 0f
    val delta = targetPos - startPos
    val sameDirection = (delta > 0f && live > 0f) || (delta < 0f && live < 0f)
    return if (sameDirection) live.coerceIn(-maxVelocity, maxVelocity) else 0f
}

private fun isClampedBoundaryReached(
    position: Float,
    clampedPos: Float,
    velocity: Float,
    safeTarget: Float
): Boolean = when {
    safeTarget >= 0.9999f -> position >= 1f || (clampedPos >= 0.998f && abs(velocity) < 0.08f)
    safeTarget <= 0.0001f -> position <= 0f || (clampedPos <= 0.002f && abs(velocity) < 0.08f)
    else -> false
}

internal fun resolvePanelMotionFrame(
    sample: SpringSample,
    targetPosition: Float,
    elapsedSec: Float,
    maxSettleSeconds: Float
): PanelMotionFrame {
    val safeTarget = targetPosition.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
    if (!sample.position.isFinite() || !sample.velocity.isFinite()) {
        return PanelMotionFrame(progress = safeTarget, velocity = 0f, settled = true)
    }
    val nextPos = sample.position.coerceIn(0f, 1f)
    val timedOut = !elapsedSec.isFinite() || !maxSettleSeconds.isFinite() || elapsedSec >= maxSettleSeconds
    val settled = sample.settled ||
        timedOut ||
        isClampedBoundaryReached(sample.position, nextPos, sample.velocity, safeTarget)
    return if (settled) {
        PanelMotionFrame(progress = safeTarget, velocity = 0f, settled = true)
    } else {
        PanelMotionFrame(progress = nextPos, velocity = sample.velocity, settled = false)
    }
}

/**
 * Owns overlay `openProgress` `[0f, 1f]` and settles drags/toggles using a VSYNC-driven
 * critically damped spring that preserves finger release velocity without stale-velocity
 * reverse bounce or duplicate re-entrant frame callbacks.
 */
internal class PanelMotionController(
    private val onProgressChanged: (Float) -> Unit
) {
    var currentProgress: Float = 0f
        private set
    var currentVelocity: Float = 0f
        private set
    var isAnimating: Boolean = false
        private set

    private var startPosition = 0f
    private var targetPosition = 0f
    private var startVelocity = 0f
    private var startNanos = 0L
    private var maxSettleSeconds = MAX_SETTLE_SECONDS
    private var spring = SpringPhysics1D(22f)
    private var pendingOnEnd: (() -> Unit)? = null
    private var animationGeneration: Long = 0L

    internal fun stepFrameForTest(frameTimeNanos: Long): Boolean = stepFrame(frameTimeNanos)

    private fun stepFrame(frameTimeNanos: Long): Boolean {
        if (!isAnimating) return false
        val gen = animationGeneration
        if (startNanos == 0L) {
            startNanos = frameTimeNanos - FIRST_FRAME_LEAD_NANOS
        }
        val elapsedSec = ((frameTimeNanos - startNanos).coerceAtLeast(FIRST_FRAME_LEAD_NANOS) / 1_000_000_000f)
            .coerceAtMost(maxSettleSeconds)
        val sample = spring.sample(startPosition, targetPosition, startVelocity, elapsedSec)
        val frame = resolvePanelMotionFrame(sample, targetPosition, elapsedSec, maxSettleSeconds)
        if (frame.settled) {
            val onEnd = pendingOnEnd
            isAnimating = false
            pendingOnEnd = null
            currentProgress = frame.progress
            currentVelocity = 0f
            onProgressChanged(frame.progress)
            if (animationGeneration == gen) onEnd?.invoke()
            return false
        }
        currentProgress = frame.progress
        currentVelocity = frame.velocity
        onProgressChanged(frame.progress)
        // Guard against re-entrant animateTo()/cancel() inside onProgressChanged posting a duplicate callback.
        return isAnimating && animationGeneration == gen
    }

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (stepFrame(frameTimeNanos)) {
                Choreographer.getInstance().postFrameCallback(this)
            }
        }
    }

    fun setDragProgress(progress: Float) {
        snapTo(progress)
    }

    fun snapTo(progress: Float) {
        cancel(resetVelocity = true)
        currentProgress = progress.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
        onProgressChanged(currentProgress)
    }

    fun animateTo(
        target: Float,
        initialVelocity: Float = 0f,
        animationDurationMs: Int,
        closing: Boolean,
        onEnd: () -> Unit
    ) {
        val clampedTarget = target.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
        val startPos = currentProgress.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
        val startVel = resolveMotionStartVelocity(
            initialVelocity = initialVelocity,
            isAnimating = isAnimating,
            currentVelocity = currentVelocity,
            startPos = startPos,
            targetPos = clampedTarget,
            maxVelocity = MAX_VELOCITY
        )
        cancel(resetVelocity = true)
        val omega = panelSpringAngularFrequency(animationDurationMs, closing)
        val settleCap = panelSpringMaxSettleSeconds(animationDurationMs, closing)
        if (omega <= 0f || settleCap <= 0f || (abs(startPos - clampedTarget) <= 0.002f && abs(startVel) <= 0.04f)) {
            snapTo(clampedTarget)
            onEnd()
            return
        }
        animationGeneration++
        startPosition = startPos
        targetPosition = clampedTarget
        startVelocity = startVel
        startNanos = 0L
        maxSettleSeconds = settleCap
        spring = SpringPhysics1D(omega)
        pendingOnEnd = onEnd
        isAnimating = true
        Choreographer.getInstance().postFrameCallback(frameCallback)
    }

    fun cancel(resetVelocity: Boolean = true) {
        animationGeneration++
        if (isAnimating) {
            runCatching { Choreographer.getInstance().removeFrameCallback(frameCallback) }
        }
        isAnimating = false
        pendingOnEnd = null
        if (resetVelocity) currentVelocity = 0f
    }

    private companion object {
        const val MAX_VELOCITY = 24f
        const val MAX_SETTLE_SECONDS = 2.5f
        const val FIRST_FRAME_LEAD_NANOS = 1_000_000L
    }
}
