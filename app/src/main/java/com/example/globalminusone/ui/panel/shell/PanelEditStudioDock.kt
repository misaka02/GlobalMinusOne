package com.example.globalminusone.ui.panel.shell

import android.content.Context
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import com.example.globalminusone.data.storage.AppPrefs
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.PageLayoutType
import com.example.globalminusone.data.resolvedModalMenuMs
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.motion.MotionTokens
import com.example.globalminusone.ui.panel.LocalPanelPalette
import com.example.globalminusone.ui.panel.PanelOverlayRadii
import com.example.globalminusone.ui.panel.PanelOverlayTokens
import com.example.globalminusone.ui.panel.panelOverlayTokens

private const val PREF_DOCK_TOP = "dock_top_v3"
private const val PREF_COLLAPSED = "collapsed"

/** Flat bottom-first root-overlay editing studio without secondary drawers or panel squeezing. */
@Composable
internal fun PanelEditStudioDock(
    studioState: EditStudioState,
    actions: EditStudioActions,
    gridBar: (@Composable (surfaceColor: Color, tokens: PanelOverlayTokens) -> Unit)? = null
) {
    val palette = LocalPanelPalette.current
    val tokens = panelOverlayTokens(palette)
    val context = LocalContext.current
    val prefs = remember(context) { AppPrefs.open(context, AppPrefs.EDIT_TOOLS) }
    var collapsed by remember(prefs) { mutableStateOf(runCatching { prefs.getBoolean(PREF_COLLAPSED, false) }.getOrDefault(false)) }
    var dockTop by remember(prefs) { mutableStateOf(runCatching { prefs.getBoolean(PREF_DOCK_TOP, false) }.getOrDefault(false)) }
    val surfaceColor = tokens.elevatedSurface.copy(alpha = 0.96f)
    val onToggleDock = {
        dockTop = !dockTop
        prefs.edit().putBoolean(PREF_DOCK_TOP, dockTop).apply()
    }
    val onToggleCollapse: (Boolean) -> Unit = { value ->
        collapsed = value
        prefs.edit().putBoolean(PREF_COLLAPSED, value).apply()
    }
    val animMs = palette.themeConfig.resolvedModalMenuMs()
    val enterProgress = remember { Animatable(if (animMs <= 0) 1f else 0f) }
    LaunchedEffect(animMs) {
        if (animMs <= 0) enterProgress.snapTo(1f)
        else enterProgress.animateTo(1f, MotionTokens.overlayEnterSpring(animMs))
    }
    val spatialMode = shouldCollapseEditStudioForSpatialMode(studioState.panelGeometryActive, studioState.triggerZoneActive)
    val spatialAlphaSpec = if (animMs <= 0) snap<Float>() else tween(minOf(140, animMs))
    val spatialAlpha by animateFloatAsState(
        resolveSpatialPillAlpha(studioState.isDraggingGeometry), spatialAlphaSpec, label = "spatial-pill-alpha"
    )
    val dockAlign = if (dockTop) Alignment.TopCenter else Alignment.BottomCenter
    val dockModifier = rememberEditStudioDockReporter(dockTop)
    val enterMod = Modifier.graphicsLayer {
        val p = enterProgress.value.coerceIn(0f, 1f)
        alpha = p
        translationY = (if (dockTop) -1f else 1f) * (1f - p) * 20.dp.toPx()
    }
    Box(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 8.dp, vertical = 6.dp)) {
        if (spatialMode) {
            SpatialModeActivePill(
                studioState, dockTop, spatialAlpha, palette.accent, surfaceColor, tokens,
                actions, onToggleDock, Modifier.align(dockAlign).then(enterMod).then(dockModifier)
            )
        } else {
            EditStudioScaffoldColumn(
                collapsed, dockTop, studioState, palette.accent, surfaceColor, tokens, actions, gridBar,
                onToggleDock, onToggleCollapse,
                Modifier.align(dockAlign).then(enterMod).animateContentSize(MotionTokens.sizeSpring(animMs)).then(dockModifier)
            )
        }
    }
}

