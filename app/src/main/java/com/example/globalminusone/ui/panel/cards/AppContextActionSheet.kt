package com.example.globalminusone.ui.panel.cards

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.ContainerLayoutType
import com.example.globalminusone.data.PageLayoutType
import com.example.globalminusone.data.TriggerSide
import com.example.globalminusone.data.isContainerType
import com.example.globalminusone.data.policy.LauncherCardPresentationMode
import com.example.globalminusone.data.policy.POPOUT_CAPABLE_CARD_TYPES
import com.example.globalminusone.data.policy.isSingleIconLauncherItem
import com.example.globalminusone.data.policy.withCardPresentationMode
import com.example.globalminusone.data.resolvedModalMenuMs
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.motion.AnimatedOverlayPresence
import com.example.globalminusone.ui.motion.LocalOverlayMotionProgress
import com.example.globalminusone.ui.motion.MotionTokens
import com.example.globalminusone.ui.motion.blockClosingTouches
import com.example.globalminusone.ui.motion.overlayScrim
import com.example.globalminusone.ui.panel.LocalPanelOverlayPortal
import com.example.globalminusone.ui.panel.LocalPanelPalette
import com.example.globalminusone.core.back.OverlayBackRegistry
import com.example.globalminusone.ui.panel.PanelBackEffect
import com.example.globalminusone.ui.panel.PanelOverlayRadii
import com.example.globalminusone.ui.panel.PanelOverlayTokens
import com.example.globalminusone.ui.panel.PortalLayerTier
import com.example.globalminusone.ui.panel.container.LocalContainerPresentation
import com.example.globalminusone.ui.panel.editor.CardDestructiveAction
import com.example.globalminusone.ui.panel.keyboard.LocalPanelActiveSide
import com.example.globalminusone.ui.panel.currentPanelOverlayTokens
import com.example.globalminusone.ui.shared.GmoHairlineDivider
import com.example.globalminusone.ui.shared.WorkspaceFallbackDialogHost
import kotlin.math.roundToInt

internal class AppContextSheetAction(
    val label: String,
    val icon: ImageVector,
    val enabled: Boolean = true,
    val destructive: Boolean = false,
    val onClick: () -> Unit
)

internal class AppContextSheetSegment(
    val label: String,
    val selected: Boolean,
    val enabled: Boolean = true,
    val onClick: () -> Unit
)
internal class AppContextSheetSegmentGroup(val title: String, val options: List<AppContextSheetSegment>)

internal class AppContextSheetModel(
    val title: String,
    val subtitle: String,
    val primaryTiles: List<AppContextSheetAction>,
    val secondaryActions: List<AppContextSheetAction>,
    val destructiveActions: List<AppContextSheetAction>,
    val segmentedGroups: List<AppContextSheetSegmentGroup> = emptyList(),
    val statusNote: String? = null,
    val onBack: (() -> Unit)? = null,
    val customBody: (@Composable ColumnScope.() -> Unit)? = null
)

internal enum class ActionSheetPlacementEdge {
    BELOW,
    ABOVE,
    RIGHT_OF,
    LEFT_OF,
    NEAR_ANCHOR,
    CENTER_FALLBACK
}

/**
 * Tracks a composable's live [LayoutCoordinates] so callers can read fresh `boundsInRoot()`
 * at menu-open time even after draw-phase `graphicsLayer` panel/pager translations that do not
 * re-fire `onGloballyPositioned`. Detached or empty coordinates immediately clear stale state
 * and yield `null` so callers fall back cleanly instead of reusing offscreen coordinates.
 */
internal class ActionSheetAnchorTracker {
    private var coordinates: LayoutCoordinates? = null

    fun onPositioned(coords: LayoutCoordinates) {
        if (!coords.isAttached) {
            coordinates = null
            return
        }
        coordinates = coords
    }

    fun clear() {
        coordinates = null
    }

    fun snapshotBoundsInRoot(): Rect? {
        val coords = coordinates ?: return null
        if (!coords.isAttached) {
            coordinates = null
            return null
        }
        val live = coords.boundsInRoot()
        return live.takeUnless { it.isEmpty }
    }
}

internal data class ActionSheetPlacement(
    val offset: IntOffset,
    val pivotX: Float,
    val pivotY: Float,
    val edge: ActionSheetPlacementEdge
)

private class ActionSheetMotionAnchor {
    var pivotX: Float = 0.5f
    var pivotY: Float = 0.5f
}

internal fun translateAnchorToSafeArea(
    anchorBoundsInRoot: Rect?,
    hostBoundsInRoot: Rect,
    fallbackTopInsetPx: Float = 0f
): Rect? {
    if (anchorBoundsInRoot == null || anchorBoundsInRoot.isEmpty) return null
    if (!anchorBoundsInRoot.left.isFinite() || !anchorBoundsInRoot.top.isFinite() ||
        !anchorBoundsInRoot.right.isFinite() || !anchorBoundsInRoot.bottom.isFinite()
    ) {
        return null
    }
    val hasHost = hostBoundsInRoot.left.isFinite() && hostBoundsInRoot.top.isFinite() &&
        hostBoundsInRoot.width.isFinite() && hostBoundsInRoot.height.isFinite() &&
        hostBoundsInRoot.width > 1f && hostBoundsInRoot.height > 1f
    if (hasHost) {
        return anchorBoundsInRoot.translate(-hostBoundsInRoot.left, -hostBoundsInRoot.top)
    }
    val safeTopInset = (fallbackTopInsetPx.takeIf { it.isFinite() } ?: 0f).coerceAtLeast(0f)
    return if (safeTopInset > 0f) {
        anchorBoundsInRoot.translate(0f, -safeTopInset)
    } else {
        anchorBoundsInRoot
    }
}

