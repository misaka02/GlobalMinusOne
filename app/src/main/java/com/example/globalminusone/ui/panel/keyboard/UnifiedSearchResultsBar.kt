package com.example.globalminusone.ui.panel.keyboard

import android.content.Context
import android.content.Intent
import android.widget.Toast
import com.example.globalminusone.system.agent.POD_TARGET_MONITOR
import com.example.globalminusone.system.agent.POD_TARGET_STASH
import com.example.globalminusone.system.copyTextWithToast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.TriggerSide
import com.example.globalminusone.data.policy.CustomSpotlightPrefix
import com.example.globalminusone.data.policy.FloatingPodHorizontalAnchor
import com.example.globalminusone.data.policy.IndexedSearchApp
import com.example.globalminusone.data.policy.KeyboardCardColorTokens
import com.example.globalminusone.data.policy.QuickSearchResultKind
import com.example.globalminusone.data.policy.SpotlightCommandPolicy
import com.example.globalminusone.data.policy.UnifiedSearchSourceItem
import com.example.globalminusone.data.policy.collectUnifiedSearchSources
import com.example.globalminusone.data.policy.indexUnifiedSources
import com.example.globalminusone.data.state.UnifiedSearchSlice
import com.example.globalminusone.data.storage.TransferStashStore
import com.example.globalminusone.service.GlobalAccessibilityService
import com.example.globalminusone.service.OverlayService
import com.example.globalminusone.system.AppAndIntentLauncher
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.PlatformPinyinProvider
import com.example.globalminusone.ui.panel.gesture.buildUniqueLazyKeys
import com.example.globalminusone.ui.collectStateSlice
import com.example.globalminusone.ui.panel.LocalPanelActions
import com.example.globalminusone.ui.panel.PanelActions
import com.example.globalminusone.ui.panel.PanelPalette
import com.example.globalminusone.ui.panel.agent.dispatchAgentPanelPodTarget
import com.example.globalminusone.ui.panel.agent.postOnMainThread
import com.example.globalminusone.ui.panel.cards.AppMenuEnvironment
import com.example.globalminusone.ui.panel.cards.CardColorPalette
import com.example.globalminusone.ui.panel.cards.rememberDirectClipboardTextAccess
import com.example.globalminusone.ui.panel.gesture.PanelGestureAxis
import androidx.compose.foundation.gestures.Orientation
import com.example.globalminusone.ui.panel.gesture.ownPanelScrollGestures
import com.example.globalminusone.ui.panel.gesture.rememberPanelFlingBehavior
import com.example.globalminusone.ui.panel.tools.LiveSystemMonitorPod
import com.example.globalminusone.ui.panel.tools.TransferStashCardContent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun rememberUnifiedSearchState(): Pair<List<IndexedSearchApp<UnifiedSearchSourceItem>>, List<CustomSpotlightPrefix>> {
    val context = LocalContext.current
    val repository = remember(context) { MinusOneRepository.getInstance(context) }
    val slice by repository.collectStateSlice {
        UnifiedSearchSlice(
            pages = it.pages,
            subPanels = it.subPanels,
            clipboardHistory = it.clipboardHistory,
            noteText = it.noteText,
            todos = it.todos,
            customSpotlightPrefixes = it.advancedConfig.customSpotlightPrefixes
        )
    }
    androidx.compose.runtime.LaunchedEffect(context) {
        withContext(Dispatchers.IO) { TransferStashStore.ensureLoaded(context) }
    }
    val stashItems by TransferStashStore.items.collectAsState()
    val stashTexts = remember(stashItems) {
        stashItems.asSequence()
            .filter { it.kind == com.example.globalminusone.data.storage.TransferStashKind.TEXT && it.textPayload.isNotBlank() }
            .map { it.id to it.textPayload }
            .toList()
    }
    val indexed by produceState<List<IndexedSearchApp<UnifiedSearchSourceItem>>>(
        initialValue = emptyList(),
        key1 = slice.pages to slice.subPanels,
        key2 = slice.clipboardHistory to stashTexts,
        key3 = slice.noteText to slice.todos
    ) {
        val searchState = GlobalMinusOneState(
            pages = slice.pages,
            subPanels = slice.subPanels,
            clipboardHistory = slice.clipboardHistory,
            noteText = slice.noteText,
            todos = slice.todos
        )
        value = withContext(Dispatchers.Default) {
            indexUnifiedSources(collectUnifiedSearchSources(searchState, stashTexts), PlatformPinyinProvider.instance)
        }
    }
    return indexed to slice.customSpotlightPrefixes
}

