package com.example.globalminusone.ui.panel.shell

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.LaunchedEffect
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
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.panel.PanelOverlayRadii
import com.example.globalminusone.ui.panel.PanelOverlayTokens
import com.example.globalminusone.ui.panel.PanelPalette
import com.example.globalminusone.ui.panel.panelOverlayTokens

/** Unified bottom thumb-zone dock replacing the legacy top bar and tiny footer page pill. */
@Suppress("LongParameterList")
@NonRestartableComposable
@Composable
internal fun PanelThumbDock(
    currentPageProvider: () -> Int,
    pages: List<PageConfig>,
    activeSide: TriggerSide,
    layoutLocked: Boolean,
    quickToolsExpanded: Boolean,
    onQuickToolsToggle: (Boolean) -> Unit,
    palette: PanelPalette,
    chromeAlpha: Float,
    onOpenCommandSheet: () -> Unit,
    onOpenBrowser: () -> Unit,
    onOpenFiles: () -> Unit,
    onOpenAddComponent: () -> Unit,
    onEnterEditMode: () -> Unit,
    onOpenAiAgent: () -> Unit = {}
) {
    val baseTokens = panelOverlayTokens(palette)
    val (dockStyle, tokens) = rememberDockTokens(palette, baseTokens)
    val latestQuickToolsToggle by rememberUpdatedState(onQuickToolsToggle)
    val dockReady by rememberUpdatedState(chromeAlpha >= 0.85f)
    fun guarded(action: () -> Unit): () -> Unit = { if (dockReady) action() }
    val realPage by remember(currentPageProvider, pages.size) {
        derivedStateOf { currentPageProvider().coerceIn(0, (pages.size - 1).coerceAtLeast(0)) }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 4.dp)
            .graphicsLayer { alpha = chromeAlpha }
    ) {
        val compactPrimary = computeThumbDockCompactPrimary(maxWidth.value)
        val inlineTools = !compactPrimary && computeThumbDockShowsInlineTools(maxWidth.value)
        val mirrored = resolveThumbDockMirrored(activeSide)
        LaunchedEffect(inlineTools, quickToolsExpanded) {
            if (inlineTools && quickToolsExpanded) latestQuickToolsToggle(false)
        }
        Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (!inlineTools && quickToolsExpanded) {
                NarrowPanelQuickToolsPopup(
                    mirrored = mirrored,
                    includeAddAndEdit = compactPrimary,
                    layoutLocked = layoutLocked,
                    accent = palette.accent,
                    tokens = tokens,
                    onDismiss = { onQuickToolsToggle(false) },
                    onOpenAiAgent = guarded { onQuickToolsToggle(false); onOpenAiAgent() },
                    onOpenBrowser = guarded { onQuickToolsToggle(false); onOpenBrowser() },
                    onOpenFiles = guarded { onQuickToolsToggle(false); onOpenFiles() },
                    onOpenAdd = guarded { onQuickToolsToggle(false); onOpenAddComponent() },
                    onEnterEdit = guarded { onQuickToolsToggle(false); onEnterEditMode() }
                )
            }
            ThumbDockBarSurface(
                realPage = realPage,
                pages = pages,
                mirrored = mirrored,
                compactPrimary = compactPrimary,
                inlineTools = inlineTools,
                quickToolsExpanded = quickToolsExpanded,
                layoutLocked = layoutLocked,
                accent = palette.accent,
                dockStyle = dockStyle,
                tokens = tokens,
                onOpenCommandSheet = guarded { onQuickToolsToggle(false); onOpenCommandSheet() },
                onOpenAiAgent = guarded { onQuickToolsToggle(false); onOpenAiAgent() },
                onOpenBrowser = guarded { onQuickToolsToggle(false); onOpenBrowser() },
                onOpenFiles = guarded { onQuickToolsToggle(false); onOpenFiles() },
                onTogglePopup = guarded { onQuickToolsToggle(!quickToolsExpanded) },
                onOpenAddComponent = guarded { onQuickToolsToggle(false); onOpenAddComponent() },
                onEnterEditMode = guarded { onQuickToolsToggle(false); onEnterEditMode() }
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
            fallbackSurfaceArgb = baseTokens.elevatedSurface.toArgb().toLong() and 0xFFFFFFFFL,
            isDarkPanel = palette.isDark,
            panelTextArgb = palette.textPrimary.toArgb().toLong() and 0xFFFFFFFFL
        )
    }
    val tokens = remember(baseTokens, style) {
        baseTokens.copy(
            elevatedSurface = Color(style.popupSurfaceArgb),
            chipBg = Color(style.pillBgArgb),
            border = Color(style.borderArgb),
            divider = Color(style.popupDividerArgb),
            textPrimary = Color(style.textPrimaryArgb),
            textSecondary = Color(style.textSecondaryArgb),
            textDisabled = Color(style.textDisabledArgb),
            isDark = style.isDarkDock
        )
    }
    return style to tokens
}

