package com.example.globalminusone

import com.example.globalminusone.data.policy.CustomSpotlightPrefix
import com.example.globalminusone.data.policy.QuickSearchResultKind
import com.example.globalminusone.data.policy.formatMarkdownTemplateEntry
import com.example.globalminusone.data.policy.resolveMarkdownDailyFileName
import com.example.globalminusone.data.policy.resolveSpotlightInstantItems
import com.example.globalminusone.data.storage.TransferStashItem
import com.example.globalminusone.data.storage.TransferStashKind
import com.example.globalminusone.data.storage.TransferStashOperations
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class V290Stage2PolishTest {

    @Test
    fun `markdown daily filename and template entry handle defaults and sanitization`() {
        val cal = Calendar.getInstance(TimeZone.getDefault()).apply {
            set(2026, Calendar.DECEMBER, 1, 16, 25, 0)
        }
        val date = cal.time
        assertEquals("2026-12-01.md", resolveMarkdownDailyFileName("", date))
        assertEquals("daily_2026-12-01.md", resolveMarkdownDailyFileName("../daily/YYYY-MM-DD", date))
        assertEquals(
            "- 16:25 #idea 灵感一条\n",
            formatMarkdownTemplateEntry("灵感一条", "- {{time}} #idea {{content}}", date)
        )
    }

    @Test
    fun `spotlight supports custom prefixes ahead of defaults and built-in slash actions`() {
        val customs = listOf(
            CustomSpotlightPrefix("xhs ", "小红书", "https://www.xiaohongshu.com/search_result?keyword={q}")
        )
        val customHits = resolveSpotlightInstantItems("xhs 机械键盘", customs)
        assertEquals(1, customHits.size)
        assertEquals(QuickSearchResultKind.COMMAND, customHits[0].kind)
        assertTrue(customHits[0].subtitle.contains("xiaohongshu.com"))

        val slashHits = resolveSpotlightInstantItems("/s", customs)
        assertTrue(slashHits.all { it.kind == QuickSearchResultKind.ACTION })
        assertTrue(slashHits.any { it.title.contains("/shot") })
        assertTrue(slashHits.any { it.title.contains("/sync") })
        assertTrue(slashHits.any { it.title.contains("/stash") })
        val shotOnly = resolveSpotlightInstantItems("/sh", customs)
        assertEquals(1, shotOnly.size)
        assertTrue(shotOnly[0].title.contains("/shot"))
    }

    @Test
    fun `transfer stash expiry prunes stale unpinned items while preserving pinned entries`() {
        val now = 10_000_000_000L
        val eightDaysMs = 8L * 24L * 60L * 60L * 1000L
        val twoDaysMs = 2L * 24L * 60L * 60L * 1000L
        val staleUnpinned = TransferStashItem("1", TransferStashKind.TEXT, "old", createdAtMs = now - eightDaysMs, pinned = false)
        val stalePinned = TransferStashItem("2", TransferStashKind.TEXT, "old-pin", createdAtMs = now - eightDaysMs, pinned = true)
        val freshUnpinned = TransferStashItem("3", TransferStashKind.TEXT, "fresh", createdAtMs = now - twoDaysMs, pinned = false)

        val pruned = TransferStashOperations.pruneExpiredUnpinned(listOf(staleUnpinned, stalePinned, freshUnpinned), maxAgeDays = 7, nowMs = now)
        assertEquals(listOf("2", "3"), pruned.map { it.id })

        val disabled = TransferStashOperations.pruneExpiredUnpinned(listOf(staleUnpinned, stalePinned), maxAgeDays = 0, nowMs = now)
        assertEquals(2, disabled.size)
    }
}
