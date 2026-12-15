package com.example.globalminusone.ui.panel.agent

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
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
import com.example.globalminusone.data.agent.AgentChatUiMessage
import com.example.globalminusone.data.agent.AgentReaderTab
import com.example.globalminusone.system.copyTextWithToast
import com.example.globalminusone.ui.AppIcons as Icons
import kotlinx.coroutines.launch
import java.util.Locale

internal fun extractMarkdownHeadings(blocks: List<AgentMarkdownBlock>): List<Pair<Int, String>> =
    blocks.mapIndexedNotNull { idx, b -> if (b is AgentMarkdownBlock.Heading) idx to b.text else null }

internal fun findBlockSearchMatches(blocks: List<AgentMarkdownBlock>, query: String): List<Int> {
    val q = query.trim()
    if (q.isEmpty()) return emptyList()
    return blocks.mapIndexedNotNull { idx, b ->
        val plain = when (b) {
            is AgentMarkdownBlock.Heading -> b.text
            is AgentMarkdownBlock.Paragraph -> b.text
            is AgentMarkdownBlock.BulletItem -> b.text
            is AgentMarkdownBlock.Quote -> b.text
            is AgentMarkdownBlock.CodeBlock -> b.code
            is AgentMarkdownBlock.Table -> (b.headers + b.rows.flatten()).joinToString(" ")
            AgentMarkdownBlock.Divider -> ""
        }
        if (plain.contains(q, ignoreCase = true)) idx else null
    }
}

private fun resolveAvailableReaderTabs(
    msg: AgentChatUiMessage,
    codeBlocks: List<AgentMarkdownBlock.CodeBlock>
): List<AgentReaderTab> = buildList {
    if (msg.text.isNotBlank()) add(AgentReaderTab.ANSWER)
    if (msg.reasoning.isNotBlank()) add(AgentReaderTab.REASONING)
    if (codeBlocks.isNotEmpty()) add(AgentReaderTab.CODE)
}.ifEmpty { listOf(AgentReaderTab.ANSWER) }

private class ParsedReaderBundle(
    val answerBlocks: List<AgentMarkdownBlock>,
    val reasoningBlocks: List<AgentMarkdownBlock>,
    val codeBlocks: List<AgentMarkdownBlock.CodeBlock>,
    val availableTabs: List<AgentReaderTab>,
    val secText: String
) {
    fun blocksFor(tab: AgentReaderTab): List<AgentMarkdownBlock> = when (tab) {
        AgentReaderTab.ANSWER -> answerBlocks
        AgentReaderTab.REASONING -> reasoningBlocks
        AgentReaderTab.CODE -> codeBlocks
    }

    fun copyTextFor(tab: AgentReaderTab, msg: AgentChatUiMessage): String = when (tab) {
        AgentReaderTab.ANSWER -> msg.text
        AgentReaderTab.REASONING -> msg.reasoning
        AgentReaderTab.CODE -> codeBlocks.joinToString("\n\n") { it.code }
    }
}

private fun parseReaderBundle(msg: AgentChatUiMessage): ParsedReaderBundle {
    val ans = AgentMarkdownParser.parse(msg.text)
    val reas = AgentMarkdownParser.parse(msg.reasoning)
    val codes = ans.filterIsInstance<AgentMarkdownBlock.CodeBlock>()
    val sec = if (msg.thinkingDurationMs > 0L) String.format(Locale.ROOT, "%.1fs", msg.thinkingDurationMs / 1000f) else ""
    return ParsedReaderBundle(ans, reas, codes, resolveAvailableReaderTabs(msg, codes), sec)
}

/**
 * Full-bleed immersive reader for long assistant replies, thinking chains, and code blocks.
 * Supports tab switching, font scaling, keyword search + jump, and Markdown heading TOC navigation.
 */
