package com.example.globalminusone.ui.panel.shell

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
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
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.data.PageLayoutType
import com.example.globalminusone.data.policy.PanelOpenPageMode
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.motion.overlayScrim
import com.example.globalminusone.ui.motion.overlaySheetMotion
import com.example.globalminusone.ui.panel.LocalPanelPalette
import com.example.globalminusone.ui.panel.PanelOverlayRadii
import com.example.globalminusone.ui.panel.PanelOverlayTokens
import com.example.globalminusone.ui.panel.panelOverlayTokens

/** Modern 3-zone spatial command sheet replacing the legacy 9-key grid modal. */
@Composable
internal fun PanelCommandSheet(
    state: GlobalMinusOneState,
    currentPageIndex: Int,
    actions: PanelCommandSheetActions
) {
    val palette = LocalPanelPalette.current
    val tokens = panelOverlayTokens(palette)
    val layoutLocked = state.advancedConfig.layoutLocked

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
                .fillMaxWidth()
                .overlaySheetMotion()
                .clip(RoundedCornerShape(topStart = PanelOverlayRadii.Sheet, topEnd = PanelOverlayRadii.Sheet))
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
            color = tokens.sheetBg,
            border = BorderStroke(0.75.dp, tokens.border),
            shadowElevation = 12.dp,
            shape = RoundedCornerShape(topStart = PanelOverlayRadii.Sheet, topEnd = PanelOverlayRadii.Sheet)
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                CommandSheetHandleAndHeader(
                    pageIndex = currentPageIndex,
                    pageCount = state.pages.size,
                    locked = layoutLocked,
                    accent = palette.accent,
                    tokens = tokens,
                    onEditLayout = actions.onToggleEditMode,
                    onDismiss = actions.onDismiss
                )
                CommandPageDeckCard(
                    state = state,
                    currentPageIndex = currentPageIndex,
                    layoutLocked = layoutLocked,
                    accent = palette.accent,
                    tokens = tokens,
                    actions = actions
                )
                CommandWorkspaceGrid(layoutLocked = layoutLocked, accent = palette.accent, tokens = tokens, actions = actions)
                CommandBottomUtilityRow(accent = palette.accent, tokens = tokens, actions = actions)
            }
        }
    }
}

@NonRestartableComposable @Composable
private fun CommandSheetHandleAndHeader(
    pageIndex: Int,
    pageCount: Int,
    locked: Boolean,
    accent: Color,
    tokens: PanelOverlayTokens,
    onEditLayout: () -> Unit,
    onDismiss: () -> Unit
) {
    val editBg = if (locked) tokens.chipBg else accent.copy(alpha = 0.14f)
    val editBorder = if (locked) tokens.border else accent.copy(alpha = 0.45f)
    val editTint = if (locked) tokens.textDisabled else accent
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(
            Modifier.align(Alignment.CenterHorizontally).width(38.dp).height(4.dp).clip(CircleShape).background(tokens.handle)
        )
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Column(Modifier.weight(1f)) {
                Text("面板控制中心", color = tokens.textPrimary, fontSize = 15.5.sp, fontWeight = FontWeight.Bold)
                Text("第 ${pageIndex + 1} / $pageCount 页 · 点击页面卡片直达", color = tokens.textSecondary, fontSize = 11.5.sp)
            }
            Surface(
                onClick = onEditLayout,
                enabled = !locked,
                shape = RoundedCornerShape(PanelOverlayRadii.Chip),
                color = editBg,
                border = BorderStroke(0.6.dp, editBorder)
            ) {
                Row(
                    Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(Icons.Rounded.Edit, null, tint = editTint, modifier = Modifier.size(14.dp))
                    Text("编辑布局", color = editTint, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            Surface(onClick = onDismiss, shape = CircleShape, color = tokens.chipBg, modifier = Modifier.size(32.dp)) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.Close, "关闭", tint = tokens.textSecondary, modifier = Modifier.size(16.dp))
                }
            }
        }
    }
}

