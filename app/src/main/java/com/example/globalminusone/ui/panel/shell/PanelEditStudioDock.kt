package com.example.globalminusone.ui.panel.shell

import android.content.Context
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.panel.LocalPanelPalette
import com.example.globalminusone.ui.panel.PanelOverlayRadii
import com.example.globalminusone.ui.panel.PanelOverlayTokens
import com.example.globalminusone.ui.panel.panelOverlayTokens

/** Spatial single-hand Edit Studio replacing EditModeTopBanner & EditBannerComponents. */
@Composable
internal fun PanelEditStudioDock(
    studioState: EditStudioState,
    actions: EditStudioActions
) {
    val palette = LocalPanelPalette.current
    val tokens = panelOverlayTokens(palette)
    val context = LocalContext.current
    val prefs = remember(context) { context.applicationContext.getSharedPreferences("edit_tools", Context.MODE_PRIVATE) }
    var collapsed by remember(prefs) { mutableStateOf(runCatching { prefs.getBoolean("collapsed", false) }.getOrDefault(false)) }
    var dockTop by remember(prefs) { mutableStateOf(runCatching { prefs.getBoolean("dock_top", false) }.getOrDefault(false)) }
    var activeDrawer by remember { mutableStateOf(EditStudioDrawer.NONE) }
    val surfaceColor = tokens.elevatedSurface.copy(alpha = 0.96f)
    val onToggleDock = {
        dockTop = !dockTop
        prefs.edit().putBoolean("dock_top", dockTop).apply()
    }
    val onToggleCollapse: (Boolean) -> Unit = { value ->
        collapsed = value
        prefs.edit().putBoolean("collapsed", value).apply()
    }
    val spatialMode = shouldCollapseEditStudioForSpatialMode(studioState.panelGeometryActive, studioState.triggerZoneActive)
    LaunchedEffect(spatialMode) {
        if (spatialMode) activeDrawer = EditStudioDrawer.NONE
    }
    val spatialAlpha by animateFloatAsState(
        targetValue = resolveSpatialPillAlpha(studioState.isDraggingGeometry),
        animationSpec = tween(140),
        label = "spatial-pill-alpha"
    )

    Box(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 8.dp, vertical = 6.dp)) {
        if (spatialMode) {
            SpatialModeActivePill(
                studioState = studioState,
                dockTop = dockTop,
                spatialAlpha = spatialAlpha,
                accent = palette.accent,
                surfaceColor = surfaceColor,
                tokens = tokens,
                actions = actions,
                onToggleDock = onToggleDock,
                modifier = Modifier.align(if (dockTop) Alignment.TopCenter else Alignment.BottomCenter)
            )
        } else {
            EditStudioScaffoldColumn(
                collapsed = collapsed,
                dockTop = dockTop,
                activeDrawer = activeDrawer,
                studioState = studioState,
                accent = palette.accent,
                surfaceColor = surfaceColor,
                tokens = tokens,
                actions = actions,
                onToggleDock = onToggleDock,
                onToggleCollapse = onToggleCollapse,
                onSelectDrawer = { activeDrawer = if (activeDrawer == it) EditStudioDrawer.NONE else it },
                onCloseDrawer = { activeDrawer = EditStudioDrawer.NONE },
                modifier = Modifier.align(if (dockTop) Alignment.TopCenter else Alignment.BottomCenter)
            )
        }
    }
}