@Composable
internal fun AgentReaderOverlay(
    message: AgentChatUiMessage,
    initialTab: AgentReaderTab,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val bundle = remember(message.id, message.text, message.reasoning, message.thinkingDurationMs) { parseReaderBundle(message) }
    var activeTab by remember(message.id, initialTab) {
        mutableStateOf(if (initialTab in bundle.availableTabs) initialTab else bundle.availableTabs.first())
    }
    var fontSizeSp by remember { mutableFloatStateOf(14f) }
    var searchOpen by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var matchCursor by remember { mutableIntStateOf(0) }
    var tocOpen by remember { mutableStateOf(false) }

    val activeBlocks = remember(activeTab, bundle) { bundle.blocksFor(activeTab) }
    val headings = remember(activeBlocks) { extractMarkdownHeadings(activeBlocks) }
    val matchIndices = remember(activeBlocks, searchQuery) { findBlockSearchMatches(activeBlocks, searchQuery) }
    LaunchedEffect(matchIndices) { matchCursor = 0 }

    Surface(modifier = modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxSize()) {
            ReaderTopToolbar(
                title = activeTab.label,
                meta = buildReaderMetaLine(
                    activeTab, message.text.length, message.reasoning.length, bundle.codeBlocks.size, bundle.secText
                ),
                fontSizeSp = fontSizeSp, hasHeadings = headings.isNotEmpty(), searchOpen = searchOpen, tocOpen = tocOpen,
                onDecFont = { fontSizeSp = (fontSizeSp - 1.5f).coerceAtLeast(11.5f) },
                onIncFont = { fontSizeSp = (fontSizeSp + 1.5f).coerceAtMost(20f) },
                onToggleSearch = { searchOpen = !searchOpen; if (!searchOpen) searchQuery = "" },
                onToggleToc = { tocOpen = !tocOpen },
                onCopy = {
                    copyTextWithToast(context, "AgentReader", bundle.copyTextFor(activeTab, message), "已复制${activeTab.label}")
                },
                onDismiss = onDismiss
            )
            ReaderAuxStrips(
                availableTabs = bundle.availableTabs, activeTab = activeTab,
                answerChars = message.text.length, reasoningChars = message.reasoning.length, codeCount = bundle.codeBlocks.size,
                searchOpen = searchOpen, searchQuery = searchQuery, matchIndices = matchIndices, matchCursor = matchCursor,
                tocOpen = tocOpen, headings = headings,
                onSelectTab = { activeTab = it; scope.launch { listState.scrollToItem(0) } },
                onQueryChange = { searchQuery = it },
                onStepMatch = { delta ->
                    if (matchIndices.isNotEmpty()) {
                        matchCursor = (matchCursor + delta + matchIndices.size) % matchIndices.size
                        scope.launch { listState.animateScrollToItem(matchIndices[matchCursor]) }
                    }
                },
                onJumpHeading = { idx -> tocOpen = false; scope.launch { listState.animateScrollToItem(idx) } }
            )
            HorizontalDivider(thickness = 0.6.dp, color = MaterialTheme.colorScheme.outlineVariant)
            ReaderBlocksLazyList(
                activeTab = activeTab, activeBlocks = activeBlocks, listState = listState,
                fontSizeSp = fontSizeSp, searchQuery = searchQuery, modifier = Modifier.weight(1f).fillMaxWidth()
            )
        }
    }
}

@Suppress("LongParameterList")
@NonRestartableComposable
@Composable
private fun ReaderAuxStrips(
    availableTabs: List<AgentReaderTab>,
    activeTab: AgentReaderTab,
    answerChars: Int,
    reasoningChars: Int,
    codeCount: Int,
    searchOpen: Boolean,
    searchQuery: String,
    matchIndices: List<Int>,
    matchCursor: Int,
    tocOpen: Boolean,
    headings: List<Pair<Int, String>>,
    onSelectTab: (AgentReaderTab) -> Unit,
    onQueryChange: (String) -> Unit,
    onStepMatch: (Int) -> Unit,
    onJumpHeading: (Int) -> Unit
) {
    if (availableTabs.size > 1) {
        ReaderTabStrip(availableTabs, activeTab, answerChars, reasoningChars, codeCount, onSelectTab)
    }
    if (searchOpen) {
        ReaderSearchStrip(
            query = searchQuery,
            matchCount = matchIndices.size,
            currentHit = if (matchIndices.isEmpty()) 0 else matchCursor + 1,
            onQueryChange = onQueryChange,
            onPrev = { onStepMatch(-1) },
            onNext = { onStepMatch(1) }
        )
    }
    if (tocOpen && headings.isNotEmpty()) {
        ReaderTocStrip(headings, onJumpHeading)
    }
}

@Suppress("LongParameterList")
@NonRestartableComposable
@Composable
private fun ReaderBlocksLazyList(
    activeTab: AgentReaderTab,
    activeBlocks: List<AgentMarkdownBlock>,
    listState: androidx.compose.foundation.lazy.LazyListState,
    fontSizeSp: Float,
    searchQuery: String,
    modifier: Modifier = Modifier
) {
    val fg = MaterialTheme.colorScheme.onSurface
    val accent = MaterialTheme.colorScheme.primary
    val codeBg = MaterialTheme.colorScheme.surfaceContainerHighest
    val inlineCodeBg = codeBg.copy(alpha = 0.72f)
    SelectionContainer(modifier = modifier) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            itemsIndexed(activeBlocks, key = { idx, _ -> "${activeTab.name}_$idx" }) { _, block ->
                MarkdownBlockItem(
                    block = block, textColor = fg, accent = accent, codeBg = codeBg,
                    inlineCodeBg = inlineCodeBg, fontSizeSp = fontSizeSp,
                    highlightQuery = searchQuery, collapseLongCode = false
                )
            }
        }
    }
}

