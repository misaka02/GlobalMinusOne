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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.data.operations.SubPanelKind
import com.example.globalminusone.data.style.GmoMetricsDp
import com.example.globalminusone.system.ai.AiCaptureReturnTarget
import com.example.globalminusone.theme.GlobalMinusOneTheme
import com.example.globalminusone.ui.panel.agent.AgentChatCallbacks
import com.example.globalminusone.ui.panel.agent.AgentHostCloseBridge
import com.example.globalminusone.ui.panel.agent.SelfAgentChatPanel
import com.example.globalminusone.ui.panel.agent.rememberAgentPanelPodLauncher
import com.example.globalminusone.ui.panel.cards.CardColorPalette
import com.example.globalminusone.ui.panel.cards.LocalCardColors
import com.example.globalminusone.ui.panel.file.FileBrowserPanel
import com.example.globalminusone.ui.panel.file.FileWorkspaceCloseBridge
import com.example.globalminusone.ui.panel.gesture.ownPanelScrollGestures
import com.example.globalminusone.ui.panel.tools.AppUsageDetailPod
import com.example.globalminusone.ui.panel.tools.LiveSystemMonitorPod
import com.example.globalminusone.ui.shared.GmoHairlineDivider

@androidx.compose.runtime.Stable
internal class StandaloneToolCloseCoordinator {
    var activeKind: SubPanelKind? = null
    val aiHostCloseBridge: AgentHostCloseBridge = AgentHostCloseBridge()
    val fileHostCloseBridge: FileWorkspaceCloseBridge = FileWorkspaceCloseBridge()

    fun requestClose(kind: SubPanelKind?, onConfirmedClose: () -> Unit) {
        if (kind == null) {
            onConfirmedClose()
            return
        }
        dispatchStandaloneToolHostClose(
            kind = kind,
            aiHostCloseBridge = aiHostCloseBridge,
            fileHostCloseBridge = fileHostCloseBridge,
            onConfirmedClose = onConfirmedClose
        )
    }

    fun requestCloseActive(onConfirmedClose: () -> Unit) {
        requestClose(activeKind, onConfirmedClose)
    }
}

internal fun dispatchStandaloneToolHostClose(
    kind: SubPanelKind,
    aiHostCloseBridge: AgentHostCloseBridge?,
    fileHostCloseBridge: FileWorkspaceCloseBridge?,
    onConfirmedClose: () -> Unit
) {
    when (kind) {
        SubPanelKind.AI_AGENT -> aiHostCloseBridge?.requestHostClose(onConfirmedClose) ?: onConfirmedClose()
        SubPanelKind.FILE_MANAGER -> fileHostCloseBridge?.requestHostClose(onConfirmedClose) ?: onConfirmedClose()
        else -> onConfirmedClose()
    }
}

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
    onRequestClose: () -> Unit = onExitSubPanel,
    closeCoordinator: StandaloneToolCloseCoordinator = remember { StandaloneToolCloseCoordinator() }
) {
    val basePalette = LocalPanelPalette.current
    val darkChrome = if (kind == SubPanelKind.BROWSER) browserSession.nightMode else basePalette.isDark
    val tokens = currentPanelOverlayTokens(isDark = darkChrome)
    val effectivePalette = remember(kind, darkChrome, basePalette, tokens) {
        resolveToolSubPanelPalette(darkChrome, basePalette, tokens)
    }
    val toolCardColors = remember(effectivePalette, tokens) {
        CardColorPalette(
            textPrimary = tokens.textPrimary,
            textSecondary = tokens.textSecondary,
            titleColor = tokens.textPrimary,
            textPlaceholder = tokens.textMuted,
            iconBackground = tokens.surfaceCard,
            trackColor = tokens.surfaceTrack,
            accent = tokens.accent
        )
    }
    val aiHostCloseBridge = closeCoordinator.aiHostCloseBridge
    val fileHostCloseBridge = closeCoordinator.fileHostCloseBridge
    val guardedExitSubPanel: () -> Unit = {
        closeCoordinator.requestClose(kind, onExitSubPanel)
    }
    val guardedPopOutFloating: () -> Unit = {
        closeCoordinator.requestClose(kind, onPopOutFloating)
    }
    val guardedRequestClose: () -> Unit = {
        closeCoordinator.requestClose(kind, onRequestClose)
    }
    GlobalMinusOneTheme(darkTheme = darkChrome) {
        CompositionLocalProvider(
            LocalPanelPalette provides effectivePalette,
            LocalCardColors provides toolCardColors
        ) {
            Surface(
                modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 4.dp),
                shape = RoundedCornerShape(GmoMetricsDp.CARD_RADIUS.dp),
                color = tokens.sheetBg,
                contentColor = tokens.textPrimary,
                border = if (tokens.isDark) null else BorderStroke(0.5.dp, tokens.cardBorder)
            ) {
                Column(Modifier.fillMaxSize()) {
                    StandaloneToolSubPanelHeader(kind, effectivePalette, guardedPopOutFloating, guardedExitSubPanel)
                    GmoHairlineDivider()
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
                            SubPanelKind.AI_AGENT -> Box(Modifier.fillMaxSize().ownPanelScrollGestures(enabled = true)) {
                                SelfAgentChatPanel(
                                    repository = repository,
                                    returnTarget = AiCaptureReturnTarget.PANEL_SUB_AI,
                                    hostCloseBridge = aiHostCloseBridge,
                                    hostVisible = isPanelOpen,
                                    callbacks = AgentChatCallbacks(
                                        onOpenPanelPod = rememberAgentPanelPodLauncher(
                                            repository = repository,
                                            onClosePanel = guardedRequestClose,
                                            onBeforeOpenGate = { onApproved, onRejected ->
                                                aiHostCloseBridge.requestHostClose(onApproved, onRejected)
                                            }
                                        ),
                                        onBeforeCaptureLaunch = guardedRequestClose
                                    )
                                )
                            }
                            SubPanelKind.FILE_MANAGER -> FileBrowserPanel(
                                repository,
                                compact = false,
                                showCloseControl = false,
                                hostCloseBridge = fileHostCloseBridge,
                                onDismiss = onExitSubPanel
                            )
                            SubPanelKind.CARDS -> {
                                androidx.compose.runtime.LaunchedEffect(kind) {
                                    AppRuntimeLogStore.warn(
                                        RuntimeLogCategory.OVERLAY,
                                        "STANDALONE_TOOL_SUBPANEL_UNEXPECTED_CARDS",
                                        "StandaloneToolSubPanel received SubPanelKind.CARDS"
                                    )
                                }
                                Column(
                                    modifier = Modifier.fillMaxSize().padding(20.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Text(
                                        text = "当前子面板为普通卡片模式，无法以独立工具视图展示",
                                        color = tokens.textSecondary,
                                        fontSize = 12.5.sp
                                    )
                                    TextButton(onClick = onExitSubPanel) {
                                        Text("返回上级", color = tokens.accent, fontSize = 13.sp)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun resolveToolSubPanelPalette(
    darkChrome: Boolean,
    basePalette: PanelPalette,
    tokens: PanelOverlayTokens
): PanelPalette = basePalette.copy(
    isDark = darkChrome,
    cardBackground = tokens.surfaceCard,
    cardBorder = tokens.hairline,
    textPrimary = tokens.textPrimary,
    textSecondary = tokens.textSecondary,
    accent = tokens.accent
)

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
