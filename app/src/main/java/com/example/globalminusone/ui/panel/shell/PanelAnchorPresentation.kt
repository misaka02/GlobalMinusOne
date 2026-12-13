package com.example.globalminusone.ui.panel.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.PanelAnchor
import com.example.globalminusone.data.PanelGeometryOverride
import com.example.globalminusone.data.ThemeConfig
import com.example.globalminusone.data.operations.SubPanelConfig
import com.example.globalminusone.data.operations.applyGeometryToSubPanel
import com.example.globalminusone.data.operations.resolveSubPanelTheme
import com.example.globalminusone.data.policy.ActivePanelSession
import com.example.globalminusone.data.policy.PanelBounds
import com.example.globalminusone.data.policy.PanelGeometryInput
import com.example.globalminusone.data.policy.ScreenFormFactorPolicy
import com.example.globalminusone.data.policy.TriggerSpotBindingMode
import com.example.globalminusone.data.policy.resolveEffectiveGeometryTheme
import com.example.globalminusone.data.policy.resolvePanelAnchorBounds
import com.example.globalminusone.data.updateTriggerSpot
import com.example.globalminusone.ui.panel.PanelPalette
import com.example.globalminusone.ui.panel.gesture.LocalPanelGestureOwnership
import kotlin.math.abs

private const val BOTTOM_DISMISS_FRACTION = 0.28f
private const val BOTTOM_DISMISS_MIN_DP = 64f
private const val BOTTOM_DISMISS_FLING_DP_PER_SEC = 650f

internal data class ResolvedPanelLayout(
    val bounds: PanelBounds,
    val geometryTheme: ThemeConfig,
    val isLandscape: Boolean,
    val isLargeScreen: Boolean
) {
    val isPhoneLandscape: Boolean get() = isLandscape && !isLargeScreen
}

@Suppress("LongParameterList")
internal fun resolvePanelLayout(
    screenWidthPx: Float,
    screenHeightPx: Float,
    baseTheme: ThemeConfig,
    previewTheme: ThemeConfig?,
    hasActiveSubPanel: Boolean,
    anchor: PanelAnchor,
    density: Float,
    smallestWidthDp: Float,
    activeSession: ActivePanelSession = ActivePanelSession(),
    activeSubPanel: SubPanelConfig? = null
): ResolvedPanelLayout {
    val isLandscape = screenWidthPx > screenHeightPx && screenWidthPx > 0f
    val isLargeScreen = ScreenFormFactorPolicy.isLargeScreen(smallestWidthDp)
    val effectiveTheme = when {
        previewTheme != null -> previewTheme
        activeSubPanel != null -> resolveSubPanelTheme(baseTheme, activeSubPanel, isLandscape, isLargeScreen)
        hasActiveSubPanel -> baseTheme
        isLandscape && activeSession.landscapeGeometryOverride != null ->
            activeSession.landscapeGeometryOverride.applyTo(baseTheme)
        activeSession.geometryOverride != null ->
            resolveEffectiveGeometryTheme(activeSession.geometryOverride.applyTo(baseTheme), isLandscape, isLargeScreen)
        else -> resolveEffectiveGeometryTheme(baseTheme, isLandscape, isLargeScreen)
    }
    val bounds = resolvePanelAnchorBounds(
        PanelGeometryInput(
            screenWidth = screenWidthPx,
            screenHeight = screenHeightPx,
            theme = effectiveTheme,
            anchor = anchor,
            density = density,
            smallestWidthDp = smallestWidthDp,
            isLandscape = isLandscape,
            isLargeScreen = isLargeScreen
        )
    )
    return ResolvedPanelLayout(bounds, effectiveTheme, isLandscape, isLargeScreen)
}

internal fun resolveEditScopeTitle(
    activeSession: ActivePanelSession,
    activeSubPanel: SubPanelConfig?,
    isPhoneLandscape: Boolean
): String? {
    val suffix = if (isPhoneLandscape) " · 横屏尺寸" else ""
    if (activeSubPanel != null) {
        val spotPrefix = activeSession.spotName.takeIf { activeSession.rootMode && it.isNotBlank() }?.let { "$it · " }.orEmpty()
        return "$spotPrefix${activeSubPanel.name}$suffix"
    }
    if (activeSession.spotId.isNotBlank() &&
        (activeSession.geometryOverride != null || activeSession.landscapeGeometryOverride != null)
    ) {
        val label = activeSession.spotName.ifBlank { "独立呼出口" }
        return "$label · 独立尺寸$suffix"
    }
    return if (isPhoneLandscape) "主面板 · 横屏尺寸" else null
}

