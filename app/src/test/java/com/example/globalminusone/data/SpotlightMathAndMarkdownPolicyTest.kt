package com.example.globalminusone.data

import com.example.globalminusone.data.policy.PinyinIndexProvider
import com.example.globalminusone.data.policy.QuickSearchResultKind
import com.example.globalminusone.data.policy.UnifiedSearchSourceItem
import com.example.globalminusone.data.policy.formatMarkdownQuickEntry
import com.example.globalminusone.data.policy.indexUnifiedSources
import com.example.globalminusone.data.policy.matchUnifiedExtras
import com.example.globalminusone.data.policy.resolveBoundMarkdownLabel
import com.example.globalminusone.data.policy.shouldPrefixLeadingNewline
import com.example.globalminusone.data.policy.tryEvaluateSpotlightMath
import com.example.globalminusone.data.policy.tryResolveSpotlightCommand
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpotlightMathAndMarkdownPolicyTest {

    @Test
    fun `spotlight math evaluates formulas and ignores plain digits or division by zero`() {
        val sum = tryEvaluateSpotlightMath("12 + 34 * 2")
        assertEquals("80", sum?.payload)
        assertEquals(QuickSearchResultKind.CALC, sum?.kind)

        val unicodeOps = tryEvaluateSpotlightMath("(9 ÷ 3) × 4.5")
        assertEquals("13.5", unicodeOps?.payload)

        assertNull(tryEvaluateSpotlightMath("12345"))
        assertNull(tryEvaluateSpotlightMath("10 / 0"))
        assertNull(tryEvaluateSpotlightMath("abc + 1"))
    }

    @Test
    fun `spotlight prefix commands resolve encoded URLs and blank bodies return null`() {
        val bili = tryResolveSpotlightCommand("B 开源 负一屏")
        assertEquals(QuickSearchResultKind.COMMAND, bili?.kind)
        assertTrue(bili?.payload.orEmpty().startsWith("https://search.bilibili.com/all?keyword="))

        val gh = tryResolveSpotlightCommand("gh compose")
        assertEquals("https://github.com/search?q=compose", gh?.payload)

        val direct = tryResolveSpotlightCommand("url example.com/docs")
        assertEquals("https://example.com/docs", direct?.payload)

        assertNull(tryResolveSpotlightCommand("b   "))
        assertNull(tryResolveSpotlightCommand("unknown query"))
    }

    @Test
    fun `matchUnifiedExtras prepends instant Spotlight items in normal mode but skips them in T9`() {
        val source = UnifiedSearchSourceItem(
            id = "note:1",
            kind = QuickSearchResultKind.NOTE,
            title = "100+200清单",
            subtitle = "便签",
            payload = "清单"
        )
        val indexed = indexUnifiedSources(listOf(source), PinyinIndexProvider())

        val normalHits = matchUnifiedExtras(indexed, "100+200", t9Mode = false, maxResults = 5)
        assertEquals(QuickSearchResultKind.CALC, normalHits.firstOrNull()?.kind)
        assertEquals("300", normalHits.firstOrNull()?.payload)

        val t9Hits = matchUnifiedExtras(indexed, "2", t9Mode = true, maxResults = 5)
        assertTrue(t9Hits.none { it.kind == QuickSearchResultKind.CALC || it.kind == QuickSearchResultKind.COMMAND })
    }

    @Test
    fun `markdown policy formats single and multi line notes cleanly`() {
        assertEquals("", formatMarkdownQuickEntry("   ", "2026-11-29 02:15"))
        assertEquals(
            "- [2026-11-29 02:15] 记得提交代码\n",
            formatMarkdownQuickEntry("记得提交代码", "2026-11-29 02:15")
        )
        assertEquals(
            "\n### 2026-11-29 02:15\n第一行\n第二行\n",
            formatMarkdownQuickEntry("第一行\n第二行", "2026-11-29 02:15")
        )
        assertFalse(shouldPrefixLeadingNewline(null))
        assertFalse(shouldPrefixLeadingNewline('\n'.code))
        assertTrue(shouldPrefixLeadingNewline('a'.code))
        assertEquals("Daily.md", resolveBoundMarkdownLabel("content://com.example/doc/1", "Daily.md"))
        assertEquals("", resolveBoundMarkdownLabel("", "Daily.md"))
    }
}