private fun sanitizeAnchorInViewport(anchor: Rect?, viewportW: Int, viewportH: Int): Rect? {
    if (anchor == null || anchor.isEmpty) return null
    if (!anchor.left.isFinite() || !anchor.top.isFinite() ||
        !anchor.right.isFinite() || !anchor.bottom.isFinite()
    ) {
        return null
    }
    val vw = viewportW.toFloat()
    val vh = viewportH.toFloat()
    if (anchor.right <= 0f || anchor.left >= vw || anchor.bottom <= 0f || anchor.top >= vh) return null
    val left = anchor.left.coerceIn(0f, vw)
    val top = anchor.top.coerceIn(0f, vh)
    val right = anchor.right.coerceIn(left, vw)
    val bottom = anchor.bottom.coerceIn(top, vh)
    return if (right > left && bottom > top) Rect(left, top, right, bottom) else null
}

/**
 * Panel-aware anchored placement for card/app context menus:
 * - Horizontally keeps menus anchored to the active panel side/bounds (so half-screen right/left
 *   panels never push menus out across the center of the screen).
 * - Vertically opens directly below when space allows, opens above only when staying comfortably
 *   within the panel / lower thumb zone, uses side placement on wide/landscape screens, and
 *   otherwise anchors cleanly starting at the long-pressed item (`anchor.top` clamped to safe
 *   bounds) so half-screen bottom panels never fling menus into the upper-middle screen.
 */
internal fun computeActionSheetPlacement(
    anchorInSafeArea: Rect?,
    sheetSize: IntSize,
    viewportSize: IntSize,
    marginPx: Int,
    gapPx: Int,
    panelBoundsInSafeArea: Rect? = null,
    activeSide: TriggerSide? = null
): ActionSheetPlacement {
    val viewportW = viewportSize.width.coerceAtLeast(1)
    val viewportH = viewportSize.height.coerceAtLeast(1)
    val sheetW = sheetSize.width.coerceIn(1, viewportW)
    val sheetH = sheetSize.height.coerceIn(1, viewportH)
    val safeMargin = marginPx.coerceAtLeast(0)
    val safeGap = gapPx.coerceAtLeast(0)
    val minX = safeMargin.coerceAtMost((viewportW - sheetW).coerceAtLeast(0))
    val maxX = (viewportW - sheetW - safeMargin).coerceAtLeast(minX)
    val minY = safeMargin.coerceAtMost((viewportH - sheetH).coerceAtLeast(0))
    val maxY = (viewportH - sheetH - safeMargin).coerceAtLeast(minY)

    val anchor = sanitizeAnchorInViewport(anchorInSafeArea, viewportW, viewportH)
        ?: return ActionSheetPlacement(
            offset = IntOffset(
                ((viewportW - sheetW) / 2).coerceIn(minX, maxX),
                ((viewportH - sheetH) / 2).coerceIn(minY, maxY)
            ),
            pivotX = 0.5f,
            pivotY = 0.5f,
            edge = ActionSheetPlacementEdge.CENTER_FALLBACK
        )

    val panel = sanitizeAnchorInViewport(panelBoundsInSafeArea, viewportW, viewportH)
        ?.takeIf { isAnchorInsidePanel(anchor, it) }
    val anchorCx = (anchor.left + anchor.right) * 0.5f
    val anchorCy = (anchor.top + anchor.bottom) * 0.5f
    val alignedX = resolveHorizontalPlacementX(
        anchorCx = anchorCx,
        sheetW = sheetW,
        viewportW = viewportW,
        minX = minX,
        maxX = maxX,
        panel = panel,
        activeSide = activeSide
    )
    val alignedY = (anchorCy - sheetH * 0.5f).roundToInt().coerceIn(minY, maxY)
    val nearAnchorY = anchor.top.roundToInt().coerceIn(minY, maxY)
    val spaceBelow = (viewportH - safeMargin) - (anchor.bottom + safeGap)
    val spaceAbove = (anchor.top - safeGap) - safeMargin
    val spaceRight = (viewportW - safeMargin) - (anchor.right + safeGap)
    val spaceLeft = (anchor.left - safeGap) - safeMargin

    val (placedX, placedY, edge) = selectAnchoredOffset(
        anchor = anchor,
        anchorCy = anchorCy,
        viewportH = viewportH,
        safeMargin = safeMargin,
        sheetW = sheetW,
        sheetH = sheetH,
        safeGap = safeGap,
        alignedX = alignedX,
        alignedY = alignedY,
        nearAnchorY = nearAnchorY,
        minX = minX,
        maxX = maxX,
        minY = minY,
        maxY = maxY,
        spaceBelow = spaceBelow,
        spaceAbove = spaceAbove,
        spaceRight = spaceRight,
        spaceLeft = spaceLeft,
        panel = panel
    )
    val pivotX = ((anchorCx - placedX) / sheetW.toFloat()).coerceIn(0.12f, 0.88f)
    val pivotY = ((anchorCy - placedY) / sheetH.toFloat()).coerceIn(0.12f, 0.88f)
    return ActionSheetPlacement(IntOffset(placedX, placedY), pivotX, pivotY, edge)
}

