package com.example.globalminusone.ui.panel.shell

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.data.TriggerSide
import com.example.globalminusone.data.policy.DockVisualStyle
import com.example.globalminusone.data.policy.resolveDockVisualStyle
import com.example.globalminusone.data.resolvedModalMenuMs
import com.example.globalminusone.theme.GmoTypography
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.motion.MotionTokens
import com.example.globalminusone.ui.panel.PanelOverlayTokens
import com.example.globalminusone.ui.panel.PanelPalette
import com.example.globalminusone.ui.panel.currentPanelOverlayTokens
import com.example.globalminusone.ui.shared.MicroHintBanner
import com.example.globalminusone.ui.shared.clickableWithHint
import com.example.globalminusone.ui.shared.rememberLongPressHintState

/** Unified bottom thumb-zone dock replacing the legacy top bar and tiny footer page pill. */
@Composable
internal fun PanelThumbDock(
    currentPageProvider: () -> Int,
    pages: List<PageConfig>,
    activeSide: TriggerSide,
    layoutLocked: Boolean,
    quickToolsExpanded: Boolean,
    onQuickToolsToggle: (Boolean) -> Unit,
    palette: PanelPalette,
    chromeAlphaProvider: () -> Float,
    onOpenCommandSheet: () -> Unit,
    onOpenBrowser: () -> Unit,
    onOpenFiles: () -> Unit,
    onOpenAddComponent: () -> Unit,
    onEnterEditMode: () -> Unit,
    onOpenAiAgent: () -> Unit = {}
) {
    val baseTokens = currentPanelOverlayTokens(palette)
    val (dockStyle, tokens) = rememberDockTokens(palette, baseTokens)
    val hintState = rememberLongPressHintState()
    val latestQuickToolsToggle by rememberUpdatedState(onQuickToolsToggle)
    val latestChromeAlpha by rememberUpdatedState(chromeAlphaProvider)
    fun guarded(action: () -> Unit): () -> Unit = { if (latestChromeAlpha() >= 0.85f) action() }
    val realPage by remember(currentPageProvider, pages.size) {
        derivedStateOf { currentPageProvider().coerceIn(0, (pages.size - 1).coerceAtLeast(0)) }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (quickToolsExpanded) {
                    Modifier.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { onQuickToolsToggle(false) }
                } else {
                    Modifier
                }
            )
            .padding(horizontal = 8.dp, vertical = 4.dp)
            .graphicsLayer { alpha = latestChromeAlpha() }
    ) {
        val compactPrimary = computeThumbDockCompactPrimary(maxWidth.value)
        val inlineTools = !compactPrimary && computeThumbDockShowsInlineTools(maxWidth.value)
        val mirrored = resolveThumbDockMirrored(activeSide)
        LaunchedEffect(inlineTools, quickToolsExpanded) {
            if (inlineTools && quickToolsExpanded) latestQuickToolsToggle(false)
        }
        val animMs = palette.themeConfig.resolvedModalMenuMs()
        Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            AnimatedVisibility(
                visible = !inlineTools && quickToolsExpanded,
                enter = MotionTokens.expandFadeEnter(animMs),
                exit = MotionTokens.shrinkFadeExit(animMs)
            ) {
                NarrowPanelQuickToolsPopup(
                    mirrored = mirrored,
                    includeAddAndEdit = compactPrimary,
                    layoutLocked = layoutLocked,
                    accent = tokens.accent,
                    tokens = tokens,
                    onDismiss = { onQuickToolsToggle(false) },
                    onOpenAiAgent = guarded { onQuickToolsToggle(false); onOpenAiAgent() },
                    onOpenBrowser = guarded { onQuickToolsToggle(false); onOpenBrowser() },
                    onOpenFiles = guarded { onQuickToolsToggle(false); onOpenFiles() },
                    onOpenAdd = guarded { onQuickToolsToggle(false); onOpenAddComponent() },
                    onEnterEdit = guarded { onQuickToolsToggle(false); onEnterEditMode() },
                    onShowHint = hintState::show
                )
            }
            MicroHintBanner(
                activeHint = hintState.active,
                animMs = animMs,
                containerColor = tokens.surfaceCard.copy(alpha = 0.96f),
                borderColor = tokens.accentRing,
                iconTint = tokens.accent,
                textColor = tokens.textPrimary,
                onDismiss = hintState::dismiss
            )
            ThumbDockBarSurface(
                realPage = realPage,
                pages = pages,
                mirrored = mirrored,
                compactPrimary = compactPrimary,
                inlineTools = inlineTools,
                quickToolsExpanded = quickToolsExpanded,
                layoutLocked = layoutLocked,
                accent = tokens.accent,
                dockStyle = dockStyle,
                tokens = tokens,
                onOpenCommandSheet = guarded { onQuickToolsToggle(false); onOpenCommandSheet() },
                onOpenAiAgent = guarded { onQuickToolsToggle(false); onOpenAiAgent() },
                onOpenBrowser = guarded { onQuickToolsToggle(false); onOpenBrowser() },
                onOpenFiles = guarded { onQuickToolsToggle(false); onOpenFiles() },
                onTogglePopup = guarded { onQuickToolsToggle(!quickToolsExpanded) },
                onOpenAddComponent = guarded { onQuickToolsToggle(false); onOpenAddComponent() },
                onEnterEditMode = guarded { onQuickToolsToggle(false); onEnterEditMode() },
                onShowHint = hintState::show
            )
        }
    }
}