@NonRestartableComposable @Composable
private fun CommandPageDeckCard(
    state: GlobalMinusOneState,
    currentPageIndex: Int,
    layoutLocked: Boolean,
    accent: Color,
    tokens: PanelOverlayTokens,
    actions: PanelCommandSheetActions
) {
    val activePage = state.pages.getOrNull(currentPageIndex)
    val lockedPageId = if (state.advancedConfig.panelOpenPageMode == PanelOpenPageMode.LOCKED_PAGE) {
        state.advancedConfig.lockedOpenPageId
    } else {
        ""
    }
    val lockedHere = activePage != null && activePage.id == lockedPageId

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(PanelOverlayRadii.Card),
        color = tokens.elevatedSurface,
        border = BorderStroke(0.8.dp, tokens.border)
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                state.pages.forEachIndexed { idx, page ->
                    PageDeckThumbCard(
                        index = idx,
                        page = page,
                        selected = idx == currentPageIndex,
                        pinnedDefault = page.id == lockedPageId,
                        accent = accent,
                        tokens = tokens,
                        onClick = { actions.onNavigatePage(idx) }
                    )
                }
                if (!layoutLocked) {
                    PageDeckNewCard(accent = accent, tokens = tokens, onClick = actions.onNewPage)
                }
            }
            HorizontalDivider(thickness = 0.6.dp, color = tokens.divider)
            CommandActivePageLayoutBar(
                activeLayout = activePage?.layoutType ?: PageLayoutType.FREE,
                layoutLocked = layoutLocked,
                accent = accent,
                tokens = tokens,
                onSelectLayoutType = actions.onSelectLayoutType
            )
            CommandActivePageActionBar(
                pageCount = state.pages.size,
                layoutLocked = layoutLocked,
                lockedHere = lockedHere,
                accent = accent,
                tokens = tokens,
                actions = actions
            )
            actions.foregroundBindLabel?.let { fgLabel ->
                ForegroundBindPageChip(fgLabel, actions.foregroundBoundHere, accent, tokens, actions.onToggleBindForegroundApp)
            }
        }
    }
}

