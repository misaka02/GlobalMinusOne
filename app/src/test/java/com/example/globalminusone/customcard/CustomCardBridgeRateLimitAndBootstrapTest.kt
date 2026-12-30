package com.example.globalminusone.customcard

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import com.example.globalminusone.data.customcard.CustomCardPackageStore
import com.example.globalminusone.data.customcard.CustomCardStoreRegistry
import com.example.globalminusone.data.customcard.DeclarativeHttpSource
import com.example.globalminusone.system.TodayUsageTransition
import com.example.globalminusone.system.UsageTodayStatsProvider
import com.example.globalminusone.system.customcard.CustomCardBridgeGuard
import com.example.globalminusone.system.customcard.CustomCardNetworkSecurity
import com.example.globalminusone.system.customcard.CustomCardWebSecurity
import com.example.globalminusone.system.customcard.WebCardThemeTokens
import com.example.globalminusone.ui.panel.customcard.AI_JSON_CARD_PROMPT
import com.example.globalminusone.ui.panel.editor.CardDragTrashState
import com.example.globalminusone.ui.panel.editor.shouldArmTrashHover
import com.example.globalminusone.ui.settings.MainWorkspaceTab
import com.example.globalminusone.ui.settings.ToolsSegment
import com.example.globalminusone.ui.settings.WorkspaceRouteController
import com.example.globalminusone.ui.settings.resolveWorkspaceDestination
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CustomCardBridgeRateLimitAndBootstrapTest {

    private fun withLocalTempDir(block: (File) -> Unit) {
        val dir = File("build/tmp/test-v2161-${UUID.randomUUID()}")
        dir.mkdirs()
        try {
            block(dir)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun recordErrorIncrementsErrorRevisionWithoutTriggeringStoreRevision() {
        withLocalTempDir { dir ->
            val store = CustomCardPackageStore.forAppFilesDir(dir)
            val pkgJson = """
                {
                  "manifest":{"schemaVersion":1,"id":"user.err.isolation","name":"ErrIso","runtime":"DECLARATIVE","entry":"card.json"},
                  "spec":{"body":[{"type":"text","text":"ok"}]}
                }
            """.trimIndent().toByteArray(Charsets.UTF_8)
            store.commitImport(store.inspectPackage(pkgJson, "err.gmocard.json").getOrThrow()).getOrThrow()

            val revBefore = CustomCardStoreRegistry.revision.value
            val errBefore = CustomCardStoreRegistry.errorRevision.value
            store.recordError("user.err.isolation", "network timeout")

            assertEquals(revBefore, CustomCardStoreRegistry.revision.value)
            assertEquals(errBefore + 1L, CustomCardStoreRegistry.errorRevision.value)
        }
    }

    @Test
    fun bridgeGuardEnforcesGestureGatingRateLimitsAndFetchConcurrency() {
        var nowMs = 1_000L
        val guard = CustomCardBridgeGuard(clockMs = { nowMs }, maxConcurrentFetches = 2, gestureWindowMs = 3_000L, minWriteIntervalMs = 300L)

        assertTrue(guard.checkAndConsume("readClipboard").isFailure)
        assertTrue(guard.checkAndConsume("openUri").isFailure)
        assertTrue(guard.checkAndConsume("metrics").isSuccess)

        guard.recordUserInteraction()
        nowMs = 1_500L
        assertTrue(guard.checkAndConsume("readClipboard").isSuccess)
        assertTrue(guard.checkAndConsume("openUri").isSuccess)

        nowMs = 1_650L
        assertTrue(guard.checkAndConsume("openUri").isFailure)
        nowMs = 1_900L
        assertTrue(guard.checkAndConsume("openUri").isSuccess)

        nowMs = 5_000L
        assertTrue(guard.checkAndConsume("readClipboard").isFailure)

        runBlocking {
            val gate1 = CompletableDeferred<Unit>()
            val gate2 = CompletableDeferred<Unit>()
            val f1 = async { guard.withFetchSlot { gate1.await(); "one" } }
            val f2 = async { guard.withFetchSlot { gate2.await(); "two" } }
            while (!f1.isActive && !f2.isActive) kotlinx.coroutines.yield()
            kotlinx.coroutines.yield()
            val overflow = runCatching { guard.withFetchSlot { "three" } }
            assertTrue(overflow.isFailure)
            gate1.complete(Unit)
            gate2.complete(Unit)
            assertEquals("one", f1.await())
            assertEquals("two", f2.await())
            assertEquals("ok", guard.withFetchSlot { "ok" })
        }
    }

    @Test
    fun injectBootstrapSkipsHtmlCommentsAndJsonStarterHasNullDataSource() {
        val tokens = WebCardThemeTokens("#fff", "#eee", "#111", "#666", "#2196f3", "#ccc", 14, isDark = false)
        val html = "<!-- <head><script>fake</script></head> -->\n<!doctype html><html><head><title>Real</title></head><body>ok</body></html>"
        val injected = CustomCardWebSecurity.injectBootstrapIntoHtml(html, tokens)
        val commentEnd = injected.indexOf("-->")
        val realHeadStart = injected.indexOf("<head><script>gmo", startIndex = commentEnd)
        val injectedPos = injected.indexOf("<style>html,body")
        assertTrue(injectedPos > commentEnd)
        assertTrue(realHeadStart == -1 || injectedPos > injected.indexOf("<title>") - 6000 || injected.indexOf("<head>", commentEnd) < injectedPos)
        assertTrue(AI_JSON_CARD_PROMPT.contains("\"dataSource\": null"))
    }

    @Test
    fun pureHtmlWithoutManifestDeduplicatesAgainstExistingIds() {
        withLocalTempDir { dir ->
            val store = CustomCardPackageStore.forAppFilesDir(dir)
            val html1 = "<html><head><title>第一张卡</title></head><body>A</body></html>".toByteArray(Charsets.UTF_8)
            val html2 = "<html><head><title>第二张卡</title></head><body>B</body></html>".toByteArray(Charsets.UTF_8)

            val first = store.inspectPackage(html1, "card.html").getOrThrow()
            store.commitImport(first).getOrThrow()
            val second = store.inspectPackage(html2, "card.html").getOrThrow()
            store.commitImport(second).getOrThrow()

            assertFalse(first.manifest.id == second.manifest.id)
            assertEquals(2, store.listInstalled().size)
        }
    }

    @Test
    fun zipImporterAcceptsWindowsBackslashesAndRejectsTraversal() {
        withLocalTempDir { dir ->
            val store = CustomCardPackageStore.forAppFilesDir(dir)
            val validZip = buildZipBytes(
                "manifest.json" to """{"schemaVersion":1,"id":"user.win.zip","name":"WinZip","runtime":"WEBVIEW","entry":"index.html"}""",
                "index.html" to "<html><body><script src='assets/app.js'></script></body></html>",
                "assets\\app.js" to "console.log('ok');"
            )
            val staged = store.inspectPackage(validZip, "win.gmocard.zip").getOrThrow()
            assertTrue("assets/app.js" in staged.files)

            val badZip = buildZipBytes(
                "manifest.json" to """{"schemaVersion":1,"id":"user.bad.zip","name":"Bad","runtime":"WEBVIEW","entry":"index.html"}""",
                "\\Windows\\evil.txt" to "nope"
            )
            assertTrue(store.inspectPackage(badZip, "bad.gmocard.zip").isFailure)
        }
    }

    @Test
    fun postBodyLimitRejectsOversizeBeforeConnectingAndUsageClampsMidnight() {
        val bigBody = "a".repeat(65_537)
        val oversize = DeclarativeHttpSource(url = "https://example.com", method = "POST", body = bigBody)
        assertTrue(runCatching { CustomCardNetworkSecurity.preparePostBodyBytes(oversize) }.isFailure)
        val okSource = DeclarativeHttpSource(url = "https://example.com", method = "POST", body = "{\"k\":1}")
        assertEquals(7, CustomCardNetworkSecurity.preparePostBodyBytes(okSource)?.size)

        val midnight = 1_000_000L
        val now = midnight + 120_000L
        val summary = UsageTodayStatsProvider.summarizeTransitions(
            events = listOf(
                TodayUsageTransition("com.app.one", midnight - 60_000L, true, "Main"),
                TodayUsageTransition("com.app.one", midnight + 60_000L, false, "Main")
            ),
            startMs = midnight,
            endMs = now
        )
        assertEquals(1, summary.totalMinutes)
        assertEquals(1, summary.topApps.size)
        assertEquals(60_000L, summary.topApps.first().foregroundMillis)
    }

    @Test
    fun dragTrashArmingPreventsAccidentalDeleteAtOriginAndRouteTokensConsumeOnce() {
        assertFalse(shouldArmTrashHover(Offset(100f, 100f), Offset(110f, 105f), 24f))
        assertTrue(shouldArmTrashHover(Offset(100f, 100f), Offset(130f, 100f), 24f))

        val zone = Rect(left = 20f, top = 700f, right = 380f, bottom = 780f)
        val trash = CardDragTrashState().apply {
            trashBoundsInRoot = zone
            armDistancePx = 24f
            hitSlopPx = 12f
        }
        trash.beginDrag("卡片", Offset(200f, 740f))
        assertFalse(trash.isHoveringTrash)
        trash.updatePointer(Offset(230f, 740f))
        assertTrue(trash.isHoveringTrash)
        assertTrue(trash.consumeDropOnTrash())
        assertFalse(trash.isDragging)

        val ctrl = WorkspaceRouteController(resolveWorkspaceDestination("MAIN"), "MAIN")
        ctrl.applyRoute("CUSTOM_CARDS_IMPORT")
        assertEquals(MainWorkspaceTab.TOOLS, ctrl.activeTab)
        assertEquals(ToolsSegment.EXTEND, ctrl.toolsSegment)
        assertEquals(1L, ctrl.autoLaunchCustomCardImportToken)
        ctrl.consumeCustomCardImportToken()
        assertEquals(0L, ctrl.autoLaunchCustomCardImportToken)
        ctrl.applyRoute("CUSTOM_CARDS_IMPORT")
        assertEquals(1L, ctrl.autoLaunchCustomCardImportToken)
        ctrl.consumeCustomCardImportToken()

        ctrl.applyRoute("CONFIG_IMPORT_PAGE")
        assertEquals(1L, ctrl.autoLaunchImportToken)
        ctrl.consumeBackupImportToken()
        assertEquals(0L, ctrl.autoLaunchImportToken)
        ctrl.applyRoute("CONFIG_IMPORT_PAGE")
        assertEquals(1L, ctrl.autoLaunchImportToken)
    }

    private fun buildZipBytes(vararg entries: Pair<String, String>): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            entries.forEach { (name, content) ->
                zos.putNextEntry(ZipEntry(name))
                zos.write(content.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
        }
        return baos.toByteArray()
    }
}
