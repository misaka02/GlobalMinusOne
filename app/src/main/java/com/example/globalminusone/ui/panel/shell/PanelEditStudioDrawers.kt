package com.example.globalminusone.ui.panel.shell

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.PageLayoutType
import com.example.globalminusone.ui.panel.PanelOverlayTokens

@Suppress("LongParameterList")
@Composable
internal fun EditStudioDrawerPanel(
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
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = surfaceColor,
        border = BorderStroke(0.8.dp, tokens.border),
        shadowElevation = 6.dp
    ) {
        Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (drawer == EditStudioDrawer.PAGE) {
                EditPageDrawerContent(studioState, accent, tokens, actions, onCloseDrawer)
            } else {
                EditCanvasDrawerContent(studioState, dockTop, accent, tokens, actions, onToggleDock, onCloseDrawer)
            }
        }
    }
}

@Composable
private fun EditPageDrawerContent(
    studioState: EditStudioState,
    accent: Color,
    tokens: PanelOverlayTokens,
    actions: EditStudioActions,
    onCloseDrawer: () -> Unit
) {
    val modes = listOf(PageLayoutType.GRID to "网格", PageLayoutType.FREE to "自由", PageLayoutType.LINEAR to "线性")
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            modes.forEach { (mode, label) ->
                val active = studioState.layoutType == mode
                val bg = if (active) accent else tokens.chipBg
                val fg = if (active) Color.White else tokens.textPrimary
                Surface(
                    onClick = { actions.onSelectLayoutType(mode) },
                    modifier = Modifier.weight(1f).height(32.dp),
                    shape = RoundedCornerShape(9.dp),
                    color = bg
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(label, color = fg, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            actions.onCompactGrid?.let { compact ->
                StudioDrawerChip("整理空位", false, accent, tokens, compact, Modifier.weight(1f))
            }
            StudioDrawerChip("+ 新建页", false, accent, tokens, { onCloseDrawer(); actions.onNewPage() }, Modifier.weight(1f))
        }
    }
}

@Suppress("LongParameterList")
@Composable
private fun EditCanvasDrawerContent(
    studioState: EditStudioState,
    dockTop: Boolean,
    accent: Color,
    tokens: PanelOverlayTokens,
    actions: EditStudioActions,
    onToggleDock: () -> Unit,
    onCloseDrawer: () -> Unit
) {
    val dockLabel = if (dockTop) "工具条置底" else "工具条置顶"
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            StudioDrawerChip(
                "拖动边框", studioState.panelGeometryActive, accent, tokens,
                { onCloseDrawer(); actions.onPanelGeometry() }, Modifier.weight(1f)
            )
            StudioDrawerChip(
                "精确数值", false, accent, tokens,
                { onCloseDrawer(); actions.onPanelNumbers() }, Modifier.weight(1f)
            )
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            StudioDrawerChip(
                "边缘触发", studioState.triggerZoneActive, accent, tokens,
                { onCloseDrawer(); actions.onTriggerZone() }, Modifier.weight(1f)
            )
            StudioDrawerChip(dockLabel, false, accent, tokens, onToggleDock, Modifier.weight(1f))
        }
    }
}

@Composable
private fun StudioDrawerChip(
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
    Surface(
        onClick = onClick,
        modifier = modifier.height(34.dp),
        shape = RoundedCornerShape(9.dp),
        color = bg,
        border = BorderStroke(0.6.dp, borderColor)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(label, color = fg, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
        }
    }
}