@Suppress("LongParameterList")
@Composable
private fun EditStudioScaffoldColumn(
    collapsed: Boolean,
    dockTop: Boolean,
    activeDrawer: EditStudioDrawer,
    studioState: EditStudioState,
    accent: Color,
    surfaceColor: Color,
    tokens: PanelOverlayTokens,
    actions: EditStudioActions,
    onToggleDock: () -> Unit,
    onToggleCollapse: (Boolean) -> Unit,
    onSelectDrawer: (EditStudioDrawer) -> Unit,
    onCloseDrawer: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.then(if (collapsed) Modifier.wrapContentWidth() else Modifier.widthIn(max = 440.dp).fillMaxWidth()),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        EditStudioSecondaryPanels(
            show = !dockTop && !collapsed, drawer = activeDrawer, studioState = studioState, dockTop = dockTop,
            accent = accent, surfaceColor = surfaceColor, tokens = tokens, actions = actions,
            onToggleDock = onToggleDock, onCloseDrawer = onCloseDrawer
        )
        EditStudioMainBar(
            collapsed = collapsed, activeDrawer = activeDrawer, studioState = studioState, accent = accent,
            surfaceColor = surfaceColor, tokens = tokens, actions = actions,
            onSetDrawer = onSelectDrawer, onToggleCollapse = onToggleCollapse
        )
        EditStudioSecondaryPanels(
            show = dockTop && !collapsed, drawer = activeDrawer, studioState = studioState, dockTop = dockTop,
            accent = accent, surfaceColor = surfaceColor, tokens = tokens, actions = actions,
            onToggleDock = onToggleDock, onCloseDrawer = onCloseDrawer
        )
    }
}

@Suppress("LongParameterList")
@Composable
private fun SpatialModeActivePill(
    studioState: EditStudioState,
    dockTop: Boolean,
    spatialAlpha: Float,
    accent: Color,
    surfaceColor: Color,
    tokens: PanelOverlayTokens,
    actions: EditStudioActions,
    onToggleDock: () -> Unit,
    modifier: Modifier = Modifier
) {
    val finishMode = if (studioState.triggerZoneActive) actions.onTriggerZone else actions.onPanelGeometry
    val finishLabel = if (studioState.triggerZoneActive) "完成触发区" else "完成边框"
    Surface(
        modifier = modifier.graphicsLayer { alpha = spatialAlpha },
        shape = RoundedCornerShape(999.dp),
        color = surfaceColor,
        border = BorderStroke(0.8.dp, accent.copy(alpha = 0.45f)),
        shadowElevation = 6.dp
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            StudioIconChip(Icons.Rounded.SwapVert, if (dockTop) "移至底部" else "移至顶部", tokens.textSecondary, tokens.chipBg, onToggleDock)
            if (studioState.panelGeometryActive) {
                Surface(onClick = actions.onPanelNumbers, shape = RoundedCornerShape(9.dp), color = tokens.chipBg) {
                    Text("数值", color = tokens.textPrimary, fontSize = 11.5.sp, fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp))
                }
            }
            Surface(onClick = finishMode, shape = RoundedCornerShape(9.dp), color = accent) {
                Text(finishLabel, color = Color.White, fontSize = 11.5.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
            }
        }
    }
}

@Suppress("LongParameterList")
@Composable
private fun EditStudioSecondaryPanels(
    show: Boolean,
    drawer: EditStudioDrawer,
    studioState: EditStudioState,
    dockTop: Boolean,
    accent: Color,
    surfaceColor: Color,
    tokens: PanelOverlayTokens,
    actions: EditStudioActions,
    onToggleDock: () -> Unit,
    onCloseDrawer: () -> Unit
) {
    if (!show) return
    val cardProps = actions.onCardProperties
    if (!dockTop && cardProps != null) {
        EditSelectionContextPill(
            studioState.selectedCardTitle, accent, surfaceColor, tokens, cardProps, actions.onClearSelection
        )
    }
    if (drawer != EditStudioDrawer.NONE) {
        EditStudioDrawerPanel(drawer, studioState, dockTop, accent, surfaceColor, tokens, actions, onToggleDock, onCloseDrawer)
    }
    if (dockTop && cardProps != null) {
        EditSelectionContextPill(
            studioState.selectedCardTitle, accent, surfaceColor, tokens, cardProps, actions.onClearSelection
        )
    }
}

