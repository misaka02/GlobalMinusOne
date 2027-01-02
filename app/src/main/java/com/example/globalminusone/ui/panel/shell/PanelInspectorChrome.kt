package com.example.globalminusone.ui.panel.shell

import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import com.example.globalminusone.data.storage.AppPrefs
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.policy.TabletAdaptiveUiPolicy
import com.example.globalminusone.data.resolvedModalMenuMs
import com.example.globalminusone.theme.GmoTypography
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.motion.AnimatedOverlayPresence
import com.example.globalminusone.ui.motion.MotionTokens
import com.example.globalminusone.ui.motion.overlayScrim
import com.example.globalminusone.ui.motion.overlaySheetMotion
import com.example.globalminusone.core.back.OverlayBackRegistry
import com.example.globalminusone.ui.panel.LocalPanelOverlayPortal
import com.example.globalminusone.ui.panel.LocalPanelPalette
import com.example.globalminusone.ui.panel.PanelBackEffect
import com.example.globalminusone.ui.panel.PanelOverlayRadii
import com.example.globalminusone.ui.panel.PanelOverlayTokens
import com.example.globalminusone.ui.panel.PeekCanvasOverlayBar
import com.example.globalminusone.ui.panel.PortalLayerTier
import com.example.globalminusone.ui.shared.GMO_DRAG_PEEK_DIM_ALPHA
import com.example.globalminusone.ui.shared.GmoDragPeekState
import com.example.globalminusone.ui.shared.LocalGmoDragPeek
import com.example.globalminusone.ui.shared.LongPressHintHostState
import com.example.globalminusone.ui.shared.MicroHintBanner
import com.example.globalminusone.ui.shared.clickableWithHint
import com.example.globalminusone.ui.shared.rememberLongPressHintState
import kotlin.math.abs

@Composable
internal fun InspectorSheetPortalHost(
    visible: Boolean,
    onDismiss: () -> Unit,
    backPriority: Int = OverlayBackRegistry.PRIORITY_PROPERTY_MODAL,
    content: @Composable () -> Unit
) {
    val portal = LocalPanelOverlayPortal.current
    val portalKey = remember { Any() }
    val latestDismiss by rememberUpdatedState(onDismiss)
    val latestContent by rememberUpdatedState(content)
    PanelBackEffect(
        priority = backPriority,
        ownerKeyPrefix = "panel.inspector_sheet",
        enabled = visible
    ) { latestDismiss(); true }
    val animMs = LocalPanelPalette.current.themeConfig.resolvedModalMenuMs()
    if (portal != null) {
        DisposableEffect(portal, portalKey, visible) {
            if (visible) {
                portal.upsert(portalKey, animated = true, tier = PortalLayerTier.FLOATING_OVERLAY, bringToFront = true) { latestContent() }
            } else if (portal.contains(portalKey)) {
                portal.dismiss(portalKey)
            }
            onDispose { }
        }
        DisposableEffect(portal, portalKey) {
            onDispose { if (portal.contains(portalKey)) portal.remove(portalKey) }
        }
    } else {
        AnimatedOverlayPresence(visible = visible, animMs = animMs) { latestContent() }
    }
}

internal val LocalInspectorPeekTrigger = staticCompositionLocalOf<((Boolean) -> Unit)?> { null }
internal val LocalInspectorHintHandler = staticCompositionLocalOf<((String) -> Unit)?> { null }

internal data class InspectorViewportMetrics(
    val maxHeightDp: Float,
    val scrimAlpha: Float,
    val sheetAlpha: Float
)

internal data class InspectorRowPeekChromeMetrics(
    val scrimAlpha: Float,
    val sheetContainerAlpha: Float,
    val sheetBackgroundAlpha: Float,
    val chromeAlpha: Float
)

