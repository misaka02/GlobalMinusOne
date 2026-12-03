package com.example.globalminusone.ui.panel.file

import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics

internal object FloatingWindowGestures {
    fun noop() = Unit
}

@Stable
internal class FloatingWindowGeometryState(w: Float, h: Float, x: Float, y: Float) {
    var widthFraction by mutableFloatStateOf(w)
    var heightFraction by mutableFloatStateOf(h)
    var xFraction by mutableFloatStateOf(x)
    var yFraction by mutableFloatStateOf(y)
    var collapsed by mutableStateOf(false)
    var activelyManipulating by mutableStateOf(false)
    var dragTranslation by mutableStateOf(Offset.Zero)
}

@Suppress("LongParameterList")
internal fun Modifier.floatingWindowDrag(
    state: FloatingWindowGeometryState,
    title: String,
    availableW: Float,
    availableH: Float,
    minW: Float,
    minH: Float,
    headerPx: Float,
    imeBottom: Int,
    contentVisible: Boolean,
    onSaveGeometry: () -> Unit
): Modifier = semantics { contentDescription = "拖动${title}窗口" }
    .pointerInput(availableW, availableH, imeBottom, contentVisible) {
        if (imeBottom > 0) return@pointerInput
        var original: FloatArray? = null
        try {
            detectDragGestures(
                onDragStart = {
                    state.activelyManipulating = true
                    state.dragTranslation = Offset.Zero
                    original = state.snapshot()
                },
                onDragEnd = {
                    commitDragPosition(state, availableW, availableH, minW, minH, headerPx, contentVisible)
                    state.activelyManipulating = false
                    onSaveGeometry()
                    original = null
                },
                onDragCancel = {
                    state.activelyManipulating = false
                    state.restoreSnapshot(original)
                    original = null
                }
            ) { change, amount ->
                change.consume()
                applyDragStep(state, amount, availableW, availableH, minW, minH, headerPx, contentVisible)
            }
        } finally {
            state.activelyManipulating = false
            state.restoreSnapshot(original)
        }
    }

@Suppress("LongParameterList")
internal fun Modifier.floatingWindowResize(
    state: FloatingWindowGeometryState,
    title: String,
    availableW: Float,
    availableH: Float,
    minW: Float,
    minH: Float,
    imeBottom: Int,
    onSaveGeometry: () -> Unit
): Modifier = semantics { contentDescription = "调整${title}窗口大小" }
    .pointerInput(availableW, availableH, imeBottom) {
        if (imeBottom > 0) return@pointerInput
        var original: FloatArray? = null
        try {
            detectDragGestures(
                onDragStart = {
                    state.activelyManipulating = true
                    original = state.snapshot()
                },
                onDragEnd = { state.activelyManipulating = false; onSaveGeometry(); original = null },
                onDragCancel = {
                    state.activelyManipulating = false
                    state.restoreSnapshot(original)
                    original = null
                }
            ) { change, amount ->
                change.consume()
                applyResizeStep(state, amount, availableW, availableH, minW, minH)
            }
        } finally {
            state.activelyManipulating = false
            state.restoreSnapshot(original)
        }
    }

private fun FloatingWindowGeometryState.snapshot(): FloatArray =
    floatArrayOf(widthFraction, heightFraction, xFraction, yFraction)

private fun FloatingWindowGeometryState.restoreSnapshot(original: FloatArray?) {
    dragTranslation = Offset.Zero
    original ?: return
    widthFraction = original[0]
    heightFraction = original[1]
    xFraction = original[2]
    yFraction = original[3]
}

@Suppress("LongParameterList")
private fun commitDragPosition(
    state: FloatingWindowGeometryState,
    availableW: Float,
    availableH: Float,
    minW: Float,
    minH: Float,
    headerPx: Float,
    contentVisible: Boolean
) {
    val safeW = availableW.coerceAtLeast(1f)
    val safeH = availableH.coerceAtLeast(1f)
    val effMinW = minW.coerceIn(1f, safeW)
    val effMinH = minH.coerceIn(1f, safeH)
    val curW = (state.widthFraction * safeW).coerceIn(effMinW, safeW)
    val curH = if (contentVisible) (state.heightFraction * safeH).coerceIn(effMinH, safeH)
    else headerPx.coerceIn(1f, safeH)
    val newX = (state.xFraction * safeW + state.dragTranslation.x).coerceIn(0f, (safeW - curW).coerceAtLeast(0f))
    val newY = (state.yFraction * safeH + state.dragTranslation.y).coerceIn(0f, (safeH - curH).coerceAtLeast(0f))
    state.xFraction = newX / safeW
    state.yFraction = newY / safeH
    state.dragTranslation = Offset.Zero
}

@Suppress("LongParameterList")
private fun applyDragStep(
    state: FloatingWindowGeometryState,
    amount: Offset,
    availableW: Float,
    availableH: Float,
    minW: Float,
    minH: Float,
    headerPx: Float,
    contentVisible: Boolean
) {
    val safeW = availableW.coerceAtLeast(1f)
    val safeH = availableH.coerceAtLeast(1f)
    val effMinW = minW.coerceIn(1f, safeW)
    val effMinH = minH.coerceIn(1f, safeH)
    val curW = (state.widthFraction * safeW).coerceIn(effMinW, safeW)
    val curH = if (contentVisible) (state.heightFraction * safeH).coerceIn(effMinH, safeH)
    else headerPx.coerceIn(1f, safeH)
    val maxX = (safeW - curW).coerceAtLeast(0f)
    val maxY = (safeH - curH).coerceAtLeast(0f)
    val baseX = (state.xFraction * safeW).coerceIn(0f, maxX)
    val baseY = (state.yFraction * safeH).coerceIn(0f, maxY)
    val nextX = (baseX + state.dragTranslation.x + amount.x).coerceIn(0f, maxX)
    val nextY = (baseY + state.dragTranslation.y + amount.y).coerceIn(0f, maxY)
    state.dragTranslation = Offset(nextX - baseX, nextY - baseY)
}

private fun applyResizeStep(
    state: FloatingWindowGeometryState,
    amount: Offset,
    availableW: Float,
    availableH: Float,
    minW: Float,
    minH: Float
) {
    val safeW = availableW.coerceAtLeast(1f)
    val safeH = availableH.coerceAtLeast(1f)
    val effMinW = minW.coerceIn(1f, safeW)
    val effMinH = minH.coerceIn(1f, safeH)
    val curX = (state.xFraction * safeW).coerceIn(0f, (safeW - effMinW).coerceAtLeast(0f))
    val curY = (state.yFraction * safeH).coerceIn(0f, (safeH - effMinH).coerceAtLeast(0f))
    val maxW = (safeW - curX).coerceAtLeast(effMinW)
    val maxH = (safeH - curY).coerceAtLeast(effMinH)
    state.widthFraction = ((state.widthFraction * safeW).coerceIn(effMinW, safeW) + amount.x).coerceIn(effMinW, maxW) / safeW
    state.heightFraction = ((state.heightFraction * safeH).coerceIn(effMinH, safeH) + amount.y).coerceIn(effMinH, maxH) / safeH
    state.xFraction = curX / safeW
    state.yFraction = curY / safeH
}
