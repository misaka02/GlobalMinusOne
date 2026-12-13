package com.example.globalminusone.ui.panel.shell

import android.content.Context
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.policy.TabletAdaptiveUiPolicy
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.motion.overlayScrim
import com.example.globalminusone.ui.motion.overlaySheetMotion
import com.example.globalminusone.ui.panel.LocalPanelOverlayPortal
import com.example.globalminusone.ui.panel.PanelModalBackHandler
import com.example.globalminusone.ui.panel.PanelOverlayRadii
import com.example.globalminusone.ui.panel.PanelOverlayTokens
import com.example.globalminusone.ui.panel.PeekCanvasOverlayBar
import kotlin.math.abs

@Composable
internal fun InspectorSheetPortalHost(
    visible: Boolean,
    onDismiss: () -> Unit,
    backPriority: Int = PanelModalBackHandler.PRIORITY_PROPERTY_MODAL,
    content: @Composable () -> Unit
) {
    val portal = LocalPanelOverlayPortal.current
    val portalKey = remember { Any() }
    val latestDismiss by rememberUpdatedState(onDismiss)
    val latestContent by rememberUpdatedState(content)
    DisposableEffect(visible, portalKey, backPriority) {
        if (visible) {
            PanelModalBackHandler.register(portalKey, backPriority) { latestDismiss(); true }
        } else {
            PanelModalBackHandler.unregister(portalKey)
        }
        onDispose { PanelModalBackHandler.unregister(portalKey) }
    }
    if (portal != null) {
        DisposableEffect(portal, portalKey, visible) {
            if (visible) {
                portal.upsert(portalKey) { latestContent() }
            } else if (portal.contains(portalKey)) {
                portal.remove(portalKey)
            }
            onDispose {
                if (portal.contains(portalKey)) portal.remove(portalKey)
            }
        }
    } else if (visible) {
        latestContent()
    }
}

internal data class InspectorViewportMetrics(
    val maxHeightDp: Float,
    val scrimAlpha: Float,
    val sheetAlpha: Float
)

internal data class InspectorSheetConfig(
    val title: String,
    val subtitle: String = "",
    val peekLabel: String = "正在预览面板 · 点击恢复编辑",
    val initialDockTop: Boolean = false,
    val initialExpanded: Boolean = true,
    val showExpandToggle: Boolean = true,
    val showPeekToggle: Boolean = true,
    val allowAutoPeek: Boolean = true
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

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .imePadding()
            .statusBarsPadding()
            .navigationBarsPadding()
            .overlayScrim(Color.Black, if (manualPeek || autoPeeking) 0f else 0.04f)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                if (manualPeek) manualPeek = false else onDismiss()
            },
        contentAlignment = if (dockTop) Alignment.TopCenter else Alignment.BottomCenter
    ) {
        val metrics = resolveInspectorViewportMetrics(maxHeight.value, expanded, manualPeek, autoPeeking)
        val animatedAlpha by animateFloatAsState(metrics.sheetAlpha, tween(140), label = "inspector-sheet-alpha")
        if (manualPeek) {
            PeekCanvasOverlayBar(
                label = config.peekLabel,
                accent = accent,
                tokens = tokens,
                onRestore = { manualPeek = false },
                modifier = Modifier.padding(top = if (dockTop) 12.dp else 0.dp)
            )
        } else {
            InspectorSheetBodyCard(
                config = config,
                dockTop = dockTop,
                expanded = expanded,
                maxWidthLimit = TabletAdaptiveUiPolicy.resolveInspectorSheetMaxWidthDp(maxWidth.value).dp,
                maxHeightLimit = metrics.maxHeightDp.dp.coerceAtMost((maxHeight - 20.dp).coerceAtLeast(180.dp)),
                animatedAlpha = animatedAlpha,
                tokens = tokens,
                onToggleDock = {
                    dockTop = !dockTop
                    prefs.edit().putBoolean("inspector_dock_top", dockTop).apply()
                },
                onToggleExpand = { expanded = !expanded },
                onTogglePeek = { manualPeek = true },
                onAutoPeekChange = { autoPeeking = it },
                onDismiss = onDismiss,
                content = content
            )
        }
    }
}

@Suppress("LongParameterList")
@Composable
private fun InspectorSheetBodyCard(
    config: InspectorSheetConfig,
    dockTop: Boolean,
    expanded: Boolean,
    maxWidthLimit: Dp,
    maxHeightLimit: Dp,
    animatedAlpha: Float,
    tokens: PanelOverlayTokens,
    onToggleDock: () -> Unit,
    onToggleExpand: () -> Unit,
    onTogglePeek: () -> Unit,
    onAutoPeekChange: (Boolean) -> Unit,
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    val dragPeekMod = if (config.allowAutoPeek) Modifier.autoPeekHorizontalDrag(onAutoPeekChange) else Modifier
    val cardPad = if (dockTop) Modifier.padding(top = 10.dp) else Modifier.padding(bottom = 10.dp)
    Surface(
        modifier = Modifier
            .widthIn(max = maxWidthLimit)
            .fillMaxWidth(0.95f)
            .heightIn(max = maxHeightLimit)
            .then(cardPad)
            .graphicsLayer { alpha = animatedAlpha }
            .overlaySheetMotion()
            .clip(RoundedCornerShape(PanelOverlayRadii.Sheet))
            .then(dragPeekMod)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
        color = tokens.elevatedSurface,
        shape = RoundedCornerShape(PanelOverlayRadii.Sheet),
        border = BorderStroke(1.dp, tokens.border),
        tonalElevation = 0.dp,
        shadowElevation = 10.dp
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(14.dp)) {
            InspectorHeaderBar(config, dockTop, expanded, tokens, onToggleDock, onToggleExpand, onTogglePeek, onDismiss)
            Spacer(Modifier.height(8.dp))
            content()
        }
    }
}

@Suppress("LongParameterList")
@Composable
private fun InspectorHeaderBar(
    config: InspectorSheetConfig,
    dockTop: Boolean,
    expanded: Boolean,
    tokens: PanelOverlayTokens,
    onToggleDock: () -> Unit,
    onToggleExpand: () -> Unit,
    onTogglePeek: () -> Unit,
    onDismiss: () -> Unit
) {
    val expandIcon = if (dockTop != expanded) Icons.Rounded.KeyboardArrowDown else Icons.Rounded.KeyboardArrowUp
    val expandDesc = if (expanded) "收窄视窗" else "展开更多"
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                config.title, color = tokens.textPrimary, fontSize = 14.5.sp,
                fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            if (config.subtitle.isNotBlank()) {
                Text(
                    config.subtitle, color = tokens.textSecondary, fontSize = 11.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
        }
        InspectorIconButton(Icons.Rounded.SwapVert, if (dockTop) "移至底部" else "移至顶部", tokens, onToggleDock)
        if (config.showExpandToggle) {
            InspectorIconButton(expandIcon, expandDesc, tokens, onToggleExpand)
        }
        if (config.showPeekToggle) {
            InspectorIconButton(Icons.Rounded.VisibilityOff, "透视画布", tokens, onTogglePeek)
        }
        InspectorIconButton(Icons.Rounded.Close, "关闭", tokens, onDismiss)
    }
}

@Composable
private fun InspectorIconButton(icon: ImageVector, desc: String, tokens: PanelOverlayTokens, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = CircleShape, color = tokens.chipBg, modifier = Modifier.size(30.dp)) {
        Box(contentAlignment = Alignment.Center) {
            Icon(icon, desc, tint = tokens.textSecondary, modifier = Modifier.size(16.dp))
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
