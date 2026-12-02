package com.example.globalminusone.ui.panel.agent

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.ScreenAssistantConfig
import com.example.globalminusone.data.agent.AgentChatUiMessage
import com.example.globalminusone.data.agent.AgentMessageRole
import com.example.globalminusone.data.ai.AiUsageSlot
import com.example.globalminusone.service.OverlayService
import com.example.globalminusone.system.agent.SelfAgentOrchestrator
import com.example.globalminusone.system.ai.AiCaptureMode
import com.example.globalminusone.system.ai.AiCaptureReturnTarget
import com.example.globalminusone.system.ai.CapturedScreenAttachment
import com.example.globalminusone.system.ai.ScreenCaptureAiBridge
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.collectStateSlice
import com.example.globalminusone.ui.settings.AiModelPoolEditorBody
import com.example.globalminusone.ui.settings.AiModelQuickSwitcherBar
import kotlinx.coroutines.launch

private val QUICK_STARTER_PROMPTS = listOf(
    "一键全面体检当前运行状态和最近错误日志",
    "查一下为什么悬浮窗或卡片最近报错",
    "帮我做一个极简番茄专注 JSON 自定义卡片",
    "帮我整理并优化当前页布局"
)

private data class AgentHeaderCallbacks(
    val onToggleDiagnostics: () -> Unit,
    val onTogglePoolEditor: () -> Unit,
    val onTogglePrivacy: () -> Unit,
    val onUndo: () -> Unit,
    val onClear: () -> Unit
)

/** Shared Self-Agent & Diagnostics host for both Settings and in-panel `/ai` floating pod. */
@Suppress("LongMethod")
@Composable
internal fun SelfAgentChatPanel(
    repository: MinusOneRepository,
    modifier: Modifier = Modifier,
    initialShowDiagnostics: Boolean = false,
    compact: Boolean = false,
    returnTarget: AiCaptureReturnTarget = AiCaptureReturnTarget.SETTINGS_AI,
    onOpenPanelPod: (String) -> Unit = {},
    onBeforeCaptureLaunch: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val saConfig by repository.collectStateSlice { it.advancedConfig.screenAssistantConfig }
    val messages by SelfAgentOrchestrator.messages.collectAsState()
    val busy by SelfAgentOrchestrator.isBusy.collectAsState()
    val privacy by SelfAgentOrchestrator.privacy.collectAsState()
    val undoSnap by SelfAgentOrchestrator.undoSnapshot.collectAsState()
    val deliveredCapture by ScreenCaptureAiBridge.deliveredAttachment.collectAsState()

    var showDiagnostics by remember(initialShowDiagnostics) { mutableStateOf(initialShowDiagnostics) }
    var showModelPoolEditor by remember { mutableStateOf(false) }
    var showPrivacySheet by remember { mutableStateOf(false) }
    var inputText by remember { mutableStateOf("") }
    var pendingAttachment by remember { mutableStateOf<CapturedScreenAttachment?>(null) }

    LaunchedEffect(context) { SelfAgentOrchestrator.loadPrivacy(context) }
    LaunchedEffect(deliveredCapture) {
        if (deliveredCapture != null) {
            pendingAttachment = ScreenCaptureAiBridge.consumeDeliveredAttachment()
            showDiagnostics = false
        }
    }

    fun submitQuery(prompt: String) {
        val text = prompt.trim()
        if (busy || (text.isEmpty() && pendingAttachment == null)) return
        val att = pendingAttachment
        pendingAttachment = null
        inputText = ""
        scope.launch { SelfAgentOrchestrator.sendUserMessage(context, repository, text, att) }
    }

    Column(modifier = modifier.fillMaxSize()) {
        AgentTopBarHeader(
            saConfig = saConfig,
            showDiagnostics = showDiagnostics,
            hasUndo = undoSnap != null,
            compact = compact,
            callbacks = AgentHeaderCallbacks(
                onToggleDiagnostics = { showDiagnostics = !showDiagnostics },
                onTogglePoolEditor = { showModelPoolEditor = !showModelPoolEditor; showPrivacySheet = false },
                onTogglePrivacy = { showPrivacySheet = !showPrivacySheet; showModelPoolEditor = false },
                onUndo = {
                    SelfAgentOrchestrator.undoLastMutation(context, repository)
                        .onSuccess { Toast.makeText(context, it, Toast.LENGTH_SHORT).show() }
                        .onFailure { Toast.makeText(context, it.message ?: "撤销失败", Toast.LENGTH_SHORT).show() }
                },
                onClear = { SelfAgentOrchestrator.clearConversation() }
            )
        )
        AgentInlineSheets(
            saConfig = saConfig,
            showPool = showModelPoolEditor,
            showPrivacy = showPrivacySheet,
            privacy = privacy,
            onClosePool = { showModelPoolEditor = false },
            onUpdatePrivacy = { SelfAgentOrchestrator.updatePrivacy(context, it) },
            onClosePrivacy = { showPrivacySheet = false }
        )
        SelfAgentBodySwitch(
            showDiagnostics = showDiagnostics,
            repository = repository,
            compact = compact,
            messages = messages,
            busy = busy,
            inputText = inputText,
            pendingAttachment = pendingAttachment,
            returnTarget = returnTarget,
            onHideDiagnosticsAndSend = { showDiagnostics = false; submitQuery(it) },
            onInputChange = { inputText = it },
            onStarterClick = ::submitQuery,
            onConfirmActions = { id ->
                scope.launch { SelfAgentOrchestrator.confirmMessageActions(context, repository, id, onOpenPanelPod) }
            },
            onDismissActions = SelfAgentOrchestrator::dismissMessageActions,
            onAttachSnap = { snap -> pendingAttachment = snap },
            onClearAttachment = { pendingAttachment = null },
            onBeforeCaptureLaunch = onBeforeCaptureLaunch,
            modifier = Modifier.weight(1f)
        )
    }
}

