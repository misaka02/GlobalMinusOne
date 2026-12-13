package com.example.globalminusone.ui.panel.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.PanelAnchor
import com.example.globalminusone.data.policy.PanelBounds
import com.example.globalminusone.data.ThemeConfig
import kotlin.math.roundToInt
import com.example.globalminusone.ui.panel.gesture.LocalPanelGestureOwnership
import com.example.globalminusone.ui.panel.LocalPanelPalette

/** Only the five explicit handles participate in hit testing; the border never covers card input. */
@Suppress("LongParameterList")
@Composable
internal fun PanelGeometryOverlay(
    theme: ThemeConfig,
    bounds: PanelBounds,
    screenWidth: Float,
    screenHeight: Float,
    right: Boolean,
    onPreview: (ThemeConfig) -> Unit,
    onCommit: (ThemeConfig) -> Unit,
    onCancel: () -> Unit,
    onDragActiveChange: (Boolean) -> Unit = {},
    anchor: PanelAnchor = if (right) PanelAnchor.RIGHT else PanelAnchor.LEFT,
    isLandscape: Boolean = false,
    isLargeScreen: Boolean = false
) {
    val density = LocalDensity.current
    val palette = LocalPanelPalette.current
    val hit = with(density) { 48.dp.toPx() }
    Box(Modifier.fillMaxSize()) {
        Canvas(Modifier.fillMaxSize()) {
            drawRect(palette.accent, Offset(bounds.x + 1.dp.toPx(), bounds.y + 1.dp.toPx()),
                androidx.compose.ui.geometry.Size((bounds.width - 2.dp.toPx()).coerceAtLeast(0f),
                    (bounds.height - 2.dp.toPx()).coerceAtLeast(0f)), style = Stroke(2.dp.toPx()))
        }
        listOf(PanelGeometryHandle.TOP_LEFT, PanelGeometryHandle.TOP_RIGHT,
            PanelGeometryHandle.BOTTOM_LEFT, PanelGeometryHandle.BOTTOM_RIGHT, PanelGeometryHandle.MOVE).forEach { handle ->
            PanelGeometryHandleBox(
                handle, theme, bounds, screenWidth, screenHeight, right,
                anchor, isLandscape, isLargeScreen, hit, palette.accent,
                onPreview, onCommit, onCancel, onDragActiveChange
            )
        }
    }
}

private fun geometryHandlePosition(
    handle: PanelGeometryHandle,
    bounds: PanelBounds,
    hit: Float
): Offset {
    val left = handle == PanelGeometryHandle.TOP_LEFT || handle == PanelGeometryHandle.BOTTOM_LEFT
    val top = handle == PanelGeometryHandle.TOP_LEFT || handle == PanelGeometryHandle.TOP_RIGHT
    val moving = handle == PanelGeometryHandle.MOVE
    val x = if (moving || left) bounds.x else bounds.x + bounds.width - hit
    val y = when {
        moving -> bounds.y + (bounds.height - hit) / 2
        top -> bounds.y
        else -> bounds.y + bounds.height - hit
    }
    return Offset(x, y)
}

private fun geometryHandleMeta(handle: PanelGeometryHandle): Pair<String, String> = when (handle) {
    PanelGeometryHandle.MOVE -> "移动面板" to "移动"
    PanelGeometryHandle.TOP_LEFT -> "缩放面板左上角" to "↖"
    PanelGeometryHandle.TOP_RIGHT -> "缩放面板右上角" to "↗"
    PanelGeometryHandle.BOTTOM_LEFT -> "缩放面板左下角" to "↙"
    PanelGeometryHandle.BOTTOM_RIGHT -> "缩放面板右下角" to "↘"
}

