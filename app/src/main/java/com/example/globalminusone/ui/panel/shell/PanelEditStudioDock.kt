package com.example.globalminusone.ui.panel.shell

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.PageLayoutType
import com.example.globalminusone.data.resolvedModalMenuMs
import com.example.globalminusone.data.storage.AppPrefs
import com.example.globalminusone.theme.GmoTypography
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.motion.MotionTokens
import com.example.globalminusone.ui.panel.LocalPanelPalette
import com.example.globalminusone.ui.panel.PanelOverlayRadii
import com.example.globalminusone.ui.panel.PanelOverlayTokens
import com.example.globalminusone.ui.panel.currentPanelOverlayTokens
import com.example.globalminusone.ui.shared.GmoHairlineDivider
import com.example.globalminusone.ui.shared.LongPressHintHostState
import com.example.globalminusone.ui.shared.MicroHintBanner
import com.example.globalminusone.ui.shared.clickableWithHint
import com.example.globalminusone.ui.shared.rememberLongPressHintState

private const val PREF_DOCK_TOP = "dock_top_v3"
private const val PREF_COLLAPSED = "collapsed"

/**
 * Guarantees the edit studio never exceeds 2 stacked bars:
 * - Spatial drag mode (panel geometry / trigger zone): 1 compact floating pill.
 * - Collapsed dock: 1 compact collapsed pill.
 * - Expanded dock: 1 main 2-row studio bar + at most 1 mutually exclusive context strip
 *   (selected card actions XOR compact single-line grid bar).
 */
internal fun resolveEditStudioVisibleBarCount(
    collapsed: Boolean,
    spatialMode: Boolean,
    hasSelectedCard: Boolean,
    hasGridBar: Boolean
): Int = when {
    spatialMode || collapsed -> 1
    hasSelectedCard || hasGridBar -> 2
    else -> 1
}

/** Flat bottom-first root-overlay editing studio without secondary drawers or panel squeezing. */
@Composable
internal fun PanelEditStudioDock(
    studioState: EditStudioState,
    actions: EditStudioActions,
    hiddenForCardDrag: Boolean = false,
    gridBar: (@Composable (surfaceColor: Color, tokens: PanelOverlayTokens) -> Unit)? = null
) {
    val palette = LocalPanelPalette.current
    val tokens = currentPanelOverlayTokens(palette)
    val hintState = rememberLongPressHintState()
    val context = LocalContext.current
    val prefs = remember(context) { AppPrefs.open(context, AppPrefs.EDIT_TOOLS) }
    var collapsed by remember(prefs) { mutableStateOf(runCatching { prefs.getBoolean(PREF_COLLAPSED, false) }.getOrDefault(false)) }
    var dockTop by remember(prefs) { mutableStateOf(runCatching { prefs.getBoolean(PREF_DOCK_TOP, false) }.getOrDefault(false)) }
    val surfaceColor = tokens.surfaceCard.copy(alpha = 0.97f)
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
    val spatialAlpha by animateFloatAsState(
        resolveSpatialPillAlpha(studioState.isDraggingGeometry),
        MotionTokens.quickFadeSpec(animMs),
        label = "spatial-pill-alpha"
    )
    val dockAlign = if (dockTop) Alignment.TopCenter else Alignment.BottomCenter
    val dockModifier = rememberEditStudioDockReporter(dockTop)
    val enterMod = Modifier.graphicsLayer {
        val p = enterProgress.value.coerceIn(0f, 1f)
        alpha = p
        translationY = (if (dockTop) -1f else 1f) * (1f - p) * 20.dp.toPx()
    }
    // Keep subtree mounted while dragging a card so child state (confirmDelete, horizontal scroll,
    // dock insets reporter) is preserved, while skipping placement to guarantee zero draw/hit-test.
    val dragHideMod = if (!hiddenForCardDrag) Modifier else Modifier.layout { measurable, constraints ->
        measurable.measure(constraints)
        layout(0, 0) {}
    }
    Box(
        Modifier
            .fillMaxSize()
            .then(dragHideMod)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 8.dp, vertical = 6.dp)
    ) {
        if (spatialMode) {
            SpatialModeActivePill(
                studioState = studioState,
                dockTop = dockTop,
                spatialAlpha = spatialAlpha,
                animMs = animMs,
                surfaceColor = surfaceColor,
                tokens = tokens,
                hintState = hintState,
                actions = actions,
                onToggleDock = onToggleDock,
                modifier = Modifier.align(dockAlign).then(enterMod).then(dockModifier)
            )
        } else {
            EditStudioScaffoldColumn(
                collapsed = collapsed,
                dockTop = dockTop,
                animMs = animMs,
                studioState = studioState,
                surfaceColor = surfaceColor,
                tokens = tokens,
                hintState = hintState,
                actions = actions,
                gridBar = gridBar,
                onToggleDock = onToggleDock,
                onToggleCollapse = onToggleCollapse,
                modifier = Modifier.align(dockAlign).then(enterMod).animateContentSize(MotionTokens.sizeSpring(animMs)).then(dockModifier)
            )
        }
    }
}