internal fun commitPanelGeometryUpdate(
    repository: MinusOneRepository,
    activeSubPanelId: String?,
    edited: ThemeConfig,
    isPhoneLandscape: Boolean,
    activeSession: ActivePanelSession = ActivePanelSession()
) {
    val latest = repository.state.value
    if (!latest.editMode || latest.advancedConfig.layoutLocked) return
    if (activeSubPanelId != null) {
        repository.updateSubPanel(activeSubPanelId) { cur ->
            applyGeometryToSubPanel(cur, edited, isPhoneLandscape)
        }
        return
    }
    val spot = activeSession.spotId.takeIf { it.isNotBlank() }
        ?.let { id -> latest.triggerSpots.firstOrNull { it.id == id } }
    val override = PanelGeometryOverride(
        panelWidthPercent = edited.panelWidthPercent,
        panelHeightPercent = edited.panelHeightPercent,
        panelHorizontalOffsetPercent = edited.panelHorizontalOffsetPercent,
        panelVerticalPositionPercent = edited.panelVerticalPositionPercent,
        edgeMarginPercent = edited.edgeMarginPercent
    ).normalized()
    if (spot != null && spot.bindingMode == TriggerSpotBindingMode.MAIN_WITH_OVERRIDE) {
        repository.updateTriggerSpot(spot.id) { cur ->
            if (isPhoneLandscape) cur.copy(landscapeGeometryOverride = override)
            else cur.copy(geometryOverride = override)
        }
    } else if (isPhoneLandscape) {
        repository.updateThemeConfig {
            it.copy(
                landscapeGeometryOverride = override,
                ignoreLargeScreenWidthCap = edited.ignoreLargeScreenWidthCap
            )
        }
    } else {
        repository.updateThemeConfig { cur ->
            cur.copy(
                panelWidthPercent = edited.panelWidthPercent,
                panelHeightPercent = edited.panelHeightPercent,
                panelHorizontalOffsetPercent = edited.panelHorizontalOffsetPercent,
                panelVerticalPositionPercent = edited.panelVerticalPositionPercent,
                ignoreLargeScreenWidthCap = edited.ignoreLargeScreenWidthCap
            )
        }
    }
}

internal fun resolvePanelCornerShape(anchor: PanelAnchor, cornerRadius: Dp): RoundedCornerShape =
    when (anchor) {
        PanelAnchor.RIGHT -> RoundedCornerShape(topStart = cornerRadius, bottomStart = cornerRadius)
        PanelAnchor.LEFT -> RoundedCornerShape(topEnd = cornerRadius, bottomEnd = cornerRadius)
        PanelAnchor.BOTTOM -> RoundedCornerShape(topStart = cornerRadius, topEnd = cornerRadius)
    }

internal fun resolvePanelSlideTranslation(
    anchor: PanelAnchor,
    openProgress: Float,
    bounds: PanelBounds,
    screenWidthPx: Float,
    screenHeightPx: Float
): Pair<Float, Float> {
    val p = openProgress.coerceIn(0f, 1f)
    return when (anchor) {
        PanelAnchor.LEFT -> (-(1f - p) * (bounds.x + bounds.width)) to 0f
        PanelAnchor.RIGHT -> ((1f - p) * (screenWidthPx - bounds.x)) to 0f
        PanelAnchor.BOTTOM -> 0f to ((1f - p) * (screenHeightPx - bounds.y))
    }
}

internal fun shouldCommitBottomDismiss(
    dragDownPx: Float,
    velocityDownPxPerSec: Float,
    panelHeightPx: Float,
    density: Float
): Boolean {
    val scale = density.takeIf { it.isFinite() && it > 0f } ?: 1f
    val safeHeight = panelHeightPx.takeIf { it.isFinite() && it > 0f } ?: (300f * scale)
    if (velocityDownPxPerSec.isFinite() && velocityDownPxPerSec >= BOTTOM_DISMISS_FLING_DP_PER_SEC * scale) {
        return true
    }
    return dragDownPx.isFinite() && dragDownPx >= maxOf(safeHeight * BOTTOM_DISMISS_FRACTION, BOTTOM_DISMISS_MIN_DP * scale)
}