internal fun resolveInspectorRowPeekChromeMetrics(
    manualPeek: Boolean,
    legacyAutoPeeking: Boolean,
    rowDragPeeking: Boolean
): InspectorRowPeekChromeMetrics = when {
    manualPeek -> InspectorRowPeekChromeMetrics(
        scrimAlpha = 0f,
        sheetContainerAlpha = 0f,
        sheetBackgroundAlpha = 0f,
        chromeAlpha = 0f
    )
    rowDragPeeking -> InspectorRowPeekChromeMetrics(
        scrimAlpha = 0f,
        sheetContainerAlpha = 1f,
        sheetBackgroundAlpha = GMO_DRAG_PEEK_DIM_ALPHA,
        chromeAlpha = GMO_DRAG_PEEK_DIM_ALPHA
    )
    legacyAutoPeeking -> InspectorRowPeekChromeMetrics(
        scrimAlpha = 0f,
        sheetContainerAlpha = 0.20f,
        sheetBackgroundAlpha = 1f,
        chromeAlpha = 1f
    )
    else -> InspectorRowPeekChromeMetrics(
        scrimAlpha = 0.04f,
        sheetContainerAlpha = 0.98f,
        sheetBackgroundAlpha = 1f,
        chromeAlpha = 1f
    )
}

internal class InspectorSheetConfig(
    val title: String,
    val subtitle: String = "",
    val peekLabel: String = "正在预览面板 · 点击恢复编辑",
    val initialDockTop: Boolean = false,
    val initialExpanded: Boolean = true,
    val showExpandToggle: Boolean = true,
    val showPeekToggle: Boolean = true,
    val allowAutoPeek: Boolean = true,
    val compactFit: Boolean = false
)

internal fun resolveInspectorViewportMetrics(
    screenHeightDp: Float,
    expanded: Boolean,
    manualPeek: Boolean,
    autoPeeking: Boolean
): InspectorViewportMetrics {
    val safeHeight = screenHeightDp.coerceAtLeast(240f)
    val maxHeightDp = if (expanded) {
        (safeHeight * 0.82f).coerceIn(420f, 760f)
    } else {
        (safeHeight * 0.44f).coerceIn(220f, 360f)
    }
    val scrimAlpha = if (manualPeek || autoPeeking) 0f else 0.04f
    val sheetAlpha = if (autoPeeking) 0.20f else 0.97f
    return InspectorViewportMetrics(maxHeightDp = maxHeightDp, scrimAlpha = scrimAlpha, sheetAlpha = sheetAlpha)
}

internal fun shouldAutoPeekOnDrag(dx: Float, dy: Float, touchSlop: Float): Boolean =
    abs(dx) > touchSlop && abs(dx) > abs(dy) * 1.25f

internal fun shouldCollapseEditStudioForSpatialMode(
    panelGeometryActive: Boolean,
    triggerZoneActive: Boolean
): Boolean = panelGeometryActive || triggerZoneActive

internal fun resolveSpatialPillAlpha(isDragging: Boolean): Float = if (isDragging) 0.14f else 0.96f

internal fun resolveInspectorMaxHeightDp(screenHeightDp: Float, compactFit: Boolean, fallbackMaxDp: Float): Dp {
    val safeHeight = screenHeightDp.takeIf { it.isFinite() }?.coerceAtLeast(180f) ?: 640f
    val maxAvailable = (safeHeight - 20f).coerceAtLeast(180f)
    val target = when {
        !compactFit -> fallbackMaxDp
        safeHeight < 480f -> maxAvailable
        else -> (safeHeight * 0.62f).coerceIn(300f, 520f)
    }
    return target.coerceAtMost(maxAvailable).dp
}

