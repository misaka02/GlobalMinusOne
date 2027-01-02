package com.example.globalminusone.ui.panel.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.data.operations.SubPanelConfig
import com.example.globalminusone.data.policy.PanelOpenPageMode
import com.example.globalminusone.data.style.GmoMetricsDp
import com.example.globalminusone.data.updateSubPanelTheme
import com.example.globalminusone.theme.GmoColors
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.theme.GmoTypography
import com.example.globalminusone.ui.panel.PanelConfirmDialog
import com.example.globalminusone.ui.panel.shell.LocalInspectorHintHandler
import com.example.globalminusone.ui.shared.GmoCompactSwitch
import com.example.globalminusone.ui.shared.GmoConfirmSpec
import com.example.globalminusone.ui.shared.GmoHairlineDivider
import com.example.globalminusone.ui.shared.GmoSectionCaption
import com.example.globalminusone.ui.shared.GmoSectionCard
import com.example.globalminusone.ui.shared.GmoSegmentOption
import com.example.globalminusone.ui.shared.GmoSegmentedControl
import com.example.globalminusone.ui.shared.gmoDragPeekChromeFade

@NonRestartableComposable
@Composable
internal fun SubPanelStartupAndThemeOverrideSection(
    subPanel: SubPanelConfig,
    ownedPages: List<Pair<Int, PageConfig>>,
    repository: MinusOneRepository,
    mutateSubPanel: (String, (SubPanelConfig) -> SubPanelConfig) -> Boolean = { _, fn -> repository.updateSubPanel(subPanel.id, fn) }
) {
    val colors = GmoTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        GmoSectionCaption(title = "独立主题与启动页")
        GmoSectionCard(colors = colors) {
            SubPanelFullThemeToggleRow(subPanel, repository, colors, mutateSubPanel)
            if (subPanel.landscapeGeometryOverride != null) {
                GmoHairlineDivider(colors = colors)
                SubPanelLandscapeResetRow(subPanel.id, colors, mutateSubPanel)
            }
            GmoHairlineDivider(colors = colors)
            SubPanelOpenPageModeSelector(subPanel, ownedPages, colors, mutateSubPanel)
        }
    }
}

@Composable
private fun SubPanelFullThemeToggleRow(
    subPanel: SubPanelConfig,
    repository: MinusOneRepository,
    colors: GmoColors,
    mutateSubPanel: (String, (SubPanelConfig) -> SubPanelConfig) -> Boolean
) {
    val context = LocalContext.current
    val active = subPanel.themeOverride != null && !subPanel.inheritAppearance
    var confirmDisableTheme by remember(subPanel.id) { mutableStateOf(false) }
    val subtitle = if (subPanel.themeOverride != null) {
        "已启用独立主题，可在「全局外观」单独调节配色、模糊与动效"
    } else {
        "开启后拷贝主面板全套主题，与主面板互不干扰"
    }
    Row(
        modifier = Modifier.fillMaxWidth().gmoDragPeekChromeFade(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text("独立完整外观主题", style = GmoTypography.rowLabel, color = colors.textPrimary)
            Text(subtitle, style = GmoTypography.hint, color = colors.textMuted)
        }
        GmoCompactSwitch(
            checked = active,
            onCheckedChange = { enable ->
                if (enable) {
                    reportSubPanelWriteFailure(
                        context,
                        repository.updateSubPanelTheme(subPanel.id) { it },
                        "开启独立外观主题"
                    )
                } else {
                    confirmDisableTheme = true
                }
            },
            onShowHint = LocalInspectorHintHandler.current,
            colors = colors
        )
    }
    if (confirmDisableTheme) {
        PanelConfirmDialog(
            spec = GmoConfirmSpec(
                title = "关闭独立外观主题？",
                message = "关闭后将清除该子面板已配置的独立主题参数，并恢复继承主面板外观。",
                confirmLabel = "确认关闭",
                destructive = true,
                onConfirm = {
                    mutateSubPanel("关闭独立外观主题") { it.copy(inheritAppearance = true, themeOverride = null) }
                }
            ),
            onDismiss = { confirmDisableTheme = false }
        )
    }
}

