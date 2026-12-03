package com.example.globalminusone.ui.panel.agent

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.ScreenAssistantConfig
import com.example.globalminusone.data.agent.AgentBubbleActions
import com.example.globalminusone.data.agent.AgentChatUiMessage
import com.example.globalminusone.data.agent.AgentMessageRole
import com.example.globalminusone.data.ai.AiUsageSlot
import com.example.globalminusone.system.ai.AiCaptureMode
import com.example.globalminusone.system.ai.CapturedScreenAttachment
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.settings.AiModelQuickSwitcherBar

private val STARTER_ITEMS = listOf(
    "一键体检" to "请全面检查负一屏运行健康度、权限与最近错误日志",
    "排查报错" to "检查最近卡片或悬浮窗报错，并告诉我怎么处理",
    "生成卡片" to "帮我设计并预览一个极简待办/倒计时自定义 JSON 卡片",
    "整理布局" to "查看我当前页卡片布局，给出精简优化建议并等待确认"
)

internal enum class AgentActiveOverlay { NONE, SESSIONS, PRIVACY, MODEL_POOL }

internal data class AgentChatCallbacks(
    val onOpenPanelPod: (String) -> Unit = {},
    val onBeforeCaptureLaunch: () -> Unit = {},
    val onPopOutLargeWindow: (() -> Unit)? = null
)

@Composable
internal fun AgentSlimTopBar(
    saConfig: ScreenAssistantConfig,
    showDiagnostics: Boolean,
    onSelectMode: (Boolean) -> Unit,
    onNewChat: () -> Unit,
    onOpenOverlay: (AgentActiveOverlay) -> Unit,
    onPopOutLarge: (() -> Unit)?
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(shape = RoundedCornerShape(999.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                Row(Modifier.padding(2.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    ModeSegmentTab("AI 管家", !showDiagnostics) { onSelectMode(false) }
                    ModeSegmentTab("运行诊断", showDiagnostics) { onSelectMode(true) }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onNewChat, modifier = Modifier.size(30.dp)) {
                    Icon(Icons.Rounded.Add, "新对话", Modifier.size(16.dp))
                }
                IconButton(onClick = { onOpenOverlay(AgentActiveOverlay.SESSIONS) }, modifier = Modifier.size(30.dp)) {
                    Icon(Icons.Rounded.History, "历史对话", Modifier.size(16.dp))
                }
                IconButton(onClick = { onOpenOverlay(AgentActiveOverlay.PRIVACY) }, modifier = Modifier.size(30.dp)) {
                    Icon(Icons.Rounded.Shield, "隐私权限", Modifier.size(16.dp))
                }
                if (onPopOutLarge != null) {
                    IconButton(onClick = onPopOutLarge, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Rounded.OpenInNew, "设置大窗", Modifier.size(15.dp))
                    }
                }
            }
        }
        AiModelQuickSwitcherBar(
            slot = AiUsageSlot.AGENT,
            fallbackSaConfig = saConfig,
            onOpenManagePool = { onOpenOverlay(AgentActiveOverlay.MODEL_POOL) },
            compact = true
        )
    }
}

@Composable
private fun ModeSegmentTab(label: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(999.dp),
        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh
    ) {
        Text(
            text = label,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
        )
    }
}

@Composable
internal fun AgentConversationArea(
    repository: MinusOneRepository,
    messages: List<AgentChatUiMessage>,
    busy: Boolean,
    undoTitle: String?,
    onStarterClick: (String) -> Unit,
    onUndo: () -> Unit,
    bubbleActions: AgentBubbleActions,
    modifier: Modifier = Modifier
) {
    val listState = rememberLazyListState()
    val lastMsg = messages.lastOrNull()
    LaunchedEffect(messages.size, lastMsg?.text?.length, lastMsg?.reasoning?.length) {
        if (messages.isNotEmpty()) listState.scrollToItem(messages.lastIndex)
    }
    val lastAssistantIndex = remember(messages) { messages.indexOfLast { it.role == AgentMessageRole.ASSISTANT } }

    Column(modifier = modifier.fillMaxWidth()) {
        if (undoTitle != null) UndoActionStrip(undoTitle, onUndo)
        if (messages.isEmpty()) {
            AgentEmptyStarterGrid(onStarterClick, Modifier.weight(1f))
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                itemsIndexed(messages, key = { _, m -> m.id }) { idx, msg ->
                    AgentMessageBubble(
                        msg = msg,
                        repository = repository,
                        actions = bubbleActions.copy(isLastAssistant = idx == lastAssistantIndex, isBusy = busy)
                    )
                }
            }
        }
    }
}