@Composable
internal fun InspectorSheetContainer(
    config: InspectorSheetConfig,
    accent: Color,
    tokens: PanelOverlayTokens,
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    val context = LocalContext.current
    val prefs = remember(context) { AppPrefs.open(context, AppPrefs.EDIT_TOOLS) }
    var dockTop by remember(prefs) {
        mutableStateOf(runCatching { prefs.getBoolean("inspector_dock_top", config.initialDockTop) }.getOrDefault(config.initialDockTop))
    }
    var expanded by remember(config.initialExpanded) { mutableStateOf(config.initialExpanded) }
    var manualPeek by remember { mutableStateOf(false) }
    var autoPeeking by remember { mutableStateOf(false) }
    val dragPeekState = remember(config.allowAutoPeek) { if (config.allowAutoPeek) GmoDragPeekState() else null }
    DisposableEffect(dragPeekState) {
        onDispose { dragPeekState?.clear() }
    }
    val rowPeeking = dragPeekState?.isPeeking == true
    val peekChrome = resolveInspectorRowPeekChromeMetrics(
        manualPeek = manualPeek,
        legacyAutoPeeking = autoPeeking,
        rowDragPeeking = rowPeeking
    )
    val onToggleDock: () -> Unit = { dockTop = !dockTop; prefs.edit().putBoolean("inspector_dock_top", dockTop).apply() }
    val onScrimClick: () -> Unit = { if (manualPeek) manualPeek = false else onDismiss() }
    val peekTrigger: ((Boolean) -> Unit)? = if (config.allowAutoPeek) ({ active ->
        autoPeeking = active
        if (!active) dragPeekState?.clear()
    }) else null
    val alignment = if (dockTop) Alignment.TopCenter else Alignment.BottomCenter
    val peekTopPad = if (dockTop) 12.dp else 0.dp
    val effectiveAccent = tokens.accent

    BoxWithConstraints(
        modifier = Modifier.fillMaxSize().imePadding().statusBarsPadding().navigationBarsPadding()
            .overlayScrim(Color.Black, peekChrome.scrimAlpha)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onScrimClick),
        contentAlignment = alignment
    ) {
        val animMs = LocalPanelPalette.current.themeConfig.resolvedModalMenuMs()
        val hintState = rememberLongPressHintState()
        val metrics = resolveInspectorViewportMetrics(maxHeight.value, expanded, manualPeek, autoPeeking)
        val containerAlphaState = animateFloatAsState(
            peekChrome.sheetContainerAlpha,
            MotionTokens.quickFadeSpec(animMs),
            label = "inspector-sheet-alpha"
        )
        val bgAlphaState = animateFloatAsState(
            peekChrome.sheetBackgroundAlpha,
            MotionTokens.quickFadeSpec(animMs),
            label = "inspector-sheet-bg-alpha"
        )
        val chromeAlphaState = animateFloatAsState(
            peekChrome.chromeAlpha,
            MotionTokens.quickFadeSpec(animMs),
            label = "inspector-chrome-alpha"
        )
        BindSharedDragPeekDimAlpha(dragPeekState = dragPeekState, rowPeeking = rowPeeking, animMs = animMs)
        if (manualPeek) {
            PeekCanvasOverlayBar(
                label = config.peekLabel, accent = effectiveAccent, tokens = tokens,
                onRestore = { manualPeek = false }, modifier = Modifier.padding(top = peekTopPad)
            )
            return@BoxWithConstraints
        }
        CompositionLocalProvider(
            LocalInspectorPeekTrigger provides peekTrigger,
            LocalGmoDragPeek provides dragPeekState,
            LocalInspectorHintHandler provides hintState::show
        ) {
            InspectorSheetBodyCard(
                config = config, dockTop = dockTop, expanded = expanded, animMs = animMs,
                maxWidthLimit = TabletAdaptiveUiPolicy.resolveInspectorSheetMaxWidthDp(maxWidth.value).dp,
                maxHeightLimit = resolveInspectorMaxHeightDp(maxHeight.value, config.compactFit, metrics.maxHeightDp),
                readContainerAlpha = { containerAlphaState.value },
                readBgAlpha = { bgAlphaState.value },
                readChromeAlpha = { chromeAlphaState.value },
                rowPeeking = rowPeeking,
                accent = effectiveAccent, tokens = tokens, hintState = hintState,
                onToggleDock = onToggleDock, onToggleExpand = { expanded = !expanded },
                onTogglePeek = { dragPeekState?.clear(); manualPeek = true }, onAutoPeekChange = { autoPeeking = it },
                onDismiss = onDismiss, content = content
            )
        }
    }
}

