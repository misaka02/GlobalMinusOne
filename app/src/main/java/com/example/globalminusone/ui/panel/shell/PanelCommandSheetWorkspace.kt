package com.example.globalminusone.ui.panel.shell

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.panel.PanelOverlayRadii
import com.example.globalminusone.ui.panel.PanelOverlayTokens

@Immutable
private data class CommandTileSpec(
    val icon: ImageVector,
    val title: String,
    val subtitle: String,
    val active: Boolean = false,
    val enabled: Boolean = true,
    val onClick: () -> Unit
)

@NonRestartableComposable @Composable
internal fun CommandWorkspaceGrid(
    layoutLocked: Boolean,
    accent: Color,
    tokens: PanelOverlayTokens,
    actions: PanelCommandSheetActions
) {
    val rows = listOf(
        listOf(
            CommandTileSpec(
                Icons.Rounded.Add,
                "添加卡片",
                if (layoutLocked) "已锁定布局" else "应用/小部件/工具",
                enabled = !layoutLocked,
                onClick = actions.onOpenAddComponent
            ),
            CommandTileSpec(Icons.Rounded.Palette, "主题与画布", "色板/透明/转场", onClick = actions.onOpenThemeAppearance)
        ),
        listOf(
            CommandTileSpec(Icons.Rounded.Tune, "面板尺寸与位置", "宽高比例与停靠", onClick = actions.onOpenPanelSize),
            CommandTileSpec(
                Icons.Rounded.Lock,
                if (layoutLocked) "布局已锁定" else "锁定布局",
                if (layoutLocked) "点此恢复编辑" else "防误触保护",
                active = layoutLocked,
                onClick = actions.onToggleLayoutLock
            )
        )
    )
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        rows.forEach { pair ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pair.forEach { spec ->
                    CommandTile(spec = spec, accent = accent, tokens = tokens, modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@NonRestartableComposable @Composable
private fun CommandTile(
    spec: CommandTileSpec,
    accent: Color,
    tokens: PanelOverlayTokens,
    modifier: Modifier = Modifier
) {
    val bg = if (spec.active) accent.copy(alpha = 0.14f) else tokens.elevatedSurface
    val border = if (spec.active) accent.copy(alpha = 0.48f) else tokens.border
    val fg = when {
        !spec.enabled -> tokens.textDisabled
        spec.active -> accent
        else -> tokens.textPrimary
    }
    Surface(
        onClick = spec.onClick,
        enabled = spec.enabled,
        modifier = modifier,
        shape = RoundedCornerShape(PanelOverlayRadii.Control),
        color = bg,
        border = BorderStroke(0.75.dp, border)
    ) {
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(spec.icon, null, tint = if (spec.enabled) accent else tokens.textDisabled, modifier = Modifier.size(19.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    spec.title,
                    color = fg,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    spec.subtitle,
                    color = if (spec.enabled) tokens.textSecondary else tokens.textDisabled,
                    fontSize = 10.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@NonRestartableComposable @Composable
internal fun CommandBottomUtilityRow(accent: Color, tokens: PanelOverlayTokens, actions: PanelCommandSheetActions) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        UtilityChip(Icons.Rounded.AutoAwesome, "AI", accent, tokens, actions.onOpenAiAgent, Modifier.weight(1f))
        UtilityChip(Icons.Rounded.Folder, "文件", accent, tokens, actions.onOpenFileBrowser, Modifier.weight(1f))
        UtilityChip(Icons.Rounded.Language, "浏览器", accent, tokens, actions.onOpenBrowser, Modifier.weight(1f))
        UtilityChip(Icons.Rounded.VisibilityOff, "停60s", tokens.textSecondary, tokens, actions.onTempDisable, Modifier.weight(1f))
        UtilityChip(Icons.Rounded.Settings, "设置", accent, tokens, actions.onOpenSettings, Modifier.weight(1f))
    }
}

@NonRestartableComposable @Composable
private fun UtilityChip(
    icon: ImageVector,
    label: String,
    tint: Color,
    tokens: PanelOverlayTokens,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        modifier = modifier.heightIn(min = 38.dp),
        shape = RoundedCornerShape(PanelOverlayRadii.Chip),
        color = tokens.chipBg,
        border = BorderStroke(0.6.dp, tokens.border)
    ) {
        Row(
            Modifier.padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally)
        ) {
            Icon(icon, null, tint = tint, modifier = Modifier.size(14.dp))
            Text(
                label,
                color = tokens.textPrimary,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
