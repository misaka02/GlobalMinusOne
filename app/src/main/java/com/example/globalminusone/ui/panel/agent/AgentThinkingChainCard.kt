package com.example.globalminusone.ui.panel.agent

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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonRestartableComposable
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.agent.AgentChatUiMessage
import com.example.globalminusone.ui.AppIcons as Icons
import kotlinx.coroutines.launch
import java.util.Locale

@Composable
internal fun ThinkingChainCard(
    msg: AgentChatUiMessage,
    onCopyReasoning: () -> Unit,
    onOpenReader: () -> Unit
) {
    var expanded by remember(msg.id) { mutableStateOf<Boolean?>(null) }
    val streamingKeepOpen = msg.isStreaming && msg.text.isBlank()
    val isExpanded = expanded ?: (msg.isThinkingNow || streamingKeepOpen)
    val secText = if (msg.thinkingDurationMs > 0L) String.format(Locale.ROOT, "%.1fs", msg.thinkingDurationMs / 1000f) else ""
    val title = resolveThinkingTitle(msg.isThinkingNow, secText, msg.reasoning.length)
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(Modifier.fillMaxWidth()) {
            ThinkingChainHeaderRow(title, msg.isThinkingNow, isExpanded) { expanded = !isExpanded }
            if (isExpanded && msg.reasoning.isNotBlank()) {
                ThinkingChainBody(msg.reasoning, msg.isThinkingNow || streamingKeepOpen, onCopyReasoning, onOpenReader)
            }
        }
    }
}

@NonRestartableComposable
@Composable
private fun ThinkingChainHeaderRow(
    title: String,
    isThinkingNow: Boolean,
    isExpanded: Boolean,
    onToggle: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(horizontal = 10.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (isThinkingNow) CircularProgressIndicator(Modifier.size(11.dp), strokeWidth = 1.6.dp)
            Text(
                text = title,
                style = TextStyle(
                    fontSize = 11.sp, fontWeight = FontWeight.Medium,
                    fontFeatureSettings = "tnum", color = MaterialTheme.colorScheme.onSurfaceVariant
                ),
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
        Text(if (isExpanded) "收起 ▴" else "展开 ▾", fontSize = 10.5.sp, color = MaterialTheme.colorScheme.primary)
    }
}

@Composable
private fun ThinkingChainBody(
    reasoning: String,
    useStreamingBox: Boolean,
    onCopyReasoning: () -> Unit,
    onOpenReader: () -> Unit
) {
    val scrollState = rememberScrollState()
    val scope = rememberCoroutineScope()
    var fullInline by remember(reasoning.hashCode()) { mutableStateOf(false) }
    val pinnedToBottom by remember { derivedStateOf { scrollState.maxValue - scrollState.value <= 48 } }
    LaunchedEffect(reasoning.length, useStreamingBox) {
        if (useStreamingBox && pinnedToBottom && !scrollState.isScrollInProgress) scrollState.scrollTo(scrollState.maxValue)
    }
    Column(Modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(
                Modifier.width(2.5.dp).height(20.dp).clip(RoundedCornerShape(2.dp))
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.45f))
            )
            val boxMod = when {
                useStreamingBox -> Modifier.weight(1f).heightIn(max = 200.dp).verticalScroll(scrollState)
                fullInline -> Modifier.weight(1f)
                else -> Modifier.weight(1f).heightIn(max = 260.dp).verticalScroll(scrollState)
            }
            Box(boxMod) {
                SelectionContainer {
                    Text(reasoning, fontSize = 11.5.sp, lineHeight = 17.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        ThinkingChainFooterBar(
            showJumpLatest = useStreamingBox && !pinnedToBottom,
            showInlineToggle = !useStreamingBox && reasoning.length > 360,
            fullInline = fullInline,
            onJumpLatest = { scope.launch { scrollState.animateScrollTo(scrollState.maxValue) } },
            onToggleInline = { fullInline = !fullInline },
            onOpenReader = onOpenReader,
            onCopyReasoning = onCopyReasoning
        )
    }
}

@Suppress("LongParameterList")
@NonRestartableComposable
@Composable
private fun ThinkingChainFooterBar(
    showJumpLatest: Boolean,
    showInlineToggle: Boolean,
    fullInline: Boolean,
    onJumpLatest: () -> Unit,
    onToggleInline: () -> Unit,
    onOpenReader: () -> Unit,
    onCopyReasoning: () -> Unit
) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End)) {
        if (showJumpLatest) SmallActionChip(Icons.Rounded.ArrowDownward, "跳到最新", onJumpLatest)
        if (showInlineToggle) {
            SmallActionChip(
                if (fullInline) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                if (fullInline) "限高滚动" else "页内全展",
                onToggleInline
            )
        }
        SmallActionChip(Icons.Rounded.OpenInNew, "全屏看思考", onOpenReader)
        SmallActionChip(Icons.Rounded.ContentCopy, "复制", onCopyReasoning)
    }
}

internal fun resolveThinkingTitle(isThinkingNow: Boolean, secText: String, charCount: Int = 0): String {
    val countPart = if (charCount > 0) " · ${charCount}字" else ""
    return when {
        isThinkingNow -> if (secText.isNotEmpty()) "正在深度思考 · $secText$countPart" else "正在深度思考…$countPart"
        secText.isNotEmpty() -> "已深度思考 · $secText$countPart"
        else -> "思考过程$countPart"
    }
}