@NonRestartableComposable @Composable
private fun EditStudioScaffoldColumn(
    collapsed: Boolean,
    dockTop: Boolean,
    animMs: Int,
    studioState: EditStudioState,
    surfaceColor: Color,
    tokens: PanelOverlayTokens,
    hintState: LongPressHintHostState,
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
        if (!dockTop) {
            MicroHintBanner(
                activeHint = hintState.active,
                animMs = animMs,
                containerColor = surfaceColor,
                borderColor = tokens.accentRing,
                iconTint = tokens.accent,
                textColor = tokens.textPrimary,
                onDismiss = hintState::dismiss
            )
        }
        if (!dockTop && !collapsed) {
            EditStudioSecondaryPanels(studioState, surfaceColor, tokens, actions, gridBar, hintState::show)
        }
        EditStudioMainBar(
            collapsed = collapsed,
            dockTop = dockTop,
            studioState = studioState,
            surfaceColor = surfaceColor,
            tokens = tokens,
            actions = actions,
            onToggleDock = onToggleDock,
            onToggleCollapse = onToggleCollapse,
            onShowHint = hintState::show
        )
        if (dockTop && !collapsed) {
            EditStudioSecondaryPanels(studioState, surfaceColor, tokens, actions, gridBar, hintState::show)
        }
        if (dockTop) {
            MicroHintBanner(
                activeHint = hintState.active,
                animMs = animMs,
                containerColor = surfaceColor,
                borderColor = tokens.accentRing,
                iconTint = tokens.accent,
                textColor = tokens.textPrimary,
                onDismiss = hintState::dismiss
            )
        }
    }
}

@NonRestartableComposable @Composable
private fun EditStudioSecondaryPanels(
    studioState: EditStudioState,
    surfaceColor: Color,
    tokens: PanelOverlayTokens,
    actions: EditStudioActions,
    gridBar: (@Composable (surfaceColor: Color, tokens: PanelOverlayTokens) -> Unit)?,
    onShowHint: (String) -> Unit
) {
    if (studioState.selectedCardTitle == null) {
        gridBar?.invoke(surfaceColor, tokens)
    } else if (actions.onCardProperties != null) {
        EditSelectionContextPill(
            selectedCardId = studioState.selectedCardId,
            selectedCardTitle = studioState.selectedCardTitle,
            surfaceColor = surfaceColor,
            tokens = tokens,
            onOpenFolder = actions.onOpenSelectedFolder,
            onCardProperties = actions.onCardProperties,
            onDeleteCard = actions.onDeleteSelectedCard,
            onClearSelection = actions.onClearSelection,
            onShowHint = onShowHint
        )
    }
}

