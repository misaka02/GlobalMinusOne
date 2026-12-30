package com.example.globalminusone.ui.panel.agent

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.style.GmoMetricsDp
import com.example.globalminusone.system.copyTextWithToast
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.ui.AppIcons as Icons

internal sealed interface AgentMarkdownBlock {
    data class Heading(val level: Int, val text: String) : AgentMarkdownBlock
    data class Paragraph(val text: String) : AgentMarkdownBlock
    data class BulletItem(val marker: String, val text: String) : AgentMarkdownBlock
    data class Quote(val text: String) : AgentMarkdownBlock
    data class CodeBlock(val language: String, val code: String) : AgentMarkdownBlock
    data class Table(val headers: List<String>, val rows: List<List<String>>) : AgentMarkdownBlock
    data object Divider : AgentMarkdownBlock
}

/** Pure Kotlin Markdown parser supporting headings, lists, quotes, code fences, and pipe tables. */
internal object AgentMarkdownParser {
    private val ORDERED_REGEX = Regex("""^\d+\.\s+.*""")
    private val HEADING_REGEX = Regex("""^(#{1,4})\s+(.+)$""")
    private val DIVIDER_REGEX = Regex("""^([-*_])\1{2,}$""")
    private val TABLE_SEP_CELL_REGEX = Regex("""^:?-{3,}:?$""")

    fun parse(raw: String): List<AgentMarkdownBlock> {
        if (raw.isBlank()) return emptyList()
        val blocks = mutableListOf<AgentMarkdownBlock>()
        val para = StringBuilder()
        val lines = raw.replace("\r\n", "\n").lines()
        var idx = 0
        while (idx < lines.size) {
            val trimmed = lines[idx].trim()
            idx = when {
                trimmed.startsWith("```") -> {
                    flushParagraph(para, blocks)
                    consumeCodeFence(lines, idx, blocks)
                }
                isTableHeaderAt(lines, idx) -> {
                    flushParagraph(para, blocks)
                    consumeTable(lines, idx, blocks)
                }
                else -> processLine(trimmed, para, blocks, idx)
            }
        }
        flushParagraph(para, blocks)
        return blocks
    }

    private fun consumeCodeFence(lines: List<String>, startIdx: Int, blocks: MutableList<AgentMarkdownBlock>): Int {
        val lang = lines[startIdx].trim().removePrefix("```").trim()
        val codeBuf = StringBuilder()
        var idx = startIdx + 1
        while (idx < lines.size && !lines[idx].trim().startsWith("```")) {
            if (codeBuf.isNotEmpty()) codeBuf.append('\n')
            codeBuf.append(lines[idx])
            idx++
        }
        blocks += AgentMarkdownBlock.CodeBlock(lang, codeBuf.toString())
        return idx + 1
    }

    private fun isTableHeaderAt(lines: List<String>, idx: Int): Boolean {
        if (idx + 1 >= lines.size) return false
        val header = lines[idx].trim()
        val sep = lines[idx + 1].trim()
        if (!header.contains('|') || !sep.contains('|')) return false
        val hCells = splitTableRow(header)
        val sCells = splitTableRow(sep)
        return hCells.size >= 2 && sCells.size >= 2 && sCells.all { TABLE_SEP_CELL_REGEX.matches(it) }
    }

    private fun consumeTable(lines: List<String>, startIdx: Int, blocks: MutableList<AgentMarkdownBlock>): Int {
        val headers = splitTableRow(lines[startIdx].trim())
        val rows = mutableListOf<List<String>>()
        var idx = startIdx + 2
        while (idx < lines.size) {
            val line = lines[idx].trim()
            val cells = if (line.isNotEmpty() && line.contains('|')) splitTableRow(line) else emptyList()
            if (cells.isEmpty()) break
            rows += List(headers.size) { c -> cells.getOrElse(c) { "" } }
            idx++
        }
        blocks += AgentMarkdownBlock.Table(headers, rows)
        return idx
    }

    private fun splitTableRow(line: String): List<String> =
        line.trim().removePrefix("|").removeSuffix("|").split('|').map { it.trim() }

