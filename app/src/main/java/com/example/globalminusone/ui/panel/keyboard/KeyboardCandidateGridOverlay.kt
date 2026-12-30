package com.example.globalminusone.ui.panel.keyboard

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.TriggerSide
import com.example.globalminusone.data.policy.CandidateGridDirection
import com.example.globalminusone.data.policy.FloatingPodHorizontalAnchor
import com.example.globalminusone.data.policy.KeyboardCandidateOrderMode
import com.example.globalminusone.data.policy.KeyboardCardLayout
import com.example.globalminusone.data.policy.buildCandidateItemKey
import com.example.globalminusone.data.policy.computeCandidateGridColumns
import com.example.globalminusone.data.policy.computeDetachedCandidatePlacement
import com.example.globalminusone.data.policy.computeFloatingPodPlacement
import com.example.globalminusone.data.policy.findDirectQueryHighlightRange
import com.example.globalminusone.data.policy.resolveCandidateGridDirection
import com.example.globalminusone.data.policy.resolveSideFlushPodCorners
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.panel.gesture.ListScrollResetTracker
import com.example.globalminusone.ui.panel.gesture.PanelGestureAxis
import com.example.globalminusone.ui.panel.gesture.buildUniqueLazyKeys
import com.example.globalminusone.ui.panel.gesture.ownPanelScrollGestures
import com.example.globalminusone.ui.panel.gesture.rememberPanelFlingBehavior

internal data class CandidateGridResetKey(
    val normalizedQuery: String,
    val layout: KeyboardCardLayout,
    val showAllCandidates: Boolean,
    val orderMode: KeyboardCandidateOrderMode,
    val reverseVertical: Boolean,
    val rtlHorizontal: Boolean
)

internal fun candidateGridResetKey(
    query: String,
    layout: KeyboardCardLayout,
    showAllCandidates: Boolean,
    orderMode: KeyboardCandidateOrderMode,
    direction: CandidateGridDirection
): CandidateGridResetKey = CandidateGridResetKey(
    normalizedQuery = query.trim(),
    layout = layout,
    showAllCandidates = showAllCandidates,
    orderMode = orderMode,
    reverseVertical = direction.reverseVertical,
    rtlHorizontal = direction.rtlHorizontal
)

internal fun sanitizeCandidatePanelDimensionDp(value: Float): Float =
    value.takeIf { it.isFinite() }?.coerceAtLeast(0f) ?: 0f

/**
 * Spacious floating multi-row candidate grid rendered outside the keyboard pod
 * so search results use the full overlay width instead of a cramped 1-row strip.
 */
@Composable
internal fun KeyboardCandidateGridPanel(
    context: Context,
    overlay: KeyboardCandidateOverlayState,
    panelWidthDp: Float,
    maxHeightDp: Float,
    showCloseButton: Boolean,
    modifier: Modifier = Modifier,
    placedAbove: Boolean = true
) {
    val safePanelWidthDp = sanitizeCandidatePanelDimensionDp(panelWidthDp)
    val safeMaxHeightDp = sanitizeCandidatePanelDimensionDp(maxHeightDp)
    val columns = computeCandidateGridColumns(safePanelWidthDp, overlay.showAppLabels)
    val direction = resolveCandidateGridDirection(overlay.candidateOrderMode, placedAbove, overlay.activeSide)
    val flushCorners = resolveSideFlushPodCorners(overlay.activeSide, overlay.cornerRadiusDp)
    val flushShape = RoundedCornerShape(
        topStart = flushCorners.leftDp.dp, bottomStart = flushCorners.leftDp.dp,
        topEnd = flushCorners.rightDp.dp, bottomEnd = flushCorners.rightDp.dp
    )
    Surface(
        shape = flushShape,
        color = overlay.surfaceColor,
        border = BorderStroke(1.dp, overlay.accentColor.copy(alpha = 0.42f)),
        shadowElevation = 12.dp,
        modifier = modifier
            .width(safePanelWidthDp.dp)
            .heightIn(max = safeMaxHeightDp.dp)
            // Hit-test barrier blocks scrim taps behind blank card space without stealing pointer UP.
            .pointerInput(Unit) {
                awaitPointerEventScope { while (true) { awaitPointerEvent(PointerEventPass.Final) } }
            }
    ) {
        CandidateGridBodyColumn(context, overlay, columns, direction, showCloseButton)
    }
}