@Suppress("LongParameterList")
@NonRestartableComposable @Composable
private fun EditStudioScaffoldColumn(
    collapsed: Boolean,
    dockTop: Boolean,
    studioState: EditStudioState,
    accent: Color,
    surfaceColor: Color,
    tokens: PanelOverlayTokens,
    actions: EditStudioActions,
    gridBar: (@Composable (surfaceColor: Color, tokens: PanelOverlayTokens) -> Unit)?,
    onToggleDock: () -> Unit,
    onToggleCollapse: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.then(if (collapsed) Modifier.wrapContentWidth() else Modifier.widthIn(max = 440.dp).fillMaxWidth()),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        if (!dockTop && !collapsed) {
            EditStudioSecondaryPanels(studioState, accent, surfaceColor, tokens, actions, gridBar)
        }
        EditStudioMainBar(
            collapsed, dockTop, studioState, accent, surfaceColor, tokens, actions, onToggleDock, onToggleCollapse
        )
        if (dockTop && !collapsed) {
            EditStudioSecondaryPanels(studioState, accent, surfaceColor, tokens, actions, gridBar)
        }
    }
}

@Suppress("LongParameterList")
@NonRestartableComposable @Composable
private fun EditStudioSecondaryPanels(
    studioState: EditStudioState,
    accent: Color,
    surfaceColor: Color,
    tokens: PanelOverlayTokens,
    actions: EditStudioActions,
    gridBar: (@Composable (surfaceColor: Color, tokens: PanelOverlayTokens) -> Unit)?
) {
    if (studioState.selectedCardTitle == null) {
        gridBar?.invoke(surfaceColor, tokens)
    } else if (actions.onCardProperties != null) {
        EditSelectionContextPill(
            studioState.selectedCardTitle, accent, surfaceColor, tokens, actions.onOpenSelectedFolder,
            actions.onCardProperties, actions.onDeleteSelectedCard, actions.onClearSelection
        )
    }
}

@Suppress("LongParameterList")
@NonRestartableComposable @Composable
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
                StudioPillAction("数值", tokens.textPrimary, tokens.chipBg, FontWeight.Medium, actions.onPanelNumbers)
            }
            StudioPillAction(finishLabel, Color.White, accent, FontWeight.Bold, finishMode)
        }
    }
}

@Suppress("LongParameterList")
@NonRestartableComposable @Composable
private fun EditStudioMainBar(
    collapsed: Boolean,
    dockTop: Boolean,
    studioState: EditStudioState,
    accent: Color,
    surfaceColor: Color,
    tokens: PanelOverlayTokens,
    actions: EditStudioActions,
    onToggleDock: () -> Unit,
    onToggleCollapse: (Boolean) -> Unit
) {
    val consumeTap = remember { MutableInteractionSource() }
    Surface(
        modifier = Modifier.clickable(interactionSource = consumeTap, indication = null) {},
        shape = RoundedCornerShape(PanelOverlayRadii.Card),
        color = surfaceColor,
        border = BorderStroke(0.8.dp, tokens.border),
        shadowElevation = 8.dp
    ) {
        if (collapsed) {
            EditStudioCollapsedRow(dockTop, accent, tokens, onToggleDock, { onToggleCollapse(false) }, actions.onDone)
        } else {
            Column(Modifier.fillMaxWidth()) {
                EditStudioPrimaryRow(dockTop, studioState, accent, tokens, actions, onToggleDock, { onToggleCollapse(true) })
                HorizontalDivider(color = tokens.divider, thickness = 0.6.dp)
                EditStudioDirectToolRail(studioState, accent, tokens, actions)
            }
        }
    }
}

@Suppress("LongParameterList")
@Composable
private fun EditSelectionContextPill(
    selectedCardTitle: String?, accent: Color, surfaceColor: Color, tokens: PanelOverlayTokens,
    onOpenFolder: (() -> Unit)?, onCardProperties: () -> Unit, onDeleteCard: (() -> Unit)?, onClearSelection: () -> Unit
) {
    val label = selectedCardTitle?.takeIf { it.isNotBlank() } ?: "当前组件"
    var confirmDelete by remember(selectedCardTitle) { mutableStateOf(false) }
    val consumeTap = remember { MutableInteractionSource() }
    Surface(
        modifier = Modifier.clickable(interactionSource = consumeTap, indication = null) {},
        shape = RoundedCornerShape(14.dp), color = surfaceColor,
        border = BorderStroke(0.8.dp, accent.copy(alpha = 0.48f)), shadowElevation = 4.dp
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                "已选：$label", color = tokens.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
            )
            EditSelectionActionsRow(
                confirmDelete, accent, tokens, onOpenFolder, onCardProperties, onDeleteCard,
                onArmDelete = { confirmDelete = true }, onCancelDelete = { confirmDelete = false },
                onClearSelection = onClearSelection
            )
        }
    }
}