@Suppress("LongParameterList")
@Composable
private fun SelfAgentBodySwitch(
    showDiagnostics: Boolean,
    repository: MinusOneRepository,
    compact: Boolean,
    messages: List<AgentChatUiMessage>,
    busy: Boolean,
    inputText: String,
    pendingAttachment: CapturedScreenAttachment?,
    returnTarget: AiCaptureReturnTarget,
    onHideDiagnosticsAndSend: (String) -> Unit,
    onInputChange: (String) -> Unit,
    onStarterClick: (String) -> Unit,
    onConfirmActions: (Long) -> Unit,
    onDismissActions: (Long) -> Unit,
    onAttachSnap: (CapturedScreenAttachment) -> Unit,
    onClearAttachment: () -> Unit,
    onBeforeCaptureLaunch: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    if (showDiagnostics) {
        RuntimeDiagnosticsPanel(repository, onHideDiagnosticsAndSend, modifier, compact)
        return
    }
    Column(modifier = modifier.fillMaxWidth()) {
        AgentConversationArea(
            messages = messages,
            busy = busy,
            repository = repository,
            compact = compact,
            onStarterClick = onStarterClick,
            onConfirmActions = onConfirmActions,
            onDismissActions = onDismissActions,
            modifier = Modifier.weight(1f)
        )
        AgentInputComposer(
            inputText = inputText,
            onInputChange = onInputChange,
            busy = busy,
            attachment = pendingAttachment,
            onCaptureAction = { mode ->
                if (mode == null) {
                    val snap = ScreenCaptureAiBridge.latestSnapshot.value
                    if (snap == null) Toast.makeText(context, "暂无近期识屏，请先点截屏或启动全局识屏", Toast.LENGTH_SHORT).show()
                    else onAttachSnap(snap)
                } else {
                    ScreenCaptureAiBridge.requestCapture(mode, returnTarget)
                    onBeforeCaptureLaunch()
                    OverlayService.start(context, OverlayService.ACTION_REGION_SCREENSHOT)
                }
            },
            onSendOrClear = { clearOnly -> if (clearOnly) onClearAttachment() else onStarterClick(inputText) }
        )
    }
}