@Composable
private fun BindSharedDragPeekDimAlpha(
    dragPeekState: GmoDragPeekState?,
    rowPeeking: Boolean,
    animMs: Int
) {
    if (dragPeekState == null) return
    val sharedRowDimAlphaState = animateFloatAsState(
        targetValue = if (rowPeeking) GMO_DRAG_PEEK_DIM_ALPHA else 1f,
        animationSpec = MotionTokens.quickFadeSpec(animMs),
        label = "gmo-drag-peek-dim"
    )
    DisposableEffect(dragPeekState, sharedRowDimAlphaState) {
        dragPeekState.bindAnimatedDimAlpha { sharedRowDimAlphaState.value }
        onDispose { dragPeekState.bindAnimatedDimAlpha(null) }
    }
}

@NonRestartableComposable @Composable
private fun InspectorSheetBodyCard(
    config: InspectorSheetConfig,
    dockTop: Boolean,
    expanded: Boolean,
    animMs: Int,
    maxWidthLimit: Dp,
    maxHeightLimit: Dp,
    readContainerAlpha: () -> Float,
    readBgAlpha: () -> Float,
    readChromeAlpha: () -> Float,
    rowPeeking: Boolean,
    accent: Color,
    tokens: PanelOverlayTokens,
    hintState: LongPressHintHostState,
    onToggleDock: () -> Unit,
    onToggleExpand: () -> Unit,
    onTogglePeek: () -> Unit,
    onAutoPeekChange: (Boolean) -> Unit,
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    val dragPeekMod = if (config.allowAutoPeek) Modifier.autoPeekHorizontalDrag(onAutoPeekChange) else Modifier
    val cardPad = if (dockTop) Modifier.padding(top = 10.dp) else Modifier.padding(bottom = 10.dp)
    val contentPadH = if (config.compactFit) 12.dp else 14.dp
    val contentPadV = if (config.compactFit) 10.dp else 14.dp
    val headerGap = if (config.compactFit) 4.dp else 8.dp
    Surface(
        modifier = Modifier
            .widthIn(max = maxWidthLimit)
            .fillMaxWidth(0.95f)
            .heightIn(max = maxHeightLimit)
            .then(cardPad)
            .graphicsLayer { alpha = readContainerAlpha() }
            .overlaySheetMotion(fromTop = dockTop)
            .clip(RoundedCornerShape(PanelOverlayRadii.Sheet))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
        color = Color.Transparent,
        contentColor = tokens.textPrimary,
        shape = RoundedCornerShape(PanelOverlayRadii.Sheet),
        border = null,
        tonalElevation = 0.dp,
        shadowElevation = if (rowPeeking) 0.dp else 12.dp
    ) {
        CompositionLocalProvider(LocalContentColor provides tokens.textPrimary) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .drawBehind {
                        val bgAlpha = readBgAlpha()
                        val radiusPx = PanelOverlayRadii.Sheet.toPx()
                        drawRoundRect(
                            color = tokens.sheetBg.copy(alpha = tokens.sheetBg.alpha * bgAlpha),
                            cornerRadius = CornerRadius(radiusPx, radiusPx)
                        )
                    }
                    .padding(horizontal = contentPadH, vertical = contentPadV)
            ) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .graphicsLayer { alpha = readChromeAlpha() }
                        .then(dragPeekMod)
                ) {
                    InspectorHeaderBar(
                        config, dockTop, expanded, tokens,
                        onToggleDock, onToggleExpand, onTogglePeek, onDismiss, hintState::show
                    )
                }
                MicroHintBanner(
                    activeHint = hintState.active,
                    animMs = animMs,
                    containerColor = tokens.surfaceCard,
                    borderColor = tokens.accentRing,
                    iconTint = accent,
                    textColor = tokens.textPrimary,
                    onDismiss = hintState::dismiss,
                    modifier = Modifier
                        .graphicsLayer { alpha = readChromeAlpha() }
                        .padding(top = 6.dp)
                )
                Spacer(Modifier.height(headerGap))
                content()
            }
        }
    }
}

