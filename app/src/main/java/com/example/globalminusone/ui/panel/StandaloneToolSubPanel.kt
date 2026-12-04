package com.example.globalminusone.ui.panel

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.operations.SubPanelKind
import com.example.globalminusone.system.ai.AiCaptureReturnTarget
import com.example.globalminusone.ui.panel.agent.AgentChatCallbacks
import com.example.globalminusone.ui.panel.agent.SelfAgentChatPanel
import com.example.globalminusone.ui.panel.agent.rememberAgentPanelPodLauncher
import com.example.globalminusone.ui.panel.cards.CardColorPalette
import com.example.globalminusone.ui.panel.cards.LocalCardColors
import com.example.globalminusone.ui.panel.file.FileBrowserPanel
import com.example.globalminusone.ui.panel.tools.AppUsageDetailPod
import com.example.globalminusone.ui.panel.tools.LiveSystemMonitorPod

/** Renders standalone full-width File Manager, Browser, Live Monitor, or App Usage inside a sub-panel. */
@Composable
internal fun StandaloneToolSubPanel(
    kind: SubPanelKind,
    repository: MinusOneRepository,
    browserSession: IndependentBrowserSession,
    isPanelOpen: Boolean,
    onHostInputAllow: (Boolean) -> Unit,
    onPopOutFloating: () -> Unit,
    onExitSubPanel: () -> Unit,
    onRequestClose: () -> Unit = onExitSubPanel
) {
    val basePalette = LocalPanelPalette.current
    val darkChrome = if (kind == SubPanelKind.BROWSER) browserSession.nightMode else basePalette.isDark
    val containerSurface = Color(if (darkChrome) 0xFF141619 else 0xFFF3F5F8)
    val effectivePalette = remember(kind, darkChrome, basePalette) {
        resolveToolSubPanelPalette(kind, darkChrome, basePalette)
    }
    val toolCardColors = remember(effectivePalette) {
        CardColorPalette(
            textPrimary = effectivePalette.textPrimary,
            textSecondary = effectivePalette.textSecondary,
            titleColor = effectivePalette.textPrimary,
            textPlaceholder = effectivePalette.textSecondary.copy(alpha = 0.65f),
            iconBackground = if (effectivePalette.isDark) Color.White.copy(alpha = 0.14f) else Color(0xFFF2F3F5),
            trackColor = if (effectivePalette.isDark) Color.White.copy(alpha = 0.20f) else Color(0xFFE5E6EB),
            accent = effectivePalette.accent
        )
    }
    CompositionLocalProvider(
        LocalPanelPalette provides effectivePalette,
        LocalCardColors provides toolCardColors
    ) {
        Surface(
            modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 4.dp),
            shape = RoundedCornerShape(14.dp),
            color = containerSurface,
            border = BorderStroke(0.75.dp, effectivePalette.cardBorder)
        ) {
            Column(Modifier.fillMaxSize()) {
                StandaloneToolSubPanelHeader(kind, effectivePalette, onPopOutFloating, onExitSubPanel)
                Box(Modifier.fillMaxWidth().weight(1f)) {
                    when (kind) {
                        SubPanelKind.BROWSER -> BrowserPanel(
                            browserSession,
                            visible = isPanelOpen,
                            onHostInputAllowed = onHostInputAllow,
                            onClose = onExitSubPanel
                        )
                        SubPanelKind.LIVE_MONITOR -> LiveSystemMonitorPod(repository, onRequestClose)
                        SubPanelKind.APP_USAGE -> AppUsageDetailPod(repository, onRequestClose)
                        SubPanelKind.AI_AGENT -> SelfAgentChatPanel(
                            repository = repository,
                            returnTarget = AiCaptureReturnTarget.PANEL_SUB_AI,
                            callbacks = AgentChatCallbacks(
                                onOpenPanelPod = rememberAgentPanelPodLauncher(repository, onRequestClose),
                                onBeforeCaptureLaunch = onRequestClose
                            )
                        )
                        else -> FileBrowserPanel(repository, compact = false, showCloseControl = false, onDismiss = onExitSubPanel)
                    }
                }
            }
        }
    }
}

private fun resolveToolSubPanelPalette(
    kind: SubPanelKind,
    darkChrome: Boolean,
    basePalette: PanelPalette
): PanelPalette {
    if (kind != SubPanelKind.BROWSER) {
        val isDark = basePalette.isDark
        return basePalette.copy(
            cardBackground = if (isDark) Color(0xFF1E222B) else Color(0xFFFFFFFF),
            cardBorder = if (isDark) Color(0xFF323946) else Color(0xFFDDE2EA)
        )
    }
    val cardBg = if (darkChrome) Color(0xFF1F2124) else Color(0xFFFFFFFF)
    val border = if (darkChrome) Color(0xFF3E4756) else Color(0xFFDDE2EA)
    val textMain = if (darkChrome) Color(0xFFF1F3F4) else Color(0xFF202124)
    val textSub = if (darkChrome) Color(0xFFBDC1C6) else Color(0xFF5F6368)
    val accentCol = if (darkChrome) Color(0xFF8AB4F8) else Color(0xFF246BCC)
    return basePalette.copy(
        isDark = darkChrome,
        cardBackground = cardBg,
        cardBorder = border,
        textPrimary = textMain,
        textSecondary = textSub,
        accent = accentCol
    )
}

@Composable
private fun StandaloneToolSubPanelHeader(
    kind: SubPanelKind,
    palette: PanelPalette,
    onPopOutFloating: () -> Unit,
    onExitSubPanel: () -> Unit
) {
    val headerTitle = when (kind) {
        SubPanelKind.BROWSER -> "独立浏览器子面板"
        SubPanelKind.FILE_MANAGER -> "独立文件管理子面板"
        SubPanelKind.LIVE_MONITOR -> "实时活动与功耗监控"
        SubPanelKind.APP_USAGE -> "应用使用排行与详情"
        SubPanelKind.AI_AGENT -> "AI 管家独立子面板"
        SubPanelKind.CARDS -> "卡片子面板"
    }
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = headerTitle,
            color = palette.textSecondary,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium
        )
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (kind == SubPanelKind.BROWSER || kind == SubPanelKind.FILE_MANAGER) {
                TextButton(onClick = onPopOutFloating) {
                    Text("切为悬浮小窗", fontSize = 11.sp, color = palette.accent)
                }
            }
            TextButton(onClick = onExitSubPanel) {
                Text("返回上级", fontSize = 11.sp, color = palette.textSecondary)
            }
        }
    }
}