@Composable
private fun UndoActionStrip(title: String, onUndo: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp),
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.secondaryContainer
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "已完成：$title",
                fontSize = 11.sp, color = MaterialTheme.colorScheme.onSecondaryContainer,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
            )
            TextButton(onClick = onUndo) {
                Icon(Icons.Rounded.RestartAlt, null, Modifier.size(14.dp))
                Text(" 撤销", fontSize = 11.5.sp)
            }
        }
    }
}

@Composable
private fun AgentEmptyStarterGrid(onStarterClick: (String) -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxWidth().padding(14.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(Icons.Rounded.AutoAwesome, null, Modifier.size(26.dp), tint = MaterialTheme.colorScheme.primary)
        Text("全局负一屏 AI 管家", fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 6.dp))
        Text(
            "仅读取/控制负一屏自身状态，支持流式思考链、Markdown 复制、多会话与截屏识图联动",
            fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 3.dp, bottom = 14.dp)
        )
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            STARTER_ITEMS.chunked(2).forEach { pair ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    pair.forEach { (title, prompt) ->
                        Surface(
                            onClick = { onStarterClick(prompt) },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant)
                        ) {
                            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(title, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
                                Text(
                                    prompt, fontSize = 10.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2, overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun AgentModernComposer(
    inputText: String,
    onInputChange: (String) -> Unit,
    busy: Boolean,
    attachment: CapturedScreenAttachment?,
    onCaptureAction: (AiCaptureMode?) -> Unit,
    onPrimaryOrClear: (clearAttachmentOnly: Boolean) -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        attachment?.let { att -> AttachmentPreviewChip(att) { onPrimaryOrClear(true) } }
        QuickCaptureStrip(onCaptureAction)
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Bottom) {
            OutlinedTextField(
                value = inputText,
                onValueChange = onInputChange,
                placeholder = { Text("输入指令或直接问截屏问题…", fontSize = 12.5.sp) },
                maxLines = 4,
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.weight(1f)
            )
            ComposerActionCircleButton(busy = busy, enabled = busy || inputText.isNotBlank() || attachment != null) {
                onPrimaryOrClear(false)
            }
        }
    }
}

@Composable
private fun AttachmentPreviewChip(attachment: CapturedScreenAttachment, onClear: () -> Unit) {
    Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.primaryContainer) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "已附带：${attachment.sourceLabel} (${attachment.ocrText.length} 字)",
                fontSize = 11.sp, color = MaterialTheme.colorScheme.onPrimaryContainer,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
            )
            IconButton(onClick = onClear, modifier = Modifier.size(22.dp)) {
                Icon(Icons.Rounded.Close, "移除附件", Modifier.size(14.dp))
            }
        }
    }
}

@Composable
private fun QuickCaptureStrip(onCaptureAction: (AiCaptureMode?) -> Unit) {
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
        item {
            AssistChip(onClick = { onCaptureAction(null) }, label = { Text("引用上次识屏", fontSize = 11.sp) })
        }
    }
}

@Composable
private fun ComposerActionCircleButton(busy: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        color = when {
            busy -> MaterialTheme.colorScheme.error
            enabled -> MaterialTheme.colorScheme.primary
            else -> MaterialTheme.colorScheme.surfaceContainerHigh
        },
        modifier = Modifier.size(44.dp)
    ) {
        Box(contentAlignment = Alignment.Center) {
            if (busy) {
                Box(Modifier.size(14.dp).clip(RoundedCornerShape(3.dp)).background(MaterialTheme.colorScheme.onError))
            } else {
                Icon(
                    Icons.Rounded.ArrowUpward,
                    "发送",
                    tint = if (enabled) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}