private fun isAnchorInsidePanel(anchor: Rect, panel: Rect): Boolean {
    val tolerance = 48f
    val cx = (anchor.left + anchor.right) * 0.5f
    val cy = (anchor.top + anchor.bottom) * 0.5f
    return cx in (panel.left - tolerance)..(panel.right + tolerance) &&
        cy in (panel.top - tolerance)..(panel.bottom + tolerance)
}

private fun resolveHorizontalPlacementX(
    anchorCx: Float,
    sheetW: Int,
    viewportW: Int,
    minX: Int,
    maxX: Int,
    panel: Rect?,
    activeSide: TriggerSide?
): Int {
    val centeredOnAnchor = (anchorCx - sheetW * 0.5f).roundToInt().coerceIn(minX, maxX)
    if (panel != null) {
        val panelLeft = panel.left.roundToInt().coerceIn(minX, maxX)
        val panelRightEdgeX = (panel.right.roundToInt() - sheetW).coerceIn(minX, maxX)
        if (panel.width >= sheetW) {
            return centeredOnAnchor.coerceIn(panelLeft.coerceAtMost(panelRightEdgeX), panelRightEdgeX.coerceAtLeast(panelLeft))
        }
        // Narrow / half-screen panel narrower than the menu: hug the panel's outer side so the
        // menu stays attached to the active panel instead of drifting into the opposite half.
        val distToRight = (viewportW - panel.right).coerceAtLeast(0f)
        val distToLeft = panel.left.coerceAtLeast(0f)
        return when {
            distToRight + 24f < distToLeft -> panelRightEdgeX
            distToLeft + 24f < distToRight -> panelLeft
            activeSide == TriggerSide.RIGHT -> panelRightEdgeX
            activeSide == TriggerSide.LEFT -> panelLeft
            else -> ((panel.left + panel.right) * 0.5f - sheetW * 0.5f).roundToInt().coerceIn(minX, maxX)
        }
    }
    return centeredOnAnchor
}

@Suppress("LongParameterList")
private fun selectAnchoredOffset(
    anchor: Rect,
    anchorCy: Float,
    viewportH: Int,
    safeMargin: Int,
    sheetW: Int,
    sheetH: Int,
    safeGap: Int,
    alignedX: Int,
    alignedY: Int,
    nearAnchorY: Int,
    minX: Int,
    maxX: Int,
    minY: Int,
    maxY: Int,
    spaceBelow: Float,
    spaceAbove: Float,
    spaceRight: Float,
    spaceLeft: Float,
    panel: Rect?
): Triple<Int, Int, ActionSheetPlacementEdge> {
    if (spaceBelow >= sheetH) {
        return Triple(
            alignedX,
            (anchor.bottom + safeGap).roundToInt().coerceIn(minY, maxY),
            ActionSheetPlacementEdge.BELOW
        )
    }
    if (spaceAbove >= sheetH) {
        val yAbove = (anchor.top - safeGap - sheetH).roundToInt().coerceIn(minY, maxY)
        val safeViewportH = (viewportH - safeMargin * 2).coerceAtLeast(1)
        val staysInsidePanelTop = panel == null || yAbove >= (panel.top - safeMargin).roundToInt()
        val nearBottomEdge = anchor.bottom >= viewportH * 0.82f
        val minComfortableAboveTop = minY + (safeViewportH * if (nearBottomEdge) 0.32f else 0.42f).roundToInt()
        if (staysInsidePanelTop && (yAbove >= minComfortableAboveTop || anchorCy < viewportH * 0.45f)) {
            return Triple(alignedX, yAbove, ActionSheetPlacementEdge.ABOVE)
        }
    }
    if (panel == null && (spaceRight >= sheetW || spaceLeft >= sheetW)) {
        val preferRight = spaceRight >= sheetW && (spaceRight >= spaceLeft || spaceLeft < sheetW)
        return if (preferRight) {
            Triple((anchor.right + safeGap).roundToInt().coerceIn(minX, maxX), alignedY, ActionSheetPlacementEdge.RIGHT_OF)
        } else {
            Triple((anchor.left - safeGap - sheetW).roundToInt().coerceIn(minX, maxX), alignedY, ActionSheetPlacementEdge.LEFT_OF)
        }
    }
    // Anchor directly at the long-pressed item's vertical band (clamped to safe bounds) so
    // half-screen bottom panels and tall menus remain squarely inside the panel under the thumb.
    return Triple(alignedX, nearAnchorY, ActionSheetPlacementEdge.NEAR_ANCHOR)
}

