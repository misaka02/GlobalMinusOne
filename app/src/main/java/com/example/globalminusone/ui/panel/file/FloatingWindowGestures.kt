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
    val curW = (state.widthFraction * availableW).coerceIn(minW, availableW)
    val curH = if (contentVisible) (state.heightFraction * availableH).coerceIn(minH, availableH)
    else headerPx.coerceAtMost(availableH)
    val newX = (state.xFraction * availableW + state.dragTranslation.x).coerceIn(0f, availableW - curW)
    val newY = (state.yFraction * availableH + state.dragTranslation.y).coerceIn(0f, availableH - curH)
    state.xFraction = newX / availableW
    state.yFraction = newY / availableH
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
    val curW = (state.widthFraction * availableW).coerceIn(minW, availableW)
    val curH = if (contentVisible) (state.heightFraction * availableH).coerceIn(minH, availableH)
    else headerPx.coerceAtMost(availableH)
    val baseX = (state.xFraction * availableW).coerceIn(0f, availableW - curW)
    val baseY = (state.yFraction * availableH).coerceIn(0f, availableH - curH)
    val nextX = (baseX + state.dragTranslation.x + amount.x).coerceIn(0f, availableW - curW)
    val nextY = (baseY + state.dragTranslation.y + amount.y).coerceIn(0f, availableH - curH)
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
    val curX = (state.xFraction * availableW).coerceIn(0f, availableW - minW)
    val curY = (state.yFraction * availableH).coerceIn(0f, availableH - minH)
    state.widthFraction = ((state.widthFraction * availableW).coerceIn(minW, availableW) + amount.x)
        .coerceIn(minW, availableW - curX) / availableW
    state.heightFraction = ((state.heightFraction * availableH).coerceIn(minH, availableH) + amount.y)
        .coerceIn(minH, availableH - curY) / availableH
    state.xFraction = curX / availableW
    state.yFraction = curY / availableH
}
