package com.example.globalminusone.core.motion

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.round

/** Sample produced by [SpringPhysics1D] at a point in time. */
data class SpringSample(
    val position: Float,
    val velocity: Float,
    val settled: Boolean
)

/**
 * Analytical 1D critically damped spring (zeta = 1).
 * Preserves any hand-off [initialVelocity], never overshoots, and cancels cleanly mid-flight.
 */
class SpringPhysics1D(
    val angularFrequency: Float,
    val positionTolerance: Float = 0.002f,
    val velocityTolerance: Float = 0.04f
) {
    fun sample(
        startPosition: Float,
        targetPosition: Float,
        initialVelocity: Float,
        elapsedSeconds: Float
    ): SpringSample {
        if (!targetPosition.isFinite()) return SpringSample(0f, 0f, true)
        if (!startPosition.isFinite()) return SpringSample(targetPosition, 0f, true)
        val safeVelocity = if (initialVelocity.isFinite()) initialVelocity else 0f
        val d0 = startPosition - targetPosition
        if (!elapsedSeconds.isFinite() || elapsedSeconds <= 0f) {
            val atRest = abs(d0) <= positionTolerance && abs(safeVelocity) <= velocityTolerance
            return SpringSample(startPosition, safeVelocity, atRest)
        }
        val w = angularFrequency.takeIf { it.isFinite() }?.coerceAtLeast(1f) ?: 1f
        val decay = exp((-w * elapsedSeconds).toDouble()).toFloat()
        val c2 = safeVelocity + w * d0
        val displacement = (d0 + c2 * elapsedSeconds) * decay
        val velocity = (safeVelocity - w * c2 * elapsedSeconds) * decay
        if (!displacement.isFinite() || !velocity.isFinite()) {
            return SpringSample(targetPosition, 0f, true)
        }
        val settled = abs(displacement) <= positionTolerance && abs(velocity) <= velocityTolerance
        return if (settled) {
            SpringSample(targetPosition, 0f, true)
        } else {
            SpringSample(targetPosition + displacement, velocity, false)
        }
    }
}

/**
 * Resolves effective animation duration in milliseconds while preserving 0 = snap (off)
 * and eliminating sluggish artificial 60-130ms floors on fast settings.
 */
fun resolveEffectiveAnimationMs(configuredMs: Int, scale: Float = 1f, maxMs: Int = 800): Int {
    if (configuredMs <= 0) return 0
    val ceiling = maxMs.coerceAtLeast(16)
    return round(configuredMs * scale).toInt().coerceIn(16, ceiling)
}

/** Maps user `animationDurationMs` to natural angular frequency (rad/s) for panel open/close springs. */
fun panelSpringAngularFrequency(animMs: Int, closing: Boolean = false): Float {
    val effectiveMs = resolveEffectiveAnimationMs(animMs, if (closing) 0.82f else 1f, 800)
    if (effectiveMs <= 0) return 0f
    return (7400f / effectiveMs.toFloat()).coerceIn(10f, 500f)
}

/** Upper bound for spring settle duration proportional to user `animationDurationMs`. */
fun panelSpringMaxSettleSeconds(animMs: Int, closing: Boolean = false): Float {
    val effectiveMs = resolveEffectiveAnimationMs(animMs, if (closing) 0.82f else 1f, 800)
    if (effectiveMs <= 0) return 0f
    return (effectiveMs / 1000f * 1.35f).coerceIn(0.032f, 2.5f)
}