internal fun resolveActionSheetMaxHeightDp(availableHeight: androidx.compose.ui.unit.Dp): androidx.compose.ui.unit.Dp {
    val safeH = availableHeight.value.takeIf { it.isFinite() }?.coerceAtLeast(0f) ?: 360f
    val margin = if (safeH < 260f) 16f else 36f
    val minHeight = minOf(220f, safeH.coerceAtLeast(0f))
    return (safeH - margin).coerceIn(minHeight.coerceAtMost(safeH), safeH).dp
}

internal class ActionSheetClickGuard(
    private val minIntervalMs: Long = 240L,
    private val clockMs: () -> Long = { android.os.SystemClock.uptimeMillis() }
) {
    private var lastDispatchedAtMs: Long = Long.MIN_VALUE

    fun tryAcquire(): Boolean {
        val now = clockMs()
        if (lastDispatchedAtMs != Long.MIN_VALUE && (now - lastDispatchedAtMs) in 0L until minIntervalMs) {
            return false
        }
        lastDispatchedAtMs = now
        return true
    }
}

@Composable
internal fun AppContextActionSheetHost(
    visible: Boolean, model: AppContextSheetModel, onDismiss: () -> Unit, anchorBoundsInRoot: Rect? = null
) {
    val portal = LocalPanelOverlayPortal.current
    val portalKey = remember { Any() }
    val latestVisible by rememberUpdatedState(visible)
    val latestModel by rememberUpdatedState(model)
    val latestDismiss by rememberUpdatedState(onDismiss)
    val latestAnchor by rememberUpdatedState(anchorBoundsInRoot)
    val palette = LocalPanelPalette.current
    val latestPalette by rememberUpdatedState(palette)
    val activeSide = LocalPanelActiveSide.current
    val latestActiveSide by rememberUpdatedState(activeSide)
    val containerPresentation = LocalContainerPresentation.current
    val latestPanelBoundsProvider = rememberUpdatedState {
        containerPresentation?.settledPanelBoundsInRoot
            ?: containerPresentation?.panelBounds?.let {
                Rect(it.left.toFloat(), it.top.toFloat(), it.right.toFloat(), it.bottom.toFloat())
            }
    }
    PanelBackEffect(
        priority = OverlayBackRegistry.PRIORITY_PROPERTY_MODAL,
        ownerKeyPrefix = "panel.app_context_sheet",
        enabled = visible
    ) { latestDismiss(); true }
    if (portal != null) {
        DisposableEffect(portal, portalKey, visible) {
            if (visible) {
                portal.upsert(portalKey, animated = true, tier = PortalLayerTier.FLOATING_OVERLAY, bringToFront = true) {
                    val tokens = currentPanelOverlayTokens(latestPalette)
                    AppContextActionSheetOverlay(
                        latestModel, tokens.accent, tokens, latestAnchor,
                        latestPanelBoundsProvider.value(), latestActiveSide, latestVisible, latestDismiss
                    )
                }
            } else if (portal.contains(portalKey)) {
                portal.dismiss(portalKey)
            }
            onDispose { }
        }
        DisposableEffect(portal, portalKey) {
            onDispose { if (portal.contains(portalKey)) portal.remove(portalKey) }
        }
    } else if (visible) {
        WorkspaceFallbackDialogHost(
            onDismissRequest = latestDismiss,
            dismissOnClickOutside = true,
            dismissOnBackPress = true
        ) {
            val tokens = currentPanelOverlayTokens(latestPalette)
            AppContextActionSheetOverlay(
                latestModel, tokens.accent, tokens, latestAnchor,
                latestPanelBoundsProvider.value(), latestActiveSide, interactive = true, onDismiss = latestDismiss
            )
        }
    }
}