@Suppress("LongParameterList")
@Composable
private fun EditStudioMainBar(
    collapsed: Boolean,
    activeDrawer: EditStudioDrawer,
    studioState: EditStudioState,
    accent: Color,
    surfaceColor: Color,
    tokens: PanelOverlayTokens,
    actions: EditStudioActions,
    onSetDrawer: (EditStudioDrawer) -> Unit,
    onToggleCollapse: (Boolean) -> Unit
) {
    Surface(
        modifier = Modifier.clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
        shape = RoundedCornerShape(PanelOverlayRadii.Card),
        color = surfaceColor,
        border = BorderStroke(0.8.dp, tokens.border),
        shadowElevation = 8.dp
    ) {
        if (collapsed) {
            EditStudioCollapsedRow(accent, tokens, { onToggleCollapse(false) }, actions.onDone)
        } else {
            Column(Modifier.fillMaxWidth()) {
                EditStudioPrimaryRow(studioState, accent, tokens, actions)
                HorizontalDivider(color = tokens.divider, thickness = 0.6.dp)
                EditStudioToolRail(
                    activeDrawer = activeDrawer,
                    accent = accent,
                    tokens = tokens,
                    onAdd = actions.onAdd,
                    onTogglePage = { onSetDrawer(EditStudioDrawer.PAGE) },
                    onToggleCanvas = { onSetDrawer(EditStudioDrawer.CANVAS) },
                    onAppearance = actions.onGlobalProperties,
                    onCollapse = { onToggleCollapse(true) }
                )
            }
        }
    }
}

@Composable
private fun EditSelectionContextPill(
    selectedCardTitle: String?,
    accent: Color,
    surfaceColor: Color,
    tokens: PanelOverlayTokens,
    onCardProperties: () -> Unit,
    onClearSelection: () -> Unit
) {
    val label = selectedCardTitle?.takeIf { it.isNotBlank() } ?: "当前组件"
    Surface(
        modifier = Modifier.clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
        shape = RoundedCornerShape(14.dp),
        color = surfaceColor,
        border = BorderStroke(0.8.dp, accent.copy(alpha = 0.48f)),
        shadowElevation = 4.dp
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "已选：$label",
                color = tokens.textPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Surface(onClick = onCardProperties, shape = RoundedCornerShape(9.dp), color = accent.copy(alpha = 0.16f)) {
                Text(
                    "编辑属性",
                    color = accent,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                )
            }
            Surface(onClick = onClearSelection, shape = RoundedCornerShape(9.dp), color = tokens.chipBg) {
                Icon(Icons.Rounded.Close, "取消选中", tint = tokens.textSecondary, modifier = Modifier.padding(5.dp).size(14.dp))
            }
        }
    }
}