@Suppress("LongParameterList")
@NonRestartableComposable @Composable
private fun EditSelectionActionsRow(
    confirmDelete: Boolean, accent: Color, tokens: PanelOverlayTokens,
    onOpenFolder: (() -> Unit)?, onCardProperties: () -> Unit, onDeleteCard: (() -> Unit)?,
    onArmDelete: () -> Unit, onCancelDelete: () -> Unit, onClearSelection: () -> Unit
) {
    val closeAction = if (confirmDelete) onCancelDelete else onClearSelection
    if (confirmDelete && onDeleteCard != null) {
        StudioPillAction("确认删除", Color.White, tokens.danger, FontWeight.SemiBold) {
            onCancelDelete(); onDeleteCard()
        }
    } else {
        onOpenFolder?.let { StudioPillAction("打开", tokens.textPrimary, tokens.chipBg, FontWeight.Medium, it) }
        StudioPillAction("属性", accent, accent.copy(alpha = 0.16f), FontWeight.Bold, onCardProperties)
        onDeleteCard?.let { StudioPillAction("删除", tokens.danger, tokens.danger.copy(alpha = 0.12f), FontWeight.SemiBold, onArmDelete) }
    }
    Box(Modifier.clip(RoundedCornerShape(9.dp)).background(tokens.chipBg).clickable(onClick = closeAction)) {
        Icon(Icons.Rounded.Close, if (confirmDelete) "取消删除" else "取消选中",
            tint = tokens.textSecondary, modifier = Modifier.padding(5.dp).size(14.dp))
    }
}

@NonRestartableComposable @Composable
private fun StudioPillAction(label: String, fg: Color, bg: Color, weight: FontWeight, onClick: () -> Unit) {
    Box(Modifier.clip(RoundedCornerShape(9.dp)).background(bg).clickable(onClick = onClick)) {
        Text(label, color = fg, fontSize = 11.5.sp, fontWeight = weight,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp), maxLines = 1)
    }
}

@Suppress("LongParameterList")
@NonRestartableComposable @Composable
private fun EditStudioPrimaryRow(
    dockTop: Boolean,
    studioState: EditStudioState,
    accent: Color,
    tokens: PanelOverlayTokens,
    actions: EditStudioActions,
    onToggleDock: () -> Unit,
    onCollapse: () -> Unit
) {
    val chipShape = RoundedCornerShape(PanelOverlayRadii.Chip)
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 42.dp).padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Row(
            Modifier.weight(1f).horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (studioState.subPanelTitle != null && actions.onExitSubPanel != null) {
                StudioIconChip(Icons.Rounded.ArrowBack, "返回上级面板", accent, accent.copy(alpha = 0.14f), actions.onExitSubPanel)
                actions.onSubPanelSettings?.let { StudioIconChip(Icons.Rounded.Settings, "子面板设置", tokens.textPrimary, tokens.chipBg, it) }
            }
            EditStudioPageStepper(studioState, tokens, actions)
            Row(
                Modifier.height(32.dp).clip(chipShape).background(accent.copy(alpha = 0.14f))
                    .clickable(onClick = actions.onAdd).padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Icon(Icons.Rounded.Add, null, tint = accent, modifier = Modifier.size(14.dp))
                Text("添加", color = accent, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            }
        }
        StudioIconChip(Icons.Rounded.SwapVert, if (dockTop) "移至底部" else "移至顶部", tokens.textSecondary, tokens.chipBg, onToggleDock)
        StudioIconChip(
            if (dockTop) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
            "收起编辑栏", tokens.textSecondary, tokens.chipBg, onCollapse
        )
        Box(
            Modifier.height(32.dp).clip(chipShape).background(accent).clickable(onClick = actions.onDone)
                .padding(horizontal = 12.dp),
            contentAlignment = Alignment.Center
        ) { Text("完成", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
    }
}

@NonRestartableComposable @Composable
private fun EditStudioPageStepper(
    studioState: EditStudioState,
    tokens: PanelOverlayTokens,
    actions: EditStudioActions
) {
    if (studioState.totalPages > 1) {
        StudioIconChip(Icons.Rounded.KeyboardArrowLeft, "上一页", tokens.textPrimary, tokens.chipBg, actions.onPrevPage)
    }
    val titleHint = studioState.pageName.takeIf { it.isNotBlank() }?.let { "·$it" }.orEmpty()
    val pageMenuClick = actions.onOpenPageMenu
    Box(
        Modifier.height(32.dp).clip(RoundedCornerShape(PanelOverlayRadii.Chip)).background(tokens.chipBg)
            .then(if (pageMenuClick != null) Modifier.clickable(onClick = pageMenuClick) else Modifier)
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            "${studioState.currentPage + 1}/${studioState.totalPages}$titleHint${if (pageMenuClick != null) " ▾" else ""}",
            color = tokens.textPrimary, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1
        )
    }
    if (studioState.totalPages > 1) {
        StudioIconChip(Icons.Rounded.KeyboardArrowRight, "下一页", tokens.textPrimary, tokens.chipBg, actions.onNextPage)
    }
}

