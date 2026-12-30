package com.example.globalminusone.data.policy

/** Clamps finite [Float] into `[min, max]`, substituting [fallback] for `NaN` or `±Infinity`. */
internal fun Float.sanitizeFiniteIn(min: Float, max: Float, fallback: Float): Float =
    if (isFinite()) coerceIn(min, max) else fallback.coerceIn(min, max)

/** Ensures finite [Float] is at least [min], substituting [fallback] for `NaN` or `±Infinity`. */
internal fun Float.sanitizeFiniteAtLeast(min: Float, fallback: Float = min): Float =
    if (isFinite()) coerceAtLeast(min) else fallback.coerceAtLeast(min)

/** Returns this value if finite and `> 0f`, otherwise [fallback]. */
internal fun Float.sanitizePositiveFinite(fallback: Float): Float =
    if (isFinite() && this > 0f) this else fallback

/** Returns this value if finite and `>= 0f`, otherwise [fallback]. */
internal fun Float.sanitizeNonNegativeFinite(fallback: Float = 0f): Float =
    if (isFinite() && this >= 0f) this else fallback