@Composable
private fun AppContextActionSheetOverlay(
    model: AppContextSheetModel, accent: Color, tokens: PanelOverlayTokens,
    anchorBoundsInRoot: Rect?, panelBoundsInRoot: Rect?, activeSide: TriggerSide,
    interactive: Boolean, onDismiss: () -> Unit
) {
    val density = LocalDensity.current
    val animMs = LocalPanelPalette.current.themeConfig.resolvedModalMenuMs()
    var hostBounds by remember { mutableStateOf(Rect.Zero) }
    val clickGuard = remember { ActionSheetClickGuard() }
    val motionAnchor = remember { ActionSheetMotionAnchor() }
    val bodyKey = (model.customBody != null) to model.title
    var previousBodyKey by remember { mutableStateOf(bodyKey) }
    val bodyAlpha = remember { Animatable(1f) }
    LaunchedEffect(bodyKey, animMs) {
        if (bodyKey == previousBodyKey) return@LaunchedEffect
        previousBodyKey = bodyKey
        if (animMs <= 0) {
            bodyAlpha.snapTo(1f)
        } else {
            bodyAlpha.snapTo(0.25f)
            bodyAlpha.animateTo(1f, MotionTokens.overlayEnterSpring(animMs))
        }
    }
    val guardedClick: (() -> Unit) -> () -> Unit = { action ->
        {
            if (interactive && clickGuard.tryAcquire()) action()
        }
    }
    val marginPx = with(density) { 10.dp.roundToPx() }
    val gapPx = with(density) { 8.dp.roundToPx() }
    val statusBarTopPx = WindowInsets.statusBars.getTop(density).toFloat()
    val anchorInSafeArea = translateAnchorToSafeArea(anchorBoundsInRoot, hostBounds, fallbackTopInsetPx = statusBarTopPx)
    val panelInSafeArea = translateAnchorToSafeArea(panelBoundsInRoot, hostBounds, fallbackTopInsetPx = statusBarTopPx)
    Box(
        modifier = Modifier
            .fillMaxSize()
            .blockClosingTouches(!interactive)
            .overlayScrim(Color.Black, 0.20f)
            .clickable(
                enabled = interactive,
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) { onDismiss() }
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
        ) {
            val safeMaxWidth = (maxWidth - 20.dp).coerceAtLeast(200.dp)
            val sheetMaxWidth = minOf(288.dp, safeMaxWidth)
            val sheetMinWidth = minOf(236.dp, sheetMaxWidth)
            val sheetMaxHeight = resolveActionSheetMaxHeightDp(maxHeight)
            Layout(
                modifier = Modifier
                    .fillMaxSize()
                    .onGloballyPositioned { if (it.isAttached) hostBounds = it.boundsInRoot() },
                content = {
                    ActionSheetSurfaceCard(
                        model = model,
                        accent = accent,
                        tokens = tokens,
                        animMs = animMs,
                        bodyAlpha = bodyAlpha.value,
                        minWidth = sheetMinWidth,
                        maxWidth = sheetMaxWidth,
                        maxHeight = sheetMaxHeight,
                        motionAnchor = motionAnchor,
                        interactive = interactive,
                        guardedClick = guardedClick,
                        onDismiss = onDismiss
                    )
                }
            ) { measurables, constraints ->
                val placeable = measurables.single().measure(constraints.copy(minWidth = 0, minHeight = 0))
                val placement = computeActionSheetPlacement(
                    anchorInSafeArea = anchorInSafeArea,
                    sheetSize = IntSize(placeable.width, placeable.height),
                    viewportSize = IntSize(constraints.maxWidth, constraints.maxHeight),
                    marginPx = marginPx,
                    gapPx = gapPx,
                    panelBoundsInSafeArea = panelInSafeArea,
                    activeSide = activeSide
                )
                motionAnchor.pivotX = placement.pivotX
                motionAnchor.pivotY = placement.pivotY
                layout(constraints.maxWidth, constraints.maxHeight) {
                    placeable.place(placement.offset)
                }
            }
        }
    }
}

@Composable
private fun ActionSheetSurfaceCard(
    model: AppContextSheetModel,
    accent: Color,
    tokens: PanelOverlayTokens,
    animMs: Int,
    bodyAlpha: Float,
    minWidth: androidx.compose.ui.unit.Dp,
    maxWidth: androidx.compose.ui.unit.Dp,
    maxHeight: androidx.compose.ui.unit.Dp,
    motionAnchor: ActionSheetMotionAnchor,
    interactive: Boolean,
    guardedClick: (() -> Unit) -> () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val progressProvider = LocalOverlayMotionProgress.current
    Surface(
        modifier = modifier
            .widthIn(min = minWidth, max = maxWidth)
            .heightIn(max = maxHeight)
            .graphicsLayer {
                val p = progressProvider?.invoke()?.coerceIn(0f, 1f) ?: 1f
                val scale = 0.90f + 0.10f * p
                val py = motionAnchor.pivotY
                val yDir = when {
                    py < 0.36f -> -1f
                    py >= 0.68f -> 1f
                    else -> 0f
                }
                alpha = p
                translationY = yDir * (1f - p) * 14.dp.toPx()
                scaleX = scale
                scaleY = scale
                transformOrigin = TransformOrigin(motionAnchor.pivotX, py)
            }
            .animateContentSize(animationSpec = MotionTokens.sizeSpring(animMs))
            .clip(RoundedCornerShape(PanelOverlayRadii.Sheet))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
        shape = RoundedCornerShape(PanelOverlayRadii.Sheet),
        color = tokens.sheetBg, border = null, shadowElevation = 12.dp
    ) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            ActionSheetHeader(model.title, model.subtitle, tokens, model.onBack, interactive, onDismiss)
            Box(Modifier.weight(1f, fill = false).graphicsLayer { alpha = bodyAlpha }) {
                val customBody = model.customBody
                if (customBody != null) {
                    Column(
                        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        content = customBody
                    )
                } else {
                    ActionSheetDefaultBody(model, accent, tokens, interactive, guardedClick)
                }
            }
        }
    }
}

@NonRestartableComposable
@Composable
private fun ActionSheetDefaultBody(
    model: AppContextSheetModel,
    accent: Color,
    tokens: PanelOverlayTokens,
    interactive: Boolean,
    guardedClick: (() -> Unit) -> () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        model.statusNote?.takeIf { it.isNotBlank() }?.let { note ->
            Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(PanelOverlayRadii.Pill)).background(tokens.surfaceWell)) {
                Text(
                    note, color = tokens.textSecondary, fontSize = 10.5.sp, maxLines = 2,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 5.dp)
                )
            }
        }
        model.primaryTiles.chunked(4).forEach { rowTiles ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                rowTiles.forEach { tile -> ActionSheetPrimaryTile(tile, accent, tokens, interactive, guardedClick, Modifier.weight(1f)) }
            }
        }
        Column(
            Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            model.segmentedGroups.forEach { group ->
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        group.title,
                        color = tokens.textSecondary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(start = 4.dp)
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(PanelOverlayRadii.Well))
                            .background(tokens.surfaceWell)
                            .padding(3.dp),
                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        group.options.forEach { ActionSheetSegmentChip(it, tokens, interactive, guardedClick, Modifier.weight(1f)) }
                    }
                }
            }
            model.secondaryActions.chunked(2).forEach { pair ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    pair.forEach { act -> ActionSheetPillRow(act, tokens, interactive, guardedClick, Modifier.weight(1f)) }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
            if (model.destructiveActions.isNotEmpty()) {
                GmoHairlineDivider()
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    model.destructiveActions.forEach { act -> ActionSheetPillRow(act, tokens, interactive, guardedClick, Modifier.weight(1f)) }
                }
            }
        }
    }
}