@Composable
private fun rememberDockTokens(
    palette: PanelPalette,
    baseTokens: PanelOverlayTokens
): Pair<DockVisualStyle, PanelOverlayTokens> {
    val style = remember(palette.themeConfig, baseTokens, palette.isDark, palette.textPrimary) {
        resolveDockVisualStyle(
            theme = palette.themeConfig,
            fallbackSurfaceArgb = baseTokens.surfaceCard.toArgb().toLong() and 0xFFFFFFFFL,
            isDarkPanel = palette.isDark,
            panelTextArgb = palette.textPrimary.toArgb().toLong() and 0xFFFFFFFFL
        )
    }
    val tokens = remember(baseTokens, style) {
        baseTokens.copy(
            elevatedSurface = Color(style.popupSurfaceArgb),
            chipBg = Color(style.pillBgArgb),
            border = Color(style.pillBorderArgb),
            divider = Color(style.popupDividerArgb),
            textPrimary = Color(style.textPrimaryArgb),
            textSecondary = Color(style.textSecondaryArgb),
            textDisabled = Color(style.textDisabledArgb),
            isDark = style.isDarkDock
        )
    }
    return style to tokens
}

@NonRestartableComposable @Composable
private fun ThumbDockBarSurface(
    realPage: Int,
    pages: List<PageConfig>,
    mirrored: Boolean,
    compactPrimary: Boolean,
    inlineTools: Boolean,
    quickToolsExpanded: Boolean,
    layoutLocked: Boolean,
    accent: Color,
    dockStyle: DockVisualStyle,
    tokens: PanelOverlayTokens,
    onOpenCommandSheet: () -> Unit,
    onOpenAiAgent: () -> Unit,
    onOpenBrowser: () -> Unit,
    onOpenFiles: () -> Unit,
    onTogglePopup: () -> Unit,
    onOpenAddComponent: () -> Unit,
    onEnterEditMode: () -> Unit,
    onShowHint: (String) -> Unit
) {
    val buttonSize = 36.dp
    val surfaceBorder = if (dockStyle.showBorder && !dockStyle.isDarkDock) {
        BorderStroke(0.5.dp, tokens.cardBorder)
    } else {
        null
    }
    Surface(
        modifier = Modifier.fillMaxWidth().height(48.dp),
        shape = RoundedCornerShape(dockStyle.cornerRadiusDp.dp),
        color = Color(dockStyle.surfaceArgb),
        border = surfaceBorder,
        shadowElevation = dockStyle.shadowElevationDp.dp
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = if (compactPrimary) 4.dp else 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (compactPrimary) 2.dp else 4.dp)
        ) {
            if (mirrored) {
                ThumbPrimaryActionCluster(
                    layoutLocked, compactPrimary, buttonSize, tokens,
                    onOpenAddComponent, onEnterEditMode, onOpenCommandSheet, onShowHint
                )
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    ThumbDockPagePill(realPage, pages, layoutLocked, compactPrimary, accent, tokens, onOpenCommandSheet)
                }
                ThumbQuickToolsCluster(
                    inlineTools, quickToolsExpanded, buttonSize, accent, tokens,
                    onOpenAiAgent, onOpenBrowser, onOpenFiles, onTogglePopup, onShowHint
                )
            } else {
                ThumbQuickToolsCluster(
                    inlineTools, quickToolsExpanded, buttonSize, accent, tokens,
                    onOpenAiAgent, onOpenBrowser, onOpenFiles, onTogglePopup, onShowHint
                )
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    ThumbDockPagePill(realPage, pages, layoutLocked, compactPrimary, accent, tokens, onOpenCommandSheet)
                }
                ThumbPrimaryActionCluster(
                    layoutLocked, compactPrimary, buttonSize, tokens,
                    onOpenAddComponent, onEnterEditMode, onOpenCommandSheet, onShowHint
                )
            }
        }
    }
}