@NonRestartableComposable @Composable
private fun SpatialModeActivePill(
    studioState: EditStudioState,
    dockTop: Boolean,
    spatialAlpha: Float,
    animMs: Int,
    surfaceColor: Color,
    tokens: PanelOverlayTokens,
    hintState: LongPressHintHostState,
    actions: EditStudioActions,
    onToggleDock: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        if (!dockTop) SpatialModeHintBanner(hintState, animMs, surfaceColor, tokens)
        SpatialModePillSurface(
            studioState = studioState,
            dockTop = dockTop,
            spatialAlpha = spatialAlpha,
            surfaceColor = surfaceColor,
            tokens = tokens,
            actions = actions,
            onToggleDock = onToggleDock,
            onShowHint = hintState::show
        )
        if (dockTop) SpatialModeHintBanner(hintState, animMs, surfaceColor, tokens)
    }
}

@NonRestartableComposable @Composable
private fun SpatialModePillSurface(
    studioState: EditStudioState,
    dockTop: Boolean,
    spatialAlpha: Float,
    surfaceColor: Color,
    tokens: PanelOverlayTokens,
    actions: EditStudioActions,
    onToggleDock: () -> Unit,
    onShowHint: (String) -> Unit
) {
    val finishMode = if (studioState.triggerZoneActive) actions.onTriggerZone else actions.onPanelGeometry
    val finishLabel = if (studioState.triggerZoneActive) "完成触发区" else "完成边框"
    val pillBorder = if (tokens.isDark) null else BorderStroke(0.5.dp, tokens.cardBorder)
    Surface(
        modifier = Modifier.graphicsLayer { alpha = spatialAlpha },
        shape = RoundedCornerShape(999.dp),
        color = surfaceColor,
        border = pillBorder,
        shadowElevation = 8.dp
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            StudioIconChip(
                Icons.Rounded.SwapVert, if (dockTop) "移至底部" else "移至顶部",
                "将工具条切换停靠在屏幕顶部或底部", tokens.textSecondary, tokens.surfaceControl, onToggleDock, onShowHint
            )
            if (studioState.panelGeometryActive) {
                StudioPillAction(
                    label = "数值",
                    fg = tokens.textPrimary,
                    bg = tokens.surfaceControl,
                    weight = FontWeight.Medium,
                    onClick = actions.onPanelNumbers,
                    hint = "打开精确数值面板调节宽高、边距与偏移",
                    onShowHint = onShowHint
                )
            }
            StudioPillAction(
                label = finishLabel,
                fg = tokens.ctaPrimaryFg,
                bg = tokens.ctaPrimaryBg,
                weight = FontWeight.SemiBold,
                onClick = finishMode,
                hint = if (studioState.triggerZoneActive) "完成触发区域调整并返回编辑模式" else "完成面板边框拖拽并保留当前尺寸",
                onShowHint = onShowHint
            )
        }
    }
}

@NonRestartableComposable @Composable
private fun SpatialModeHintBanner(
    hintState: LongPressHintHostState,
    animMs: Int,
    surfaceColor: Color,
    tokens: PanelOverlayTokens
) {
    MicroHintBanner(
        activeHint = hintState.active,
        animMs = animMs,
        containerColor = surfaceColor,
        borderColor = tokens.accentRing,
        iconTint = tokens.accent,
        textColor = tokens.textPrimary,
        onDismiss = hintState::dismiss,
        modifier = Modifier.widthIn(max = 320.dp)
    )
}

@NonRestartableComposable @Composable
private fun EditStudioMainBar(
    collapsed: Boolean,
    dockTop: Boolean,
    studioState: EditStudioState,
    surfaceColor: Color,
    tokens: PanelOverlayTokens,
    actions: EditStudioActions,
    onToggleDock: () -> Unit,
    onToggleCollapse: (Boolean) -> Unit,
    onShowHint: (String) -> Unit
) {
    val consumeTap = remember { MutableInteractionSource() }
    val barBorder = if (tokens.isDark) null else BorderStroke(0.5.dp, tokens.cardBorder)
    Surface(
        modifier = Modifier.clickable(interactionSource = consumeTap, indication = null) {},
        shape = RoundedCornerShape(PanelOverlayRadii.Card),
        color = surfaceColor,
        border = barBorder,
        shadowElevation = 10.dp
    ) {
        if (collapsed) {
            EditStudioCollapsedRow(dockTop, tokens, onToggleDock, { onToggleCollapse(false) }, actions.onDone, onShowHint)
        } else {
            Column(Modifier.fillMaxWidth()) {
                EditStudioPrimaryRow(dockTop, studioState, tokens, actions, onToggleDock, { onToggleCollapse(true) }, onShowHint)
                GmoHairlineDivider()
                EditStudioDirectToolRail(studioState, tokens, actions, onShowHint)
            }
        }
    }
}