@NonRestartableComposable @Composable
private fun ForegroundBindPageChip(
    fgLabel: String,
    boundHere: Boolean,
    accent: Color,
    tokens: PanelOverlayTokens,
    onToggle: () -> Unit
) {
    val bindBg = if (boundHere) accent.copy(alpha = 0.16f) else tokens.cardBg
    val bindBorder = if (boundHere) accent.copy(alpha = 0.5f) else tokens.border
    val bindFg = if (boundHere) accent else tokens.textSecondary
    val bindText = if (boundHere) "已绑定「$fgLabel」默认打开此页 · 点此解除" else "绑定前台应用「$fgLabel」到此页"
    Surface(
        onClick = onToggle,
        modifier = Modifier.fillMaxWidth().height(34.dp),
        shape = RoundedCornerShape(10.dp),
        color = bindBg,
        border = BorderStroke(0.6.dp, bindBorder)
    ) {
        Row(
            Modifier.padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(Icons.Rounded.Bolt, null, tint = bindFg, modifier = Modifier.size(14.dp))
            Text(bindText, fontSize = 11.sp, color = bindFg, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@NonRestartableComposable @Composable
private fun PageDeckThumbCard(
    index: Int,
    page: PageConfig,
    selected: Boolean,
    pinnedDefault: Boolean,
    accent: Color,
    tokens: PanelOverlayTokens,
    onClick: () -> Unit
) {
    val shortLayout = when (page.layoutType) {
        PageLayoutType.GRID -> "网格"
        PageLayoutType.FREE -> "自由"
        PageLayoutType.LINEAR -> "线性"
    }
    val bg = if (selected) accent.copy(alpha = 0.14f) else tokens.cardBg
    val border = if (selected) accent else tokens.border
    val borderWidth = if (selected) 1.2.dp else 0.7.dp
    val numColor = if (selected) accent else tokens.textPrimary
    val nameWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
    Surface(
        onClick = onClick,
        modifier = Modifier.widthIn(min = 86.dp, max = 128.dp),
        shape = RoundedCornerShape(12.dp),
        color = bg,
        border = BorderStroke(borderWidth, border)
    ) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("P${index + 1}", fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = numColor)
                Text("· $shortLayout", fontSize = 10.sp, color = tokens.textSecondary)
                if (pinnedDefault) {
                    Icon(Icons.Rounded.PushPin, "默认唤出", tint = accent, modifier = Modifier.size(11.dp))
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
}

@NonRestartableComposable @Composable
private fun PageDeckNewCard(accent: Color, tokens: PanelOverlayTokens, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = tokens.chipBg,
        border = BorderStroke(0.7.dp, tokens.border)
    ) {
        Column(
            Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Icon(Icons.Rounded.Add, "新建页", tint = accent, modifier = Modifier.size(15.dp))
            Text("新建页", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = accent)
        }
    }
}

@NonRestartableComposable @Composable
private fun CommandActivePageLayoutBar(
    activeLayout: PageLayoutType,
    layoutLocked: Boolean,
    accent: Color,
    tokens: PanelOverlayTokens,
    onSelectLayoutType: (PageLayoutType) -> Unit
) {
    val choices = listOf(PageLayoutType.GRID to "网格", PageLayoutType.FREE to "自由", PageLayoutType.LINEAR to "线性")
    Surface(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp), color = tokens.chipBg) {
        Row(Modifier.fillMaxWidth().padding(3.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            choices.forEach { (type, label) ->
                LayoutSegmentChip(
                    label = label,
                    active = type == activeLayout,
                    enabled = !layoutLocked,
                    accent = accent,
                    tokens = tokens,
                    onClick = { onSelectLayoutType(type) },
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@NonRestartableComposable @Composable
private fun LayoutSegmentChip(
    label: String,
    active: Boolean,
    enabled: Boolean,
    accent: Color,
    tokens: PanelOverlayTokens,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bg = if (active) accent else Color.Transparent
    val fg = if (active) Color.White else tokens.textSecondary
    val weight = if (active) FontWeight.Bold else FontWeight.Medium
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.height(30.dp),
        shape = RoundedCornerShape(8.dp),
        color = bg
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(label, fontSize = 11.5.sp, fontWeight = weight, color = fg)
        }
    }
}

@NonRestartableComposable @Composable
private fun CommandActivePageActionBar(
    pageCount: Int,
    layoutLocked: Boolean,
    lockedHere: Boolean,
    accent: Color,
    tokens: PanelOverlayTokens,
    actions: PanelCommandSheetActions
) {
    val canReorderOrDelete = !layoutLocked && pageCount > 1
    val pinBg = if (lockedHere) accent.copy(alpha = 0.16f) else tokens.cardBg
    val pinBorder = if (lockedHere) accent.copy(alpha = 0.5f) else tokens.border
    val pinFg = if (lockedHere) accent else tokens.textSecondary
    val pinLabel = if (lockedHere) "已锁定唤出 · 点此恢复" else "设为默认唤出页"
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Surface(
            onClick = actions.onToggleLockOpenPage,
            modifier = Modifier.weight(1f).height(34.dp),
            shape = RoundedCornerShape(10.dp),
            color = pinBg,
            border = BorderStroke(0.6.dp, pinBorder)
        ) {
            Row(
                Modifier.padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(Icons.Rounded.PushPin, null, tint = pinFg, modifier = Modifier.size(13.dp))
                Text(pinLabel, fontSize = 11.sp, color = pinFg, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        SmallDeckIconChip(Icons.Rounded.ArrowBack, "左移页", canReorderOrDelete, tokens.textPrimary, tokens, actions.onSwapPageLeft)
        SmallDeckIconChip(Icons.Rounded.ArrowForward, "右移页", canReorderOrDelete, tokens.textPrimary, tokens, actions.onSwapPageRight)
        SmallDeckIconChip(
            Icons.Rounded.DeleteOutline, "删除页", canReorderOrDelete, tokens.danger, tokens, actions.onDeleteCurrentPage
        )
    }
}

@NonRestartableComposable @Composable
private fun SmallDeckIconChip(
    icon: ImageVector,
    desc: String,
    enabled: Boolean,
    tint: Color,
    tokens: PanelOverlayTokens,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.size(34.dp),
        shape = RoundedCornerShape(10.dp),
        color = tokens.cardBg,
        border = BorderStroke(0.6.dp, tokens.border)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(icon, desc, tint = if (enabled) tint else tokens.textDisabled, modifier = Modifier.size(16.dp))
        }
    }
}
