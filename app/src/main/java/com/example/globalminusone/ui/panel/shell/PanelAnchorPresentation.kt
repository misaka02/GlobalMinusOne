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
import androidx.compose.ui.input.pointer.PointerEventType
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
import com.example.globalminusone.ui.panel.gesture.PanelGestureAxis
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
): Boolean {
    val latest = repository.state.value
    if (!latest.editMode || latest.advancedConfig.layoutLocked) return false
    if (activeSubPanelId != null) {
        return repository.updateSubPanel(activeSubPanelId) { cur ->
            applyGeometryToSubPanel(cur, edited, isPhoneLandscape)
        }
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
    return if (spot != null && spot.bindingMode == TriggerSpotBindingMode.MAIN_WITH_OVERRIDE) {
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

internal fun resolveBottomSlideDistancePx(
    bounds: PanelBounds,
    screenHeightPx: Float
): Float {
    val slideSpan = (screenHeightPx - bounds.y).takeIf { it.isFinite() && it > 0f }
    val heightFallback = bounds.height.takeIf { it.isFinite() && it > 0f } ?: 1f
    return maxOf(slideSpan ?: heightFallback, heightFallback)
}

internal fun resolvePanelSlideTranslation(
    anchor: PanelAnchor,
    openProgress: Float,
    bounds: PanelBounds,
    screenWidthPx: Float,
    screenHeightPx: Float
): Pair<Float, Float> {
    val p = openProgress.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
    return when (anchor) {
        PanelAnchor.LEFT -> (-(1f - p) * (bounds.x + bounds.width)) to 0f
        PanelAnchor.RIGHT -> ((1f - p) * (screenWidthPx - bounds.x)) to 0f
        PanelAnchor.BOTTOM -> 0f to ((1f - p) * resolveBottomSlideDistancePx(bounds, screenHeightPx))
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

internal const val BOTTOM_DRAWER_HANDLE_HEIGHT_DP = 36

@Composable
internal fun BottomDrawerDragHandle(
    palette: PanelPalette,
    enabled: Boolean,
    slideDistancePx: Float,
    onDragProgress: (Float) -> Unit,
    onSettle: (shouldClose: Boolean, velocityProgressPerSec: Float) -> Unit
) {
    val ownership = LocalPanelGestureOwnership.current
    val density = LocalDensity.current.density
    val safeHeight = slideDistancePx.takeIf { it.isFinite() && it > 0f } ?: (320f * density)
    val latestHeight by rememberUpdatedState(safeHeight)
    val latestProgress by rememberUpdatedState(onDragProgress)
    val latestSettle by rememberUpdatedState(onSettle)
    val owner = remember { Any() }
    var coordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    DisposableEffect(ownership, owner) { onDispose { ownership.releaseAll(owner) } }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(BOTTOM_DRAWER_HANDLE_HEIGHT_DP.dp)
            .onGloballyPositioned { coordinates = it }
            .then(
                if (!enabled) Modifier else Modifier.pointerInput(ownership, density) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val startPos = coordinates?.takeIf { it.isAttached }?.localToRoot(down.position)
                            ?: return@awaitEachGesture
                        val startX = startPos.x
                        val startY = startPos.y
                        ownership.claimHold(down.uptimeMillis, owner)
                        val tracker = VelocityTracker()
                        tracker.addPosition(down.uptimeMillis, androidx.compose.ui.geometry.Offset(startX, startY))
                        try {
                            trackBottomHandleDrag(
                                pointerId = down.id,
                                startX = startX,
                                startY = startY,
                                touchSlop = viewConfiguration.touchSlop,
                                coordinatesProvider = { coordinates },
                                tracker = tracker,
                                panelHeightPxProvider = { latestHeight },
                                density = density,
                                onAcquireVertical = { ownership.acquire(owner, PanelGestureAxis.Vertical) },
                                onProgress = latestProgress,
                                onSettle = latestSettle
                            )
                        } finally {
                            ownership.releaseAll(owner)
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

internal enum class BottomHandleAxisDecision { WAIT, YIELD_HORIZONTAL, START_DISMISS }

internal enum class BottomHandleTermination { CONTINUE, SETTLE_RELEASE, CANCEL_RESTORE }

internal fun resolveBottomHandleTermination(
    pressed: Boolean,
    eventType: PointerEventType,
    isConsumed: Boolean = false
): BottomHandleTermination = when {
    pressed -> BottomHandleTermination.CONTINUE
    !isConsumed && (eventType == PointerEventType.Release || eventType == PointerEventType.Move) ->
        BottomHandleTermination.SETTLE_RELEASE
    else -> BottomHandleTermination.CANCEL_RESTORE
}

internal fun classifyBottomHandleDrag(dx: Float, dy: Float, touchSlop: Float): BottomHandleAxisDecision {
    if (!dx.isFinite() || !dy.isFinite()) return BottomHandleAxisDecision.WAIT
    val safeSlop = touchSlop.takeIf { it.isFinite() && it >= 0f } ?: 0f
    return when {
        abs(dx) > safeSlop && abs(dx) > abs(dy) * 1.5f -> BottomHandleAxisDecision.YIELD_HORIZONTAL
        dy > safeSlop && dy >= abs(dx) * 0.65f -> BottomHandleAxisDecision.START_DISMISS
        else -> BottomHandleAxisDecision.WAIT
    }
}

private fun resolveAttachedRootPos(
    coordinatesProvider: () -> LayoutCoordinates?,
    position: androidx.compose.ui.geometry.Offset
): androidx.compose.ui.geometry.Offset? =
    coordinatesProvider()?.takeIf { it.isAttached }?.localToRoot(position)

private fun recordBottomHandleDragSample(
    uptimeMillis: Long,
    rootPos: androidx.compose.ui.geometry.Offset,
    dy: Float,
    tracker: VelocityTracker,
    onConsume: () -> Unit
): Float {
    onConsume()
    tracker.addPosition(uptimeMillis, rootPos)
    return dy.coerceAtLeast(0f)
}

internal class BottomHandleDragTracker(
    private val startX: Float,
    private val startY: Float,
    private val touchSlop: Float,
    private val tracker: VelocityTracker,
    private val panelHeightPxProvider: () -> Float,
    private val density: Float,
    private val onAcquireVertical: () -> Unit,
    private val onProgress: (Float) -> Unit,
    private val onSettle: (Boolean, Float) -> Unit
) {
    constructor(
        startX: Float,
        startY: Float,
        touchSlop: Float,
        tracker: VelocityTracker,
        panelHeightPx: Float,
        density: Float,
        onAcquireVertical: () -> Unit,
        onProgress: (Float) -> Unit,
        onSettle: (Boolean, Float) -> Unit
    ) : this(startX, startY, touchSlop, tracker, { panelHeightPx }, density, onAcquireVertical, onProgress, onSettle)

    var dragging = false
        private set
    private var dragDownPx = 0f

    private fun currentPanelHeightPx(): Float =
        panelHeightPxProvider().takeIf { it.isFinite() && it > 0f } ?: (320f * density.coerceAtLeast(1f))

    /** Returns false when gesture tracking should stop. */
    fun onEvent(
        point: androidx.compose.ui.input.pointer.PointerInputChange,
        rootPos: androidx.compose.ui.geometry.Offset,
        eventType: PointerEventType
    ): Boolean = onSample(
        rootPos = rootPos,
        uptimeMillis = point.uptimeMillis,
        pressed = point.pressed,
        eventType = eventType,
        isConsumed = point.isConsumed,
        onConsume = { point.consume() }
    )

    /** Returns false when gesture tracking should stop. */
    internal fun onSample(
        rootPos: androidx.compose.ui.geometry.Offset,
        uptimeMillis: Long,
        pressed: Boolean,
        eventType: PointerEventType,
        isConsumed: Boolean = false,
        onConsume: () -> Unit = {}
    ): Boolean {
        val finitePos = rootPos.x.isFinite() && rootPos.y.isFinite()
        val dy = if (finitePos) rootPos.y - startY else Float.NaN
        return when (resolveBottomHandleTermination(pressed, eventType, isConsumed)) {
            BottomHandleTermination.CANCEL_RESTORE -> {
                if (dragging) onSettle(false, 0f)
                dragging = false
                false
            }
            BottomHandleTermination.SETTLE_RELEASE -> {
                if (dragging && finitePos) {
                    dragDownPx = recordBottomHandleDragSample(uptimeMillis, rootPos, dy, tracker, onConsume)
                }
                finishBottomHandleDrag(dragging, tracker, dragDownPx, currentPanelHeightPx(), density, onSettle)
                dragging = false
                false
            }
            BottomHandleTermination.CONTINUE ->
                if (!finitePos) true else handleContinueSample(rootPos, dy, uptimeMillis, isConsumed, onConsume)
        }
    }

    private fun handleContinueSample(
        rootPos: androidx.compose.ui.geometry.Offset,
        dy: Float,
        uptimeMillis: Long,
        isConsumed: Boolean,
        onConsume: () -> Unit
    ): Boolean {
        if (!dragging) {
            if (isConsumed) return false
            when (classifyBottomHandleDrag(rootPos.x - startX, dy, touchSlop)) {
                BottomHandleAxisDecision.YIELD_HORIZONTAL -> return false
                BottomHandleAxisDecision.START_DISMISS -> { dragging = true; onAcquireVertical() }
                BottomHandleAxisDecision.WAIT -> Unit
            }
        }
        if (dragging) {
            val heightPx = currentPanelHeightPx()
            dragDownPx = recordBottomHandleDragSample(uptimeMillis, rootPos, dy, tracker, onConsume)
            onProgress((1f - dragDownPx / heightPx).takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 1f)
        }
        return true
    }

    fun onAborted() {
        if (dragging) onSettle(false, 0f)
        dragging = false
    }
}

internal inline fun runBottomHandleDragLoop(
    state: BottomHandleDragTracker,
    step: (BottomHandleDragTracker) -> Boolean
) {
    try {
        while (step(state)) Unit
    } finally {
        state.onAborted()
    }
}

private suspend fun AwaitPointerEventScope.trackBottomHandleDrag(
    pointerId: PointerId,
    startX: Float,
    startY: Float,
    touchSlop: Float,
    coordinatesProvider: () -> LayoutCoordinates?,
    tracker: VelocityTracker,
    panelHeightPxProvider: () -> Float,
    density: Float,
    onAcquireVertical: () -> Unit,
    onProgress: (Float) -> Unit,
    onSettle: (Boolean, Float) -> Unit
) {
    val state = BottomHandleDragTracker(
        startX, startY, touchSlop, tracker, panelHeightPxProvider, density, onAcquireVertical, onProgress, onSettle
    )
    runBottomHandleDragLoop(state) { trackerState ->
        val event = awaitPointerEvent(PointerEventPass.Main)
        val point = event.changes.firstOrNull { it.id == pointerId } ?: return@runBottomHandleDragLoop false
        val rootPos = resolveAttachedRootPos(coordinatesProvider, point.position)
        if (rootPos == null) {
            // Skip transient detached frame while dragging instead of snapping the drawer back open.
            return@runBottomHandleDragLoop point.pressed
        }
        trackerState.onEvent(point, rootPos, event.type)
    }
}
