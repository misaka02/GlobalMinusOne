package com.example.globalminusone.ui.panel.agent

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.ScreenAssistantConfig
import com.example.globalminusone.data.agent.AgentBubbleActions
import com.example.globalminusone.data.agent.AgentChatUiMessage
import com.example.globalminusone.data.agent.AgentMessageRole
import com.example.globalminusone.data.agent.shouldAutoScrollOnSessionOpen
import com.example.globalminusone.data.style.GmoMetricsDp
import com.example.globalminusone.system.ai.AiCaptureMode
import com.example.globalminusone.system.ai.CapturedScreenAttachment
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.shared.GmoHairlineDivider
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal enum class AgentActiveOverlay { NONE, SESSIONS, PRIVACY, MODEL_POOL, USAGE_STATS, PARAMS }

internal class AgentChatCallbacks(
    val onOpenPanelPod: (String) -> Boolean = { false },
    val onBeforeCaptureLaunch: () -> Unit = {}
)

internal class AgentWindowChromeActions(
    val isExpanded: Boolean = false,
    val onToggleExpand: (() -> Unit)? = null,
    val onPopOutLarge: (() -> Unit)? = null
)

@NonRestartableComposable
@Composable
internal fun AgentBottomDockBar(
    saConfig: ScreenAssistantConfig,
    showDiagnostics: Boolean,
    moreMenuOpen: Boolean,
    onSelectMode: (Boolean) -> Unit,
    onNewChat: () -> Unit,
    onOpenSessions: () -> Unit,
    onToggleMoreMenu: () -> Unit,
    onOpenModelPool: () -> Unit,
    modifier: Modifier = Modifier,
    paramsBadge: String = "参数",
    onOpenParams: () -> Unit = {}
) {
    val gmo = GmoTheme.colors
    val trayShape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp)
    Column(modifier.fillMaxWidth().background(gmo.surfaceCard)) {
        GmoHairlineDivider(colors = gmo)
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(horizontal = 8.dp, vertical = 5.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                Modifier.clip(trayShape).background(gmo.surfaceWell).padding(2.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                ModeSegmentTab("AI", !showDiagnostics) { onSelectMode(false) }
                ModeSegmentTab("诊断", showDiagnostics) { onSelectMode(true) }
            }
            ActiveModelSelectorPill(
                saConfig = saConfig,
                onOpenModelPool = onOpenModelPool,
                modifier = Modifier.weight(1f)
            )
            DockQuickParamsPill(paramsBadge, onOpenParams)
            IconButton(onClick = onOpenSessions, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Rounded.History, "历史对话", Modifier.size(17.dp), tint = gmo.textSecondary)
            }
            IconButton(onClick = onNewChat, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Rounded.Add, "新对话", Modifier.size(17.dp), tint = gmo.textSecondary)
            }
            Box(
                Modifier.size(34.dp).clip(CircleShape).background(
                    if (moreMenuOpen) gmo.accentSoft else gmo.surfaceControl
                ).clickable(onClick = onToggleMoreMenu),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Rounded.MoreHoriz,
                    "更多菜单",
                    Modifier.size(18.dp),
                    tint = if (moreMenuOpen) gmo.accentText else gmo.textPrimary
                )
            }
        }
    }
}

@NonRestartableComposable
@Composable
private fun ModeSegmentTab(label: String, selected: Boolean, onClick: () -> Unit) {
    val gmo = GmoTheme.colors
    Box(
        Modifier.clip(RoundedCornerShape(GmoMetricsDp.PILL_RADIUS.dp)).background(
            if (selected) gmo.segActive else Color.Transparent
        ).clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 4.dp)
    ) {
        Text(
            text = label,
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) gmo.textPrimary else gmo.textSecondary
        )
    }
}

