package com.example.globalminusone.service.overlay

import android.view.Choreographer
import android.view.View
import android.view.WindowManager
import com.example.globalminusone.core.motion.SpringPhysics1D
import com.example.globalminusone.core.motion.SpringSample
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import kotlin.math.roundToInt

internal data class BallSnapStep(val x: Int, val settled: Boolean)

/** Prevents off-screen edge-snap overshoot and settles immediately on crossing [targetX] or non-finite samples. */
internal fun resolveBallSnapStep(startX: Int, targetX: Int, sample: SpringSample): BallSnapStep {
    if (!sample.position.isFinite()) return BallSnapStep(targetX, settled = true)
    val crossedTarget = (startX < targetX && sample.position >= targetX.toFloat()) ||
        (startX > targetX && sample.position <= targetX.toFloat())
    return if (sample.settled || crossedTarget) {
        BallSnapStep(targetX, settled = true)
    } else {
        BallSnapStep(sample.position.roundToInt(), settled = false)
    }
}

/** Coordinates deferred persistence during spring edge-snap so WindowManager syncs do not cut off animation. */
internal class BallSnapSaveCoordinator {
    private var pendingSave: (() -> Unit)? = null

    val hasPendingSave: Boolean get() = pendingSave != null

    fun schedule(saveAction: () -> Unit) {
        pendingSave = saveAction
    }

    fun flush() {
        val action = pendingSave ?: return
        pendingSave = null
        action()
    }

    fun cancel() {
        pendingSave = null
    }
}

/** Owns the suspension ball horizontal edge-snap spring loop and deferred position persistence. */
internal class SuspensionBallSnapController(
    private val view: View,
    private val host: SuspensionBallHost
) {
    private var frameCallback: Choreographer.FrameCallback? = null
    private val saveCoordinator = BallSnapSaveCoordinator()

    val isAnimating: Boolean get() = frameCallback != null

    fun cancel(flushPendingSave: Boolean = false) {
        frameCallback?.let(Choreographer.getInstance()::removeFrameCallback)
        frameCallback = null
        if (flushPendingSave) saveCoordinator.flush()
    }

    fun flushPendingSaveIfNeeded() {
        if (saveCoordinator.hasPendingSave) saveCoordinator.flush()
    }

    fun clearPendingSave() {
        saveCoordinator.cancel()
    }

    fun start(
        fallbackLp: WindowManager.LayoutParams,
        startX: Int,
        targetX: Int,
        initialVelocityPxPerSec: Float,
        onSettled: () -> Unit
    ) {
        cancel(flushPendingSave = false)
        saveCoordinator.cancel()
        if (startX == targetX) {
            onSettled()
            return
        }
        saveCoordinator.schedule(onSettled)
        val spring = SpringPhysics1D(angularFrequency = 30f, positionTolerance = 0.5f, velocityTolerance = 10f)
        val clampedVelocity = initialVelocityPxPerSec.takeIf { it.isFinite() }?.coerceIn(-3200f, 3200f) ?: 0f
        var startFrameNanos = -1L
        val callback = object : Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                if (frameCallback !== this) return
                if (!view.isAttachedToWindow || host.destroying) {
                    frameCallback = null
                    saveCoordinator.flush()
                    return
                }
                if (startFrameNanos < 0L) startFrameNanos = frameTimeNanos
                val elapsedSec = ((frameTimeNanos - startFrameNanos) / 1_000_000_000f).coerceAtLeast(0f)
                val sample = spring.sample(startX.toFloat(), targetX.toFloat(), clampedVelocity, elapsedSec)
                val step = resolveBallSnapStep(startX, targetX, sample)
                val nextX = step.x
                val activeLp = (view.layoutParams as? WindowManager.LayoutParams) ?: fallbackLp
                if (activeLp.x != nextX) {
                    activeLp.x = nextX
                    val failure = runCatching { host.updateBallLayout(view, activeLp) }.exceptionOrNull()
                    if (failure is Error) {
                        frameCallback = null
                        throw failure
                    }
                    if (failure != null) {
                        frameCallback = null
                        if (failure !is IllegalArgumentException) {
                            AppRuntimeLogStore.warn(
                                RuntimeLogCategory.OVERLAY,
                                "BALL_SNAP_LAYOUT_FAIL",
                                "${failure.javaClass.simpleName}: ${failure.message.orEmpty().take(120)}"
                            )
                        }
                        saveCoordinator.flush()
                        return
                    }
                }
                if (step.settled) {
                    frameCallback = null
                    saveCoordinator.flush()
                } else {
                    Choreographer.getInstance().postFrameCallback(this)
                }
            }
        }
        frameCallback = callback
        Choreographer.getInstance().postFrameCallback(callback)
    }
}
