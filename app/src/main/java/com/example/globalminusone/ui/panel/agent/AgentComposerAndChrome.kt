package com.example.globalminusone.ui.panel.agent

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import com.example.globalminusone.system.ai.AiCaptureMode
import com.example.globalminusone.system.ai.CapturedScreenAttachment
import com.example.globalminusone.ui.AppIcons as Icons
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val STARTER_ITEMS = listOf(
    "一键体检" to "请全面检查负一屏运行健康度、权限与最近错误日志",
    "排查报错" to "检查最近卡片或悬浮窗报错，并告诉我怎么处理",
    "生成卡片" to "帮我设计并预览一个极简待办/倒计时自定义 JSON 卡片",
    "整理布局" to "查看我当前页卡片布局，给出精简优化建议并等待确认"
)

internal enum class AgentActiveOverlay { NONE, SESSIONS, PRIVACY, MODEL_POOL, USAGE_STATS }

internal data class AgentChatCallbacks(
    val onOpenPanelPod: (String) -> Boolean = { false },
    val onBeforeCaptureLaunch: () -> Unit = {}
)

internal data class AgentWindowChromeActions(
    val isExpanded: Boolean = false,
    val onToggleExpand: (() -> Unit)? = null,
    val onPopOutLarge: (() -> Unit)? = null
)

@Suppress("LongParameterList")
@Composable
internal fun AgentBottomDockBar(
    saConfig: ScreenAssistantConfig,
    showDiagnostics: Boolean,
    moreMenuOpen: Boolean,
    onSelectMode: (Boolean) -> Unit,
    onNewChat: () -> Unit,
    onToggleMoreMenu: () -> Unit,
    onOpenModelPool: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(modifier = modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.fillMaxWidth()) {
            HorizontalDivider(thickness = 0.6.dp, color = MaterialTheme.colorScheme.outlineVariant)
            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(horizontal = 8.dp, vertical = 5.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(shape = RoundedCornerShape(999.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                    Row(Modifier.padding(2.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        ModeSegmentTab("AI", !showDiagnostics) { onSelectMode(false) }
                        ModeSegmentTab("诊断", showDiagnostics) { onSelectMode(true) }
                    }
                }
                ActiveModelSelectorPill(
                    saConfig = saConfig,
                    onOpenModelPool = onOpenModelPool,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onNewChat, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Rounded.Add, "新对话", Modifier.size(18.dp))
                }
                Surface(
                    onClick = onToggleMoreMenu,
                    shape = CircleShape,
                    color = if (moreMenuOpen) MaterialTheme.colorScheme.primaryContainer
                    else MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.size(36.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            Icons.Rounded.MoreHoriz,
                            "更多菜单",
                            Modifier.size(18.dp),
                            tint = if (moreMenuOpen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }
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

@Suppress("LongParameterList")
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
    val scope = rememberCoroutineScope()
    val isNearBottom by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: 0
            info.totalItemsCount == 0 || lastVisible >= info.totalItemsCount - 2
        }
    }
    val lastMsg = messages.lastOrNull()
    LaunchedEffect(messages.size, lastMsg?.text?.length, lastMsg?.reasoning?.length) {
        if (messages.isEmpty() || !isNearBottom || listState.isScrollInProgress) return@LaunchedEffect
        delay(60L)
        if (!listState.isScrollInProgress && isNearBottom) listState.scrollToItem(messages.size)
    }
    val lastAssistantIndex = remember(messages) { messages.indexOfLast { it.role == AgentMessageRole.ASSISTANT } }

    Column(modifier = modifier.fillMaxWidth()) {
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
                        onClick = { scope.launch { listState.animateScrollToItem(messages.size) } },
                        modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun ScrollToBottomPill(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(999.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
        shadowElevation = 4.dp,
        border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(Icons.Rounded.ArrowDownward, null, Modifier.size(13.dp), tint = MaterialTheme.colorScheme.primary)
            Text("回到底部", fontSize = 11.sp, fontWeight = FontWeight.Medium)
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
        modifier = modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(Icons.Rounded.AutoAwesome, null, Modifier.size(24.dp), tint = MaterialTheme.colorScheme.primary)
        Text("全局负一屏 AI 管家", fontSize = 14.5.sp, fontWeight = FontWeight.Bold)
        Text(
            "直接读写自身布局与设置，支持流式思考链、卡片生成与截屏识图联动",
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 4.dp)
        )
        STARTER_ITEMS.chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pair.forEach { (title, prompt) ->
                    StarterPromptCard(title, prompt, { onStarterClick(prompt) }, Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun StarterPromptCard(
    title: String,
    prompt: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(Modifier.padding(9.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
            Text(
                prompt,
                fontSize = 10.5.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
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

@Suppress("LongParameterList")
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
            Surface(
                onClick = { attachMenuOpen = !attachMenuOpen },
                shape = CircleShape,
                color = if (attachMenuOpen) MaterialTheme.colorScheme.primaryContainer
                else MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.padding(bottom = 4.dp).size(36.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        if (attachMenuOpen) Icons.Rounded.Close else Icons.Rounded.Add,
                        "更多输入与截屏",
                        Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            }
            OutlinedTextField(
                value = inputText,
                onValueChange = onInputChange,
                placeholder = { Text("输入指令或直接提问…", fontSize = 12.sp) },
                maxLines = 4,
                shape = RoundedCornerShape(18.dp),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { if (canSend) onPrimaryOrClear(false) }),
                modifier = Modifier.weight(1f)
            )
            ComposerActionCircleButton(busy = busy, enabled = busy || canSend) {
                onPrimaryOrClear(false)
            }
        }
    }
}

@Composable
private fun ComposerAttachPopover(
    onCaptureAction: (AiCaptureMode?) -> Unit,
    onPasteClipboard: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(Modifier.fillMaxWidth().padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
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
}

@Composable
private fun AttachMenuChip(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(9.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(icon, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary)
            Text(label, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun AttachmentPreviewChip(attachment: CapturedScreenAttachment, supportsVision: Boolean, onClear: () -> Unit) {
    Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.primaryContainer) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                formatAttachmentPreviewText(attachment, supportsVision),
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
        modifier = Modifier.padding(bottom = 2.dp).size(40.dp)
    ) {
        Box(contentAlignment = Alignment.Center) {
            if (busy) {
                Box(Modifier.size(13.dp).clip(RoundedCornerShape(3.dp)).background(MaterialTheme.colorScheme.onError))
            } else {
                Icon(
                    Icons.Rounded.ArrowUpward,
                    "发送",
                    tint = if (enabled) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}