@Composable
private fun EditSelectionContextPill(
    selectedCardId: String?,
    selectedCardTitle: String?,
    surfaceColor: Color,
    tokens: PanelOverlayTokens,
    onOpenFolder: (() -> Unit)?,
    onCardProperties: () -> Unit,
    onDeleteCard: (() -> Unit)?,
    onClearSelection: () -> Unit,
    onShowHint: (String) -> Unit
) {
    val label = selectedCardTitle?.takeIf { it.isNotBlank() } ?: "当前组件"
    val deleteConfirmKey = resolveCardDeleteConfirmKey(selectedCardId, selectedCardTitle)
    var confirmDelete by remember(deleteConfirmKey) { mutableStateOf(false) }
    val consumeTap = remember { MutableInteractionSource() }
    val cardBorder = if (tokens.isDark) null else BorderStroke(0.5.dp, tokens.cardBorder)
    Surface(
        modifier = Modifier.clickable(interactionSource = consumeTap, indication = null) {},
        shape = RoundedCornerShape(14.dp),
        color = surfaceColor,
        border = cardBorder,
        shadowElevation = 6.dp
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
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
            EditSelectionActionsRow(
                confirmDelete = confirmDelete,
                tokens = tokens,
                onOpenFolder = onOpenFolder,
                onCardProperties = onCardProperties,
                onDeleteCard = onDeleteCard,
                onArmDelete = { confirmDelete = true },
                onCancelDelete = { confirmDelete = false },
                onClearSelection = onClearSelection,
                onShowHint = onShowHint
            )
        }
    }
}

@NonRestartableComposable @Composable
private fun EditSelectionActionsRow(
    confirmDelete: Boolean,
    tokens: PanelOverlayTokens,
    onOpenFolder: (() -> Unit)?,
    onCardProperties: () -> Unit,
    onDeleteCard: (() -> Unit)?,
    onArmDelete: () -> Unit,
    onCancelDelete: () -> Unit,
    onClearSelection: () -> Unit,
    onShowHint: (String) -> Unit
) {
    val closeAction = if (confirmDelete) onCancelDelete else onClearSelection
    if (confirmDelete && onDeleteCard != null) {
        Box(
            modifier = Modifier
                .heightIn(min = 36.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(tokens.destructiveSoft)
                .clickableWithHint("再次点击将永久移除当前所选组件", onShowHint) { onCancelDelete(); onDeleteCard() },
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "确认删除",
                color = tokens.destructive,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                maxLines = 1
            )
        }
    } else {
        onOpenFolder?.let {
            StudioPillAction("打开", tokens.textPrimary, tokens.surfaceControl, FontWeight.Medium, it, "打开文件夹查看与编辑内部子卡片", onShowHint)
        }
        StudioPillAction("属性", tokens.accentText, tokens.accentSoft, FontWeight.SemiBold, onCardProperties, "编辑所选卡片的外观、尺寸与行为", onShowHint)
        onDeleteCard?.let {
            StudioPillAction("删除", tokens.destructive, tokens.destructiveSoft, FontWeight.SemiBold, onArmDelete, "移除当前所选组件（需二次确认）", onShowHint)
        }
    }
    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(tokens.surfaceControl)
            .clickableWithHint(if (confirmDelete) "取消本次删除" else "取消当前组件选中", onShowHint, onClick = closeAction),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            Icons.Rounded.Close,
            if (confirmDelete) "取消删除" else "取消选中",
            tint = tokens.textSecondary,
            modifier = Modifier.size(16.dp)
        )
    }
}