@Suppress("LongParameterList")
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
    onEnterEditMode: () -> Unit
) {
    val buttonSize = if (compactPrimary) 30.dp else 36.dp
    Surface(
        modifier = Modifier.fillMaxWidth().height(if (compactPrimary) 44.dp else 48.dp),
        shape = RoundedCornerShape(dockStyle.cornerRadiusDp.dp),
        color = Color(dockStyle.surfaceArgb),
        border = if (dockStyle.showBorder) BorderStroke(0.8.dp, Color(dockStyle.borderArgb)) else null,
        shadowElevation = dockStyle.shadowElevationDp.dp
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = if (compactPrimary) 4.dp else 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (compactPrimary) 2.dp else 4.dp)
        ) {
            if (mirrored) {
                ThumbPrimaryActionCluster(
                    layoutLocked, compactPrimary, buttonSize, tokens, onOpenAddComponent, onEnterEditMode, onOpenCommandSheet
                )
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    ThumbDockPagePill(realPage, pages, layoutLocked, compactPrimary, accent, tokens, onOpenCommandSheet)
                }
                ThumbQuickToolsCluster(
                    inlineTools, quickToolsExpanded, buttonSize, accent, tokens,
                    onOpenAiAgent, onOpenBrowser, onOpenFiles, onTogglePopup
                )
            } else {
                ThumbQuickToolsCluster(
                    inlineTools, quickToolsExpanded, buttonSize, accent, tokens,
                    onOpenAiAgent, onOpenBrowser, onOpenFiles, onTogglePopup
                )
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    ThumbDockPagePill(realPage, pages, layoutLocked, compactPrimary, accent, tokens, onOpenCommandSheet)
                }
                ThumbPrimaryActionCluster(
                    layoutLocked, compactPrimary, buttonSize, tokens, onOpenAddComponent, onEnterEditMode, onOpenCommandSheet
                )
            }
        }
    }
}

@Suppress("LongParameterList")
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
            .height(34.dp)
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
        border = BorderStroke(0.6.dp, tokens.border)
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
                fontSize = 11.5.sp,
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

@Suppress("LongParameterList")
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
    onTogglePopup: () -> Unit
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        if (inlineTools) {
            DockIconAction(Icons.Rounded.AutoAwesome, "AI 管家", accent, buttonSize, onOpenAiAgent)
            DockIconAction(Icons.Rounded.Language, "浏览器", accent, buttonSize, onOpenBrowser)
            DockIconAction(Icons.Rounded.Folder, "文件浏览", accent, buttonSize, onOpenFiles)
        } else {
            DockIconAction(
                icon = Icons.Rounded.MoreHoriz,
                contentDesc = "更多工具",
                tint = if (quickToolsExpanded) accent else tokens.textPrimary,
                buttonSize = buttonSize,
                onClick = onTogglePopup
            )
        }
    }
}

@Suppress("LongParameterList")
@NonRestartableComposable @Composable
private fun ThumbPrimaryActionCluster(
    layoutLocked: Boolean,
    compactPrimary: Boolean,
    buttonSize: androidx.compose.ui.unit.Dp,
    tokens: PanelOverlayTokens,
    onOpenAdd: () -> Unit,
    onEdit: () -> Unit,
    onMenu: () -> Unit
) {
    val editTint = if (layoutLocked) tokens.textDisabled else tokens.textPrimary
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        if (!compactPrimary) {
            DockIconAction(Icons.Rounded.Add, "添加组件", editTint, buttonSize, onOpenAdd)
            DockIconAction(Icons.Rounded.Edit, "编辑布局", editTint, buttonSize, onEdit)
        }
        DockIconAction(Icons.Rounded.Menu, "控制中心", tokens.textPrimary, buttonSize, onMenu)
    }
}

@NonRestartableComposable
@Composable
private fun DockIconAction(
    icon: ImageVector,
    contentDesc: String,
    tint: Color,
    buttonSize: androidx.compose.ui.unit.Dp,
    onClick: () -> Unit
) {
    IconButton(onClick = onClick, modifier = Modifier.size(buttonSize)) {
        Icon(icon, contentDescription = contentDesc, tint = tint, modifier = Modifier.size(18.dp))
    }
}

@Suppress("LongParameterList")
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
    onEnterEdit: () -> Unit
) {
    val editTint = if (layoutLocked) tokens.textDisabled else accent
    val align = if (mirrored) Arrangement.End else Arrangement.Start
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onDismiss() },
        horizontalArrangement = align
    ) {
        Surface(
            modifier = Modifier.clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
            shape = RoundedCornerShape(14.dp),
            color = tokens.elevatedSurface.copy(alpha = 0.96f),
            border = BorderStroke(0.8.dp, tokens.divider),
            shadowElevation = 6.dp
        ) {
            if (includeAddAndEdit) {
                Column(Modifier.padding(horizontal = 6.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    NarrowToolChip(Icons.Rounded.AutoAwesome, "AI 管家", accent, tokens, onOpenAiAgent)
                    NarrowToolChip(Icons.Rounded.Language, "浏览器", accent, tokens, onOpenBrowser)
                    NarrowToolChip(Icons.Rounded.Folder, "文件", accent, tokens, onOpenFiles)
                    NarrowToolChip(Icons.Rounded.Add, "添加", editTint, tokens, onOpenAdd)
                    NarrowToolChip(Icons.Rounded.Edit, "编辑", editTint, tokens, onEnterEdit)
                }
            } else {
                Row(Modifier.padding(horizontal = 6.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    NarrowToolChip(Icons.Rounded.AutoAwesome, "AI 管家", accent, tokens, onOpenAiAgent)
                    Box(Modifier.width(0.8.dp).height(20.dp).align(Alignment.CenterVertically).background(tokens.divider))
                    NarrowToolChip(Icons.Rounded.Language, "浏览器", accent, tokens, onOpenBrowser)
                    Box(Modifier.width(0.8.dp).height(20.dp).align(Alignment.CenterVertically).background(tokens.divider))
                    NarrowToolChip(Icons.Rounded.Folder, "文件", accent, tokens, onOpenFiles)
                }
            }
        }
    }
}

@NonRestartableComposable @Composable
private fun NarrowToolChip(
    icon: ImageVector,
    label: String,
    accent: Color,
    tokens: PanelOverlayTokens,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Icon(icon, null, tint = accent, modifier = Modifier.size(15.dp))
        Text(label, color = tokens.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
    }
}