@Composable
internal fun AgentConversationArea(
    repository: MinusOneRepository,
    activeSessionId: String,
    activeSessionTitle: String,
    messages: List<AgentChatUiMessage>,
    busy: Boolean,
    undoTitle: String?,
    onStarterClick: (String) -> Unit,
    onOpenSessions: () -> Unit,
    onUndo: () -> Unit,
    bubbleActions: AgentBubbleActions,
    modifier: Modifier = Modifier
) {
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val isNearBottom by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()
            isAgentListNearBottom(info.totalItemsCount, last?.index ?: 0, last?.let { it.offset + it.size } ?: 0, info.viewportEndOffset)
        }
    }
    BindAgentScrollEffects(listState, activeSessionId, messages, isNearBottom)
    val lastAssistantIndex = remember(messages) { messages.indexOfLast { it.role == AgentMessageRole.ASSISTANT } }

    Column(modifier = modifier.fillMaxWidth()) {
        if (messages.isNotEmpty()) ActiveSessionHeaderStrip(activeSessionTitle, messages.size, onOpenSessions)
        if (undoTitle != null) UndoActionStrip(undoTitle, onUndo)
        if (messages.isEmpty()) {
            AgentEmptyStarterGrid(onStarterClick, Modifier.weight(1f))
        } else {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize().padding(horizontal = 10.dp),
                    contentPadding = PaddingValues(vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    itemsIndexed(messages, key = { _, m -> m.id }) { idx, msg ->
                        AgentMessageBubble(
                            msg = msg,
                            repository = repository,
                            actions = bubbleActions.copy(isLastAssistant = idx == lastAssistantIndex, isBusy = busy)
                        )
                    }
                    item(key = "__agent_bottom_anchor__") { Box(Modifier.fillMaxWidth().heightIn(min = 1.dp)) }
                }
                if (!isNearBottom) {
                    ScrollToBottomPill(
                        label = if (busy) "回到底部 · 生成中" else "回到底部",
                        onClick = { scope.launch { listState.animateScrollToItem(messages.size) } },
                        modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun BindAgentScrollEffects(
    listState: androidx.compose.foundation.lazy.LazyListState,
    activeSessionId: String,
    messages: List<AgentChatUiMessage>,
    isNearBottom: Boolean
) {
    var anchoredSessionId by remember { mutableStateOf<String?>(null) }
    var lastUserScrolledId by remember { mutableStateOf(-1L) }
    LaunchedEffect(activeSessionId, messages.size) {
        if (messages.isEmpty()) {
            anchoredSessionId = null
        } else if (shouldAutoScrollOnSessionOpen(activeSessionId, anchoredSessionId, messages.size)) {
            listState.scrollToItem(messages.size)
            anchoredSessionId = activeSessionId
        }
    }
    val latestUserId = messages.lastOrNull { it.role == AgentMessageRole.USER }?.id ?: -1L
    LaunchedEffect(latestUserId) {
        if (latestUserId > 0L && latestUserId != lastUserScrolledId && messages.isNotEmpty()) {
            lastUserScrolledId = latestUserId
            listState.scrollToItem(messages.size)
        }
    }
    val lastMsg = messages.lastOrNull()
    LaunchedEffect(messages.size, lastMsg?.text?.length, lastMsg?.reasoning?.length) {
        if (messages.isEmpty() || !isNearBottom || listState.isScrollInProgress) return@LaunchedEffect
        delay(60L)
        if (!listState.isScrollInProgress && isNearBottom) listState.scrollToItem(messages.size)
    }
}

@NonRestartableComposable
@Composable
private fun ActiveSessionHeaderStrip(title: String, messageCount: Int, onOpenSessions: () -> Unit) {
    val gmo = GmoTheme.colors
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onOpenSessions)
                .padding(horizontal = 12.dp, vertical = 5.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "${title.ifBlank { "当前对话" }} ($messageCount)",
                fontSize = 11.sp, fontWeight = FontWeight.Medium, color = gmo.textSecondary,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
            )
            Text("历史 ▾", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = gmo.accentText)
        }
        GmoHairlineDivider(colors = gmo)
    }
}

@NonRestartableComposable
@Composable
private fun ScrollToBottomPill(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val gmo = GmoTheme.colors
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(999.dp),
        color = gmo.surfaceCard,
        contentColor = gmo.textPrimary,
        shadowElevation = 4.dp
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(Icons.Rounded.ArrowDownward, null, Modifier.size(13.dp), tint = gmo.accent)
            Text(label, fontSize = 11.sp, fontWeight = FontWeight.Medium, color = gmo.textPrimary)
        }
    }
}