@NonRestartableComposable @Composable
private fun EditStudioDirectToolRail(
    studioState: EditStudioState,
    accent: Color,
    tokens: PanelOverlayTokens,
    actions: EditStudioActions
) {
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        StudioLayoutSegment(studioState.layoutType, accent, tokens, actions.onSelectLayoutType)
        StudioDirectChip("边框", studioState.panelGeometryActive, accent, tokens, actions.onPanelGeometry)
        StudioDirectChip("尺寸", false, accent, tokens, actions.onPanelNumbers)
        StudioDirectChip("外观", false, accent, tokens, actions.onGlobalProperties)
        StudioDirectChip("触发", studioState.triggerZoneActive, accent, tokens, actions.onTriggerZone)
        StudioDirectChip("新建页", false, accent, tokens, actions.onNewPage)
    }
}

@NonRestartableComposable @Composable
private fun StudioLayoutSegment(
    current: PageLayoutType,
    accent: Color,
    tokens: PanelOverlayTokens,
    onSelect: (PageLayoutType) -> Unit
) {
    val modes = listOf(PageLayoutType.GRID to "网格", PageLayoutType.FREE to "自由", PageLayoutType.LINEAR to "线性")
    val shape = RoundedCornerShape(PanelOverlayRadii.Chip)
    Row(
        Modifier.height(32.dp).clip(shape).background(tokens.chipBg).border(0.6.dp, tokens.border, shape).padding(2.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        modes.forEach { (mode, label) ->
            val active = current == mode
            Box(
                Modifier.height(28.dp).clip(RoundedCornerShape(7.dp)).background(if (active) accent else Color.Transparent)
                    .clickable { onSelect(mode) }.padding(horizontal = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    label, color = if (active) Color.White else tokens.textSecondary, fontSize = 11.sp,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium, maxLines = 1
                )
            }
        }
    }
}

@NonRestartableComposable @Composable
private fun StudioDirectChip(
    label: String,
    active: Boolean,
    accent: Color,
    tokens: PanelOverlayTokens,
    onClick: () -> Unit
) {
    val bg = if (active) accent.copy(alpha = 0.16f) else tokens.chipBg
    val borderColor = if (active) accent.copy(alpha = 0.45f) else tokens.border
    val fg = if (active) accent else tokens.textPrimary
    val shape = RoundedCornerShape(PanelOverlayRadii.Chip)
    Box(
        Modifier.height(32.dp).clip(shape).background(bg).border(0.6.dp, borderColor, shape)
            .clickable(onClick = onClick).padding(horizontal = 9.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = fg, fontSize = 11.5.sp, fontWeight = if (active) FontWeight.Bold else FontWeight.Medium, maxLines = 1)
    }
}

@NonRestartableComposable @Composable
private fun StudioIconChip(icon: ImageVector, desc: String, tint: Color, bg: Color, onClick: () -> Unit) {
    Box(
        Modifier.size(32.dp).clip(RoundedCornerShape(9.dp)).background(bg).clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) { Icon(icon, desc, tint = tint, modifier = Modifier.size(16.dp)) }
}

@Suppress("LongParameterList")
@NonRestartableComposable @Composable
private fun EditStudioCollapsedRow(
    dockTop: Boolean,
    accent: Color,
    tokens: PanelOverlayTokens,
    onToggleDock: () -> Unit,
    onExpand: () -> Unit,
    onDone: () -> Unit
) {
    Row(
        Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        StudioIconChip(
            Icons.Rounded.SwapVert, if (dockTop) "移至底部" else "移至顶部",
            tokens.textSecondary, tokens.chipBg, onToggleDock
        )
        StudioPillAction("展开编辑栏", tokens.textPrimary, tokens.chipBg, FontWeight.Medium, onExpand)
        StudioPillAction("完成", Color.White, accent, FontWeight.Bold, onDone)
    }
}
