package com.example.globalminusone.ui.panel.agent

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import com.example.globalminusone.system.copyTextWithToast
import com.example.globalminusone.ui.AppIcons as Icons

internal sealed interface AgentMarkdownBlock {
    data class Heading(val level: Int, val text: String) : AgentMarkdownBlock
    data class Paragraph(val text: String) : AgentMarkdownBlock
    data class BulletItem(val marker: String, val text: String) : AgentMarkdownBlock
    data class Quote(val text: String) : AgentMarkdownBlock
    data class CodeBlock(val language: String, val code: String) : AgentMarkdownBlock
    data object Divider : AgentMarkdownBlock
}

/** Pure Kotlin Markdown parser for chat replies, keeping code fences and inline styles intact. */
internal object AgentMarkdownParser {
    private val ORDERED_REGEX = Regex("""^\d+\.\s+.*""")
    private val HEADING_REGEX = Regex("""^(#{1,3})\s+(.+)$""")
    private val DIVIDER_REGEX = Regex("""^([-*_])\1{2,}$""")

    fun parse(raw: String): List<AgentMarkdownBlock> {
        if (raw.isBlank()) return emptyList()
        val blocks = mutableListOf<AgentMarkdownBlock>()
        val para = StringBuilder()
        val lines = raw.replace("\r\n", "\n").lines()
        var idx = 0
        while (idx < lines.size) {
            val trimmed = lines[idx].trim()
            if (trimmed.startsWith("```")) {
                flushParagraph(para, blocks)
                val lang = trimmed.removePrefix("```").trim()
                val codeBuf = StringBuilder()
                idx++
                while (idx < lines.size && !lines[idx].trim().startsWith("```")) {
                    if (codeBuf.isNotEmpty()) codeBuf.append('\n')
                    codeBuf.append(lines[idx])
                    idx++
                }
                blocks += AgentMarkdownBlock.CodeBlock(lang, codeBuf.toString())
                idx++
                continue
            }
            idx = processLine(trimmed, para, blocks, idx)
        }
        flushParagraph(para, blocks)
        return blocks
    }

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

@Composable
internal fun AgentMarkdownText(
    markdown: String,
    textColor: Color,
    accent: Color,
    codeBg: Color,
    modifier: Modifier = Modifier
) {
    val blocks = remember(markdown) { AgentMarkdownParser.parse(markdown) }
    val inlineCodeBg = codeBg.copy(alpha = 0.72f)
    SelectionContainer(modifier = modifier) {
        Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            blocks.forEach { block ->
                MarkdownBlockItem(block, textColor, accent, codeBg, inlineCodeBg)
            }
        }
    }
}

@Composable
private fun MarkdownBlockItem(
    block: AgentMarkdownBlock,
    textColor: Color,
    accent: Color,
    codeBg: Color,
    inlineCodeBg: Color
) {
    when (block) {
        is AgentMarkdownBlock.Heading -> {
            val size = when (block.level) {
                1 -> 15.5.sp
                2 -> 14.sp
                else -> 13.sp
            }
            Text(
                text = buildInlineMarkdown(block.text, inlineCodeBg, accent),
                color = textColor,
                fontSize = size,
                fontWeight = FontWeight.Bold,
                lineHeight = 20.sp
            )
        }
        is AgentMarkdownBlock.Paragraph -> Text(
            text = buildInlineMarkdown(block.text, inlineCodeBg, accent),
            color = textColor,
            fontSize = 13.sp,
            lineHeight = 19.sp
        )
        is AgentMarkdownBlock.BulletItem -> Row(
            modifier = Modifier.fillMaxWidth().padding(start = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(block.marker, color = accent, fontSize = 13.sp, fontWeight = FontWeight.Bold, lineHeight = 19.sp)
            Text(
                text = buildInlineMarkdown(block.text, inlineCodeBg, accent),
                color = textColor,
                fontSize = 13.sp,
                lineHeight = 19.sp,
                modifier = Modifier.weight(1f)
            )
        }
        is AgentMarkdownBlock.Quote -> Surface(
            shape = RoundedCornerShape(6.dp),
            color = accent.copy(alpha = 0.08f),
            border = BorderStroke(0.6.dp, accent.copy(alpha = 0.3f))
        ) {
            Text(
                text = buildInlineMarkdown(block.text, inlineCodeBg, accent),
                color = textColor.copy(alpha = 0.88f),
                fontSize = 12.5.sp,
                lineHeight = 18.sp,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 9.dp, vertical = 6.dp)
            )
        }
        is AgentMarkdownBlock.CodeBlock -> MarkdownCodeCard(block, codeBg, textColor, accent)
        AgentMarkdownBlock.Divider -> HorizontalDivider(color = textColor.copy(alpha = 0.14f))
    }
}

@Composable
private fun MarkdownCodeCard(block: AgentMarkdownBlock.CodeBlock, bg: Color, textColor: Color, accent: Color) {
    val context = LocalContext.current
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = bg,
        border = BorderStroke(0.6.dp, textColor.copy(alpha = 0.15f))
    ) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 5.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = block.language.ifBlank { "code" },
                    fontSize = 10.5.sp,
                    fontFamily = FontFamily.Monospace,
                    color = textColor.copy(alpha = 0.65f)
                )
                Surface(
                    onClick = { copyTextWithToast(context, "Code", block.code, "已复制代码") },
                    shape = RoundedCornerShape(6.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHighest
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Rounded.ContentCopy, null, Modifier.size(11.dp), tint = accent)
                        Text("复制代码", fontSize = 10.sp, color = accent, fontWeight = FontWeight.Medium)
                    }
                }
            }
            Text(
                text = block.code,
                fontSize = 11.5.sp,
                lineHeight = 16.sp,
                fontFamily = FontFamily.Monospace,
                color = textColor,
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                    .padding(start = 10.dp, end = 10.dp, bottom = 9.dp)
            )
        }
    }
}

private fun buildInlineMarkdown(raw: String, inlineCodeBg: Color, accent: Color): AnnotatedString =
    buildAnnotatedString {
        var i = 0
        while (i < raw.length) {
            i = appendNextInlineToken(raw, i, inlineCodeBg, accent)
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