@Suppress("LongParameterList")
@Composable
private fun AgentInlineSheets(
    saConfig: ScreenAssistantConfig,
    showPool: Boolean,
    showPrivacy: Boolean,
    privacy: com.example.globalminusone.data.agent.AgentPrivacySettings,
    onClosePool: () -> Unit,
    onUpdatePrivacy: (com.example.globalminusone.data.agent.AgentPrivacySettings) -> Unit,
    onClosePrivacy: () -> Unit
) {
    Column(Modifier.fillMaxWidth()) {
        if (showPool) {
            Surface(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp),
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(0.7.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("共享模型与接口池", fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                        TextButton(onClick = onClosePool) { Text("完成") }
                    }
                    AiModelPoolEditorBody(fallbackSaConfig = saConfig)
                }
            }
        }
        if (showPrivacy) {
            AgentPrivacySettingsInlinePanel(
                privacy, onUpdatePrivacy, onClosePrivacy,
                Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
            )
        }
    }
}

@Composable
private fun AgentTopBarHeader(
    saConfig: ScreenAssistantConfig,
    showDiagnostics: Boolean,
    hasUndo: Boolean,
    compact: Boolean,
    callbacks: AgentHeaderCallbacks
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = if (compact) 10.dp else 16.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        AiModelQuickSwitcherBar(AiUsageSlot.AGENT, saConfig, callbacks.onTogglePoolEditor, compact = compact)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            item {
                AssistChip(
                    onClick = callbacks.onToggleDiagnostics,
                    label = { Text(if (showDiagnostics) "返回对话" else "运行诊断/日志", fontSize = 11.sp) },
                    leadingIcon = { Icon(Icons.Rounded.Memory, null, Modifier.size(14.dp)) }
                )
            }
            item { AssistChip(onClick = callbacks.onTogglePrivacy, label = { Text("隐私权限", fontSize = 11.sp) }) }
            if (hasUndo) {
                item {
                    AssistChip(
                        onClick = callbacks.onUndo,
                        label = { Text("一键撤销", fontSize = 11.sp) },
                        leadingIcon = { Icon(Icons.Rounded.RestartAlt, null, Modifier.size(14.dp)) }
                    )
                }
            }
            item { TextButton(onClick = callbacks.onClear) { Text("清空对话", fontSize = 11.sp) } }
        }
    }
}

@Suppress("LongParameterList")
@Composable
private fun AgentConversationArea(
    messages: List<AgentChatUiMessage>,
    busy: Boolean,
    repository: MinusOneRepository,
    compact: Boolean,
    onStarterClick: (String) -> Unit,
    onConfirmActions: (Long) -> Unit,
    onDismissActions: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val listState = rememberLazyListState()
    LaunchedEffect(messages.size, busy) { if (messages.isNotEmpty()) listState.animateScrollToItem(messages.lastIndex) }
    if (messages.isEmpty()) {
        Column(modifier = modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("全局负一屏专属 Self-Agent", fontSize = 14.sp, fontWeight = FontWeight.Bold)
            Text(
                "仅操作全局负一屏自身功能、日志体检与自定义卡片；支持随时切换模型及联动区域截屏/OCR。",
                fontSize = 11.5.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            QUICK_STARTER_PROMPTS.forEach { starter ->
                Surface(
                    onClick = { onStarterClick(starter) },
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Text(starter, fontSize = 12.sp, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp))
                }
            }
        }
    } else {
        LazyColumn(
            state = listState,
            modifier = modifier.fillMaxWidth().padding(horizontal = if (compact) 8.dp else 14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(messages, key = { it.id }) { AgentMessageBubble(it, repository, onConfirmActions, onDismissActions) }
            if (busy) {
                item(key = "typing") {
                    Text("AI 正在检查与思考…", fontSize = 11.5.sp, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(6.dp))
                }
            }
        }
    }
}

@Composable
private fun AgentMessageBubble(
    msg: AgentChatUiMessage,
    repository: MinusOneRepository,
    onConfirmActions: (Long) -> Unit,
    onDismissActions: (Long) -> Unit
) {
    val isUser = msg.role == AgentMessageRole.USER
    val bg = resolveBubbleColor(msg)
    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = if (isUser) Alignment.CenterEnd else Alignment.CenterStart) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = bg,
            border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.fillMaxWidth(if (isUser) 0.88f else 0.96f)
        ) {
            AgentBubbleInnerContent(msg, isUser, repository, onConfirmActions, onDismissActions)
        }
    }
}