@NonRestartableComposable @Composable
private fun StudioPillAction(
    label: String,
    fg: Color,
    bg: Color,
    weight: FontWeight,
    onClick: () -> Unit,
    hint: String? = null,
    onShowHint: ((String) -> Unit)? = null
) {
    val clickMod = if (hint != null && onShowHint != null) {
        Modifier.clickableWithHint(hint = hint, onShowHint = onShowHint, onClick = onClick)
    } else {
        Modifier.clickable(onClick = onClick)
    }
    Box(
        modifier = Modifier.heightIn(min = 36.dp).clip(RoundedCornerShape(9.dp)).background(bg).then(clickMod),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = fg,
            fontSize = 11.5.sp,
            fontWeight = weight,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            maxLines = 1
        )
    }
}

@NonRestartableComposable @Composable
private fun EditStudioPrimaryRow(
    dockTop: Boolean,
    studioState: EditStudioState,
    tokens: PanelOverlayTokens,
    actions: EditStudioActions,
    onToggleDock: () -> Unit,
    onCollapse: () -> Unit,
    onShowHint: (String) -> Unit
) {
    val chipShape = RoundedCornerShape(PanelOverlayRadii.Chip)
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 42.dp).padding(horizontal = 8.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Row(
            Modifier.weight(1f).horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (studioState.subPanelTitle != null && actions.onExitSubPanel != null) {
                StudioIconChip(
                    Icons.Rounded.ArrowBack, "返回上级面板", "退出当前子面板编辑并返回上一级",
                    tokens.accentText, tokens.accentSoft, actions.onExitSubPanel, onShowHint
                )
                actions.onSubPanelSettings?.let {
                    StudioIconChip(
                        Icons.Rounded.Settings, "子面板设置", "配置当前独立子面板的名称、外观与启动页",
                        tokens.textPrimary, tokens.surfaceControl, it, onShowHint
                    )
                }
            }
            EditStudioPageStepper(studioState, tokens, actions, onShowHint)
            Row(
                Modifier.height(36.dp).clip(chipShape).background(tokens.accentSoft)
                    .clickableWithHint("向当前页添加应用、工具、文件夹或小部件", onShowHint, onClick = actions.onAdd)
                    .padding(horizontal = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Icon(Icons.Rounded.Add, null, tint = tokens.accentText, modifier = Modifier.size(15.dp))
                Text("添加", color = tokens.accentText, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            }
        }
        StudioIconChip(
            Icons.Rounded.SwapVert, if (dockTop) "移至底部" else "移至顶部",
            "把编辑工具栏切换停靠到屏幕顶部或底部", tokens.textSecondary, tokens.surfaceControl, onToggleDock, onShowHint
        )
        StudioIconChip(
            if (dockTop) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
            "收起编辑栏", "临时折叠为迷你胶囊，露出更多画布视野", tokens.textSecondary, tokens.surfaceControl, onCollapse, onShowHint
        )
        Box(
            Modifier.height(36.dp).clip(chipShape).background(tokens.ctaPrimaryBg)
                .clickableWithHint("结束编辑并选择保存或放弃本次布局改动", onShowHint, onClick = actions.onDone)
                .padding(horizontal = 12.dp),
            contentAlignment = Alignment.Center
        ) {
            Text("完成", color = tokens.ctaPrimaryFg, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@NonRestartableComposable @Composable
private fun EditStudioPageStepper(
    studioState: EditStudioState,
    tokens: PanelOverlayTokens,
    actions: EditStudioActions,
    onShowHint: (String) -> Unit
) {
    if (studioState.totalPages > 1) {
        StudioIconChip(Icons.Rounded.KeyboardArrowLeft, "上一页", "切换到上一页（支持首尾循环）", tokens.textPrimary, tokens.surfaceControl, actions.onPrevPage, onShowHint)
    }
    val titleHint = studioState.pageName.takeIf { it.isNotBlank() }?.let { "·$it" }.orEmpty()
    val pageMenuClick = actions.onOpenPageMenu
    Box(
        Modifier.height(36.dp).clip(RoundedCornerShape(PanelOverlayRadii.Chip)).background(tokens.surfaceWell)
            .then(
                if (pageMenuClick != null) {
                    Modifier.clickableWithHint("打开页面控制中心管理分页排序与默认页", onShowHint, onClick = pageMenuClick)
                } else Modifier
            )
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = "${studioState.currentPage + 1}/${studioState.totalPages}$titleHint${if (pageMenuClick != null) " ▾" else ""}",
            color = tokens.textPrimary,
            style = GmoTypography.numericValueCompact,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
    if (studioState.totalPages > 1) {
        StudioIconChip(Icons.Rounded.KeyboardArrowRight, "下一页", "切换到下一页（支持首尾循环）", tokens.textPrimary, tokens.surfaceControl, actions.onNextPage, onShowHint)
    }
}

@NonRestartableComposable @Composable
private fun EditStudioDirectToolRail(
    studioState: EditStudioState,
    tokens: PanelOverlayTokens,
    actions: EditStudioActions,
    onShowHint: (String) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        StudioLayoutSegment(studioState.layoutType, tokens, actions.onSelectLayoutType, onShowHint)
        StudioDirectChip("边框", "拖拽面板边缘手柄直观调整宽高与停靠位置", studioState.panelGeometryActive, tokens, actions.onPanelGeometry, onShowHint)
        StudioDirectChip("尺寸", "通过精确数值滑条调整面板尺寸、边距与偏移", false, tokens, actions.onPanelNumbers, onShowHint)
        StudioDirectChip("外观", "调节主题亮暗、底框遮罩、卡片透明度与动效", false, tokens, actions.onGlobalProperties, onShowHint)
        StudioDirectChip("触发", "可视化拖拽调节屏幕边缘手势区与多触发点", studioState.triggerZoneActive, tokens, actions.onTriggerZone, onShowHint)
        StudioDirectChip("新建页", "新增一个空白页面并指定网格、自由或线性布局", false, tokens, actions.onNewPage, onShowHint)
        actions.onUndo?.let { onUndo ->
            StudioDirectChip(
                label = "撤销",
                hint = "撤销上一步布局或卡片修改（最多 20 步）",
                active = false,
                enabled = studioState.canUndo,
                tokens = tokens,
                onClick = onUndo,
                onShowHint = onShowHint
            )
        }
        actions.onRedo?.let { onRedo ->
            StudioDirectChip(
                label = "重做",
                hint = "恢复刚才撤销的布局或卡片修改",
                active = false,
                enabled = studioState.canRedo,
                tokens = tokens,
                onClick = onRedo,
                onShowHint = onShowHint
            )
        }
    }
}

@NonRestartableComposable @Composable
private fun StudioLayoutSegment(
    current: PageLayoutType,
    tokens: PanelOverlayTokens,
    onSelect: (PageLayoutType) -> Unit,
    onShowHint: (String) -> Unit
) {
    val modes = listOf(
        Triple(PageLayoutType.GRID, "网格", "网格布局：按固定列数自动整齐排布图标与卡片"),
        Triple(PageLayoutType.FREE, "自由", "自由布局：组件可任意拖放位置并自由调节宽高"),
        Triple(PageLayoutType.LINEAR, "线性", "线性布局：单列纵向排布，适合大卡片与信息流")
    )
    val wellShape = RoundedCornerShape(PanelOverlayRadii.Well)
    Row(
        Modifier.height(36.dp).clip(wellShape).background(tokens.surfaceWell).padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        modes.forEach { (mode, label, hint) ->
            StudioLayoutSegmentPill(
                label = label,
                hint = hint,
                active = current == mode,
                tokens = tokens,
                onClick = { onSelect(mode) },
                onShowHint = onShowHint
            )
        }
    }
}

@NonRestartableComposable @Composable
private fun StudioLayoutSegmentPill(
    label: String,
    hint: String,
    active: Boolean,
    tokens: PanelOverlayTokens,
    onClick: () -> Unit,
    onShowHint: (String) -> Unit
) {
    val pillShape = RoundedCornerShape(PanelOverlayRadii.Pill)
    val shadowMod = if (active && !tokens.isDark) {
        Modifier.shadow(elevation = 1.dp, shape = pillShape, clip = false)
    } else {
        Modifier
    }
    Box(
        Modifier
            .height(30.dp)
            .then(shadowMod)
            .clip(pillShape)
            .background(if (active) tokens.segActive else Color.Transparent)
            .clickableWithHint(hint = hint, onShowHint = onShowHint, onClick = onClick)
            .padding(horizontal = 9.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = if (active) tokens.textPrimary else tokens.textSecondary,
            fontSize = 11.sp,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1
        )
    }
}

@NonRestartableComposable @Composable
private fun StudioDirectChip(
    label: String,
    hint: String,
    active: Boolean,
    tokens: PanelOverlayTokens,
    onClick: () -> Unit,
    onShowHint: (String) -> Unit,
    enabled: Boolean = true
) {
    val bg = if (active) tokens.accentSoft else tokens.surfaceControl
    val fg = when {
        !enabled -> tokens.textSecondary.copy(alpha = 0.42f)
        active -> tokens.accentText
        else -> tokens.textPrimary
    }
    val shape = RoundedCornerShape(PanelOverlayRadii.Chip)
    val ringMod = if (active) Modifier.border(1.dp, tokens.accentRing, shape) else Modifier
    Box(
        Modifier
            .height(36.dp)
            .clip(shape)
            .background(bg)
            .then(ringMod)
            .clickableWithHint(hint = hint, onShowHint = onShowHint, enabled = enabled, onClick = onClick)
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = fg,
            fontSize = 11.5.sp,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1
        )
    }
}

internal fun resolveCardDeleteConfirmKey(selectedCardId: String?, selectedCardTitle: String?): String =
    selectedCardId?.takeIf { it.isNotBlank() }?.let { "id:$it" } ?: "title:${selectedCardTitle.orEmpty()}"

@NonRestartableComposable @Composable
private fun StudioIconChip(
    icon: ImageVector,
    desc: String,
    hint: String,
    tint: Color,
    bg: Color,
    onClick: () -> Unit,
    onShowHint: (String) -> Unit
) {
    Box(
        Modifier.size(36.dp).clip(RoundedCornerShape(9.dp)).background(bg)
            .clickableWithHint(hint = hint, onShowHint = onShowHint, onClick = onClick),
        contentAlignment = Alignment.Center
    ) { Icon(icon, desc, tint = tint, modifier = Modifier.size(16.dp)) }
}

@NonRestartableComposable @Composable
private fun EditStudioCollapsedRow(
    dockTop: Boolean,
    tokens: PanelOverlayTokens,
    onToggleDock: () -> Unit,
    onExpand: () -> Unit,
    onDone: () -> Unit,
    onShowHint: (String) -> Unit
) {
    Row(
        Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        StudioIconChip(
            Icons.Rounded.SwapVert, if (dockTop) "移至底部" else "移至顶部",
            "把编辑栏切换停靠到屏幕顶部或底部", tokens.textSecondary, tokens.surfaceControl, onToggleDock, onShowHint
        )
        StudioPillAction("展开编辑栏", tokens.textPrimary, tokens.surfaceControl, FontWeight.Medium, onExpand, "展开完整页面排版与工具栏", onShowHint)
        StudioPillAction("完成", tokens.ctaPrimaryFg, tokens.ctaPrimaryBg, FontWeight.SemiBold, onDone, "结束编辑并选择保存或放弃本次布局改动", onShowHint)
    }
}
