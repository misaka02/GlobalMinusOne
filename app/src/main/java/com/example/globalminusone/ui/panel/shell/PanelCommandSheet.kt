package com.example.globalminusone.ui.panel.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.data.PageLayoutType
import com.example.globalminusone.data.policy.PanelOpenPageMode
import com.example.globalminusone.data.resolvedModalMenuMs
import com.example.globalminusone.theme.GmoTypography
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.motion.overlayScrim
import com.example.globalminusone.ui.motion.overlaySheetMotion
import com.example.globalminusone.ui.panel.LocalPanelPalette
import com.example.globalminusone.ui.panel.PanelOverlayRadii
import com.example.globalminusone.ui.panel.PanelOverlayTokens
import com.example.globalminusone.ui.panel.currentPanelOverlayTokens
import com.example.globalminusone.ui.shared.GmoHairlineDivider
import com.example.globalminusone.ui.shared.GmoSectionCard
import com.example.globalminusone.ui.shared.GmoSegmentOption
import com.example.globalminusone.ui.shared.GmoSegmentedControl
import com.example.globalminusone.ui.shared.MicroHintBanner
import com.example.globalminusone.ui.shared.clickableWithHint
import com.example.globalminusone.ui.shared.rememberLongPressHintState

/** Modern 3-zone spatial command sheet replacing the legacy 9-key grid modal. */
@Composable
internal fun PanelCommandSheet(
    pages: List<PageConfig>,
    currentPageIndex: Int,
    layoutLocked: Boolean,
    panelOpenPageMode: PanelOpenPageMode,
    lockedOpenPageId: String,
    actions: PanelCommandSheetActions
) {
    val palette = LocalPanelPalette.current
    val tokens = currentPanelOverlayTokens(palette)
    val animMs = palette.themeConfig.resolvedModalMenuMs()
    val hintState = rememberLongPressHintState()

    Box(
        modifier = Modifier
            .fillMaxSize()
            .overlayScrim(Color.Black, 0.44f)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                actions.onDismiss()
            }
    ) {
        Surface(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .statusBarsPadding()
                .fillMaxWidth()
                .overlaySheetMotion()
                .clip(RoundedCornerShape(topStart = PanelOverlayRadii.Sheet, topEnd = PanelOverlayRadii.Sheet))
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
            color = tokens.sheetBg,
            border = null,
            shadowElevation = 12.dp,
            shape = RoundedCornerShape(topStart = PanelOverlayRadii.Sheet, topEnd = PanelOverlayRadii.Sheet)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                CommandSheetHandleAndHeader(
                    pageIndex = currentPageIndex,
                    pageCount = pages.size,
                    locked = layoutLocked,
                    tokens = tokens,
                    onEditLayout = actions.onToggleEditMode,
                    onDismiss = actions.onDismiss,
                    onShowHint = hintState::show
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    CommandPageDeckCard(
                        pages = pages,
                        currentPageIndex = currentPageIndex,
                        layoutLocked = layoutLocked,
                        panelOpenPageMode = panelOpenPageMode,
                        lockedOpenPageId = lockedOpenPageId,
                        tokens = tokens,
                        actions = actions,
                        onShowHint = hintState::show
                    )
                    CommandWorkspaceGrid(layoutLocked = layoutLocked, tokens = tokens, actions = actions)
                }
                Column(modifier = Modifier.fillMaxWidth()) {
                    MicroHintBanner(
                        activeHint = hintState.active,
                        animMs = animMs,
                        containerColor = tokens.surfaceCard,
                        borderColor = tokens.accentRing,
                        iconTint = tokens.accent,
                        textColor = tokens.textPrimary,
                        onDismiss = hintState::dismiss,
                        contentPadding = PaddingValues(bottom = 8.dp)
                    )
                    CommandBottomUtilityRow(tokens = tokens, actions = actions, onShowHint = hintState::show)
                }
            }
        }
    }
}