@NonRestartableComposable
@Composable
private fun UndoActionStrip(title: String, onUndo: () -> Unit) {
    val gmo = GmoTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp)).background(gmo.surfaceCard)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            "已完成：$title",
            fontSize = 11.sp, color = gmo.textPrimary,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
        )
        TextButton(onClick = onUndo) {
            Icon(Icons.Rounded.RestartAlt, null, Modifier.size(14.dp), tint = gmo.accentText)
            Text(" 撤销", fontSize = 11.5.sp, color = gmo.accentText)
        }
    }
}

internal fun formatAttachmentPreviewText(att: CapturedScreenAttachment, supportsVision: Boolean): String {
    val hasImage = att.imageBase64Jpeg.isNotBlank() && att.width > 0 && att.height > 0
    val hasText = att.ocrText.isNotBlank()
    return when {
        hasImage && hasText -> "已附带：${att.sourceLabel} (${att.width}×${att.height} · ${att.ocrText.length} 字)" +
            if (!supportsVision) " · 仅发文字" else ""
        hasImage -> "已附带：${att.sourceLabel} (${att.width}×${att.height})" +
            if (!supportsVision) " · 当前模型未开识图" else ""
        else -> "已附带：${att.sourceLabel} (${att.ocrText.length} 字)"
    }
}

@Composable
internal fun AgentModernComposer(
    inputText: String,
    onInputChange: (String) -> Unit,
    busy: Boolean,
    attachment: CapturedScreenAttachment?,
    onCaptureAction: (AiCaptureMode?) -> Unit,
    onPrimaryOrClear: (clearAttachmentOnly: Boolean) -> Unit,
    supportsVision: Boolean = true,
    onPasteClipboard: () -> Unit = {}
) {
    val gmo = GmoTheme.colors
    var attachMenuOpen by remember { mutableStateOf(false) }
    val canSend = !busy && (inputText.isNotBlank() || attachment != null)

    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 5.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        attachment?.let { att -> AttachmentPreviewChip(att, supportsVision) { onPrimaryOrClear(true) } }
        AnimatedVisibility(visible = attachMenuOpen) {
            ComposerAttachPopover(
                onCaptureAction = { mode -> attachMenuOpen = false; onCaptureAction(mode) },
                onPasteClipboard = { attachMenuOpen = false; onPasteClipboard() }
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.Bottom
        ) {
            ComposerAttachToggleButton(open = attachMenuOpen, onToggle = { attachMenuOpen = !attachMenuOpen })
            ComposerPromptInputField(
                inputText = inputText,
                onInputChange = onInputChange,
                canSend = canSend,
                onSend = { onPrimaryOrClear(false) },
                modifier = Modifier.weight(1f)
            )
            ComposerActionCircleButton(busy = busy, enabled = busy || canSend) {
                onPrimaryOrClear(false)
            }
        }
    }
}

@NonRestartableComposable
@Composable
private fun ComposerAttachToggleButton(open: Boolean, onToggle: () -> Unit) {
    val gmo = GmoTheme.colors
    Box(
        Modifier.padding(bottom = 4.dp).size(36.dp).clip(CircleShape).background(
            if (open) gmo.accentSoft else gmo.surfaceControl
        ).clickable(onClick = onToggle),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            if (open) Icons.Rounded.Close else Icons.Rounded.Add,
            "更多输入与截屏",
            Modifier.size(18.dp),
            tint = if (open) gmo.accentText else gmo.textPrimary
        )
    }
}

