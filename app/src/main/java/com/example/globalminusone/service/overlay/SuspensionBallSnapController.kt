package com.example.globalminusone.service.overlay

import android.view.Choreographer
import android.view.View
import android.view.WindowManager
import com.example.globalminusone.ui.motion.SpringPhysics1D
import kotlin.math.roundToInt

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
        val clampedVelocity = initialVelocityPxPerSec.coerceIn(-3200f, 3200f)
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
                val nextX = if (sample.settled) targetX else sample.position.roundToInt()
                val activeLp = (view.layoutParams as? WindowManager.LayoutParams) ?: fallbackLp
                if (activeLp.x != nextX) {
                    activeLp.x = nextX
                    runCatching { host.updateBallLayout(view, activeLp) }
                }
                if (sample.settled) {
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