internal fun dispatchUnifiedSearchResult(
    context: Context,
    item: UnifiedSearchSourceItem,
    panelActions: PanelActions,
    onClosePanel: () -> Unit = {},
    podContext: SpotlightPodLaunchContext? = null
) {
    when (item.kind) {
        QuickSearchResultKind.ACTION -> executeSpotlightLocalAction(context, item.payload, onClosePanel, podContext)
        QuickSearchResultKind.COMMAND,
        QuickSearchResultKind.WEBSITE -> panelActions.openBrowserUrl(item.payload)
        QuickSearchResultKind.FILE -> item.sourceComponent?.let(panelActions.openFileShortcut)
        QuickSearchResultKind.PAGE -> dispatchPageJumpResult(context, item.payload, panelActions.openSubPanel)
        QuickSearchResultKind.CALC,
        QuickSearchResultKind.NOTE,
        QuickSearchResultKind.CLIPBOARD,
        QuickSearchResultKind.STASH,
        QuickSearchResultKind.TODO -> {
            val feedback = if (item.kind == QuickSearchResultKind.CALC) {
                "已复制计算结果: ${item.payload}"
            } else {
                "已复制${item.kind.badge}内容"
            }
            copyTextWithToast(context, item.kind.badge, item.payload, feedback)
        }
    }
}

private fun dispatchPageJumpResult(
    context: Context,
    payload: String,
    openSubPanel: (String, androidx.compose.ui.geometry.Rect?) -> Unit
) {
    if (payload.startsWith("subpanel:")) {
        openSubPanel(payload.removePrefix("subpanel:"), null)
    } else if (payload.startsWith("page:")) {
        val parts = payload.removePrefix("page:").split(':', limit = 2)
        val idx = parts.getOrNull(0)?.toIntOrNull()
        val subId = parts.getOrNull(1).orEmpty()
        if (subId.isNotBlank()) {
            openSubPanel(subId, null)
        } else if (idx != null) {
            MinusOneRepository.getInstance(context).setCurrentPageIndex(idx)
        }
    }
}

private fun executeSpotlightLocalAction(
    context: Context,
    actionId: String,
    onClosePanel: () -> Unit,
    podContext: SpotlightPodLaunchContext?
) {
    when (actionId) {
        SpotlightCommandPolicy.ACTION_REGION_SHOT -> {
            onClosePanel()
            OverlayService.start(context, OverlayService.ACTION_REGION_SCREENSHOT)
        }
        SpotlightCommandPolicy.ACTION_SCREEN_OCR -> {
            onClosePanel()
            OverlayService.start(context, OverlayService.ACTION_SCREEN_ASSISTANT)
        }
        SpotlightCommandPolicy.ACTION_LOCK_SCREEN -> {
            val ok = GlobalAccessibilityService.instance?.performLockScreen() == true
            if (ok) onClosePanel() else Toast.makeText(context, "请先启用无障碍服务以支持锁屏", Toast.LENGTH_SHORT).show()
        }
        SpotlightCommandPolicy.ACTION_GO_HOME -> {
            onClosePanel()
            if (GlobalAccessibilityService.instance?.performHome() != true) {
                val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching { context.startActivity(home) }
            }
        }
        SpotlightCommandPolicy.ACTION_OPEN_SYNC -> {
            onClosePanel()
            AppAndIntentLauncher.launchMainSettings(context, "CONFIG")
        }
        SpotlightCommandPolicy.ACTION_OPEN_CARDS -> {
            onClosePanel()
            AppAndIntentLauncher.launchMainSettings(context, "CUSTOM_CARDS")
        }
        SpotlightCommandPolicy.ACTION_ENTER_EDIT -> OverlayService.start(context, OverlayService.ACTION_ENTER_EDIT_MODE)
        SpotlightCommandPolicy.ACTION_OPEN_STASH ->
            openSpotlightQuickPod(context, podContext, FloatingPodKind.TRANSFER_STASH, onClosePanel)
        SpotlightCommandPolicy.ACTION_OPEN_MONITOR ->
            openSpotlightQuickPod(context, podContext, FloatingPodKind.LIVE_MONITOR, onClosePanel)
        SpotlightCommandPolicy.ACTION_OPEN_AGENT -> {
            podContext?.overlayHost?.dismiss()
            com.example.globalminusone.system.ai.ScreenCaptureAiBridge.openPanelAiWindow(diagnostics = false)
        }
        SpotlightCommandPolicy.ACTION_OPEN_DIAGNOSTICS -> {
            podContext?.overlayHost?.dismiss()
            com.example.globalminusone.system.ai.ScreenCaptureAiBridge.openPanelAiWindow(diagnostics = true)
        }
        SpotlightCommandPolicy.ACTION_CLEAR_UNPINNED -> {
            MinusOneRepository.getInstance(context).clearUnpinnedClipboard()
            TransferStashStore.clearUnpinned(context)
            Toast.makeText(context, "已清理未置顶剪贴板与中转站", Toast.LENGTH_SHORT).show()
        }
    }
}