@Composable
internal fun BottomDrawerDragHandle(
    palette: PanelPalette,
    enabled: Boolean,
    panelHeightPx: Float,
    onDragProgress: (Float) -> Unit,
    onSettle: (shouldClose: Boolean, velocityProgressPerSec: Float) -> Unit
) {
    val ownership = LocalPanelGestureOwnership.current
    val density = LocalDensity.current.density
    val safeHeight = panelHeightPx.takeIf { it.isFinite() && it > 0f } ?: (320f * density)
    val latestHeight by rememberUpdatedState(safeHeight)
    val latestProgress by rememberUpdatedState(onDragProgress)
    val latestSettle by rememberUpdatedState(onSettle)
    val owner = remember { Any() }
    var coordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    DisposableEffect(ownership, owner) { onDispose { ownership.release(owner) } }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(22.dp)
            .onGloballyPositioned { coordinates = it }
            .then(
                if (!enabled) Modifier else Modifier.pointerInput(ownership, density) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = true)
                        val startY = coordinates?.takeIf { it.isAttached }?.localToRoot(down.position)?.y
                            ?: return@awaitEachGesture
                        val startX = coordinates?.takeIf { it.isAttached }?.localToRoot(down.position)?.x
                            ?: return@awaitEachGesture
                        val tracker = VelocityTracker()
                        tracker.addPosition(down.uptimeMillis, androidx.compose.ui.geometry.Offset(startX, startY))
                        ownership.acquire(owner)
                        try {
                            trackBottomHandleDrag(
                                pointerId = down.id,
                                startX = startX,
                                startY = startY,
                                touchSlop = viewConfiguration.touchSlop,
                                coordinatesProvider = { coordinates },
                                tracker = tracker,
                                panelHeightPx = latestHeight,
                                density = density,
                                onProgress = latestProgress,
                                onSettle = latestSettle
                            )
                        } finally {
                            ownership.release(owner)
                        }
                    }
                }
            )
            .semantics { contentDescription = "下拉收起底部面板" },
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .width(38.dp)
                .height(4.dp)
                .background(palette.textSecondary.copy(alpha = 0.42f), RoundedCornerShape(2.dp))
        )
    }
}

private fun finishBottomHandleDrag(
    dragging: Boolean,
    tracker: VelocityTracker,
    dragDownPx: Float,
    panelHeightPx: Float,
    density: Float,
    onSettle: (Boolean, Float) -> Unit
) {
    if (!dragging) return
    val vy = tracker.calculateVelocity().y
    val vProg = (-vy / panelHeightPx).takeIf { it.isFinite() }?.coerceIn(-24f, 24f) ?: 0f
    onSettle(shouldCommitBottomDismiss(dragDownPx, vy, panelHeightPx, density), vProg)
}

@Suppress("LongParameterList")
private suspend fun AwaitPointerEventScope.trackBottomHandleDrag(
    pointerId: PointerId,
    startX: Float,
    startY: Float,
    touchSlop: Float,
    coordinatesProvider: () -> LayoutCoordinates?,
    tracker: VelocityTracker,
    panelHeightPx: Float,
    density: Float,
    onProgress: (Float) -> Unit,
    onSettle: (Boolean, Float) -> Unit
) {
    var dragging = false
    var dragDownPx = 0f
    var active = true
    while (active) {
        val event = awaitPointerEvent(PointerEventPass.Main)
        val point = event.changes.firstOrNull { it.id == pointerId }
        val rootPos = point?.let { p -> coordinatesProvider()?.takeIf { it.isAttached }?.localToRoot(p.position) }
        active = point != null && rootPos != null && point.pressed
        if (point != null && rootPos != null) {
            val dy = rootPos.y - startY
            val dx = rootPos.x - startX
            dragging = dragging || (dy > touchSlop && abs(dy) > abs(dx))
            if (dragging) {
                point.consume()
                tracker.addPosition(point.uptimeMillis, rootPos)
                dragDownPx = dy.coerceAtLeast(0f)
                onProgress((1f - dragDownPx / panelHeightPx).coerceIn(0f, 1f))
            }
            if (!point.pressed) {
                finishBottomHandleDrag(dragging, tracker, dragDownPx, panelHeightPx, density, onSettle)
                return
            }
        }
    }
    if (dragging) onSettle(false, 0f)
}
