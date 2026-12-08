package com.example.globalminusone

import com.example.globalminusone.data.FileBrowserBookmark
import com.example.globalminusone.system.TodayUsageTransition
import com.example.globalminusone.system.UsageTodayStatsProvider
import com.example.globalminusone.system.file.BrowserEntry
import com.example.globalminusone.system.file.BrowserLocation
import com.example.globalminusone.system.file.FileRenameRemapper
import com.example.globalminusone.ui.panel.cards.AppUsageTransition
import com.example.globalminusone.ui.panel.cards.summarizeAppUsage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class V2350CodeRabbitR1RegressionTest {

    private fun readSource(relativeFromAppRoot: String): String {
        val candidates = listOf(File(relativeFromAppRoot), File("app", relativeFromAppRoot))
        val target = candidates.firstOrNull { it.isFile }
            ?: error("Source file not found from ${File(".").absolutePath}: $relativeFromAppRoot")
        return target.readText()
    }

    @Test
    fun `cr_r1_01 activity stopped without preceding pause closes foreground session`() {
        val today = UsageTodayStatsProvider.summarizeTransitions(
            events = listOf(
                TodayUsageTransition("com.direct.stop", 100L, true, "Main"),
                TodayUsageTransition("com.direct.stop", 180L, false, "Main", isStopEvent = true)
            ),
            startMs = 0L,
            endMs = 1_000L
        )
        assertEquals(80L, today.topApps.single().foregroundMillis)

        val fallback = summarizeAppUsage(
            events = listOf(
                AppUsageTransition("com.direct.stop", 100L, true, "Main"),
                AppUsageTransition("com.direct.stop", 180L, false, "Main", isStopEvent = true)
            ),
            start = 0L,
            end = 1_000L
        )
        assertEquals(80L, fallback.foregroundMillis)
    }

    @Test
    fun `cr_r1_02 local rename invalidates SAF and root analyzer cache keys while keeping local key`() {
        val localDir = BrowserEntry(
            BrowserLocation("old", path = "/sdcard/Movies/old"),
            "old", true, "inode/directory", null, null
        )
        val safScanKey = "content://com.android.externalstorage.documents/tree/primary%3AMovies|primary:Movies"
        val rootScanKey = "root:/sdcard/Movies"
        val localScanKey = "/sdcard/Movies"

        assertTrue(FileRenameRemapper.canRemapCacheKeyInPlace(localScanKey, localDir))
        assertFalse(FileRenameRemapper.canRemapCacheKeyInPlace(safScanKey, localDir))
        assertFalse(FileRenameRemapper.canRemapCacheKeyInPlace(rootScanKey, localDir))

        val cacheMap = mutableMapOf(
            localScanKey to "old-local",
            safScanKey to "old-saf",
            rootScanKey to "old-root"
        )
        FileRenameRemapper.remapOrEvictCacheMap(cacheMap, localDir) { "$it-remapped" }
        assertEquals(mapOf(localScanKey to "old-local-remapped"), cacheMap)

        val safFile = BrowserEntry(
            BrowserLocation("clip.mp4", rootUri = "content://tree/movies", documentId = "primary:Movies/clip.mp4"),
            "clip.mp4", false, "video/mp4", 100L, 1L
        )
        assertTrue(FileRenameRemapper.canRemapCacheKeyInPlace("content://tree/movies|primary:Movies", safFile))
        assertFalse(FileRenameRemapper.canRemapCacheKeyInPlace(localScanKey, safFile))
        assertFalse(FileRenameRemapper.canRemapCacheKeyInPlace("content://tree/other|primary:", safFile))
    }

    @Test
    fun `cr_r1_03 saf directory rename never synthesizes opaque descendant document ids`() {
        val oldDir = BrowserEntry(
            BrowserLocation("a", rootUri = "content://tree/root", documentId = "a"),
            "a", true, "inode/directory", null, null
        )
        val renamedDir = BrowserLocation("b", rootUri = "content://tree/root", documentId = "b")
        val childBookmark = FileBrowserBookmark(
            "report.pdf",
            rootUri = "content://tree/root",
            documentId = "a/report",
            directory = false,
            mimeType = "application/pdf"
        )
        val dirBookmark = FileBrowserBookmark(
            "a",
            rootUri = "content://tree/root",
            documentId = "a",
            directory = true
        )
        val mapped = FileRenameRemapper.remapBookmarksAfterRename(listOf(childBookmark, dirBookmark), oldDir, renamedDir)
        assertEquals("a/report", mapped[0].documentId)
        assertEquals("b", mapped[1].documentId)
    }

    @Test
    fun `cr_r1_04 content image direct decode tracks active asset file descriptor in ImageDecoder source`() {
        val loaderSrc = readSource("src/main/java/com/example/globalminusone/system/CardImageLoader.kt")
        val contentDispatch = loaderSrc.substringAfter("\"content\" ->").substringBefore("\"android.resource\" ->")
        val contentHelper = loaderSrc.substringAfter("private fun createApi28ContentSource")
        assertTrue(contentDispatch.contains("createApi28ContentSource"))
        assertFalse(contentDispatch.contains("createSource(context.contentResolver, uri)"))
        assertTrue(contentHelper.contains("ImageDecoder.createSource {"))
        assertFalse(contentHelper.contains("createSource(context.contentResolver, uri)"))
    }

    @Test
    fun `cr_r2_01 pending pauses survive package close so delayed stop does not close next resume`() {
        val today = UsageTodayStatsProvider.summarizeTransitions(
            events = listOf(
                TodayUsageTransition("com.app", 100L, true, "Main"),
                TodayUsageTransition("com.app", 120L, false, "Main"),
                TodayUsageTransition("com.app", 140L, true, "Main"),
                TodayUsageTransition("com.app", 150L, false, "Main", isStopEvent = true),
                TodayUsageTransition("com.app", 200L, false, "Main")
            ),
            startMs = 0L,
            endMs = 1_000L
        )
        assertEquals(80L, today.topApps.single().foregroundMillis)

        val fallback = summarizeAppUsage(
            events = listOf(
                AppUsageTransition("com.app", 100L, true, "Main"),
                AppUsageTransition("com.app", 120L, false, "Main"),
                AppUsageTransition("com.app", 140L, true, "Main"),
                AppUsageTransition("com.app", 150L, false, "Main", isStopEvent = true),
                AppUsageTransition("com.app", 200L, false, "Main")
            ),
            start = 0L,
            end = 1_000L
        )
        assertEquals(80L, fallback.foregroundMillis)
    }
}