private data class SpotlightPodMeta(
    val title: String,
    val icon: androidx.compose.ui.graphics.vector.ImageVector,
    val componentType: ComponentType,
    val widthDp: Float,
    val heightDp: Float
)

private fun resolveSpotlightPodMeta(kind: FloatingPodKind, initialDiagnostics: Boolean): SpotlightPodMeta = when {
    kind == FloatingPodKind.SELF_AGENT && initialDiagnostics ->
        SpotlightPodMeta("运行诊断", Icons.Rounded.Memory, ComponentType.TRANSFER_STASH_CARD, 338f, 445f)
    kind == FloatingPodKind.SELF_AGENT ->
        SpotlightPodMeta("AI 管家", Icons.Rounded.AutoAwesome, ComponentType.TRANSFER_STASH_CARD, 338f, 445f)
    kind == FloatingPodKind.LIVE_MONITOR ->
        SpotlightPodMeta("实时监控", Icons.Rounded.BatteryStd, ComponentType.STAT_BATTERY_BAR, 338f, 430f)
    else ->
        SpotlightPodMeta("中转站", Icons.Rounded.SwapHoriz, ComponentType.TRANSFER_STASH_CARD, 312f, 280f)
}

private fun openSpotlightQuickPod(
    context: Context,
    podContext: SpotlightPodLaunchContext?,
    kind: FloatingPodKind,
    onClosePanel: () -> Unit,
    initialDiagnostics: Boolean = false
) {
    val host = podContext?.overlayHost
    if (host == null) {
        Toast.makeText(context, "当前容器不支持直接弹出浮舱", Toast.LENGTH_SHORT).show()
        return
    }
    val ownerToken = podContext.ownerToken
    val meta = resolveSpotlightPodMeta(kind, initialDiagnostics)
    host.publishFunctionalPod(
        FunctionalPodOverlayState(
            ownerToken = ownerToken,
            ownerCardId = "spotlight:${kind.name}:$initialDiagnostics",
            componentType = meta.componentType,
            kind = kind,
            title = meta.title,
            icon = meta.icon,
            anchorBoundsInWindow = podContext.anchorBounds,
            activeSide = podContext.activeSide,
            horizontalAnchor = FloatingPodHorizontalAnchor.DOCK_ACTIVE_SIDE,
            surfaceColor = podContext.panelPalette.cardBackground,
            accentColor = podContext.cardColors.accent,
            kbdColors = podContext.kbdColors,
            cardColors = podContext.cardColors,
            appMenuEnv = podContext.appMenuEnv,
            widthDp = meta.widthDp,
            heightDp = meta.heightDp,
            onDismiss = { host.unregisterFunctionalPod(ownerToken) },
            content = {
                SpotlightQuickPodBody(
                    context, podContext, kind == FloatingPodKind.SELF_AGENT,
                    kind == FloatingPodKind.LIVE_MONITOR, initialDiagnostics, onClosePanel
                )
            }
        )
    )
}