@NonRestartableComposable
@Composable
private fun ThumbDockPagePill(
    realPage: Int,
    pages: List<PageConfig>,
    layoutLocked: Boolean,
    compact: Boolean,
    accent: Color,
    tokens: PanelOverlayTokens,
    onOpenCommandSheet: () -> Unit
) {
    val latestMenu by rememberUpdatedState(onOpenCommandSheet)
    val pillLabel = formatDockPageLabel(realPage, pages, compact)
    val showDots = !compact && pages.size in 2..6
    val hPad = if (compact) 6.dp else 10.dp
    val gap = if (compact) 3.dp else 5.dp
    Surface(
        onClick = { latestMenu() },
        modifier = Modifier
            .height(36.dp)
            .pointerInput(Unit) {
                var distance = 0f
                detectVerticalDragGestures(
                    onDragStart = { distance = 0f },
                    onDragCancel = { distance = 0f },
                    onDragEnd = {
                        if (distance <= -20.dp.toPx()) latestMenu()
                        distance = 0f
                    }
                ) { change, dragAmount ->
                    change.consume()
                    distance += dragAmount
                }
            }
            .semantics { contentDescription = "页面控制，当前第${realPage + 1}页，共${pages.size}页" },
        shape = RoundedCornerShape(999.dp),
        color = tokens.chipBg,
        border = null
    ) {
        Row(
            modifier = Modifier.padding(horizontal = hPad),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(gap)
        ) {
            if (layoutLocked) {
                Icon(Icons.Rounded.Lock, "布局已锁定", tint = accent, modifier = Modifier.size(12.dp))
            }
            if (showDots) {
                ThumbDockPageDots(realPage = realPage, count = pages.size, accent = accent, tokens = tokens)
            }
            Text(
                text = pillLabel,
                color = tokens.textPrimary,
                style = GmoTypography.numericValueCompact,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Icon(Icons.Rounded.KeyboardArrowUp, null, tint = tokens.textSecondary, modifier = Modifier.size(14.dp))
        }
    }
}

private fun formatDockPageLabel(realPage: Int, pages: List<PageConfig>, compact: Boolean): String {
    val base = "${realPage + 1}/${pages.size}"
    if (compact) return base
    val pageName = pages.getOrNull(realPage)?.name?.takeIf { it.isNotBlank() }
    return if (pageName != null) "$base · $pageName" else base
}

@NonRestartableComposable @Composable
private fun ThumbDockPageDots(realPage: Int, count: Int, accent: Color, tokens: PanelOverlayTokens) {
    Row(horizontalArrangement = Arrangement.spacedBy(2.5.dp), verticalAlignment = Alignment.CenterVertically) {
        repeat(count) { idx ->
            val active = idx == realPage
            Box(
                modifier = Modifier
                    .size(width = if (active) 9.dp else 4.dp, height = 4.dp)
                    .clip(CircleShape)
                    .background(if (active) accent else tokens.textSecondary.copy(alpha = 0.4f))
            )
        }
    }
}

@NonRestartableComposable @Composable
private fun ThumbQuickToolsCluster(
    inlineTools: Boolean,
    quickToolsExpanded: Boolean,
    buttonSize: androidx.compose.ui.unit.Dp,
    accent: Color,
    tokens: PanelOverlayTokens,
    onOpenAiAgent: () -> Unit,
    onOpenBrowser: () -> Unit,
    onOpenFiles: () -> Unit,
    onTogglePopup: () -> Unit,
    onShowHint: (String) -> Unit
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        if (inlineTools) {
            DockIconAction(Icons.Rounded.AutoAwesome, "AI 管家", "AI 管家：快速对话、诊断与执行面板指令", accent, buttonSize, onOpenAiAgent, onShowHint)
            DockIconAction(Icons.Rounded.Language, "浏览器", "独立浏览器：在面板内开启轻量网页浮窗", accent, buttonSize, onOpenBrowser, onShowHint)
            DockIconAction(Icons.Rounded.Folder, "文件浏览", "文件工作区：面板内浏览、搜索与预览本机文件", accent, buttonSize, onOpenFiles, onShowHint)
        } else {
            DockIconAction(
                icon = Icons.Rounded.MoreHoriz,
                contentDesc = "更多工具",
                hint = "展开快捷工具栏（AI 管家、浏览器、文件浏览）",
                tint = if (quickToolsExpanded) accent else tokens.textPrimary,
                buttonSize = buttonSize,
                onClick = onTogglePopup,
                onShowHint = onShowHint
            )
        }
    }
}

