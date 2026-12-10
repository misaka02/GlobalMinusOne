package com.example.globalminusone.ui.panel.agent

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.agent.AgentBubbleActions
import com.example.globalminusone.data.agent.AgentChatUiMessage
import com.example.globalminusone.data.agent.AgentMessageRole
import com.example.globalminusone.data.agent.AgentNoticeTone
import com.example.globalminusone.data.agent.classifyNoticeTone
import com.example.globalminusone.data.agent.shouldRenderNoticeAsCard
import com.example.globalminusone.system.copyTextWithToast
import com.example.globalminusone.ui.AppIcons as Icons
import java.util.Locale

@Composable
internal fun AgentMessageBubble(
    msg: AgentChatUiMessage,
    repository: MinusOneRepository,
    actions: AgentBubbleActions
) {
    Box(modifier = Modifier.fillMaxWidth()) {
        when (msg.role) {
            AgentMessageRole.SYSTEM_NOTICE -> SystemNoticeItem(msg.text)
            AgentMessageRole.USER -> UserChatBubble(msg, actions.onEditPrompt)
            AgentMessageRole.ASSISTANT -> AssistantChatBubble(msg, repository, actions)
        }
    }
}

@Composable
private fun SystemNoticeItem(text: String) {
    val trimmed = text.trim()
    if (!shouldRenderNoticeAsCard(trimmed)) {
        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                SelectionContainer {
                    Text(
                        text = trimmed,
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                    )
                }
            }
        }
        return
    }
    ExpandableNoticeCard(trimmed)
}