@Composable
private fun EditStudioPrimaryRow(
    studioState: EditStudioState,
    accent: Color,
    tokens: PanelOverlayTokens,
    actions: EditStudioActions
) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(horizontal = 8.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            Modifier.weight(1f).horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            EditStudioSubPanelControls(studioState, accent, tokens, actions)
            EditStudioPageStepper(studioState, tokens, actions)
        }
        Surface(
            onClick = actions.onDone,
            shape = RoundedCornerShape(PanelOverlayRadii.Chip),
            color = accent,
            modifier = Modifier.height(34.dp)
        ) {
            Box(Modifier.padding(horizontal = 14.dp), contentAlignment = Alignment.Center) {
                Text("完成", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun EditStudioSubPanelControls(
    studioState: EditStudioState,
    accent: Color,
    tokens: PanelOverlayTokens,
    actions: EditStudioActions
) {
    val onExit = actions.onExitSubPanel ?: return
    if (studioState.subPanelTitle == null) return
    StudioIconChip(Icons.Rounded.ArrowBack, "返回上级面板", accent, accent.copy(alpha = 0.14f), onExit)
    actions.onSubPanelSettings?.let { onSettings ->
        StudioIconChip(Icons.Rounded.Settings, "子面板设置", tokens.textPrimary, tokens.chipBg, onSettings)
    }
}

@Composable
private fun EditStudioPageStepper(
    studioState: EditStudioState,
    tokens: PanelOverlayTokens,
    actions: EditStudioActions
) {
    if (studioState.totalPages > 1) {
        StudioIconChip(Icons.Rounded.KeyboardArrowLeft, "上一页", tokens.textPrimary, tokens.chipBg, actions.onPrevPage)
    }
    val titleHint = studioState.pageName.takeIf { it.isNotBlank() }?.let { "·$it" }.orEmpty()
    Surface(shape = RoundedCornerShape(PanelOverlayRadii.Chip), color = tokens.chipBg, modifier = Modifier.height(32.dp)) {
        Box(Modifier.padding(horizontal = 9.dp), contentAlignment = Alignment.Center) {
            Text(
                "${studioState.currentPage + 1}/${studioState.totalPages}$titleHint",
                color = tokens.textPrimary,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
            )
        }
    }
    if (studioState.totalPages > 1) {
        StudioIconChip(Icons.Rounded.KeyboardArrowRight, "下一页", tokens.textPrimary, tokens.chipBg, actions.onNextPage)
    }
}

@Suppress("LongParameterList")
@Composable
private fun EditStudioToolRail(
    activeDrawer: EditStudioDrawer,
    accent: Color,
    tokens: PanelOverlayTokens,
    onAdd: () -> Unit,
    onTogglePage: () -> Unit,
    onToggleCanvas: () -> Unit,
    onAppearance: () -> Unit,
    onCollapse: () -> Unit
) {
    val pageOpen = activeDrawer == EditStudioDrawer.PAGE
    val canvasOpen = activeDrawer == EditStudioDrawer.CANVAS
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        StudioRailButton(Icons.Rounded.Add, "添加", false, accent, tokens, onAdd, Modifier.weight(1f))
        StudioRailButton(Icons.Rounded.GridView, "页面", pageOpen, accent, tokens, onTogglePage, Modifier.weight(1f))
        StudioRailButton(Icons.Rounded.Tune, "画布", canvasOpen, accent, tokens, onToggleCanvas, Modifier.weight(1f))
        StudioRailButton(Icons.Rounded.Palette, "外观", false, accent, tokens, onAppearance, Modifier.weight(1f))
        StudioIconChip(Icons.Rounded.KeyboardArrowDown, "收起工具栏", tokens.textSecondary, tokens.chipBg, onCollapse)
    }
}

@Suppress("LongParameterList")
@Composable
private fun StudioRailButton(
    icon: ImageVector,
    label: String,
    active: Boolean,
    accent: Color,
    tokens: PanelOverlayTokens,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bg = if (active) accent.copy(alpha = 0.16f) else tokens.chipBg
    val borderColor = if (active) accent.copy(alpha = 0.45f) else tokens.border
    val fg = if (active) accent else tokens.textPrimary
    val weight = if (active) FontWeight.Bold else FontWeight.Medium
    Surface(
        onClick = onClick,
        modifier = modifier.height(36.dp),
        shape = RoundedCornerShape(PanelOverlayRadii.Chip),
        color = bg,
        border = BorderStroke(0.6.dp, borderColor)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally)
        ) {
            Icon(icon, null, tint = fg, modifier = Modifier.size(14.dp))
            Text(label, color = fg, fontSize = 11.5.sp, fontWeight = weight)
        }
    }
}

@Composable
private fun StudioIconChip(icon: ImageVector, desc: String, tint: Color, bg: Color, onClick: () -> Unit) {
    Surface(onClick = onClick, modifier = Modifier.size(32.dp), shape = RoundedCornerShape(9.dp), color = bg) {
        Box(contentAlignment = Alignment.Center) {
            Icon(icon, desc, tint = tint, modifier = Modifier.size(16.dp))
        }
    }
}

@Composable
private fun EditStudioCollapsedRow(accent: Color, tokens: PanelOverlayTokens, onExpand: () -> Unit, onDone: () -> Unit) {
    Row(
        Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(onClick = onExpand, shape = RoundedCornerShape(9.dp), color = tokens.chipBg) {
            Text(
                "展开编辑栏",
                color = tokens.textPrimary,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
            )
        }
        Surface(onClick = onDone, shape = RoundedCornerShape(9.dp), color = accent) {
            Text(
                "完成",
                color = Color.White,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
            )
        }
    }
}