@NonRestartableComposable @Composable
private fun ThumbPrimaryActionCluster(
    layoutLocked: Boolean,
    compactPrimary: Boolean,
    buttonSize: androidx.compose.ui.unit.Dp,
    tokens: PanelOverlayTokens,
    onOpenAdd: () -> Unit,
    onEdit: () -> Unit,
    onMenu: () -> Unit,
    onShowHint: (String) -> Unit
) {
    val editTint = if (layoutLocked) tokens.textDisabled else tokens.textPrimary
    val addHint = if (layoutLocked) "布局已锁定，请先在控制中心解锁后再添加组件" else "添加组件：向当前页新增应用、工具、文件夹或小部件"
    val editHint = if (layoutLocked) "布局已锁定，请先在控制中心解锁后再编辑" else "编辑布局：拖动卡片、调网格列数或调整面板尺寸"
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        if (!compactPrimary) {
            DockIconAction(Icons.Rounded.Add, "添加组件", addHint, editTint, buttonSize, onOpenAdd, onShowHint, enabled = !layoutLocked)
            DockIconAction(Icons.Rounded.Edit, "编辑布局", editHint, editTint, buttonSize, onEdit, onShowHint, enabled = !layoutLocked)
        }
        DockIconAction(Icons.Rounded.Menu, "控制中心", "控制中心：快速切页、改排版、锁定布局或打开设置", tokens.textPrimary, buttonSize, onMenu, onShowHint)
    }
}

@NonRestartableComposable
@Composable
private fun DockIconAction(
    icon: ImageVector,
    contentDesc: String,
    hint: String,
    tint: Color,
    buttonSize: androidx.compose.ui.unit.Dp,
    onClick: () -> Unit,
    onShowHint: (String) -> Unit,
    enabled: Boolean = true
) {
    Box(
        modifier = Modifier
            .size(buttonSize)
            .clip(CircleShape)
            .clickableWithHint(hint = hint, onShowHint = onShowHint, enabled = enabled, onClick = onClick)
            .semantics { contentDescription = contentDesc },
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun NarrowPanelQuickToolsPopup(
    mirrored: Boolean,
    includeAddAndEdit: Boolean,
    layoutLocked: Boolean,
    accent: Color,
    tokens: PanelOverlayTokens,
    onDismiss: () -> Unit,
    onOpenAiAgent: () -> Unit,
    onOpenBrowser: () -> Unit,
    onOpenFiles: () -> Unit,
    onOpenAdd: () -> Unit,
    onEnterEdit: () -> Unit,
    onShowHint: (String) -> Unit
) {
    val align = if (mirrored) Arrangement.End else Arrangement.Start
    val popupBorder = if (tokens.isDark) null else BorderStroke(0.5.dp, tokens.cardBorder)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onDismiss() },
        horizontalArrangement = align
    ) {
        Surface(
            modifier = Modifier.clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
            shape = RoundedCornerShape(14.dp),
            color = tokens.elevatedSurface.copy(alpha = 0.97f),
            border = popupBorder,
            shadowElevation = 8.dp
        ) {
            if (includeAddAndEdit) {
                NarrowQuickToolsStackedColumn(
                    layoutLocked, accent, tokens, onOpenAiAgent, onOpenBrowser, onOpenFiles, onOpenAdd, onEnterEdit, onShowHint
                )
            } else {
                NarrowQuickToolsInlineRow(accent, tokens, onOpenAiAgent, onOpenBrowser, onOpenFiles, onShowHint)
            }
        }
    }
}