@Composable
private fun SpotlightQuickPodBody(
    context: Context,
    podContext: SpotlightPodLaunchContext,
    isAgent: Boolean,
    isMonitor: Boolean,
    initialDiagnostics: Boolean,
    onClosePanel: () -> Unit
) {
    when {
        isAgent -> {
            val repo = remember(context) { MinusOneRepository.getInstance(context) }
            val panelActions = LocalPanelActions.current
            com.example.globalminusone.ui.panel.agent.SelfAgentChatPanel(
                repository = repo,
                initialShowDiagnostics = initialDiagnostics,
                compact = true,
                returnTarget = com.example.globalminusone.system.ai.AiCaptureReturnTarget.PANEL_AI_POD,
                callbacks = com.example.globalminusone.ui.panel.agent.AgentChatCallbacks(
                    onBeforeCaptureLaunch = {
                        podContext.overlayHost?.stashPodForCapture(podContext.ownerToken)
                        onClosePanel()
                    },
                    onOpenPanelPod = { podTarget ->
                        if (podTarget == POD_TARGET_MONITOR || podTarget == POD_TARGET_STASH) {
                            if (podContext.overlayHost == null) {
                                false
                            } else {
                                val nextKind = if (podTarget == POD_TARGET_MONITOR) {
                                    FloatingPodKind.LIVE_MONITOR
                                } else {
                                    FloatingPodKind.TRANSFER_STASH
                                }
                                postOnMainThread { openSpotlightQuickPod(context, podContext, nextKind, onClosePanel) }
                                true
                            }
                        } else {
                            dispatchAgentPanelPodTarget(
                                context = context,
                                repository = repo,
                                overlayHost = podContext.overlayHost,
                                panelActions = panelActions,
                                palette = podContext.panelPalette,
                                activeSide = podContext.activeSide,
                                ownerToken = podContext.ownerToken,
                                target = podTarget,
                                onAfterOpenSuccess = { podContext.overlayHost?.dismiss() },
                                onClosePanel = onClosePanel
                            )
                        }
                    }
                )
            )
        }
        isMonitor -> {
            val repo = remember(context) { MinusOneRepository.getInstance(context) }
            LiveSystemMonitorPod(repo, onClosePanel)
        }
        else -> {
            TransferStashCardContent(rememberDirectClipboardTextAccess(context))
        }
    }
}

@NonRestartableComposable
@Composable
internal fun UnifiedSearchResultsStrip(
    overlay: KeyboardCandidateOverlayState,
    modifier: Modifier = Modifier
) {
    UnifiedSearchResultsStrip(
        extraResults = overlay.extraResults,
        kbdColors = overlay.kbdColors,
        accentColor = overlay.accentColor,
        onSelect = overlay.onSelectExtraResult,
        modifier = modifier
    )
}

@NonRestartableComposable
@Composable
internal fun UnifiedSearchResultsStrip(
    extraResults: List<UnifiedSearchSourceItem>,
    kbdColors: KeyboardCardColorTokens,
    accentColor: Color,
    onSelect: (UnifiedSearchSourceItem) -> Unit,
    modifier: Modifier = Modifier
) {
    val itemKeys = remember(extraResults) { buildUniqueLazyKeys(extraResults) { it.id } }
    LazyRow(
        modifier = modifier
            .fillMaxWidth()
            .height(34.dp)
            .ownPanelScrollGestures(enabled = true, axis = PanelGestureAxis.Horizontal),
        flingBehavior = rememberPanelFlingBehavior(Orientation.Horizontal),
        contentPadding = PaddingValues(horizontal = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        itemsIndexed(items = extraResults, key = { idx, _ -> itemKeys[idx] }) { _, entry ->
            Row(
                modifier = Modifier
                    .height(30.dp)
                    .widthIn(min = 68.dp, max = 180.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(kbdColors.chipBg))
                    .border(0.6.dp, Color(kbdColors.chipBorder), RoundedCornerShape(8.dp))
                    .clickable { onSelect(entry) }
                    .padding(horizontal = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(accentColor.copy(alpha = 0.16f))
                        .padding(horizontal = 4.dp, vertical = 1.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = entry.kind.badge,
                        color = accentColor,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                }
                Text(
                    text = entry.title,
                    color = Color(kbdColors.keyText),
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