@NonRestartableComposable @Composable
private fun CommandSheetHandleAndHeader(
    pageIndex: Int,
    pageCount: Int,
    locked: Boolean,
    tokens: PanelOverlayTokens,
    onEditLayout: () -> Unit,
    onDismiss: () -> Unit,
    onShowHint: (String) -> Unit
) {
    val editBg = if (locked) tokens.surfaceControl else tokens.accentSoft
    val editTint = if (locked) tokens.textMuted else tokens.accentText
    val editHint = if (locked) "布局已锁定，请先在下方解锁后再进入编辑模式" else "进入可视化编辑模式，拖动卡片或调整面板尺寸"
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(
            Modifier.align(Alignment.CenterHorizontally).width(38.dp).height(4.dp).clip(CircleShape).background(tokens.surfaceTrack)
        )
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Column(Modifier.weight(1f)) {
                Text("面板控制中心", color = tokens.textPrimary, style = GmoTypography.sheetTitle)
                Text(
                    text = "第 ${pageIndex + 1} / $pageCount 页 · 点击页面直达 · 长按按钮查看说明",
                    color = tokens.textSecondary,
                    style = GmoTypography.numericValueCompact,
                    fontWeight = FontWeight.Normal
                )
            }
            Row(
                modifier = Modifier
                    .height(36.dp)
                    .clip(RoundedCornerShape(PanelOverlayRadii.Chip))
                    .background(editBg)
                    .clickableWithHint(hint = editHint, onShowHint = onShowHint, enabled = !locked, onClick = onEditLayout)
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(Icons.Rounded.Edit, null, tint = editTint, modifier = Modifier.size(14.dp))
                Text("编辑布局", color = editTint, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
            }
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .clickableWithHint(hint = "关闭面板控制中心", onShowHint = onShowHint, onClick = onDismiss),
                contentAlignment = Alignment.Center
            ) {
                Box(Modifier.size(30.dp).clip(CircleShape).background(tokens.surfaceCard), contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.Close, "关闭", tint = tokens.textSecondary, modifier = Modifier.size(16.dp))
                }
            }
        }
    }
}

@NonRestartableComposable @Composable
private fun CommandPageDeckCard(
    pages: List<PageConfig>,
    currentPageIndex: Int,
    layoutLocked: Boolean,
    panelOpenPageMode: PanelOpenPageMode,
    lockedOpenPageId: String,
    tokens: PanelOverlayTokens,
    actions: PanelCommandSheetActions,
    onShowHint: (String) -> Unit
) {
    val activePage = pages.getOrNull(currentPageIndex)
    val lockedPageId = if (panelOpenPageMode == PanelOpenPageMode.LOCKED_PAGE) lockedOpenPageId else ""
    val lockedHere = activePage != null && activePage.id == lockedPageId

    GmoSectionCard(contentSpacing = 10.dp) {
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            pages.forEachIndexed { idx, page ->
                PageDeckThumbCard(
                    index = idx,
                    page = page,
                    selected = idx == currentPageIndex,
                    pinnedDefault = page.id == lockedPageId,
                    tokens = tokens,
                    onClick = { actions.onNavigatePage(idx) }
                )
            }
            if (!layoutLocked) {
                PageDeckNewCard(tokens = tokens, onClick = actions.onNewPage)
            }
        }
        GmoHairlineDivider()
        CommandActivePageLayoutBar(
            activeLayout = activePage?.layoutType ?: PageLayoutType.FREE,
            layoutLocked = layoutLocked,
            onSelectLayoutType = actions.onSelectLayoutType,
            onShowHint = onShowHint
        )
        CommandActivePageActionBar(
            currentPageIndex = currentPageIndex,
            pageCount = pages.size,
            layoutLocked = layoutLocked,
            lockedHere = lockedHere,
            tokens = tokens,
            actions = actions,
            onShowHint = onShowHint
        )
        actions.foregroundBindLabel?.let { fgLabel ->
            ForegroundBindPageChip(fgLabel, actions.foregroundBoundHere, tokens, actions.onToggleBindForegroundApp, onShowHint)
        }
    }
}