    private fun processLine(
        trimmed: String,
        para: StringBuilder,
        blocks: MutableList<AgentMarkdownBlock>,
        idx: Int
    ): Int {
        when {
            trimmed.isEmpty() -> flushParagraph(para, blocks)
            DIVIDER_REGEX.matches(trimmed) -> {
                flushParagraph(para, blocks)
                blocks += AgentMarkdownBlock.Divider
            }
            HEADING_REGEX.matches(trimmed) -> {
                flushParagraph(para, blocks)
                val m = HEADING_REGEX.matchEntire(trimmed)
                if (m != null) blocks += AgentMarkdownBlock.Heading(m.groupValues[1].length, m.groupValues[2].trim())
            }
            trimmed.startsWith("> ") -> {
                flushParagraph(para, blocks)
                blocks += AgentMarkdownBlock.Quote(trimmed.removePrefix("> ").trim())
            }
            trimmed.startsWith("- ") || trimmed.startsWith("* ") || trimmed.startsWith("• ") -> {
                flushParagraph(para, blocks)
                blocks += AgentMarkdownBlock.BulletItem("•", trimmed.substring(2).trim())
            }
            ORDERED_REGEX.matches(trimmed) -> {
                flushParagraph(para, blocks)
                val dot = trimmed.indexOf('.')
                blocks += AgentMarkdownBlock.BulletItem(trimmed.substring(0, dot + 1), trimmed.substring(dot + 1).trim())
            }
            else -> {
                if (para.isNotEmpty()) para.append('\n')
                para.append(trimmed)
            }
        }
        return idx + 1
    }

    private fun flushParagraph(para: StringBuilder, blocks: MutableList<AgentMarkdownBlock>) {
        if (para.isEmpty()) return
        blocks += AgentMarkdownBlock.Paragraph(para.toString())
        para.setLength(0)
    }
}

private const val CODE_COLLAPSE_THRESHOLD_LINES = 18
private const val CODE_COLLAPSE_PREVIEW_LINES = 14

@Composable
internal fun AgentMarkdownText(
    markdown: String,
    textColor: Color,
    accent: Color,
    codeBg: Color,
    modifier: Modifier = Modifier,
    fontSizeSp: Float = 13f,
    highlightQuery: String = "",
    collapseLongCode: Boolean = true,
    onOpenCodeReader: (() -> Unit)? = null
) {
    val blocks = remember(markdown) { AgentMarkdownParser.parse(markdown) }
    val inlineCodeBg = codeBg.copy(alpha = 0.72f)
    SelectionContainer(modifier = modifier) {
        Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            blocks.forEach { block ->
                MarkdownBlockItem(
                    block = block,
                    textColor = textColor,
                    accent = accent,
                    codeBg = codeBg,
                    inlineCodeBg = inlineCodeBg,
                    fontSizeSp = fontSizeSp,
                    highlightQuery = highlightQuery,
                    collapseLongCode = collapseLongCode,
                    onOpenCodeReader = onOpenCodeReader
                )
            }
        }
    }
}

@NonRestartableComposable
@Composable
internal fun MarkdownBlockItem(
    block: AgentMarkdownBlock,
    textColor: Color,
    accent: Color,
    codeBg: Color,
    inlineCodeBg: Color,
    fontSizeSp: Float = 13f,
    highlightQuery: String = "",
    collapseLongCode: Boolean = true,
    onOpenCodeReader: (() -> Unit)? = null
) {
    val lineH = (fontSizeSp * 1.46f).sp
    val hlBg = accent.copy(alpha = 0.28f)
    when (block) {
        is AgentMarkdownBlock.Heading -> {
            val size = when (block.level) {
                1 -> (fontSizeSp + 2.5f).sp
                2 -> (fontSizeSp + 1.2f).sp
                3 -> (fontSizeSp + 0.4f).sp
                else -> fontSizeSp.sp
            }
            Text(
                text = buildInlineMarkdown(block.text, inlineCodeBg, accent, highlightQuery, hlBg),
                color = textColor, fontSize = size, fontWeight = FontWeight.Bold, lineHeight = (fontSizeSp * 1.5f).sp
            )
        }
        is AgentMarkdownBlock.Paragraph -> Text(
            text = buildInlineMarkdown(block.text, inlineCodeBg, accent, highlightQuery, hlBg),
            color = textColor, fontSize = fontSizeSp.sp, lineHeight = lineH
        )
        is AgentMarkdownBlock.BulletItem -> Row(
            modifier = Modifier.fillMaxWidth().padding(start = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(block.marker, color = accent, fontSize = fontSizeSp.sp, fontWeight = FontWeight.Bold, lineHeight = lineH)
            Text(
                text = buildInlineMarkdown(block.text, inlineCodeBg, accent, highlightQuery, hlBg),
                color = textColor, fontSize = fontSizeSp.sp, lineHeight = lineH, modifier = Modifier.weight(1f)
            )
        }
        is AgentMarkdownBlock.Quote -> Surface(
            shape = RoundedCornerShape(GmoMetricsDp.PILL_RADIUS.dp),
            color = accent.copy(alpha = 0.08f)
        ) {
            Row(modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                Box(
                    modifier = Modifier
                        .width(3.dp)
                        .fillMaxHeight()
                        .background(accent.copy(alpha = 0.65f))
                )
                Text(
                    text = buildInlineMarkdown(block.text, inlineCodeBg, accent, highlightQuery, hlBg),
                    color = textColor.copy(alpha = 0.88f), fontSize = (fontSizeSp - 0.5f).sp, lineHeight = lineH,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 9.dp, vertical = 6.dp)
                )
            }
        }
        is AgentMarkdownBlock.CodeBlock -> MarkdownCodeCard(
            block, codeBg, textColor, accent, (fontSizeSp - 1.5f).coerceAtLeast(10.5f),
            collapseLongCode, highlightQuery, hlBg, onOpenCodeReader
        )
        is AgentMarkdownBlock.Table -> MarkdownTableCard(
            block, textColor, accent, inlineCodeBg, (fontSizeSp - 1f).coerceAtLeast(11f), highlightQuery, hlBg
        )
        AgentMarkdownBlock.Divider -> HorizontalDivider(color = textColor.copy(alpha = 0.14f))
    }
}

