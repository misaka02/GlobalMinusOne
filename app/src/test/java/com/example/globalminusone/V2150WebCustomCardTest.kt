package com.example.globalminusone

import com.example.globalminusone.data.customcard.BuiltInCustomCardTemplates
import com.example.globalminusone.data.customcard.CustomCardHtmlParser
import com.example.globalminusone.data.customcard.CustomCardManifest
import com.example.globalminusone.data.customcard.CustomCardManifestValidator
import com.example.globalminusone.data.customcard.CustomCardPackageStore
import com.example.globalminusone.data.customcard.CustomCardRuntime
import com.example.globalminusone.system.customcard.CustomCardNetworkSecurity
import com.example.globalminusone.system.customcard.CustomCardWebBridgeHandler
import com.example.globalminusone.system.customcard.CustomCardWebSecurity
import com.example.globalminusone.system.customcard.WebCardHostCallbacks
import com.example.globalminusone.system.customcard.WebCardThemeTokens
import com.example.globalminusone.ui.panel.customcard.WebCustomCardSlotRegistry
import com.example.globalminusone.ui.settings.MainWorkspaceTab
import com.example.globalminusone.ui.settings.SettingsSearchIndex
import com.example.globalminusone.ui.settings.ToolsSegment
import com.example.globalminusone.ui.settings.resolveWorkspaceDestination
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class V2150WebCustomCardTest {

    private class RecordingCallbacks : WebCardHostCallbacks {
        var copiedText: String? = null
        var stashedText: String? = null
        var openedUrl: String? = null
        var toastMsg: String? = null
        var expandCount = 0
        var clipboardText = "clip-secret"

        override fun readActivePackage(): String = "com.example.demo"
        override fun readThemeJson(): JsonObject = buildJsonObject { put("isDark", true) }
        override fun showToast(message: String) { toastMsg = message }
        override fun copyText(text: String) { copiedText = text }
        override fun readClipboard(): String = clipboardText
        override fun writeStash(text: String): Boolean { stashedText = text; return true }
        override fun openUri(url: String): Boolean {
            openedUrl = url
            return true
        }
        override fun requestExpandPod() { expandCount++ }
    }

    private fun withLocalTempDir(block: (File) -> Unit) {
        val dir = File("build/tmp/test-v2150-${UUID.randomUUID()}")
        assertTrue(dir.mkdirs())
        try {
            block(dir)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun singleHtmlImportsWithScriptManifestCommentAndAutoZeroPermFallback() {
        withLocalTempDir { dir ->
            val store = CustomCardPackageStore.forAppFilesDir(dir)
            val scriptHtml = """
                <!doctype html><html><head>
                <script type="application/gmo-manifest+json">
                {"id":"user.script.card","name":"Script Card","permissions":["storage"]}
                </script></head><body>Hi</body></html>
            """.trimIndent().toByteArray(Charsets.UTF_8)
            val stagedScript = store.inspectPackage(scriptHtml, "my_widget.html").getOrThrow()
            assertEquals(CustomCardRuntime.WEBVIEW, stagedScript.manifest.runtime)
            assertEquals("user.script.card", stagedScript.manifest.id)
            assertEquals("index.html", stagedScript.manifest.entry)
            store.commitImport(stagedScript).getOrThrow()
            assertNotNull(store.loadCard("user.script.card")?.cardDir)

            val commentHtml = """
                <!-- gmo-manifest {"id":"user.comment.card","name":"Comment Card","entry":"index.html "} -->
                <div>hello</div>
            """.trimIndent().toByteArray(Charsets.UTF_8)
            val stagedComment = store.inspectPackage(commentHtml, "c.html").getOrThrow()
            assertEquals("user.comment.card", stagedComment.manifest.id)
            store.commitImport(stagedComment).getOrThrow()
            assertNotNull(store.loadCard("user.comment.card")?.cardDir)

            val bareHtml = "<html><head><title>Quick Tool</title></head><body>ok</body></html>"
            assertTrue(CustomCardHtmlParser.looksLikeHtml(bareHtml.toByteArray(Charsets.UTF_8), "pasted"))
            val stagedBare = store.inspectPackage(bareHtml.toByteArray(Charsets.UTF_8), "Demo Tool!.html").getOrThrow()
            assertEquals("Quick Tool", stagedBare.manifest.name)
            assertTrue(stagedBare.manifest.permissions.isEmpty())
            assertTrue(stagedBare.manifest.id.startsWith("html."))
        }
    }

    @Test
    fun webZipBundleValidatesAssetsAndRejectsBadEntriesOrReservedFiles() {
        withLocalTempDir { dir ->
            val store = CustomCardPackageStore.forAppFilesDir(dir)
            val validZip = buildZip(
                "manifest.json" to """{"schemaVersion":1,"id":"user.web.zip","name":"Web Zip","runtime":"WEBVIEW","entry":"ui/index.html"}""".toByteArray(),
                "ui/index.html" to "<!doctype html><html><script src='app.js'></script></html>".toByteArray(),
                "ui/app.js" to "console.log('ok');".toByteArray()
            )
            val staged = store.inspectPackage(validZip, "web.gmocard.zip").getOrThrow()
            store.commitImport(staged).getOrThrow()
            val loaded = store.loadCard("user.web.zip")
            assertNotNull(loaded?.cardDir)
            assertNull(loaded?.spec)

            val badExtZip = buildZip(
                "manifest.json" to """{"schemaVersion":1,"id":"bad.web.ext","name":"Bad","runtime":"WEBVIEW","entry":"card.json"}""".toByteArray(),
                "card.json" to "{}".toByteArray()
            )
            assertTrue(store.inspectPackage(badExtZip, "bad.gmocard.zip").isFailure)

            val reservedZip = buildZip(
                "manifest.json" to """{"schemaVersion":1,"id":"bad.web.res","name":"Bad","runtime":"WEBVIEW","entry":"index.html"}""".toByteArray(),
                "index.html" to "<html></html>".toByteArray(),
                "storage.json" to "{}".toByteArray()
            )
            assertTrue(store.inspectPackage(reservedZip, "bad2.gmocard.zip").isFailure)
        }
    }

    @Test
    fun orphanBackupDirsAreRecoveredAndStagingDirsCleanedOnStartup() {
        withLocalTempDir { dir ->
            val customRoot = File(dir, "custom_cards").apply { assertTrue(mkdirs()) }
            val uuid1 = "11111111-2222-3333-4444-555555555555"
            val uuid2 = "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee"
            val crashedCardBackup = File(customRoot, "recover.card.backup-$uuid1").apply { assertTrue(mkdirs()) }
            File(crashedCardBackup, "manifest.json").writeText(
                """{"schemaVersion":1,"id":"recover.card","name":"Recovered","runtime":"WEBVIEW","entry":"index.html"}"""
            )
            File(crashedCardBackup, "index.html").writeText("<html>recovered</html>")
            val staleStaging = File(customRoot, "recover.card.staging-$uuid2").apply { assertTrue(mkdirs()) }
            File(staleStaging, "junk.txt").writeText("x")

            val legacyLikeCard = File(customRoot, "legacy.staging-1").apply { assertTrue(mkdirs()) }
            File(legacyLikeCard, "manifest.json").writeText(
                """{"schemaVersion":1,"id":"legacy.staging-1","name":"KeepMe","runtime":"WEBVIEW","entry":"index.html"}"""
            )
            File(legacyLikeCard, "index.html").writeText("<html>keep</html>")

            val store = CustomCardPackageStore.forAppFilesDir(dir)
            val installed = store.listInstalled()
            assertEquals(2, installed.size)
            assertFalse(crashedCardBackup.exists())
            assertFalse(staleStaging.exists())
            assertNotNull(store.loadCard("recover.card")?.cardDir)
            assertNotNull(store.loadCard("legacy.staging-1")?.cardDir)
        }
    }

    @Test
    fun dualStackOrderingPrefersIpv4AndRejectsMixedPrivateIp() {
        val v6 = InetAddress.getByName("2606:4700:4700::1111")
        val v4 = InetAddress.getByName("1.1.1.1")
        val ordered = CustomCardNetworkSecurity.filterAndOrderPublicAddresses(arrayOf(v6, v4))
        assertTrue(ordered.first() is Inet4Address)
        assertTrue(ordered.last() is Inet6Address)

        val mixedPrivate = arrayOf(v4, InetAddress.getByName("10.0.0.5"))
        assertTrue(runCatching { CustomCardNetworkSecurity.filterAndOrderPublicAddresses(mixedPrivate) }.isFailure)
    }

    @Test
    fun webSecurityEnforcesVirtualOriginCspAssetPathsAndInjectsSdk() {
        assertTrue(CustomCardWebSecurity.isAllowedCardDocumentUrl("https://card.gmo.local/cards/user.a/index.html", "user.a"))
        assertFalse(CustomCardWebSecurity.isAllowedCardDocumentUrl("https://card.gmo.local/cards/other.b/index.html", "user.a"))
        assertFalse(CustomCardWebSecurity.isAllowedCardDocumentUrl("https://evil.com/cards/user.a/index.html", "user.a"))
        assertFalse(CustomCardWebSecurity.isAllowedCardDocumentUrl("https://card.gmo.local/cards/user.a/%2e%2e/x", "user.a"))

        assertEquals("ui/app.js", CustomCardWebSecurity.extractRelativeAssetPath("https://card.gmo.local/cards/user.a/ui/app.js", "user.a"))
        assertNull(CustomCardWebSecurity.extractRelativeAssetPath("https://card.gmo.local/cards/user.a/storage.json", "user.a"))
        assertNull(CustomCardWebSecurity.extractRelativeAssetPath("https://card.gmo.local/cards/user.a/card.json.tmp", "user.a"))

        val csp = CustomCardWebSecurity.buildCspHeader()
        assertTrue(csp.contains("connect-src 'none'"))
        assertTrue(csp.contains("frame-src 'none'"))

        val tokens = WebCardThemeTokens("#fff", "#eee", "#111", "#666", "#2196f3", "#ccc", 14, isDark = false)
        val injected = CustomCardWebSecurity.injectBootstrapIntoHtml("<html><head><title>T</title></head><body>B</body></html>", tokens)
        assertTrue(injected.contains("window.GMO="))
        assertTrue(injected.contains("--gmo-accent"))
        assertEquals("\"a\\u003C/script\\u003E\\\"b\"", CustomCardWebSecurity.quoteJsString("a</script>\"b"))
    }

    @Test
    fun bridgeHandlerEnforcesPermissionsStorageAndUriSchemes() {
        withLocalTempDir { dir ->
            runBlocking {
                val store = CustomCardPackageStore.forAppFilesDir(dir)
                val manifest = CustomCardManifest(
                    id = "demo.bridge.card",
                    name = "Bridge",
                    runtime = CustomCardRuntime.WEBVIEW,
                    entry = "index.html",
                    permissions = listOf("storage", "clipboard.write", "stash.write", "open.uri")
                )
                val staged = store.inspectPackage(
                    """<script type="application/gmo-manifest+json">{"id":"demo.bridge.card","name":"Bridge","permissions":["storage","clipboard.write","stash.write","open.uri"]}</script><body></body>"""
                        .toByteArray(),
                    "bridge.html"
                ).getOrThrow()
                store.commitImport(staged).getOrThrow()
                val cb = RecordingCallbacks()

                val propsRes = CustomCardWebBridgeHandler.dispatch("getProps", "{}", manifest, mapOf("k" to "v"), store, cb).getOrThrow()
                assertEquals("v", propsRes.jsonObject["k"]?.jsonPrimitive?.content)

                assertTrue(CustomCardWebBridgeHandler.dispatch("storage.set", """{"key":"cnt","value":"5"}""", manifest, emptyMap(), store, cb).isSuccess)
                val got = CustomCardWebBridgeHandler.dispatch("storage.get", """{"key":"cnt"}""", manifest, emptyMap(), store, cb).getOrThrow()
                assertEquals("5", got.jsonPrimitive.content)
                assertTrue(CustomCardWebBridgeHandler.dispatch("storage.remove", """{"key":"cnt"}""", manifest, emptyMap(), store, cb).isSuccess)

                assertTrue(CustomCardWebBridgeHandler.dispatch("copy", """{"text":"hello"}""", manifest, emptyMap(), store, cb).isSuccess)
                assertEquals("hello", cb.copiedText)
                assertTrue(CustomCardWebBridgeHandler.dispatch("stash", """{"text":"saved"}""", manifest, emptyMap(), store, cb).isSuccess)
                assertEquals("saved", cb.stashedText)
                assertTrue(CustomCardWebBridgeHandler.dispatch("openUri", """{"url":"https://example.com"}""", manifest, emptyMap(), store, cb).isSuccess)
                assertEquals("https://example.com", cb.openedUrl)
                assertTrue(CustomCardWebBridgeHandler.dispatch("expandPod", "{}", manifest, emptyMap(), store, cb).isSuccess)
                assertEquals(1, cb.expandCount)

                assertTrue(CustomCardWebBridgeHandler.dispatch("readClipboard", "{}", manifest, emptyMap(), store, cb).isFailure)
                assertTrue(CustomCardWebBridgeHandler.dispatch("fetch", """{"url":"https://api.github.com"}""", manifest, emptyMap(), store, cb).isFailure)
                assertTrue(CustomCardWebBridgeHandler.dispatch("openUri", """{"url":"file:///etc/passwd"}""", manifest, emptyMap(), store, cb).isFailure)
                assertTrue(CustomCardWebBridgeHandler.dispatch("unknownOp", "{}", manifest, emptyMap(), store, cb).isFailure)
            }
        }
    }

    @Test
    fun slotRegistryCapsConcurrentActiveSlotsAndPromotesLru() {
        WebCustomCardSlotRegistry.resetForTest()
        assertTrue(WebCustomCardSlotRegistry.tryAcquire("c1"))
        assertTrue(WebCustomCardSlotRegistry.tryAcquire("c2"))
        assertFalse(WebCustomCardSlotRegistry.tryAcquire("c3"))
        assertEquals(setOf("c1", "c2"), WebCustomCardSlotRegistry.activeSlots.value)

        // Refresh c1 so c2 becomes least recently used, then promote c3.
        assertTrue(WebCustomCardSlotRegistry.tryAcquire("c1"))
        WebCustomCardSlotRegistry.promote("c3")
        assertEquals(setOf("c1", "c3"), WebCustomCardSlotRegistry.activeSlots.value)

        WebCustomCardSlotRegistry.release("c1")
        assertEquals(setOf("c3"), WebCustomCardSlotRegistry.activeSlots.value)
        WebCustomCardSlotRegistry.resetForTest()
    }

    @Test
    fun allFiveBuiltInTemplatesAndNavigationRoutesWorkCleanly() {
        withLocalTempDir { dir ->
            val store = CustomCardPackageStore.forAppFilesDir(dir)
            assertEquals(5, BuiltInCustomCardTemplates.all.size)
            assertEquals(2, BuiltInCustomCardTemplates.web.size)
            for (tpl in BuiltInCustomCardTemplates.all) {
                val staged = store.inspectPackage(tpl.rawContent.toByteArray(Charsets.UTF_8), tpl.fileName).getOrThrow()
                assertTrue(CustomCardManifestValidator.validate(staged.manifest).isEmpty())
                store.commitImport(staged).getOrThrow()
                val loaded = store.loadCard(tpl.id)
                assertNotNull(loaded?.cardDir)
            }
        }
        val destCards = resolveWorkspaceDestination("CUSTOM_CARDS")
        assertEquals(MainWorkspaceTab.TOOLS, destCards.tab)
        assertEquals(ToolsSegment.EXTEND, destCards.toolsSegment)
        val destImport = resolveWorkspaceDestination("CUSTOM_CARDS_IMPORT")
        assertEquals(MainWorkspaceTab.TOOLS, destImport.tab)
        assertEquals(ToolsSegment.EXTEND, destImport.toolsSegment)

        assertTrue(SettingsSearchIndex.search("自定义卡片").any { it.id == "extend_custom_cards" })
        assertTrue(SettingsSearchIndex.search("开发指南").any { it.id == "extend_custom_cards" })
    }

    private fun buildZip(vararg entries: Pair<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zos ->
            for ((name, bytes) in entries) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(bytes)
                zos.closeEntry()
            }
        }
        return out.toByteArray()
    }
}
