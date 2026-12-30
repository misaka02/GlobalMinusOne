package com.example.globalminusone.ui.panel.gesture

import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember

/**
 * Thin finite-velocity guard over Compose's native [ScrollableDefaults.flingBehavior].
 * Delegates all finite drag/release velocities directly to native spline decay and preserves
 * native nested-scroll residual handoff without artificial damping, micro-pause zeroing, or
 * cross-gesture calibration budgets.
 */
internal class SafeNativeFlingBehavior(
    private val native: FlingBehavior
) : FlingBehavior {
    override suspend fun ScrollScope.performFling(initialVelocity: Float): Float {
        val safeInitial = if (initialVelocity.isFinite()) initialVelocity else 0f
        val scrollScope = this
        val remaining = with(native) { scrollScope.performFling(safeInitial) }
        return if (remaining.isFinite()) remaining else 0f
    }
}

@Suppress("UnusedParameter")
@Composable
internal fun rememberPanelFlingBehavior(orientation: Orientation = Orientation.Vertical): FlingBehavior {
    val native = ScrollableDefaults.flingBehavior()
    return remember(native) { SafeNativeFlingBehavior(native) }
}