@Suppress("LongParameterList")
@Composable
private fun PanelGeometryHandleBox(
    handle: PanelGeometryHandle,
    theme: ThemeConfig,
    bounds: PanelBounds,
    screenWidth: Float,
    screenHeight: Float,
    right: Boolean,
    anchor: PanelAnchor,
    isLandscape: Boolean,
    isLargeScreen: Boolean,
    hit: Float,
    accent: androidx.compose.ui.graphics.Color,
    onPreview: (ThemeConfig) -> Unit,
    onCommit: (ThemeConfig) -> Unit,
    onCancel: () -> Unit,
    onDragActiveChange: (Boolean) -> Unit
) {
    val moving = handle == PanelGeometryHandle.MOVE
    val pos = geometryHandlePosition(handle, bounds, hit)
    val (label, symbol) = geometryHandleMeta(handle)
    Box(
        Modifier.offset {
            IntOffset(
                pos.x.coerceIn(0f, (screenWidth - hit).coerceAtLeast(0f)).roundToInt(),
                pos.y.coerceIn(0f, (screenHeight - hit).coerceAtLeast(0f)).roundToInt()
            )
        }
            .size(48.dp)
            .geometryDragHandle(
                handle, theme, screenWidth, screenHeight, right,
                anchor, isLandscape, isLargeScreen,
                onPreview, onCommit, onCancel, onDragActiveChange
            )
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center
    ) {
        Box(
            Modifier.size(if (moving) 38.dp else 24.dp)
                .background(accent, RoundedCornerShape(if (moving) 10.dp else 7.dp)),
            contentAlignment = Alignment.Center
        ) {
            Text(symbol, color = androidx.compose.ui.graphics.Color.White, fontSize = if (moving) 11.sp else 16.sp)
        }
    }
}

@Suppress("LongParameterList")
@Composable
private fun Modifier.geometryDragHandle(
    handle: PanelGeometryHandle,
    theme: ThemeConfig,
    width: Float,
    height: Float,
    right: Boolean,
    anchor: PanelAnchor,
    isLandscape: Boolean,
    isLargeScreen: Boolean,
    onPreview: (ThemeConfig) -> Unit,
    onCommit: (ThemeConfig) -> Unit,
    onCancel: () -> Unit,
    onDragActiveChange: (Boolean) -> Unit
): Modifier {
    var coordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val current by rememberUpdatedState(theme)
    val preview by rememberUpdatedState(onPreview)
    val commit by rememberUpdatedState(onCommit)
    val cancel by rememberUpdatedState(onCancel)
    val dragActiveChange by rememberUpdatedState(onDragActiveChange)
    val ownership = LocalPanelGestureOwnership.current
    val density = LocalDensity.current.density
    val smallestWidthDp = LocalConfiguration.current.smallestScreenWidthDp.toFloat()
    val owner = remember { Any() }
    DisposableEffect(ownership, owner) { onDispose { ownership.release(owner) } }
    return onGloballyPositioned { coordinates = it }.pointerInput(
        handle, width, height, right, anchor, isLandscape, isLargeScreen, ownership, density, smallestWidthDp
    ) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = true)
            val origin = coordinates?.takeIf { it.isAttached }?.localToRoot(down.position) ?: return@awaitEachGesture
            val gesture = PanelGeometryGesture(
                current, width, height, right, handle, density, smallestWidthDp, anchor, isLandscape, isLargeScreen
            )
            down.consume()
            ownership.acquire(owner)
            var dragMoved = false
            try {
                val result = trackGeometryHandleDrag(
                    pointerId = down.id,
                    origin = origin,
                    gesture = gesture,
                    touchSlop = viewConfiguration.touchSlop,
                    coordinatesProvider = { coordinates },
                    onMoved = {
                        dragMoved = true
                        dragActiveChange(true)
                    },
                    onPreview = preview
                )
                if (result?.persist == true) commit(result.theme) else cancel()
            } finally {
                if (dragMoved) dragActiveChange(false)
                ownership.release(owner)
            }
        }
    }
}

@Suppress("LongParameterList")
private suspend fun AwaitPointerEventScope.trackGeometryHandleDrag(
    pointerId: PointerId,
    origin: Offset,
    gesture: PanelGeometryGesture,
    touchSlop: Float,
    coordinatesProvider: () -> LayoutCoordinates?,
    onMoved: () -> Unit,
    onPreview: (ThemeConfig) -> Unit
): PanelGeometryFinish? {
    var moved = false
    while (true) {
        val event = awaitPointerEvent(PointerEventPass.Main)
        val point = event.changes.firstOrNull { it.id == pointerId } ?: break
        if (event.changes.count { it.pressed } > 1 || point.isConsumed) break
        val position = coordinatesProvider()?.takeIf { it.isAttached }?.localToRoot(point.position) ?: break
        val delta = position - origin
        point.consume()
        if (!point.pressed) return gesture.finish(cancelled = false)
        if (!moved && delta.getDistance() > touchSlop) {
            moved = true
            onMoved()
        }
        if (moved) gesture.update(delta.x, delta.y)?.let(onPreview)
    }
    gesture.finish(cancelled = true)
    return null
}