@Composable
private fun ExpandableNoticeCard(trimmed: String) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val tone = classifyNoticeTone(trimmed)
    val bg = if (tone == AgentNoticeTone.ERROR) cs.errorContainer.copy(alpha = 0.45f) else cs.surfaceContainerLow
    val border = if (tone == AgentNoticeTone.ERROR) cs.error.copy(alpha = 0.55f) else cs.outlineVariant
    val fg = if (tone == AgentNoticeTone.ERROR) cs.onErrorContainer else cs.onSurface
    val (icon, iconTint) = when (tone) {
        AgentNoticeTone.ERROR -> Icons.Rounded.Warning to cs.error
        AgentNoticeTone.SUCCESS -> Icons.Rounded.CheckCircle to cs.primary
        AgentNoticeTone.INFO -> Icons.Rounded.Info to cs.onSurfaceVariant
    }
    var expanded by remember(trimmed) { mutableStateOf(false) }
    val summary = remember(trimmed) { com.example.globalminusone.data.agent.formatNoticeCollapsedSummary(trimmed) }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        color = bg,
        border = BorderStroke(0.6.dp, border)
    ) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded }
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(icon, null, Modifier.size(14.dp), tint = iconTint)
                Text(
                    summary,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = fg,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Text(if (expanded) "收起 ▴" else "明细 ▾", fontSize = 10.5.sp, color = cs.primary, fontWeight = FontWeight.Medium)
            }
            AnimatedVisibility(visible = expanded) {
                Column(Modifier.padding(start = 10.dp, end = 10.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Box(Modifier.fillMaxWidth().heightIn(max = 200.dp).verticalScroll(rememberScrollState())) {
                        SelectionContainer { Text(trimmed, fontSize = 11.sp, lineHeight = 16.sp, color = fg) }
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        SmallActionChip(Icons.Rounded.ContentCopy, "复制日志") {
                            copyTextWithToast(context, "AgentLog", trimmed, "已复制执行日志")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun UserChatBubble(msg: AgentChatUiMessage, onEditPrompt: (String) -> Unit) {
    val context = LocalContext.current
    Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
        Surface(
            modifier = Modifier.widthIn(max = 310.dp),
            shape = RoundedCornerShape(16.dp, 16.dp, 4.dp, 16.dp),
            color = MaterialTheme.colorScheme.primaryContainer
        ) {
            Column(Modifier.padding(horizontal = 12.dp, vertical = 9.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                msg.attachment?.let { att ->
                    Surface(shape = RoundedCornerShape(6.dp), color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)) {
                        Text(
                            text = "${att.sourceLabel} · ${att.width}×${att.height}",
                            fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
                if (msg.text.isNotBlank()) {
                    SelectionContainer {
                        Text(msg.text, fontSize = 13.sp, lineHeight = 19.sp, color = MaterialTheme.colorScheme.onPrimaryContainer)
                    }
                    Row(
                        modifier = Modifier.align(Alignment.End),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        SmallActionChip(Icons.Rounded.Edit, "编辑重填") { onEditPrompt(msg.text) }
                        SmallActionChip(Icons.Rounded.ContentCopy, "复制") {
                            copyTextWithToast(context, "UserMessage", msg.text, "已复制消息")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AssistantChatBubble(
    msg: AgentChatUiMessage,
    repository: MinusOneRepository,
    actions: AgentBubbleActions
) {
    val bg = if (msg.isError) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceContainerLow
    val fg = if (msg.isError) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurface
    val border = if (msg.isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.outlineVariant

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp, 16.dp, 16.dp, 4.dp),
        color = bg,
        border = BorderStroke(0.6.dp, border)
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            AssistantHeaderRow(msg)
            AssistantReasoningAndTraces(msg)
            if (msg.isStreaming && msg.streamingStatus.isNotBlank()) {
                StreamingStatusRow(msg.streamingStatus)
            }
            if (msg.text.isNotBlank()) {
                AgentMarkdownText(
                    markdown = msg.text,
                    textColor = fg,
                    accent = MaterialTheme.colorScheme.primary,
                    codeBg = MaterialTheme.colorScheme.surfaceContainerHighest
                )
            }
            AssistantActionAndFooter(msg, repository, actions)
        }
    }
}

@Composable
private fun AssistantActionAndFooter(
    msg: AgentChatUiMessage,
    repository: MinusOneRepository,
    actions: AgentBubbleActions
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (msg.pendingActions.isNotEmpty()) {
            SelfAgentConfirmationCard(
                actions = msg.pendingActions,
                resolved = msg.actionsResolved,
                confirmed = msg.actionsConfirmed,
                repository = repository,
                onConfirm = { actions.onConfirmActions(msg.id) },
                onDismiss = { actions.onDismissActions(msg.id) }
            )
        }
        if (!msg.isStreaming && msg.usage != null && msg.usage.totalTokens > 0) {
            MessageUsageMetaRow(msg)
        }
        if (!msg.isStreaming && (msg.text.isNotBlank() || msg.reasoning.isNotBlank())) {
            AssistantFooterActions(msg, actions)
        }
    }
}

@Composable
private fun AssistantReasoningAndTraces(msg: AgentChatUiMessage) {
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (msg.reasoning.isNotBlank() || msg.isThinkingNow) {
            ThinkingChainCard(
                msg = msg,
                onCopyReasoning = { copyTextWithToast(context, "Reasoning", msg.reasoning, "已复制思考过程") }
            )
        }
        if (msg.traces.isNotEmpty()) {
            ToolTraceCollapsiblePill(msg)
        }
    }
}

@Composable
private fun StreamingStatusRow(status: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(Modifier.size(12.dp), strokeWidth = 1.8.dp)
        Text(status, fontSize = 11.sp, color = MaterialTheme.colorScheme.primary)
    }
}

@Composable
private fun AssistantHeaderRow(msg: AgentChatUiMessage) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.AutoAwesome, null, Modifier.size(13.dp), tint = MaterialTheme.colorScheme.primary)
            Text(
                text = if (msg.modelLabel.isNotBlank()) "AI 管家 · ${msg.modelLabel}" else "AI 管家",
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary
            )
        }
    }
}

@Composable
private fun ThinkingChainCard(
    msg: AgentChatUiMessage,
    onCopyReasoning: () -> Unit
) {
    var userToggled by remember(msg.id) { mutableStateOf<Boolean?>(null) }
    val streamingKeepOpen = msg.isStreaming && msg.text.isBlank()
    val expanded = userToggled ?: (msg.isThinkingNow || streamingKeepOpen)
    val secText = if (msg.thinkingDurationMs > 0L) String.format(Locale.ROOT, "%.1fs", msg.thinkingDurationMs / 1000f) else ""
    val title = resolveThinkingTitle(msg.isThinkingNow, secText)
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { userToggled = !expanded }
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (msg.isThinkingNow) CircularProgressIndicator(Modifier.size(11.dp), strokeWidth = 1.6.dp)
                    Text(
                        text = title,
                        style = TextStyle(
                            fontSize = 11.sp, fontWeight = FontWeight.Medium,
                            fontFeatureSettings = "tnum", color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    )
                }
                Text(if (expanded) "收起 ▴" else "展开 ▾", fontSize = 10.5.sp, color = MaterialTheme.colorScheme.primary)
            }
            AnimatedVisibility(
                visible = expanded && msg.reasoning.isNotBlank(),
                enter = fadeIn(tween(150)) + expandVertically(tween(150)),
                exit = fadeOut(tween(150)) + shrinkVertically(tween(150))
            ) {
                ThinkingChainBody(msg.reasoning, msg.isThinkingNow || streamingKeepOpen, onCopyReasoning)
            }
        }
    }
}

@Composable
private fun ThinkingChainBody(reasoning: String, useStreamingBox: Boolean, onCopyReasoning: () -> Unit) {
    val scrollState = rememberScrollState()
    LaunchedEffect(reasoning.length, useStreamingBox) {
        if (useStreamingBox) scrollState.scrollTo(scrollState.maxValue)
    }
    Column(Modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, bottom = 8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(
                Modifier.width(2.5.dp).height(18.dp).clip(RoundedCornerShape(2.dp))
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.45f))
            )
            if (useStreamingBox) {
                Box(Modifier.weight(1f).heightIn(max = 136.dp).verticalScroll(scrollState)) {
                    Text(reasoning, fontSize = 11.5.sp, lineHeight = 16.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else {
                SelectionContainer(Modifier.weight(1f)) {
                    Text(reasoning, fontSize = 11.5.sp, lineHeight = 16.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        Row(modifier = Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.End) {
            SmallActionChip(Icons.Rounded.ContentCopy, "复制思考", onCopyReasoning)
        }
    }
}

private fun resolveThinkingTitle(isThinkingNow: Boolean, secText: String): String = when {
    isThinkingNow -> if (secText.isNotEmpty()) "正在深度思考 · $secText" else "正在深度思考…"
    secText.isNotEmpty() -> "已深度思考 · $secText"
    else -> "思考过程"
}

@Composable
private fun ToolTraceCollapsiblePill(msg: AgentChatUiMessage) {
    var expanded by remember { mutableStateOf(false) }
    Surface(
        onClick = { expanded = !expanded },
        shape = RoundedCornerShape(9.dp),
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f)
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 9.dp, vertical = 6.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    "已执行 ${msg.traces.size} 个自身工具",
                    fontSize = 11.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSecondaryContainer
                )
                Text(if (expanded) "▴" else "▾", fontSize = 10.5.sp, color = MaterialTheme.colorScheme.onSecondaryContainer)
            }
            AnimatedVisibility(visible = expanded) {
                SelectionContainer {
                    Column(Modifier.padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        msg.traces.forEach { t ->
                            Text(
                                text = "• ${t.toolName}: ${t.summary}",
                                fontSize = 10.5.sp,
                                color = if (t.isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AssistantFooterActions(msg: AgentChatUiMessage, actions: AgentBubbleActions) {
    val context = LocalContext.current
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (msg.text.isNotBlank()) {
            SmallActionChip(Icons.Rounded.ContentCopy, "复制回复") {
                copyTextWithToast(context, "AgentReply", msg.text, "已复制回复全文")
            }
        }
        if (msg.reasoning.isNotBlank()) {
            SmallActionChip(Icons.Rounded.ContentCopy, "复制思考") {
                copyTextWithToast(context, "Reasoning", msg.reasoning, "已复制思考过程")
            }
        }
        if (actions.isLastAssistant && !actions.isBusy) {
            Surface(
                onClick = actions.onRegenerateLast,
                shape = RoundedCornerShape(7.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.Refresh, null, Modifier.size(11.dp), tint = MaterialTheme.colorScheme.primary)
                    Text("重新生成", fontSize = 10.5.sp, color = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}

@Composable
private fun SmallActionChip(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit
) {
    Surface(onClick = onClick, shape = RoundedCornerShape(7.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(icon, null, Modifier.size(11.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(label, fontSize = 10.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