@Composable
private fun SubPanelLandscapeResetRow(
    subPanelId: String,
    colors: GmoColors,
    mutateSubPanel: (String, (SubPanelConfig) -> SubPanelConfig) -> Boolean
) {
    var confirmReset by remember(subPanelId) { mutableStateOf(false) }
    Row(
        modifier = Modifier.fillMaxWidth().gmoDragPeekChromeFade(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("已保存横屏独立位置与尺寸", style = GmoTypography.hint, color = colors.accentText)
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(GmoMetricsDp.PILL_RADIUS.dp))
                .background(colors.surfaceControl)
                .clickable { confirmReset = true }
                .padding(horizontal = 8.dp, vertical = 4.dp)
        ) {
            Text("重置横屏尺寸", fontSize = 11.sp, fontWeight = FontWeight.Medium, color = colors.textPrimary)
        }
    }
    if (confirmReset) {
        PanelConfirmDialog(
            spec = GmoConfirmSpec(
                title = "重置横屏独立尺寸？",
                message = "将清除该子面板单独保存的横屏位置与宽高，恢复横屏自适应。",
                confirmLabel = "确认重置",
                destructive = true,
                onConfirm = {
                    mutateSubPanel("重置横屏尺寸") { it.copy(landscapeGeometryOverride = null) }
                }
            ),
            onDismiss = { confirmReset = false }
        )
    }
}

@NonRestartableComposable
@Composable
private fun SubPanelOpenPageModeSelector(
    subPanel: SubPanelConfig,
    ownedPages: List<Pair<Int, PageConfig>>,
    colors: GmoColors,
    mutateSubPanel: (String, (SubPanelConfig) -> SubPanelConfig) -> Boolean
) {
    val options = remember {
        listOf(
            GmoSegmentOption(PanelOpenPageMode.LAST_VISITED, "记住上次页面"),
            GmoSegmentOption(PanelOpenPageMode.LOCKED_PAGE, "固定启动页")
        )
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("独立入口启动页策略", style = GmoTypography.rowLabel, color = colors.textPrimary)
        GmoSegmentedControl(
            options = options,
            selected = subPanel.openPageMode,
            onSelect = { mode ->
                mutateSubPanel("保存启动页策略") { cur ->
                    val fallback = ownedPages.firstOrNull()?.second?.id.orEmpty()
                    cur.copy(openPageMode = mode, lockedOpenPageId = cur.lockedOpenPageId.ifBlank { fallback })
                }
            },
            onShowHint = LocalInspectorHintHandler.current,
            colors = colors
        )
        if (subPanel.openPageMode == PanelOpenPageMode.LOCKED_PAGE && ownedPages.isNotEmpty()) {
            SubPanelLockedPageChipsRow(subPanel, ownedPages, colors, mutateSubPanel)
        }
    }
}

@NonRestartableComposable
@Composable
private fun SubPanelLockedPageChipsRow(
    subPanel: SubPanelConfig,
    ownedPages: List<Pair<Int, PageConfig>>,
    colors: GmoColors,
    mutateSubPanel: (String, (SubPanelConfig) -> SubPanelConfig) -> Boolean
) {
    Row(
        modifier = Modifier.fillMaxWidth().gmoDragPeekChromeFade(),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        ownedPages.take(4).forEachIndexed { idx, (_, page) ->
            val chosen = subPanel.lockedOpenPageId == page.id || (subPanel.lockedOpenPageId.isBlank() && idx == 0)
            SubPanelLockedPageChip(
                label = page.name.ifBlank { "第${idx + 1}页" },
                chosen = chosen,
                colors = colors,
                modifier = Modifier.weight(1f),
                onClick = { mutateSubPanel("保存固定启动页") { it.copy(lockedOpenPageId = page.id) } }
            )
        }
    }
}

@NonRestartableComposable
@Composable
private fun SubPanelLockedPageChip(
    label: String,
    chosen: Boolean,
    colors: GmoColors,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(GmoMetricsDp.PILL_RADIUS.dp)
    val ringMod = if (chosen) Modifier.border(1.dp, colors.accentRing, shape) else Modifier
    Box(
        modifier = modifier
            .heightIn(min = 32.dp)
            .clip(shape)
            .background(if (chosen) colors.accentSoft else colors.surfaceWell)
            .then(ringMod)
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            fontSize = 11.sp,
            fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            color = if (chosen) colors.accentText else colors.textSecondary
        )
    }
}