@Composable
private fun resolveBubbleColor(msg: AgentChatUiMessage) = when {
    msg.isError -> MaterialTheme.colorScheme.errorContainer
    msg.role == AgentMessageRole.USER -> MaterialTheme.colorScheme.primaryContainer
    msg.role == AgentMessageRole.SYSTEM_NOTICE -> MaterialTheme.colorScheme.secondaryContainer
    else -> MaterialTheme.colorScheme.surfaceContainerLow
}

@Composable
private fun AgentBubbleInnerContent(
    msg: AgentChatUiMessage,
    isUser: Boolean,
    repository: MinusOneRepository,
    onConfirmActions: (Long) -> Unit,
    onDismissActions: (Long) -> Unit
) {
    Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        msg.attachment?.let { att ->
            val imgTag = if (att.hasImage) " · 含图像" else ""
            Text("[附件] ${att.sourceLabel}$imgTag", fontSize = 10.5.sp, color = MaterialTheme.colorScheme.primary)
        }
        if (msg.traces.isNotEmpty()) {
            Text(
                msg.traces.joinToString(" · ") { "${it.toolName}:${it.summary}" },
                fontSize = 10.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (msg.text.isNotBlank()) Text(msg.text, fontSize = 12.5.sp)
        if (msg.modelLabel.isNotBlank() && !isUser) {
            Text("模型: ${msg.modelLabel}", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (msg.pendingActions.isNotEmpty()) {
            SelfAgentConfirmationCard(
                msg.pendingActions, msg.actionsResolved, msg.actionsConfirmed,
                repository, { onConfirmActions(msg.id) }, { onDismissActions(msg.id) }
            )
        }
    }
}

@Composable
private fun AgentInputComposer(
    inputText: String,
    onInputChange: (String) -> Unit,
    busy: Boolean,
    attachment: CapturedScreenAttachment?,
    onCaptureAction: (AiCaptureMode?) -> Unit,
    onSendOrClear: (clearAttachmentOnly: Boolean) -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            item {
                AssistChip(
                    onClick = { onCaptureAction(AiCaptureMode.REGION_IMAGE) },
                    label = { Text("区域截屏发图", fontSize = 11.sp) },
                    leadingIcon = { Icon(Icons.Rounded.CropFree, null, Modifier.size(14.dp)) }
                )
            }
            item {
                AssistChip(
                    onClick = { onCaptureAction(AiCaptureMode.REGION_OCR_TEXT) },
                    label = { Text("截屏 OCR 提字", fontSize = 11.sp) },
                    leadingIcon = { Icon(Icons.Rounded.Screenshot, null, Modifier.size(14.dp)) }
                )
            }
            item { AssistChip(onClick = { onCaptureAction(null) }, label = { Text("引用上次识屏", fontSize = 11.sp) }) }
        }
        attachment?.let { att ->
            Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.secondaryContainer) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "已附加：${att.sourceLabel} (${att.ocrText.take(28).ifBlank { "图像" }})",
                        fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = { onSendOrClear(true) }, modifier = Modifier.size(22.dp)) {
                        Icon(Icons.Rounded.Close, "移除附件", modifier = Modifier.size(14.dp))
                    }
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = inputText, onValueChange = onInputChange,
                placeholder = { Text("问负一屏故障、调整布局、写自定义卡片…", fontSize = 12.sp) },
                modifier = Modifier.weight(1f), maxLines = 3
            )
            IconButton(enabled = !busy && (inputText.isNotBlank() || attachment != null), onClick = { onSendOrClear(false) }) {
                Icon(Icons.Rounded.ArrowUpward, "发送")
            }
        }
    }
}