@NonRestartableComposable
@Composable
private fun ComposerPromptInputField(
    inputText: String,
    onInputChange: (String) -> Unit,
    canSend: Boolean,
    onSend: () -> Unit,
    modifier: Modifier = Modifier
) {
    val gmo = GmoTheme.colors
    com.example.globalminusone.ui.shared.GmoTextField(
        value = inputText,
        onValueChange = onInputChange,
        placeholder = { Text("输入指令或直接提问…", fontSize = 12.sp, color = gmo.textMuted) },
        maxLines = 4,
        shape = RoundedCornerShape(16.dp),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
        keyboardActions = KeyboardActions(onSend = { if (canSend) onSend() }),
        colors = gmo,
        modifier = modifier
    )
}

@NonRestartableComposable
@Composable
private fun ComposerAttachPopover(
    onCaptureAction: (AiCaptureMode?) -> Unit,
    onPasteClipboard: () -> Unit
) {
    val gmo = GmoTheme.colors
    val shape = RoundedCornerShape(GmoMetricsDp.CARD_RADIUS.dp)
    Column(
        Modifier.fillMaxWidth().clip(shape).background(gmo.surfaceCard).padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            AttachMenuChip(Icons.Rounded.PhotoLibrary, "选择图片", {
                onCaptureAction(AiCaptureMode.LOCAL_IMAGE)
            }, Modifier.weight(1f))
            AttachMenuChip(Icons.Rounded.Folder, "选择文件", {
                onCaptureAction(AiCaptureMode.LOCAL_FILE)
            }, Modifier.weight(1f))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            AttachMenuChip(Icons.Rounded.CropFree, "区域截屏发图", {
                onCaptureAction(AiCaptureMode.REGION_IMAGE)
            }, Modifier.weight(1f))
            AttachMenuChip(Icons.Rounded.Screenshot, "截屏 OCR 提字", {
                onCaptureAction(AiCaptureMode.REGION_OCR_TEXT)
            }, Modifier.weight(1f))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            AttachMenuChip(Icons.Rounded.Image, "引用上次识屏", {
                onCaptureAction(null)
            }, Modifier.weight(1f))
            AttachMenuChip(Icons.Rounded.ContentPaste, "粘贴剪贴板", onPasteClipboard, Modifier.weight(1f))
        }
    }
}

@NonRestartableComposable
@Composable
private fun AttachMenuChip(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val gmo = GmoTheme.colors
    val shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp)
    Row(
        modifier = modifier.clip(shape).background(gmo.surfaceWell).clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, Modifier.size(14.dp), tint = gmo.accent)
        Text(label, fontSize = 11.sp, color = gmo.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@NonRestartableComposable
@Composable
private fun AttachmentPreviewChip(attachment: CapturedScreenAttachment, supportsVision: Boolean, onClear: () -> Unit) {
    val gmo = GmoTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp))
            .background(gmo.accentSoft).padding(horizontal = 10.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            formatAttachmentPreviewText(attachment, supportsVision),
            fontSize = 11.sp, color = gmo.accentText,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
        )
        IconButton(onClick = onClear, modifier = Modifier.size(22.dp)) {
            Icon(Icons.Rounded.Close, "移除附件", Modifier.size(14.dp), tint = gmo.textSecondary)
        }
    }
}

@NonRestartableComposable
@Composable
private fun ComposerActionCircleButton(busy: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val gmo = GmoTheme.colors
    val bg = when {
        busy -> gmo.destructive
        enabled -> gmo.accent
        else -> gmo.surfaceControl
    }
    Box(
        modifier = Modifier.padding(bottom = 2.dp).size(40.dp).clip(CircleShape).background(bg)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        if (busy) {
            Box(Modifier.size(13.dp).clip(RoundedCornerShape(3.dp)).background(Color.White))
        } else {
            Icon(
                Icons.Rounded.ArrowUpward,
                "发送",
                tint = if (enabled) gmo.accentFg else gmo.textMuted,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}