@Composable
private fun rememberTrackedCandidateGridState(
    overlay: KeyboardCandidateOverlayState,
    direction: CandidateGridDirection
): Pair<LazyGridState, String> {
    val gridState = rememberLazyGridState()
    val resetKey = candidateGridResetKey(
        query = overlay.query,
        layout = overlay.activeLayout,
        showAllCandidates = overlay.showAllCandidates,
        orderMode = overlay.candidateOrderMode,
        direction = direction
    )
    val resetTracker = remember { ListScrollResetTracker(resetKey) }
    LaunchedEffect(resetKey) {
        if (resetTracker.shouldReset(resetKey)) {
            gridState.scrollToItem(0)
        }
    }
    return gridState to resetKey.normalizedQuery
}

@Composable
private fun CandidateGridBodyColumn(
    context: Context,
    overlay: KeyboardCandidateOverlayState,
    columns: Int,
    direction: CandidateGridDirection,
    showCloseButton: Boolean
) {
    // Hoist gridState & reset tracker above the empty branch so transient empty states preserve scroll.
    val (gridState, normalizedQuery) = rememberTrackedCandidateGridState(overlay, direction)
    val startPad = if (overlay.activeSide == TriggerSide.LEFT) 6.dp else 8.dp
    val endPad = if (overlay.activeSide == TriggerSide.RIGHT) 6.dp else 8.dp
    Column(
        modifier = Modifier.fillMaxWidth().padding(start = startPad, end = endPad, top = 8.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (direction.headerOnTop) CandidateGridHeaderRow(overlay = overlay, showCloseButton = showCloseButton)
        if (direction.headerOnTop && overlay.extraResults.isNotEmpty()) UnifiedSearchResultsStrip(overlay = overlay)
        if (overlay.candidates.isEmpty() && overlay.extraResults.isEmpty()) {
            CandidateGridEmptyBanner(overlay = overlay)
        } else if (overlay.candidates.isNotEmpty()) {
            CandidateGridLazyContent(
                context = context,
                overlay = overlay,
                normalizedQuery = normalizedQuery,
                gridState = gridState,
                columns = columns,
                direction = direction,
                modifier = Modifier.fillMaxWidth().weight(1f, fill = false)
            )
        }
        if (!direction.headerOnTop && overlay.extraResults.isNotEmpty()) UnifiedSearchResultsStrip(overlay = overlay)
        if (!direction.headerOnTop) CandidateGridHeaderRow(overlay = overlay, showCloseButton = showCloseButton)
    }
}

@Composable
private fun CandidateGridLazyContent(
    context: Context,
    overlay: KeyboardCandidateOverlayState,
    normalizedQuery: String,
    gridState: LazyGridState,
    columns: Int,
    direction: CandidateGridDirection,
    modifier: Modifier = Modifier
) {
    val itemKeys = remember(
        overlay.candidates,
        normalizedQuery,
        overlay.activeLayout,
        overlay.showAllCandidates,
        overlay.candidateOrderMode
    ) {
        buildUniqueLazyKeys(overlay.candidates) { entry ->
            buildCandidateItemKey(
                query = normalizedQuery,
                layout = overlay.activeLayout,
                showAllCandidates = overlay.showAllCandidates,
                packageName = entry.packageName,
                orderMode = overlay.candidateOrderMode
            )
        }
    }
    val gridLayoutDir = if (direction.rtlHorizontal) LayoutDirection.Rtl else LayoutDirection.Ltr
    CompositionLocalProvider(LocalLayoutDirection provides gridLayoutDir) {
        LazyVerticalGrid(
            state = gridState,
            columns = GridCells.Fixed(columns),
            reverseLayout = direction.reverseVertical,
            modifier = modifier
                .ownPanelScrollGestures(enabled = true, axis = PanelGestureAxis.Vertical),
            flingBehavior = rememberPanelFlingBehavior(),
            contentPadding = PaddingValues(2.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            itemsIndexed(
                items = overlay.candidates,
                key = { index, _ -> itemKeys[index] }
            ) { index, candidate ->
                KeyboardCandidateGridTile(
                    context = context,
                    candidate = candidate,
                    overlay = overlay,
                    normalizedQuery = normalizedQuery,
                    highlighted = normalizedQuery.isNotEmpty() && index == 0,
                    onClick = { overlay.onLaunchApp(candidate) }
                )
            }
        }
    }
}

@Composable
private fun CandidateMatchCountText(overlay: KeyboardCandidateOverlayState) {
    val matchedTotal = overlay.candidates.size + overlay.extraResults.size
    val label = if (overlay.query.trim().isNotEmpty()) {
        "$matchedTotal 个匹配"
    } else if (overlay.showAllCandidates || overlay.candidates.size >= overlay.totalMatchCount) {
        "共 ${overlay.candidates.size} 个"
    } else {
        "${overlay.candidates.size}/${overlay.totalMatchCount}"
    }
    Text(
        text = label,
        color = overlay.accentColor,
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1
    )
}

@Composable
private fun CandidateGridHeaderRow(
    overlay: KeyboardCandidateOverlayState,
    showCloseButton: Boolean
) {
    val normalizedQuery = overlay.query.trim()
    val hasQuery = normalizedQuery.isNotEmpty()
    val headerLabel = if (hasQuery) normalizedQuery.uppercase() else if (overlay.showAllCandidates) "全部应用" else "高频 / 最近"
    val headerColor = if (hasQuery) Color(overlay.kbdColors.keyText) else Color(overlay.kbdColors.subText)
    val controlsOnLeft = overlay.ergonomics.headerControlsOnLeft
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(28.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(Color(overlay.kbdColors.queryBarBg))
            .border(0.6.dp, Color(overlay.kbdColors.queryBarBorder), RoundedCornerShape(8.dp))
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (controlsOnLeft) {
            CandidateHeaderActionControls(overlay = overlay, hasQuery = hasQuery, showCloseButton = showCloseButton)
            CandidateMatchCountText(overlay = overlay)
        }
        Text(
            text = headerLabel,
            color = headerColor,
            fontSize = 12.sp,
            fontWeight = if (hasQuery) FontWeight.Bold else FontWeight.Medium,
            fontFamily = if (hasQuery) FontFamily.Monospace else FontFamily.Default,
            textAlign = if (controlsOnLeft) TextAlign.End else TextAlign.Start,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        if (!controlsOnLeft) {
            CandidateMatchCountText(overlay = overlay)
            CandidateHeaderActionControls(overlay = overlay, hasQuery = hasQuery, showCloseButton = showCloseButton)
        }
    }
}

@Composable
private fun CandidateHeaderActionControls(
    overlay: KeyboardCandidateOverlayState,
    hasQuery: Boolean,
    showCloseButton: Boolean
) {
    val canToggleAll = !hasQuery && (overlay.totalMatchCount > overlay.candidates.size || overlay.showAllCandidates)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        if (canToggleAll) ShowAllCandidatesChip(overlay)
        CandidateOrderToggleChip(overlay)
        if (hasQuery) {
            HeaderPillChip("清空", Color(overlay.kbdColors.actionKeyBg), Color(overlay.kbdColors.actionKeyBorder),
                Color(overlay.kbdColors.keyText), overlay.onClearQuery)
        }
        if (showCloseButton) CandidateHeaderCloseButton(overlay, hasQuery)
    }
}

@Composable
private fun CandidateOrderToggleChip(overlay: KeyboardCandidateOverlayState) {
    val thumbOrder = overlay.candidateOrderMode == KeyboardCandidateOrderMode.THUMB_FIRST
    val bg = if (thumbOrder) overlay.accentColor.copy(alpha = 0.16f) else Color(overlay.kbdColors.actionKeyBg)
    val border = if (thumbOrder) overlay.accentColor.copy(alpha = 0.42f) else Color(overlay.kbdColors.actionKeyBorder)
    val fg = if (thumbOrder) overlay.accentColor else Color(overlay.kbdColors.keyText)
    HeaderPillChip(if (thumbOrder) "贴键盘" else "从上排", bg, border, fg, overlay.onToggleCandidateOrderMode)
}

@Composable
private fun CandidateHeaderCloseButton(overlay: KeyboardCandidateOverlayState, hasQuery: Boolean) {
    Box(
        modifier = Modifier
            .size(22.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(Color(overlay.kbdColors.actionKeyBg))
            .clickable { if (hasQuery) overlay.onClearQuery() else overlay.onDismissOverlay() },
        contentAlignment = Alignment.Center
    ) {
        Icon(Icons.Close, "收起候选", tint = Color(overlay.kbdColors.subText), modifier = Modifier.size(13.dp))
    }
}

@Composable
private fun ShowAllCandidatesChip(overlay: KeyboardCandidateOverlayState) {
    val active = overlay.showAllCandidates
    val bg = if (active) overlay.accentColor.copy(alpha = 0.22f) else Color(overlay.kbdColors.actionKeyBg)
    val border = if (active) overlay.accentColor.copy(alpha = 0.55f) else Color(overlay.kbdColors.actionKeyBorder)
    val textColor = if (active) overlay.accentColor else Color(overlay.kbdColors.keyText)
    HeaderPillChip(
        text = if (active) "常用" else "全部",
        bg = bg,
        border = border,
        textColor = textColor,
        onClick = overlay.onToggleShowAll
    )
}

@Composable
private fun HeaderPillChip(text: String, bg: Color, border: Color, textColor: Color, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(bg)
            .border(0.6.dp, border, RoundedCornerShape(6.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text, color = textColor, fontSize = 10.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun CandidateGridEmptyBanner(overlay: KeyboardCandidateOverlayState) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(56.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(Color(overlay.kbdColors.emptyStripBg))
            .border(0.6.dp, Color(overlay.kbdColors.chipBorder), RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = if (overlay.isLoadingApps) "正在加载应用..." else "无匹配应用，可退格或清空调整",
            color = Color(overlay.kbdColors.subText),
            fontSize = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun KeyboardCandidateGridTile(
    context: Context,
    candidate: KeyboardCandidateEntry,
    overlay: KeyboardCandidateOverlayState,
    normalizedQuery: String,
    highlighted: Boolean,
    onClick: () -> Unit
) {
    val displayBitmap = rememberCandidateAppBitmap(context, candidate)
    val tileBg = if (highlighted) overlay.accentColor.copy(alpha = 0.22f) else Color(overlay.kbdColors.chipBg)
    val tileBorder = if (highlighted) overlay.accentColor else Color(overlay.kbdColors.chipBorder)
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(11.dp))
                .background(tileBg)
                .border(if (highlighted) 1.3.dp else 0.6.dp, tileBorder, RoundedCornerShape(11.dp))
                .clickable(onClick = onClick)
                .padding(horizontal = 4.dp, vertical = 5.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            CandidateAppIconBox(
                bitmap = displayBitmap,
                label = candidate.label,
                accentColor = overlay.accentColor,
                sizeDp = 36.dp,
                cornerDp = 9.dp,
                letterSp = 13.sp
            )
            if (overlay.showAppLabels) {
                CandidateLabelText(
                    label = candidate.label,
                    query = normalizedQuery,
                    highlighted = highlighted,
                    textColor = Color(overlay.kbdColors.keyText),
                    accentColor = overlay.accentColor
                )
            }
        }
    }
}

@Composable
private fun CandidateLabelText(
    label: String,
    query: String,
    highlighted: Boolean,
    textColor: Color,
    accentColor: Color
) {
    val range = findDirectQueryHighlightRange(label, query)
    val styled: AnnotatedString = if (range != null) {
        buildAnnotatedString {
            append(label.substring(0, range.first))
            withStyle(SpanStyle(color = accentColor, fontWeight = FontWeight.Bold)) {
                append(label.substring(range.first, range.last + 1))
            }
            append(label.substring(range.last + 1))
        }
    } else {
        AnnotatedString(label)
    }
    Text(
        text = styled,
        color = textColor,
        fontSize = 10.5.sp,
        lineHeight = 12.sp,
        fontWeight = if (highlighted) FontWeight.SemiBold else FontWeight.Medium,
        textAlign = TextAlign.Center,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
internal fun PlacedKeyboardWithCandidatesLayout(
    hostW: Int,
    hostH: Int,
    anchor: IntRect,
    activeSide: TriggerSide,
    maxCandWidthPx: Int,
    safeTopPx: Int,
    safeBottomPx: Int,
    gapPx: Int,
    maxCandHeightPx: Int,
    minPrefCandHeightPx: Int,
    content: @Composable () -> Unit
) {
    Layout(modifier = Modifier.fillMaxSize(), content = content) { measurables, constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val kbdPlaceable = measurables[0].measure(loose)
        val kbdPos = computeFloatingPodPlacement(
            hostW, hostH, kbdPlaceable.width, kbdPlaceable.height,
            anchor.left, anchor.top, anchor.right, anchor.bottom,
            activeSide, FloatingPodHorizontalAnchor.DOCK_ACTIVE_SIDE, 0, safeTopPx, safeBottomPx, gapPx, false
        )
        val kbdBottom = kbdPos.y + kbdPlaceable.height
        val preCand = computeDetachedCandidatePlacement(
            hostW, hostH, kbdPos.y, kbdBottom, safeTopPx, safeBottomPx,
            0, gapPx, maxCandHeightPx, minPrefCandHeightPx, -1, activeSide, maxCandWidthPx
        )
        val candPlaceable = measurables[1].measure(
            loose.copy(maxWidth = preCand.widthPx, maxHeight = preCand.maxHeightPx.coerceAtLeast(0))
        )
        val candPos = computeDetachedCandidatePlacement(
            hostW, hostH, kbdPos.y, kbdBottom, safeTopPx, safeBottomPx, 0, gapPx,
            maxCandHeightPx, minPrefCandHeightPx, candPlaceable.height, activeSide, maxCandWidthPx, candPlaceable.width
        )
        layout(constraints.maxWidth, constraints.maxHeight) {
            candPlaceable.placeRelative(candPos.x, candPos.y)
            kbdPlaceable.placeRelative(kbdPos.x, kbdPos.y)
        }
    }
}

@Composable
internal fun PlacedDetachedCandidateLayout(
    hostW: Int,
    hostH: Int,
    anchorTopPx: Int,
    anchorBottomPx: Int,
    activeSide: TriggerSide,
    maxPanelWidthPx: Int,
    safeTopPx: Int,
    safeBottomPx: Int,
    gapPx: Int,
    maxPanelHeightPx: Int,
    minPreferredHeightPx: Int,
    content: @Composable () -> Unit
) {
    Layout(modifier = Modifier.fillMaxSize(), content = content) { measurables, constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val pre = computeDetachedCandidatePlacement(
            hostW, hostH, anchorTopPx, anchorBottomPx, safeTopPx, safeBottomPx,
            0, gapPx, maxPanelHeightPx, minPreferredHeightPx, -1, activeSide, maxPanelWidthPx
        )
        val candPlaceable = measurables.single().measure(
            loose.copy(maxWidth = pre.widthPx, maxHeight = pre.maxHeightPx.coerceAtLeast(0))
        )
        val pos = computeDetachedCandidatePlacement(
            hostW, hostH, anchorTopPx, anchorBottomPx, safeTopPx, safeBottomPx, 0, gapPx,
            maxPanelHeightPx, minPreferredHeightPx, candPlaceable.height, activeSide, maxPanelWidthPx, candPlaceable.width
        )
        layout(constraints.maxWidth, constraints.maxHeight) {
            if (pos.maxHeightPx > 0) candPlaceable.placeRelative(pos.x, pos.y)
        }
    }
}