@NonRestartableComposable
@Composable
private fun ActionSheetHeader(
    title: String,
    subtitle: String,
    tokens: PanelOverlayTokens,
    onBack: (() -> Unit)?,
    interactive: Boolean,
    onDismiss: () -> Unit
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (onBack != null) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .clickable(enabled = interactive, role = Role.Button, onClick = onBack)
                    .semantics(mergeDescendants = true) {
                        contentDescription = "返回"
                        role = Role.Button
                    },
                contentAlignment = Alignment.Center
            ) {
                Box(Modifier.size(30.dp).clip(CircleShape).background(tokens.surfaceCard), contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.ArrowBack, null, tint = tokens.textPrimary, modifier = Modifier.size(15.dp))
                }
            }
        }
        Column(Modifier.weight(1f)) {
            Text(title, color = tokens.textPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle.isNotBlank()) {
                Text(subtitle, color = tokens.textSecondary, fontSize = 10.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .clickable(enabled = interactive, role = Role.Button, onClick = onDismiss)
                .semantics(mergeDescendants = true) {
                    contentDescription = "关闭菜单"
                    role = Role.Button
                },
            contentAlignment = Alignment.Center
        ) {
            Box(Modifier.size(30.dp).clip(CircleShape).background(tokens.surfaceCard), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Close, null, tint = tokens.textSecondary, modifier = Modifier.size(15.dp))
            }
        }
    }
}