@Composable
private fun MarkdownTableCard(
    block: AgentMarkdownBlock.Table,
    textColor: Color,
    accent: Color,
    inlineCodeBg: Color,
    fontSizeSp: Float,
    highlightQuery: String,
    hlBg: Color
) {
    val gmo = GmoTheme.colors
    val dividerColor = gmo.hairline
    val colWidths = remember(block) {
        block.headers.indices.map { c ->
            val maxChars = maxOf(block.headers[c].length, block.rows.maxOfOrNull { it.getOrElse(c) { "" }.length } ?: 0)
            (maxChars * 9 + 24).coerceIn(76, 204).dp
        }
    }
    Surface(
        shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
        color = gmo.surfaceWell
    ) {
        Column(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).width(IntrinsicSize.Max)) {
            Row(Modifier.fillMaxWidth().background(accent.copy(alpha = 0.10f))) {
                block.headers.forEachIndexed { idx, header ->
                    Text(
                        buildInlineMarkdown(header, inlineCodeBg, accent, highlightQuery, hlBg),
                        color = textColor, fontSize = fontSizeSp.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.width(colWidths[idx]).padding(horizontal = 8.dp, vertical = 6.dp)
                    )
                }
            }
            block.rows.forEachIndexed { rIdx, row ->
                HorizontalDivider(thickness = 0.5.dp, color = dividerColor)
                Row(Modifier.fillMaxWidth().background(if (rIdx % 2 == 1) textColor.copy(alpha = 0.03f) else Color.Transparent)) {
                    row.forEachIndexed { idx, cell ->
                        Text(
                            buildInlineMarkdown(cell, inlineCodeBg, accent, highlightQuery, hlBg),
                            color = textColor, fontSize = fontSizeSp.sp, lineHeight = (fontSizeSp * 1.4f).sp,
                            modifier = Modifier.width(colWidths.getOrElse(idx) { 96.dp }).padding(horizontal = 8.dp, vertical = 5.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MarkdownCodeCard(
    block: AgentMarkdownBlock.CodeBlock,
    bg: Color,
    textColor: Color,
    accent: Color,
    codeFontSp: Float,
    collapseLongCode: Boolean,
    highlightQuery: String,
    highlightBg: Color,
    onOpenCodeReader: (() -> Unit)?
) {
    val context = LocalContext.current
    val lines = remember(block.code) { block.code.lines() }
    val isLong = collapseLongCode && lines.size > CODE_COLLAPSE_THRESHOLD_LINES
    var expanded by remember(block.code, collapseLongCode) { mutableStateOf(!isLong) }
    val shownCode = remember(block.code, expanded, isLong) {
        if (!isLong || expanded) block.code else lines.take(CODE_COLLAPSE_PREVIEW_LINES).joinToString("\n")
    }
    val displayCode = remember(shownCode, highlightQuery, highlightBg) {
        buildPlainSearchHighlight(shownCode, highlightQuery, highlightBg)
    }
    Surface(shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp), color = bg) {
        Column(Modifier.fillMaxWidth()) {
            MarkdownCodeHeader(
                block.language, lines.size, textColor, accent, onOpenCodeReader.takeIf { lines.size >= 10 }
            ) { copyTextWithToast(context, "Code", block.code, "已复制代码") }
            Text(
                text = displayCode, fontSize = codeFontSp.sp, lineHeight = (codeFontSp * 1.42f).sp,
                fontFamily = FontFamily.Monospace, color = textColor,
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                    .padding(start = 10.dp, end = 10.dp, bottom = if (isLong) 6.dp else 9.dp)
            )
            if (isLong) MarkdownCodeCollapseFooter(expanded, lines.size, textColor, accent) { expanded = !expanded }
        }
    }
}

private fun buildPlainSearchHighlight(raw: String, query: String, highlightBg: Color): AnnotatedString {
    val q = query.trim()
    if (q.isEmpty() || highlightBg == Color.Transparent) return AnnotatedString(raw)
    return buildAnnotatedString {
        append(raw)
        var from = 0
        while (from < raw.length) {
            val hit = raw.indexOf(q, startIndex = from, ignoreCase = true)
            if (hit < 0) break
            addStyle(SpanStyle(background = highlightBg, fontWeight = FontWeight.Bold), hit, hit + q.length)
            from = hit + q.length
        }
    }
}

@NonRestartableComposable
@Composable
private fun MarkdownCodeHeader(
    language: String,
    lineCount: Int,
    textColor: Color,
    accent: Color,
    onOpenCodeReader: (() -> Unit)?,
    onCopy: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "${language.ifBlank { "code" }} · $lineCount 行",
            fontSize = 10.5.sp, fontFamily = FontFamily.Monospace, color = textColor.copy(alpha = 0.65f)
        )
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
            if (onOpenCodeReader != null) CodeToolbarPill(Icons.Rounded.OpenInNew, "全屏", accent, onOpenCodeReader)
            CodeToolbarPill(Icons.Rounded.ContentCopy, "复制", accent, onCopy)
        }
    }
}

@NonRestartableComposable
@Composable
private fun MarkdownCodeCollapseFooter(
    expanded: Boolean,
    totalLines: Int,
    textColor: Color,
    accent: Color,
    onToggle: () -> Unit
) {
    Column(Modifier.fillMaxWidth()) {
        HorizontalDivider(thickness = 0.5.dp, color = textColor.copy(alpha = 0.12f))
        Row(
            modifier = Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(horizontal = 10.dp, vertical = 5.dp),
            horizontalArrangement = Arrangement.Center
        ) {
            val label = if (expanded) "收起代码 ▴" else "展开全部 $totalLines 行（已折叠 ${totalLines - CODE_COLLAPSE_PREVIEW_LINES} 行）▾"
            Text(label, fontSize = 10.5.sp, fontWeight = FontWeight.Medium, color = accent)
        }
    }
}

@NonRestartableComposable
@Composable
private fun CodeToolbarPill(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    accent: Color,
    onClick: () -> Unit
) {
    val gmo = GmoTheme.colors
    Surface(onClick = onClick, shape = RoundedCornerShape(6.dp), color = gmo.surfaceControl) {
        Row(
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(icon, null, Modifier.size(11.dp), tint = accent)
            Text(label, fontSize = 10.sp, color = accent, fontWeight = FontWeight.Medium)
        }
    }
}

internal fun buildInlineMarkdown(
    raw: String,
    inlineCodeBg: Color,
    accent: Color,
    highlightQuery: String = "",
    highlightBg: Color = Color.Transparent
): AnnotatedString = buildAnnotatedString {
    var i = 0
    while (i < raw.length) {
        i = appendNextInlineToken(raw, i, inlineCodeBg, accent)
    }
    val q = highlightQuery.trim()
    if (q.isNotEmpty() && highlightBg != Color.Transparent) {
        val plain = toAnnotatedString().text
        var from = 0
        while (from < plain.length) {
            val hit = plain.indexOf(q, startIndex = from, ignoreCase = true)
            if (hit < 0) break
            addStyle(SpanStyle(background = highlightBg, fontWeight = FontWeight.Bold), hit, hit + q.length)
            from = hit + q.length
        }
    }
}

private fun AnnotatedString.Builder.appendNextInlineToken(
    raw: String,
    index: Int,
    inlineCodeBg: Color,
    accent: Color
): Int {
    if (raw.startsWith("`", index)) {
        val end = raw.indexOf('`', index + 1)
        if (end > index) {
            withStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = inlineCodeBg, color = accent)) {
                append(raw.substring(index + 1, end))
            }
            return end + 1
        }
    }
    if (raw.startsWith("**", index)) {
        val end = raw.indexOf("**", index + 2)
        if (end > index) {
            withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(raw.substring(index + 2, end)) }
            return end + 2
        }
    }
    if (raw.startsWith("*", index) && !raw.startsWith("**", index)) {
        val end = raw.indexOf('*', index + 1)
        if (end > index) {
            withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(raw.substring(index + 1, end)) }
            return end + 1
        }
    }
    append(raw[index])
    return index + 1
}
