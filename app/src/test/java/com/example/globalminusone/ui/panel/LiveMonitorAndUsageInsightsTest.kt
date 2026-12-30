package com.example.globalminusone.ui.panel

import com.example.globalminusone.data.operations.SubPanelConfig
import com.example.globalminusone.data.operations.SubPanelKind
import com.example.globalminusone.service.overlay.ActiveWindowTracker
import com.example.globalminusone.service.overlay.isNonActivityWindowClass
import com.example.globalminusone.service.overlay.isTrackableForegroundPackage
import com.example.globalminusone.system.InstalledAppInfo
import com.example.globalminusone.ui.panel.cards.ResolvedAppUsage
import com.example.globalminusone.ui.panel.tools.UsageSortMode
import com.example.globalminusone.ui.panel.tools.buildExternalAiUsagePrompt
import com.example.globalminusone.ui.panel.tools.computeLocalUsageInsights
import com.example.globalminusone.ui.panel.tools.sortUsageApps
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveMonitorAndUsageInsightsTest {

    @Test
    fun `active window tracker preserves real activity when transient widgets appear and bounds history`() {
        val tracker = ActiveWindowTracker(maxHistory = 8)

        val s1 = tracker.record("com.example.chat", "com.example.chat.MainActivity", true, 1_000L)
        assertEquals("com.example.chat", s1.current.packageName)
        assertEquals("com.example.chat.MainActivity", s1.current.className)
        assertEquals(1, s1.history.size)

        // Same package dialog/FrameLayout must NOT clobber verified Activity name or duplicate history row.
        val s2 = tracker.record("com.example.chat", "android.widget.FrameLayout", false, 2_000L)
        assertEquals("com.example.chat.MainActivity", s2.current.className)
        assertEquals(1, s2.history.size)
        assertEquals(2_000L, s2.history.first().updatedAtMs)

        // Switching to a transient non-Activity window in another app without trusted root fallback
        // stays in transientOverlay and MUST NOT clobber the verified foreground Activity (R5-19).
        val s3 = tracker.record("com.example.browser", "android.widget.FrameLayout", false, 3_000L)
        assertEquals("com.example.chat", s3.current.packageName)
        assertEquals("com.example.chat.MainActivity", s3.current.className)
        assertEquals("com.example.browser", s3.transientOverlay?.packageName)
        assertFalse(s3.foregroundAdopted)
        assertEquals(1, s3.history.size)

        // When rootInActiveWindow confirms the new package and class is not a known dialog/popup,
        // the tracker adopts it with a blank class name instead of retaining stale class info.
        val s4 = tracker.record(
            "com.example.browser", "com.example.browser.MainActivity", false, 3_500L, trustRootFallback = true
        )
        assertEquals("com.example.browser", s4.current.packageName)
        assertEquals("", s4.current.className)
        assertTrue(s4.foregroundAdopted)
        assertEquals(2, s4.history.size)

        // Fill past capacity (8) and verify ordering & cap.
        for (i in 1..10) {
            tracker.record("com.example.app$i", "com.example.app$i.HomeActivity", true, 3_000L + i * 100L)
        }
        val capped = tracker.record("com.example.app10", "com.example.app10.HomeActivity", true, 9_000L)
        assertEquals(8, capped.history.size)
        assertEquals("com.example.app10", capped.history.first().packageName)
        assertEquals(9_000L, capped.history.first().updatedAtMs)
    }

    @Test
    fun `window filters reject non-activity classes and self or systemui packages`() {
        assertTrue(isNonActivityWindowClass(""))
        assertTrue(isNonActivityWindowClass("android.widget.FrameLayout"))
        assertTrue(isNonActivityWindowClass("android.app.AlertDialog"))
        assertTrue(isNonActivityWindowClass("androidx.compose.ui.window.PopupLayout"))
        assertFalse(isNonActivityWindowClass("com.android.settings.Settings\$AppDashboardActivity"))

        val self = "com.example.globalminusone"
        assertFalse(isTrackableForegroundPackage(self, self))
        assertFalse(isTrackableForegroundPackage(self, "com.android.systemui"))
        assertFalse(isTrackableForegroundPackage(self, "com.google.android.inputmethod.latin"))
        assertTrue(isTrackableForegroundPackage(self, "com.android.chrome"))
    }

    @Test
    fun `subpanel kind serializes monitor and usage variants while keeping legacy compatibility`() {
        val json = Json { ignoreUnknownKeys = true }
        val monitor = SubPanelConfig(id = "sp-mon", name = "监控", kind = SubPanelKind.LIVE_MONITOR)
        val usage = SubPanelConfig(id = "sp-use", name = "使用", kind = SubPanelKind.APP_USAGE)

        val decodedMon = json.decodeFromString<SubPanelConfig>(json.encodeToString(monitor))
        val decodedUse = json.decodeFromString<SubPanelConfig>(json.encodeToString(usage))
        assertEquals(SubPanelKind.LIVE_MONITOR, decodedMon.kind)
        assertEquals(SubPanelKind.APP_USAGE, decodedUse.kind)

        val legacy = json.decodeFromString<SubPanelConfig>("""{"id":"legacy","name":"旧卡片页"}""")
        assertEquals(SubPanelKind.CARDS, legacy.kind)
    }

    @Test
    fun `usage insights compute 24h totals, late-night share, sorting, and prompt summary`() {
        val hoursA = MutableList(24) { 0L }.apply {
            this[0] = 40 * 60_000L
            this[14] = 80 * 60_000L
        }
        val hoursB = MutableList(24) { 0L }.apply {
            this[21] = 30 * 60_000L
        }
        val appA = ResolvedAppUsage(
            info = InstalledAppInfo("pkg.video", "视频播放", null),
            foregroundMillis = 120 * 60_000L,
            launchCount = 5,
            lastUsedMs = 1_000L,
            hourlyMillis = hoursA
        )
        val appB = ResolvedAppUsage(
            info = InstalledAppInfo("pkg.chat", "即时聊天", null),
            foregroundMillis = 30 * 60_000L,
            launchCount = 42,
            lastUsedMs = 2_000L,
            hourlyMillis = hoursB
        )

        val byLaunches = sortUsageApps(listOf(appA, appB), UsageSortMode.LAUNCHES, isToday = true)
        assertEquals("pkg.chat", byLaunches.first().info.packageName)

        val byDuration = sortUsageApps(listOf(appB, appA), UsageSortMode.DURATION, isToday = true)
        assertEquals("pkg.video", byDuration.first().info.packageName)

        val insights = computeLocalUsageInsights(
            apps = listOf(appA, appB),
            unlocks = 70,
            notifications = 90,
            isToday = true
        )
        assertEquals(150 * 60_000L, insights.totalMillis)
        assertEquals(2, insights.activeAppCount)
        assertEquals(47, insights.totalLaunches)
        assertEquals(100, insights.top3SharePercent)
        assertEquals(40 * 60_000L, insights.lateNightMillis)
        assertEquals(14, insights.peakHour)
        assertTrue(insights.tips.isNotEmpty())

        val anonPrompt = buildExternalAiUsagePrompt(listOf(appA, appB), insights, unlocks = 70, notifications = 90, isToday = true)
        assertTrue(anonPrompt.contains("应用 #1"))
        assertTrue(anonPrompt.contains("应用 #2"))
        assertFalse(anonPrompt.contains("视频播放"))
        assertFalse(anonPrompt.contains("即时聊天"))
        assertTrue(anonPrompt.contains("解锁 70 次"))
        assertTrue(anonPrompt.contains("14:00"))

        val namedPrompt = buildExternalAiUsagePrompt(
            listOf(appA, appB),
            insights,
            unlocks = 70,
            notifications = 90,
            isToday = true,
            includeAppNames = true
        )
        assertTrue(namedPrompt.contains("视频播放"))
        assertTrue(namedPrompt.contains("即时聊天"))
    }
}
