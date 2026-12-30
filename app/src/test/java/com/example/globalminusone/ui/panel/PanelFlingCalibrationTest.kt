package com.example.globalminusone.ui.panel

import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.gestures.ScrollScope
import com.example.globalminusone.ui.panel.gesture.SafeNativeFlingBehavior
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class PanelFlingCalibrationTest {

    @Test
    fun safeNativeFlingPreservesFullFiniteVelocityAndNativeResidualWithoutArtificialBraking() = runBlocking {
        var receivedVelocity = Float.NaN
        val native = object : FlingBehavior {
            override suspend fun ScrollScope.performFling(initialVelocity: Float): Float {
                receivedVelocity = initialVelocity
                scrollBy(initialVelocity * 0.25f)
                return initialVelocity * 0.4f
            }
        }
        val behavior = SafeNativeFlingBehavior(native)
        var scrolled = 0f
        val scope = object : ScrollScope {
            override fun scrollBy(pixels: Float): Float {
                scrolled += pixels
                return pixels
            }
        }

        // High-speed flick passes 100% untouched (no 26..55ms damping, no 55ms zeroing, no ceiling clamp).
        val residual = with(behavior) { scope.performFling(8_500f) }
        assertEquals(8_500f, receivedVelocity, 0.01f)
        assertEquals(2_125f, scrolled, 0.01f)
        assertEquals(3_400f, residual, 0.01f)

        // Negative flick immediately after a zero-velocity tap is never polluted by prior gesture.
        assertEquals(0f, with(behavior) { scope.performFling(0f) }, 0.01f)
        val reverseResidual = with(behavior) { scope.performFling(-6_000f) }
        assertEquals(-6_000f, receivedVelocity, 0.01f)
        assertEquals(-2_400f, reverseResidual, 0.01f)
    }

    @Test
    fun safeNativeFlingSanitizesNonFiniteInputAndResidualVelocities() = runBlocking {
        val received = mutableListOf<Float>()
        val native = object : FlingBehavior {
            override suspend fun ScrollScope.performFling(initialVelocity: Float): Float {
                received += initialVelocity
                return Float.NaN
            }
        }
        val behavior = SafeNativeFlingBehavior(native)
        val scope = object : ScrollScope { override fun scrollBy(pixels: Float) = pixels }

        assertEquals(0f, with(behavior) { scope.performFling(Float.NaN) }, 0f)
        assertEquals(0f, with(behavior) { scope.performFling(Float.POSITIVE_INFINITY) }, 0f)
        assertEquals(0f, with(behavior) { scope.performFling(Float.NEGATIVE_INFINITY) }, 0f)
        assertEquals(listOf(0f, 0f, 0f), received)
    }
}