@NonRestartableComposable @Composable
private fun ForegroundBindPageChip(
    fgLabel: String,
    boundHere: Boolean,
    tokens: PanelOverlayTokens,
    onToggle: () -> Unit,
    onShowHint: (String) -> Unit
) {
    val bindBg = if (boundHere) tokens.accentSoft else tokens.surfaceWell
    val bindFg = if (boundHere) tokens.accentText else tokens.textSecondary
    val bindText = if (boundHere) "已绑定「$fgLabel」默认打开此页 · 点此解除" else "绑定前台应用「$fgLabel」到此页"
    val bindShape = RoundedCornerShape(PanelOverlayRadii.Well)
    val ringMod = if (boundHere) Modifier.border(1.dp, tokens.accentRing, bindShape) else Modifier
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(36.dp)
            .clip(bindShape)
            .background(bindBg)
            .then(ringMod)
            .clickableWithHint(
                hint = "绑定后在「$fgLabel」内呼出负一屏时将自动跳转到本页（情景规则）",
                onShowHint = onShowHint,
                onClick = onToggle
            )
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(Icons.Rounded.Bolt, null, tint = bindFg, modifier = Modifier.size(14.dp))
        Text(bindText, fontSize = 11.sp, color = bindFg, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@NonRestartableComposable @Composable
private fun PageDeckThumbCard(
    index: Int,
    page: PageConfig,
    selected: Boolean,
    pinnedDefault: Boolean,
    tokens: PanelOverlayTokens,
    onClick: () -> Unit
) {
    val shortLayout = when (page.layoutType) {
        PageLayoutType.GRID -> "网格"
        PageLayoutType.FREE -> "自由"
        PageLayoutType.LINEAR -> "线性"
    }
    val shape = RoundedCornerShape(PanelOverlayRadii.Control)
    val bg = if (selected) tokens.accentSoft else tokens.surfaceWell
    val ringMod = if (selected) Modifier.border(1.dp, tokens.accentRing, shape) else Modifier
    val numColor = if (selected) tokens.accentText else tokens.textPrimary
    val nameWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
    Column(
        modifier = Modifier
            .widthIn(min = 86.dp, max = 128.dp)
            .clip(shape)
            .background(bg)
            .then(ringMod)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("P${index + 1}", style = GmoTypography.numericValueCompact, fontWeight = FontWeight.Bold, color = numColor)
            Text("· $shortLayout", fontSize = 10.sp, color = tokens.textSecondary)
            if (pinnedDefault) {
                Icon(Icons.Rounded.PushPin, "默认唤出", tint = tokens.accent, modifier = Modifier.size(11.dp))
            }
        }
        Text(
            text = page.name.ifBlank { "第 ${index + 1} 页" },
            fontSize = 11.5.sp,
            fontWeight = nameWeight,
            color = tokens.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@NonRestartableComposable @Composable
private fun PageDeckNewCard(tokens: PanelOverlayTokens, onClick: () -> Unit) {
    val shape = RoundedCornerShape(PanelOverlayRadii.Control)
    Column(
        modifier = Modifier
            .clip(shape)
            .background(tokens.surfaceWell)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Icon(Icons.Rounded.Add, "新建页", tint = tokens.accentText, modifier = Modifier.size(15.dp))
        Text("新建页", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = tokens.accentText)
    }
}

@Composable
private fun CommandActivePageLayoutBar(
    activeLayout: PageLayoutType,
    layoutLocked: Boolean,
    onSelectLayoutType: (PageLayoutType) -> Unit,
    onShowHint: (String) -> Unit
) {
    val lockHint = "布局已锁定，请先在下方解锁后再切换排版"
    val options = listOf(
        GmoSegmentOption(
            value = PageLayoutType.GRID,
            label = "网格",
            hint = if (layoutLocked) lockHint else "网格布局：按固定列数整齐排布图标与卡片",
            enabled = !layoutLocked
        ),
        GmoSegmentOption(
            value = PageLayoutType.FREE,
            label = "自由",
            hint = if (layoutLocked) lockHint else "自由布局：组件可任意拖动位置并独立调整宽高",
            enabled = !layoutLocked
        ),
        GmoSegmentOption(
            value = PageLayoutType.LINEAR,
            label = "线性",
            hint = if (layoutLocked) lockHint else "线性布局：单列纵向排布，适合大卡片与信息流",
            enabled = !layoutLocked
        )
    )
    GmoSegmentedControl(
        options = options,
        selected = activeLayout,
        onSelect = onSelectLayoutType,
        onShowHint = onShowHint
    )
}

private data class PageActionBarHints(
    val canReorderOrDelete: Boolean,
    val canMoveLeft: Boolean,
    val canMoveRight: Boolean,
    val deleteSuffix: String,
    val leftSuffix: String,
    val rightSuffix: String
)

private fun resolvePageActionBarHints(
    currentPageIndex: Int,
    pageCount: Int,
    layoutLocked: Boolean
): PageActionBarHints {
    val canReorderOrDelete = !layoutLocked && pageCount > 1
    val baseSuffix = when {
        layoutLocked -> "（当前已锁定布局）"
        pageCount <= 1 -> "（至少需要 2 页才可调整）"
        else -> ""
    }
    return PageActionBarHints(
        canReorderOrDelete = canReorderOrDelete,
        canMoveLeft = canReorderOrDelete && currentPageIndex > 0,
        canMoveRight = canReorderOrDelete && currentPageIndex < pageCount - 1,
        deleteSuffix = baseSuffix,
        leftSuffix = baseSuffix.ifEmpty { if (currentPageIndex <= 0) "（已在最左侧）" else "" },
        rightSuffix = baseSuffix.ifEmpty { if (currentPageIndex >= pageCount - 1) "（已在最右侧）" else "" }
    )
}

@NonRestartableComposable @Composable
private fun CommandActivePageActionBar(
    currentPageIndex: Int,
    pageCount: Int,
    layoutLocked: Boolean,
    lockedHere: Boolean,
    tokens: PanelOverlayTokens,
    actions: PanelCommandSheetActions,
    onShowHint: (String) -> Unit
) {
    val hints = resolvePageActionBarHints(currentPageIndex, pageCount, layoutLocked)
    val pinBg = if (lockedHere) tokens.accentSoft else tokens.surfaceWell
    val pinFg = if (lockedHere) tokens.accentText else tokens.textSecondary
    val pinLabel = if (lockedHere) "已锁定唤出 · 点此恢复" else "设为默认唤出页"
    val pinShape = RoundedCornerShape(PanelOverlayRadii.Well)
    val pinRing = if (lockedHere) Modifier.border(1.dp, tokens.accentRing, pinShape) else Modifier
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(
            modifier = Modifier
                .weight(1f)
                .height(36.dp)
                .clip(pinShape)
                .background(pinBg)
                .then(pinRing)
                .clickableWithHint(
                    hint = if (lockedHere) "恢复为记忆上次关闭前停留的页面" else "每次呼出负一屏时始终默认打开当前页",
                    onShowHint = onShowHint,
                    onClick = actions.onToggleLockOpenPage
                )
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(Icons.Rounded.PushPin, null, tint = pinFg, modifier = Modifier.size(13.dp))
            Text(pinLabel, fontSize = 11.sp, color = pinFg, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        SmallDeckIconChip(
            icon = Icons.Rounded.ArrowBack,
            desc = "左移页",
            hint = "将当前页顺序向左移动一位${hints.leftSuffix}",
            enabled = hints.canMoveLeft,
            tint = tokens.textPrimary,
            bg = tokens.surfaceControl,
            tokens = tokens,
            onClick = actions.onSwapPageLeft,
            onShowHint = onShowHint
        )
        SmallDeckIconChip(
            icon = Icons.Rounded.ArrowForward,
            desc = "右移页",
            hint = "将当前页顺序向右移动一位${hints.rightSuffix}",
            enabled = hints.canMoveRight,
            tint = tokens.textPrimary,
            bg = tokens.surfaceControl,
            tokens = tokens,
            onClick = actions.onSwapPageRight,
            onShowHint = onShowHint
        )
        SmallDeckIconChip(
            icon = Icons.Rounded.DeleteOutline,
            desc = "删除页",
            hint = "删除当前页及其卡片${hints.deleteSuffix}",
            enabled = hints.canReorderOrDelete,
            tint = tokens.destructive,
            bg = if (hints.canReorderOrDelete) tokens.destructiveSoft else tokens.surfaceWell,
            tokens = tokens,
            onClick = actions.onDeleteCurrentPage,
            onShowHint = onShowHint
        )
    }
}

@NonRestartableComposable @Composable
private fun SmallDeckIconChip(
    icon: ImageVector,
    desc: String,
    hint: String,
    enabled: Boolean,
    tint: Color,
    bg: Color,
    tokens: PanelOverlayTokens,
    onClick: () -> Unit,
    onShowHint: (String) -> Unit
) {
    val shape = RoundedCornerShape(PanelOverlayRadii.Well)
    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(shape)
            .background(bg)
            .clickableWithHint(hint = hint, onShowHint = onShowHint, enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, desc, tint = if (enabled) tint else tokens.textMuted, modifier = Modifier.size(16.dp))
    }
}