@NonRestartableComposable @Composable
private fun InspectorHeaderBar(
    config: InspectorSheetConfig,
    dockTop: Boolean,
    expanded: Boolean,
    tokens: PanelOverlayTokens,
    onToggleDock: () -> Unit,
    onToggleExpand: () -> Unit,
    onTogglePeek: () -> Unit,
    onDismiss: () -> Unit,
    onShowHint: (String) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                config.title,
                color = tokens.textPrimary,
                style = GmoTypography.sheetTitle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (config.subtitle.isNotBlank()) {
                Text(
                    config.subtitle,
                    color = tokens.textSecondary,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        InspectorHeaderActionButtons(
            config = config,
            dockTop = dockTop,
            expanded = expanded,
            tokens = tokens,
            onToggleDock = onToggleDock,
            onToggleExpand = onToggleExpand,
            onTogglePeek = onTogglePeek,
            onDismiss = onDismiss,
            onShowHint = onShowHint
        )
    }
}

@NonRestartableComposable @Composable
private fun InspectorHeaderActionButtons(
    config: InspectorSheetConfig,
    dockTop: Boolean,
    expanded: Boolean,
    tokens: PanelOverlayTokens,
    onToggleDock: () -> Unit,
    onToggleExpand: () -> Unit,
    onTogglePeek: () -> Unit,
    onDismiss: () -> Unit,
    onShowHint: (String) -> Unit
) {
    val expandIcon = if (dockTop != expanded) Icons.Rounded.KeyboardArrowDown else Icons.Rounded.KeyboardArrowUp
    val expandDesc = if (expanded) "收窄视窗" else "展开更多"
    val expandHint = if (expanded) "收窄视窗高度以露出更多面板内容" else "展开更高视窗一次查看更多设置项"
    InspectorIconButton(
        Icons.Rounded.SwapVert, if (dockTop) "移至底部" else "移至顶部",
        "把当前属性弹窗切换停靠在屏幕顶部或底部", tokens, onToggleDock, onShowHint
    )
    if (config.showExpandToggle && !config.compactFit) {
        InspectorIconButton(expandIcon, expandDesc, expandHint, tokens, onToggleExpand, onShowHint)
    }
    if (config.showPeekToggle) {
        InspectorIconButton(
            Icons.Rounded.VisibilityOff, "透视画布",
            "暂时收起弹窗透视下方面板效果，点击顶部胶囊恢复", tokens, onTogglePeek, onShowHint
        )
    }
    InspectorIconButton(Icons.Rounded.Close, "关闭", "关闭当前属性设置面板", tokens, onDismiss, onShowHint)
}

@NonRestartableComposable @Composable
private fun InspectorIconButton(
    icon: ImageVector,
    desc: String,
    hint: String,
    tokens: PanelOverlayTokens,
    onClick: () -> Unit,
    onShowHint: (String) -> Unit
) {
    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(CircleShape)
            .clickableWithHint(hint = hint, onShowHint = onShowHint, onClick = onClick)
            .semantics(mergeDescendants = true) {
                contentDescription = desc
                role = Role.Button
            },
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(30.dp)
                .clip(CircleShape)
                .background(tokens.surfaceCard),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, tint = tokens.textSecondary, modifier = Modifier.size(16.dp))
        }
    }
}

private fun Modifier.autoPeekHorizontalDrag(onPeekChange: (Boolean) -> Unit): Modifier = pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) {
            val first = awaitPointerEvent(PointerEventPass.Initial)
            val down = first.changes.firstOrNull { it.pressed } ?: continue
            var peeking = false
            try {
                trackHorizontalPeekGesture(down.id, down.position, viewConfiguration.touchSlop) {
                    if (!peeking) {
                        peeking = true
                        onPeekChange(true)
                    }
                }
            } finally {
                if (peeking) onPeekChange(false)
            }
        }
    }
}

private suspend fun AwaitPointerEventScope.trackHorizontalPeekGesture(
    pointerId: PointerId,
    origin: Offset,
    touchSlop: Float,
    onHorizontalDrag: () -> Unit
) {
    while (true) {
        val event = awaitPointerEvent(PointerEventPass.Initial)
        val active = event.changes.firstOrNull { it.id == pointerId }
        if (active == null || !active.pressed || event.changes.count { it.pressed } > 1) break
        if (shouldAutoPeekOnDrag(active.position.x - origin.x, active.position.y - origin.y, touchSlop)) {
            onHorizontalDrag()
        }
    }
}