@NonRestartableComposable
@Composable
private fun ActionSheetPrimaryTile(
    action: AppContextSheetAction,
    accent: Color,
    tokens: PanelOverlayTokens,
    interactive: Boolean,
    guardedClick: (() -> Unit) -> () -> Unit,
    modifier: Modifier = Modifier
) {
    val tint = if (action.enabled) accent else tokens.textMuted
    val fg = if (action.enabled) tokens.textPrimary else tokens.textMuted
    val shape = RoundedCornerShape(PanelOverlayRadii.Control)
    Column(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(shape)
            .background(tokens.surfaceCard)
            .clickable(enabled = interactive && action.enabled, onClick = guardedClick(action.onClick))
            .padding(horizontal = 4.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Icon(action.icon, contentDescription = action.label, tint = tint, modifier = Modifier.size(16.dp))
        Text(action.label, color = fg, fontSize = 10.5.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@NonRestartableComposable
@Composable
private fun ActionSheetSegmentChip(
    option: AppContextSheetSegment,
    tokens: PanelOverlayTokens,
    interactive: Boolean,
    guardedClick: (() -> Unit) -> () -> Unit,
    modifier: Modifier = Modifier
) {
    val selected = option.selected
    val bg = if (selected) tokens.segActive else Color.Transparent
    val fg = when {
        !option.enabled -> tokens.textMuted
        selected -> tokens.textPrimary
        else -> tokens.textSecondary
    }
    val shape = RoundedCornerShape(PanelOverlayRadii.Pill)
    val shadowMod = if (selected && !tokens.isDark) {
        Modifier.shadow(elevation = 1.dp, shape = shape, clip = false)
    } else {
        Modifier
    }
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .heightIn(min = 36.dp)
            .then(shadowMod)
            .clip(shape)
            .background(bg)
            .clickable(enabled = interactive && option.enabled, onClick = guardedClick(option.onClick))
            .padding(horizontal = 3.dp, vertical = 6.dp)
    ) {
        Text(
            option.label,
            color = fg,
            fontSize = 10.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1
        )
    }
}

@NonRestartableComposable
@Composable
private fun ActionSheetPillRow(
    action: AppContextSheetAction,
    tokens: PanelOverlayTokens,
    interactive: Boolean,
    guardedClick: (() -> Unit) -> () -> Unit,
    modifier: Modifier = Modifier
) {
    val tint = when {
        !action.enabled -> tokens.textMuted
        action.destructive -> tokens.destructive
        else -> tokens.textPrimary
    }
    val bg = when {
        action.destructive && action.enabled -> tokens.destructiveSoft
        else -> tokens.surfaceCard
    }
    val shape = RoundedCornerShape(PanelOverlayRadii.Well)
    Row(
        modifier = modifier
            .heightIn(min = 36.dp)
            .clip(shape)
            .background(bg)
            .clickable(enabled = interactive && action.enabled, onClick = guardedClick(action.onClick))
            .padding(horizontal = 9.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(action.icon, null, tint = tint, modifier = Modifier.size(14.dp))
        Text(
            action.label,
            color = tint,
            fontSize = 11.5.sp,
            fontWeight = if (action.destructive) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

internal fun buildCardOptionsSheetModel(
    item: ComponentItem, pageIndex: Int, pageLayoutType: PageLayoutType?,
    inFolderEdit: Boolean, layoutLocked: Boolean, layoutActions: CardLayoutActions?,
    canAddChild: Boolean, canAddAbove: Boolean, onDismiss: () -> Unit,
    onAddChild: () -> Unit, onAddAbove: () -> Unit, onOpenProperties: () -> Unit,
    onRequestDestructive: (CardDestructiveAction) -> Unit,
    isEditMode: Boolean = false, onEnterEdit: (() -> Unit)? = null,
    onTransfer: ((move: Boolean) -> Unit)? = null,
    onMoveLinearOrder: ((up: Boolean) -> Boolean)? = null,
    onRename: (() -> Unit)? = null,
    dismissOnInlineSubView: Boolean = false,
    sourcePageId: String? = null,
    onMutationFailed: (() -> Unit)? = null
): AppContextSheetModel {
    val primaryTiles = buildCardPrimaryTiles(
        item, pageIndex, sourcePageId, isEditMode, layoutLocked, layoutActions, canAddChild,
        onDismiss, onEnterEdit, onAddChild, onOpenProperties, onMutationFailed
    )
    val segmentedGroups = listOfNotNull(
        buildContainerColSegmentGroup(item, pageIndex, sourcePageId, layoutLocked, layoutActions, onDismiss, onMutationFailed)
    )
    val secondary = buildCardSecondaryActions(
        item, pageIndex, sourcePageId, pageLayoutType, inFolderEdit, isEditMode, layoutLocked, layoutActions,
        canAddAbove, onDismiss, onAddAbove, onTransfer, onMoveLinearOrder, onRename, dismissOnInlineSubView, onMutationFailed
    )
    return AppContextSheetModel(
        title = item.title.ifBlank { item.type.label }, subtitle = item.type.label,
        primaryTiles = primaryTiles, secondaryActions = secondary,
        destructiveActions = buildCardDestructiveActions(item, layoutLocked, onDismiss, onRequestDestructive, dismissOnInlineSubView),
        segmentedGroups = segmentedGroups,
        statusNote = if (layoutLocked) "布局已锁定，编辑与排版修改已禁用" else null
    )
}

private fun commitCardSheetMutation(
    layoutActions: CardLayoutActions?,
    sourcePageId: String?,
    pageIndex: Int,
    componentId: String,
    onDismiss: () -> Unit,
    onMutationFailed: (() -> Unit)?,
    transform: (ComponentItem) -> ComponentItem
) {
    val ok = layoutActions?.updateComponentByPageId(sourcePageId, pageIndex, componentId, transform) == true
    if (ok) onDismiss() else onMutationFailed?.invoke()
}

private fun buildCardPrimaryTiles(
    item: ComponentItem, pageIndex: Int, sourcePageId: String?, isEditMode: Boolean, layoutLocked: Boolean,
    layoutActions: CardLayoutActions?, canAddChild: Boolean, onDismiss: () -> Unit,
    onEnterEdit: (() -> Unit)?, onAddChild: () -> Unit, onOpenProperties: () -> Unit,
    onMutationFailed: (() -> Unit)?
): List<AppContextSheetAction> = buildList {
    if (!isEditMode && onEnterEdit != null) {
        add(AppContextSheetAction("编辑布局", Icons.Rounded.Edit, !layoutLocked) { onDismiss(); onEnterEdit() })
    }
    add(AppContextSheetAction("属性", Icons.Rounded.Tune) { onDismiss(); onOpenProperties() })
    if (item.type.isContainerType() && canAddChild) {
        add(AppContextSheetAction("加子卡", Icons.Rounded.Add, layoutActions != null && !layoutLocked) { onDismiss(); onAddChild() })
    }
    if (item.type in POPOUT_CAPABLE_CARD_TYPES) {
        val nextMode = if (isSingleIconLauncherItem(item)) LauncherCardPresentationMode.INLINE_CARD
        else LauncherCardPresentationMode.POPUP_ICON
        val shortLabel = if (nextMode == LauncherCardPresentationMode.POPUP_ICON) "切图标" else "切平铺"
        add(AppContextSheetAction(shortLabel, Icons.Rounded.OpenInNew, layoutActions != null && !layoutLocked) {
            commitCardSheetMutation(layoutActions, sourcePageId, pageIndex, item.id, onDismiss, onMutationFailed) {
                withCardPresentationMode(it, nextMode)
            }
        })
    }
}

private fun buildContainerColSegmentGroup(
    item: ComponentItem, pageIndex: Int, sourcePageId: String?, layoutLocked: Boolean,
    layoutActions: CardLayoutActions?, onDismiss: () -> Unit, onMutationFailed: (() -> Unit)?
): AppContextSheetSegmentGroup? {
    if (!item.type.isContainerType()) return null
    val canMutate = layoutActions != null && !layoutLocked
    val options = listOf(2, 3, 4, 5, 6).map { cols ->
        val selected = item.containerLayout == ContainerLayoutType.GRID && item.containerColumns.coerceIn(1, 8) == cols
        AppContextSheetSegment("${cols}列", selected, enabled = canMutate) {
            commitCardSheetMutation(layoutActions, sourcePageId, pageIndex, item.id, onDismiss, onMutationFailed) {
                it.copy(containerLayout = ContainerLayoutType.GRID, containerColumns = cols)
            }
        }
    }
    return AppContextSheetSegmentGroup("内部列数", options)
}

private fun buildContainerSecondaryActions(
    item: ComponentItem, pageIndex: Int, sourcePageId: String?,
    canMutate: Boolean, layoutActions: CardLayoutActions?, onDismiss: () -> Unit, onMutationFailed: (() -> Unit)?
): List<AppContextSheetAction> = buildList {
    if (item.type == ComponentType.CONTAINER_BOX) {
        val nextCompact = !item.containerCompact
        val label = if (item.containerCompact) "切换为平铺展开" else "切换为紧凑气泡"
        add(AppContextSheetAction(label, Icons.Rounded.Dashboard, enabled = canMutate) {
            commitCardSheetMutation(layoutActions, sourcePageId, pageIndex, item.id, onDismiss, onMutationFailed) {
                it.copy(containerCompact = nextCompact)
            }
        })
    }
    if (item.type.isContainerType()) {
        val isGrid = item.containerLayout == ContainerLayoutType.GRID
        val nextLayout = if (isGrid) ContainerLayoutType.FREE else ContainerLayoutType.GRID
        val label = if (isGrid) "内部：自由布局" else "内部：网格布局"
        add(AppContextSheetAction(label, Icons.Rounded.SwapHoriz, enabled = canMutate) {
            commitCardSheetMutation(layoutActions, sourcePageId, pageIndex, item.id, onDismiss, onMutationFailed) {
                it.copy(containerLayout = nextLayout)
            }
        })
    }
}

private fun buildCardSecondaryActions(
    item: ComponentItem, pageIndex: Int, sourcePageId: String?, pageLayoutType: PageLayoutType?, inFolderEdit: Boolean,
    isEditMode: Boolean, layoutLocked: Boolean, layoutActions: CardLayoutActions?, canAddAbove: Boolean,
    onDismiss: () -> Unit, onAddAbove: () -> Unit,
    onTransfer: ((move: Boolean) -> Unit)?, onMoveLinearOrder: ((up: Boolean) -> Boolean)?,
    onRename: (() -> Unit)?, dismissOnInlineSubView: Boolean, onMutationFailed: (() -> Unit)?
): List<AppContextSheetAction> {
    val actions = mutableListOf<AppContextSheetAction>()
    val canMutate = layoutActions != null && !layoutLocked
    fun wrapSubView(run: () -> Unit): () -> Unit = {
        if (dismissOnInlineSubView) onDismiss()
        run()
    }
    onRename?.let { actions += AppContextSheetAction("重命名", Icons.Rounded.EditNote, !layoutLocked, onClick = wrapSubView(it)) }
    actions += buildContainerSecondaryActions(item, pageIndex, sourcePageId, canMutate, layoutActions, onDismiss, onMutationFailed)
    if (inFolderEdit) return actions
    onMoveLinearOrder?.takeIf { !isEditMode && pageLayoutType == PageLayoutType.LINEAR }?.let { moveLinear ->
        actions += AppContextSheetAction("上移", Icons.Rounded.KeyboardArrowUp, !layoutLocked) {
            if (moveLinear(true)) onDismiss() else onMutationFailed?.invoke()
        }
        actions += AppContextSheetAction("下移", Icons.Rounded.KeyboardArrowDown, !layoutLocked) {
            if (moveLinear(false)) onDismiss() else onMutationFailed?.invoke()
        }
    }
    onTransfer?.let { transfer ->
        actions += AppContextSheetAction("复制到", Icons.Rounded.ContentCopy, !layoutLocked, onClick = wrapSubView { transfer(false) })
        actions += AppContextSheetAction("移动到", Icons.Rounded.SwapHoriz, !layoutLocked, onClick = wrapSubView { transfer(true) })
    }
    if (canAddAbove && pageLayoutType != PageLayoutType.FREE) {
        actions += AppContextSheetAction("上方添加", Icons.Rounded.Add, !layoutLocked) { onDismiss(); onAddAbove() }
    }
    return actions
}

private fun buildCardDestructiveActions(
    item: ComponentItem, layoutLocked: Boolean, onDismiss: () -> Unit, onRequestDestructive: (CardDestructiveAction) -> Unit,
    dismissOnInlineSubView: Boolean
): List<AppContextSheetAction> = buildList {
    if (item.type.isContainerType()) {
        add(AppContextSheetAction("清空子项", Icons.Rounded.DeleteOutline, enabled = !layoutLocked, destructive = true) {
            if (dismissOnInlineSubView) onDismiss()
            onRequestDestructive(CardDestructiveAction.CLEAR_CHILDREN)
        })
    }
    add(AppContextSheetAction("删除卡片", Icons.Rounded.Delete, enabled = !layoutLocked, destructive = true) {
        if (dismissOnInlineSubView) onDismiss()
        onRequestDestructive(CardDestructiveAction.DELETE)
    })
}