@NonRestartableComposable @Composable
private fun NarrowQuickToolsStackedColumn(
    layoutLocked: Boolean,
    accent: Color,
    tokens: PanelOverlayTokens,
    onOpenAiAgent: () -> Unit,
    onOpenBrowser: () -> Unit,
    onOpenFiles: () -> Unit,
    onOpenAdd: () -> Unit,
    onEnterEdit: () -> Unit,
    onShowHint: (String) -> Unit
) {
    val editTint = if (layoutLocked) tokens.textDisabled else accent
    val addHint = if (layoutLocked) "布局已锁定，请先解锁" else "向当前页添加新组件"
    val editHint = if (layoutLocked) "布局已锁定，请先解锁" else "进入布局与样式编辑模式"
    Column(Modifier.padding(horizontal = 6.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        NarrowToolChip(Icons.Rounded.AutoAwesome, "AI 管家", "AI 管家：对话问答与运行诊断", accent, tokens, onOpenAiAgent, onShowHint)
        NarrowToolChip(Icons.Rounded.Language, "浏览器", "独立浏览器：面板内嵌轻浏览", accent, tokens, onOpenBrowser, onShowHint)
        NarrowToolChip(Icons.Rounded.Folder, "文件", "文件工作区：浏览与预览本机文件", accent, tokens, onOpenFiles, onShowHint)
        NarrowToolChip(Icons.Rounded.Add, "添加", addHint, editTint, tokens, onOpenAdd, onShowHint, enabled = !layoutLocked)
        NarrowToolChip(Icons.Rounded.Edit, "编辑", editHint, editTint, tokens, onEnterEdit, onShowHint, enabled = !layoutLocked)
    }
}

@NonRestartableComposable @Composable
private fun NarrowQuickToolsInlineRow(
    accent: Color,
    tokens: PanelOverlayTokens,
    onOpenAiAgent: () -> Unit,
    onOpenBrowser: () -> Unit,
    onOpenFiles: () -> Unit,
    onShowHint: (String) -> Unit
) {
    Row(Modifier.padding(horizontal = 6.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        NarrowToolChip(Icons.Rounded.AutoAwesome, "AI 管家", "AI 管家：对话问答与运行诊断", accent, tokens, onOpenAiAgent, onShowHint)
        Box(Modifier.width(1.dp).height(18.dp).align(Alignment.CenterVertically).background(tokens.hairline))
        NarrowToolChip(Icons.Rounded.Language, "浏览器", "独立浏览器：面板内嵌轻浏览", accent, tokens, onOpenBrowser, onShowHint)
        Box(Modifier.width(1.dp).height(18.dp).align(Alignment.CenterVertically).background(tokens.hairline))
        NarrowToolChip(Icons.Rounded.Folder, "文件", "文件工作区：浏览与预览本机文件", accent, tokens, onOpenFiles, onShowHint)
    }
}

@NonRestartableComposable @Composable
private fun NarrowToolChip(
    icon: ImageVector,
    label: String,
    hint: String,
    accent: Color,
    tokens: PanelOverlayTokens,
    onClick: () -> Unit,
    onShowHint: (String) -> Unit,
    enabled: Boolean = true
) {
    Row(
        modifier = Modifier
            .heightIn(min = 36.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickableWithHint(hint = hint, onShowHint = onShowHint, enabled = enabled, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Icon(icon, null, tint = accent, modifier = Modifier.size(15.dp))
        Text(
            label,
            color = if (enabled) tokens.textPrimary else tokens.textDisabled,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium
        )
    }
}
