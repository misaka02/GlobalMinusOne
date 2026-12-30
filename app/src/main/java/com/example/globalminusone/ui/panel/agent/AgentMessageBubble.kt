package com.example.globalminusone.ui.panel.agent

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.agent.AgentBubbleActions
import com.example.globalminusone.data.agent.AgentChatUiMessage
import com.example.globalminusone.data.agent.AgentMessageRole
import com.example.globalminusone.data.agent.AgentNoticeTone
import com.example.globalminusone.data.agent.AgentReaderTab
import com.example.globalminusone.data.agent.classifyNoticeTone
import com.example.globalminusone.data.agent.shouldRenderNoticeAsCard
import com.example.globalminusone.data.style.GmoMetricsDp
import com.example.globalminusone.system.copyTextWithToast
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.ui.AppIcons as Icons

private const val LONG_REPLY_READER_HINT_CHARS = 900
private const val LONG_REPLY_COLLAPSE_CHARS = 2_400

@NonRestartableComposable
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

@NonRestartableComposable
@Composable
private fun SystemNoticeItem(text: String) {
    val gmo = GmoTheme.colors
    val trimmed = text.trim()
    if (!shouldRenderNoticeAsCard(trimmed)) {
        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = gmo.surfaceCard
            ) {
                SelectionContainer {
                    Text(
                        text = trimmed,
                        fontSize = 11.sp,
                        color = gmo.textSecondary,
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
    val gmo = GmoTheme.colors
    val tone = classifyNoticeTone(trimmed)
    val bg = if (tone == AgentNoticeTone.ERROR) gmo.destructiveSoft else gmo.surfaceCard
    val fg = if (tone == AgentNoticeTone.ERROR) gmo.destructive else gmo.textPrimary
    val (icon, iconTint) = when (tone) {
        AgentNoticeTone.ERROR -> Icons.Rounded.Warning to gmo.destructive
        AgentNoticeTone.SUCCESS -> Icons.Rounded.CheckCircle to gmo.accent
        AgentNoticeTone.INFO -> Icons.Rounded.Info to gmo.textSecondary
    }
    var expanded by remember(trimmed) { mutableStateOf(false) }
    val summary = remember(trimmed) { com.example.globalminusone.data.agent.formatNoticeCollapsedSummary(trimmed) }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
        color = bg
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
                Text(if (expanded) "收起 ▴" else "明细 ▾", fontSize = 10.5.sp, color = gmo.accentText, fontWeight = FontWeight.Medium)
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

@NonRestartableComposable
@Composable
private fun UserChatBubble(msg: AgentChatUiMessage, onEditPrompt: (String) -> Unit) {
    val context = LocalContext.current
    val gmo = GmoTheme.colors
    Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
        Surface(
            modifier = Modifier.widthIn(max = 310.dp),
            shape = RoundedCornerShape(16.dp, 16.dp, 4.dp, 16.dp),
            color = gmo.accentSoft
        ) {
            Column(Modifier.padding(horizontal = 12.dp, vertical = 9.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                msg.attachment?.let { att ->
                    Surface(shape = RoundedCornerShape(6.dp), color = gmo.accent.copy(alpha = 0.16f)) {
                        Text(
                            text = "${att.sourceLabel} · ${att.width}×${att.height}",
                            fontSize = 10.sp,
                            color = gmo.accentText,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
                if (msg.text.isNotBlank()) {
                    SelectionContainer {
                        Text(msg.text, fontSize = 13.sp, lineHeight = 19.sp, color = gmo.textPrimary)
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

private fun shouldShowHeaderReaderButton(msg: AgentChatUiMessage): Boolean =
    !msg.isStreaming && (msg.text.length >= LONG_REPLY_READER_HINT_CHARS || msg.reasoning.length >= 400)

private fun defaultReaderTabForMessage(msg: AgentChatUiMessage): AgentReaderTab =
    if (msg.text.isNotBlank()) AgentReaderTab.ANSWER else AgentReaderTab.REASONING

@NonRestartableComposable
@Composable
private fun AssistantChatBubble(
    msg: AgentChatUiMessage,
    repository: MinusOneRepository,
    actions: AgentBubbleActions
) {
    val gmo = GmoTheme.colors
    val bg = if (msg.isError) gmo.destructiveSoft else gmo.surfaceCard
    val fg = if (msg.isError) gmo.destructive else gmo.textPrimary
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp, 16.dp, 16.dp, 4.dp),
        color = bg
    ) {
        Column(Modifier.padding(11.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            AssistantHeaderRow(msg, shouldShowHeaderReaderButton(msg)) {
                actions.onOpenReader(msg.id, defaultReaderTabForMessage(msg))
            }
            AssistantReasoningAndTraces(msg) { actions.onOpenReader(msg.id, AgentReaderTab.REASONING) }
            if (msg.isStreaming && msg.streamingStatus.isNotBlank()) StreamingStatusRow(msg.streamingStatus)
            if (msg.text.isNotBlank()) AssistantReplyTextSection(msg, fg, actions)
            AssistantActionAndFooter(msg, repository, actions)
        }
    }
}

@Composable
private fun AssistantReplyTextSection(
    msg: AgentChatUiMessage,
    fg: androidx.compose.ui.graphics.Color,
    actions: AgentBubbleActions
) {
    val gmo = GmoTheme.colors
    val isExtraLong = !msg.isStreaming && msg.text.length > LONG_REPLY_COLLAPSE_CHARS
    var replyCollapsed by remember(msg.id) { mutableStateOf(false) }
    val shownText = if (isExtraLong && replyCollapsed) {
        msg.text.take(900).trimEnd() + "\n\n…（已折叠其余 ${msg.text.length - 900} 字）"
    } else {
        msg.text
    }
    val openCode = if (!msg.isStreaming) { { actions.onOpenReader(msg.id, AgentReaderTab.CODE) } } else null
    AgentMarkdownText(
        markdown = shownText,
        textColor = fg,
        accent = gmo.accent,
        codeBg = gmo.surfaceWell,
        onOpenCodeReader = openCode
    )
    if (isExtraLong) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            SmallActionChip(
                if (replyCollapsed) Icons.Rounded.KeyboardArrowDown else Icons.Rounded.KeyboardArrowUp,
                if (replyCollapsed) "展开全文 (${msg.text.length}字)" else "折叠长回复"
            ) { replyCollapsed = !replyCollapsed }
            SmallActionChip(Icons.Rounded.OpenInNew, "全屏阅读") {
                actions.onOpenReader(msg.id, AgentReaderTab.ANSWER)
            }
        }
    }
}

@NonRestartableComposable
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

@NonRestartableComposable
@Composable
private fun AssistantReasoningAndTraces(msg: AgentChatUiMessage, onOpenReasoningReader: () -> Unit) {
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (msg.reasoning.isNotBlank() || msg.isThinkingNow) {
            ThinkingChainCard(
                msg = msg,
                onCopyReasoning = { copyTextWithToast(context, "Reasoning", msg.reasoning, "已复制思考过程") },
                onOpenReader = onOpenReasoningReader
            )
        }
        if (msg.traces.isNotEmpty()) {
            ToolTraceCollapsiblePill(msg)
        }
    }
}

@NonRestartableComposable
@Composable
private fun StreamingStatusRow(status: String) {
    val gmo = GmoTheme.colors
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(Modifier.size(12.dp), strokeWidth = 1.8.dp, color = gmo.accent)
        Text(status, fontSize = 11.sp, color = gmo.accentText)
    }
}

@NonRestartableComposable
@Composable
private fun AssistantHeaderRow(
    msg: AgentChatUiMessage,
    showReaderBtn: Boolean = false,
    onOpenReader: () -> Unit = {}
) {
    val gmo = GmoTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Rounded.AutoAwesome, null, Modifier.size(13.dp), tint = gmo.accent)
            Text(
                text = if (msg.modelLabel.isNotBlank()) "AI 管家 · ${msg.modelLabel}" else "AI 管家",
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = gmo.accentText,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
            )
        }
        if (showReaderBtn) {
            SmallActionChip(Icons.Rounded.OpenInNew, "全屏阅读", onOpenReader)
        }
    }
}

@Composable
private fun ToolTraceCollapsiblePill(msg: AgentChatUiMessage) {
    val gmo = GmoTheme.colors
    var expanded by remember { mutableStateOf(false) }
    Surface(
        onClick = { expanded = !expanded },
        shape = RoundedCornerShape(GmoMetricsDp.PILL_RADIUS.dp),
        color = gmo.surfaceWell
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 9.dp, vertical = 6.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    "已执行 ${msg.traces.size} 个自身工具",
                    fontSize = 11.sp, fontWeight = FontWeight.Medium, color = gmo.textPrimary
                )
                Text(if (expanded) "▴" else "▾", fontSize = 10.5.sp, color = gmo.textSecondary)
            }
            AnimatedVisibility(visible = expanded) {
                SelectionContainer {
                    Column(Modifier.padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        msg.traces.forEach { t ->
                            Text(
                                text = "• ${t.toolName}: ${t.summary}",
                                fontSize = 10.5.sp,
                                color = if (t.isError) gmo.destructive else gmo.textSecondary
                            )
                        }
                    }
                }
            }
        }
    }
}

@NonRestartableComposable
@Composable
private fun AssistantFooterActions(msg: AgentChatUiMessage, actions: AgentBubbleActions) {
    val context = LocalContext.current
    val gmo = GmoTheme.colors
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (msg.text.isNotBlank()) {
            SmallActionChip(Icons.Rounded.ContentCopy, "复制") {
                copyTextWithToast(context, "AgentReply", msg.text, "已复制回复全文")
            }
            SmallActionChip(Icons.Rounded.OpenInNew, "阅读") {
                actions.onOpenReader(msg.id, AgentReaderTab.ANSWER)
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
                shape = RoundedCornerShape(GmoMetricsDp.PILL_RADIUS.dp),
                color = gmo.surfaceControl
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.Refresh, null, Modifier.size(11.dp), tint = gmo.accentText)
                    Text("重新生成", fontSize = 10.5.sp, color = gmo.accentText)
                }
            }
        }
    }
}

@NonRestartableComposable
@Composable
internal fun SmallActionChip(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit
) {
    val gmo = GmoTheme.colors
    Surface(onClick = onClick, shape = RoundedCornerShape(GmoMetricsDp.PILL_RADIUS.dp), color = gmo.surfaceControl) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(icon, null, Modifier.size(11.dp), tint = gmo.textSecondary)
            Text(label, fontSize = 10.5.sp, color = gmo.textSecondary)
        }
    }
}