private fun buildReaderMetaLine(
    tab: AgentReaderTab,
    answerChars: Int,
    reasoningChars: Int,
    codeCount: Int,
    secText: String
): String = when (tab) {
    AgentReaderTab.ANSWER -> "正文 $answerChars 字"
    AgentReaderTab.REASONING -> if (secText.isNotEmpty()) "思考 $reasoningChars 字 · $secText" else "思考 $reasoningChars 字"
    AgentReaderTab.CODE -> "共 $codeCount 段代码"
}

@Suppress("LongParameterList")
@NonRestartableComposable
@Composable
private fun ReaderTopToolbar(
    title: String,
    meta: String,
    fontSizeSp: Float,
    hasHeadings: Boolean,
    searchOpen: Boolean,
    tocOpen: Boolean,
    onDecFont: () -> Unit,
    onIncFont: () -> Unit,
    onToggleSearch: () -> Unit,
    onToggleToc: () -> Unit,
    onCopy: () -> Unit,
    onDismiss: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerLow)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f).padding(start = 4.dp)) {
            Text(title, fontSize = 13.5.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(meta, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
        ReaderToolIconBtn("A-", fontSizeSp > 11.6f, onDecFont)
        ReaderToolIconBtn("A+", fontSizeSp < 19.9f, onIncFont)
        if (hasHeadings) ReaderActionIconBtn(Icons.Rounded.Menu, "目录", tocOpen, onToggleToc)
        ReaderActionIconBtn(Icons.Rounded.Search, "搜索", searchOpen, onToggleSearch)
        ReaderActionIconBtn(Icons.Rounded.ContentCopy, "复制", false, onCopy)
        ReaderActionIconBtn(Icons.Rounded.Close, "退出阅读", false, onDismiss)
    }
}

@NonRestartableComposable
@Composable
private fun ReaderActionIconBtn(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    desc: String,
    highlighted: Boolean,
    onClick: () -> Unit,
    enabled: Boolean = true
) {
    IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(32.dp)) {
        Icon(
            icon, desc, Modifier.size(17.dp),
            tint = if (highlighted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@NonRestartableComposable
@Composable
private fun ReaderToolIconBtn(label: String, enabled: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(7.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh
    ) {
        Text(
            label,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp)
        )
    }
}

@Suppress("LongParameterList")
@NonRestartableComposable
@Composable
private fun ReaderTabStrip(
    tabs: List<AgentReaderTab>,
    active: AgentReaderTab,
    answerChars: Int,
    reasoningChars: Int,
    codeCount: Int,
    onSelect: (AgentReaderTab) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        tabs.forEach { tab ->
            val label = when (tab) {
                AgentReaderTab.ANSWER -> "正文 ($answerChars)"
                AgentReaderTab.REASONING -> "思考链 ($reasoningChars)"
                AgentReaderTab.CODE -> "代码 ($codeCount)"
            }
            ReaderTabChip(label, tab == active) { onSelect(tab) }
        }
    }
}

@NonRestartableComposable
@Composable
private fun ReaderTabChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(8.dp),
        color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(
            0.6.dp,
            if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.6f) else MaterialTheme.colorScheme.outlineVariant
        )
    ) {
        Text(
            label, fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
        )
    }
}

@Suppress("LongParameterList")
@NonRestartableComposable
@Composable
private fun ReaderSearchStrip(
    query: String,
    matchCount: Int,
    currentHit: Int,
    onQueryChange: (String) -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        OutlinedTextField(
            value = query,
            onValueChange = onQueryChange,
            singleLine = true,
            placeholder = { Text("在当前文本中搜索…", fontSize = 11.5.sp) },
            modifier = Modifier.weight(1f)
        )
        Text(
            if (query.isBlank()) "" else "$currentHit/$matchCount",
            fontSize = 10.5.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        ReaderActionIconBtn(Icons.Rounded.KeyboardArrowUp, "上一处", false, onPrev, enabled = matchCount > 0)
        ReaderActionIconBtn(Icons.Rounded.KeyboardArrowDown, "下一处", false, onNext, enabled = matchCount > 0)
    }
}

@Composable
private fun ReaderTocStrip(headings: List<Pair<Int, String>>, onJump: (Int) -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp),
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            headings.forEach { (blockIdx, headingText) ->
                Box(
                    Modifier.background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(8.dp))
                        .clickable { onJump(blockIdx) }.padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text(
                        headingText, fontSize = 11.sp, color = MaterialTheme.colorScheme.onPrimaryContainer,
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}
