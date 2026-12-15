package com.example.globalminusone.ui.panel.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.data.operations.SubPanelConfig
import com.example.globalminusone.data.policy.PanelOpenPageMode
import com.example.globalminusone.data.updateSubPanelTheme
import com.example.globalminusone.ui.panel.PanelOverlayTokens

@NonRestartableComposable
@Composable
internal fun SubPanelStartupAndThemeOverrideSection(
    subPanel: SubPanelConfig,
    ownedPages: List<Pair<Int, PageConfig>>,
    repository: MinusOneRepository,
    accent: Color,
    tokens: PanelOverlayTokens
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SubPanelFullThemeToggleRow(subPanel, repository, tokens)
        if (subPanel.landscapeGeometryOverride != null) {
            SubPanelLandscapeResetRow(subPanel.id, repository, accent)
        }
        SubPanelOpenPageModeSelector(subPanel, ownedPages, repository, accent, tokens)
    }
}

@NonRestartableComposable
@Composable
private fun SubPanelFullThemeToggleRow(
    subPanel: SubPanelConfig,
    repository: MinusOneRepository,
    tokens: PanelOverlayTokens
) {
    val active = subPanel.themeOverride != null && !subPanel.inheritAppearance
    val subtitle = if (subPanel.themeOverride != null) {
        "已启用独立主题，可通过「全局外观」单独调节配色、模糊与动效"
    } else {
        "开启后拷贝当前主面板全套主题，与主面板完全独立"
    }
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text("独立完整外观主题", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = tokens.textPrimary)
            Text(subtitle, fontSize = 11.sp, color = tokens.textSecondary)
        }
        Switch(
            checked = active,
            onCheckedChange = { enable ->
                if (enable) repository.updateSubPanelTheme(subPanel.id) { it }
                else repository.updateSubPanel(subPanel.id) { it.copy(inheritAppearance = true, themeOverride = null) }
            }
        )
    }
}

@NonRestartableComposable
@Composable
private fun SubPanelLandscapeResetRow(
    subPanelId: String,
    repository: MinusOneRepository,
    accent: Color
) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("已保存横屏独立位置与尺寸", fontSize = 11.5.sp, color = accent)
        TextButton(onClick = {
            repository.updateSubPanel(subPanelId) { it.copy(landscapeGeometryOverride = null) }
        }) { Text("重置横屏尺寸", fontSize = 11.sp) }
    }
}

@NonRestartableComposable
@Composable
private fun SubPanelOpenPageModeSelector(
    subPanel: SubPanelConfig,
    ownedPages: List<Pair<Int, PageConfig>>,
    repository: MinusOneRepository,
    accent: Color,
    tokens: PanelOverlayTokens
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("独立入口启动页策略", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = tokens.textPrimary)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(
                PanelOpenPageMode.LAST_VISITED to "记住上次页面",
                PanelOpenPageMode.LOCKED_PAGE to "固定启动页"
            ).forEach { (mode, label) ->
                val selected = subPanel.openPageMode == mode
                Box(
                    Modifier.weight(1f).clip(RoundedCornerShape(8.dp))
                        .background(if (selected) accent else tokens.chipBg)
                        .clickable {
                            repository.updateSubPanel(subPanel.id) { cur ->
                                val fallback = ownedPages.firstOrNull()?.second?.id.orEmpty()
                                cur.copy(openPageMode = mode, lockedOpenPageId = cur.lockedOpenPageId.ifBlank { fallback })
                            }
                        }
                        .padding(vertical = 7.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(label, fontSize = 11.sp, color = if (selected) Color.White else tokens.textPrimary)
                }
            }
        }
        if (subPanel.openPageMode == PanelOpenPageMode.LOCKED_PAGE && ownedPages.isNotEmpty()) {
            SubPanelLockedPageChipsRow(subPanel, ownedPages, repository, accent, tokens)
        }
    }
}

@NonRestartableComposable
@Composable
private fun SubPanelLockedPageChipsRow(
    subPanel: SubPanelConfig,
    ownedPages: List<Pair<Int, PageConfig>>,
    repository: MinusOneRepository,
    accent: Color,
    tokens: PanelOverlayTokens
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        ownedPages.take(4).forEachIndexed { idx, (_, page) ->
            val chosen = subPanel.lockedOpenPageId == page.id || (subPanel.lockedOpenPageId.isBlank() && idx == 0)
            Box(
                Modifier.weight(1f).clip(RoundedCornerShape(8.dp))
                    .background(if (chosen) accent.copy(alpha = 0.14f) else tokens.chipBg)
                    .border(0.8.dp, if (chosen) accent else tokens.border, RoundedCornerShape(8.dp))
                    .clickable { repository.updateSubPanel(subPanel.id) { it.copy(lockedOpenPageId = page.id) } }
                    .padding(horizontal = 6.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    page.name.ifBlank { "第${idx + 1}页" },
                    fontSize = 10.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = if (chosen) accent else tokens.textPrimary
                )
            }
        }
    }
}
