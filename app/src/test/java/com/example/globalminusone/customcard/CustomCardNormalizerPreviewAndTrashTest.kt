package com.example.globalminusone.customcard

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import com.example.globalminusone.data.customcard.CustomCardManifest
import com.example.globalminusone.data.customcard.CustomCardPackageStore
import com.example.globalminusone.data.customcard.CustomCardPermission
import com.example.globalminusone.data.customcard.CustomCardRuntime
import com.example.globalminusone.system.customcard.CustomCardNetworkSecurity
import com.example.globalminusone.system.customcard.CustomCardWebBridgeHandler
import com.example.globalminusone.system.customcard.CustomCardWebSecurity
import com.example.globalminusone.system.customcard.WebCardHostCallbacks
import com.example.globalminusone.system.customcard.WebCardThemeTokens
import com.example.globalminusone.data.customcard.StagedCustomCardPackage
import com.example.globalminusone.ui.panel.customcard.AI_HTML_CARD_PROMPT
import com.example.globalminusone.ui.panel.customcard.AI_JSON_CARD_PROMPT
import com.example.globalminusone.ui.panel.customcard.sanitizeStagedForUntrustedPreview
import com.example.globalminusone.ui.panel.editor.CardDragTrashState
import com.example.globalminusone.ui.panel.editor.isPointInTrashZone
import java.io.File
import java.net.InetAddress
import java.util.UUID
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CustomCardNormalizerPreviewAndTrashTest {

    private class ExtendedRecordingCallbacks : WebCardHostCallbacks {
        var noteText = "initial note"
        val todos = mutableListOf(Triple("t1", "Buy milk", false))
        val history = listOf("clip-1", "clip-2")

        override fun readActivePackage(): String = "com.example.app"
        override fun readThemeJson(): JsonObject = buildJsonObject { put("isDark", false) }
        override fun showToast(message: String) = Unit
        override fun copyText(text: String) = Unit
        override fun readClipboard(): String = history.first()
        override fun writeStash(text: String): Boolean = true
        override fun openUri(url: String): Boolean = true
        override fun requestExpandPod() = Unit

        override fun readClipboardHistory(limit: Int): JsonArray = buildJsonArray {
            history.take(limit).forEachIndexed { idx, txt ->
                add(buildJsonObject { put("id", "c$idx"); put("text", txt); put("pinned", false); put("timestamp", 1L) })
            }
        }

        override fun readNoteText(): String = noteText
        override fun writeNoteText(text: String): Boolean {
            noteText = text
            return true
        }

        override fun readTodos(): JsonArray = buildJsonArray {
            todos.forEach { (id, content, done) ->
                add(buildJsonObject { put("id", id); put("content", content); put("done", done); put("createdAt", 1L) })
            }
        }

        override fun addTodo(content: String): Boolean {
            todos += Triple("t${todos.size + 1}", content, false)
            return true
        }

        override fun toggleTodo(id: String): Boolean {
            val idx = todos.indexOfFirst { it.first == id }
            if (idx < 0) return false
            val cur = todos[idx]
            todos[idx] = cur.copy(third = !cur.third)
            return true
        }
    }

    private fun withLocalTempDir(block: (File) -> Unit) {
        val dir = File("build/tmp/test-v2160-${UUID.randomUUID()}")
        assertTrue(dir.mkdirs())
        try {
            block(dir)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun normalizerAcceptsMarkdownFencesAiAliasesAndStillRejectsDanger() {
        withLocalTempDir { dir ->
            val store = CustomCardPackageStore.forAppFilesDir(dir)

            val aiHtmlReply = """
                好的，这是为你生成的卡片代码：
                ```html
                <!doctype html>
                <html><head><title>Weather Widget</title>
                <script type="application/gmo-manifest+json">
                {
                  "id": "My_Weather Card!",
                  "name": "天气",
                  "runtime": "html",
                  "defaultW": 40,
                  "defaultH": 2,
                  "allowedDomains": ["https://API.Open-Meteo.com/"],
                  "propsSchema": {"city": "Tokyo"}
                }
                </script></head><body><div>OK</div></body></html>
                ```
                导入即可使用。
            """.trimIndent()
            val stagedHtml = store.inspectPackage(aiHtmlReply.toByteArray(Charsets.UTF_8), "pasted.html").getOrThrow()
            assertEquals(CustomCardRuntime.WEBVIEW, stagedHtml.manifest.runtime)
            assertTrue(CustomCardPermission.NETWORK in stagedHtml.manifest.parsedPermissions())
            assertTrue("api.open-meteo.com" in stagedHtml.manifest.normalizedDomains())
            assertEquals(32, stagedHtml.manifest.defaultW)
            assertEquals(4, stagedHtml.manifest.defaultH)
            assertEquals("city", stagedHtml.manifest.propsSchema.single().key)

            val aiJsonReply = """
                ```json
                {
                  "manifest": {
                    "id": "User.Demo.Counter",
                    "name": "计数器",
                    "runtime": "json",
                    "permissions": ["kv"]
                  },
                  "body": [
                    {"type": "text", "content": 123, "tone": "accent"},
                    {"type": "button", "title": "提示", "onClick": {"type": "toast", "msg": "hi"}}
                  ]
                }
                ```
            """.trimIndent()
            val stagedJson = store.inspectPackage(aiJsonReply.toByteArray(Charsets.UTF_8), "pasted.gmocard.json").getOrThrow()
            assertEquals(CustomCardRuntime.DECLARATIVE, stagedJson.manifest.runtime)
            assertEquals("123", stagedJson.declarativeSpec?.body?.first()?.text)
            assertEquals("提示", stagedJson.declarativeSpec?.body?.last()?.label)
            assertEquals("hi", stagedJson.declarativeSpec?.body?.last()?.action?.message)

            val dangerousHtml = """
                <script type="application/gmo-manifest+json">
                {"id":"bad.perm","name":"Bad","permissions":["root","shell"]}
                </script><body>bad</body>
            """.trimIndent()
            assertTrue(store.inspectPackage(dangerousHtml.toByteArray(Charsets.UTF_8), "bad.html").isFailure)

            val reservedJson = """
                {"manifest":{"schemaVersion":1,"id":"bad.res","name":"Bad","entry":"manifest.json"},"spec":{"body":[{"type":"text","text":"x"}]}}
            """.trimIndent()
            assertTrue(store.inspectPackage(reservedJson.toByteArray(Charsets.UTF_8), "bad.gmocard.json").isFailure)

            // Invalid ID `"foo bar"` must never collide with or overwrite an already-installed valid `"foo.bar"`.
            val original = """{"manifest":{"schemaVersion":1,"id":"foo.bar","name":"Original"},"spec":{"body":[{"type":"text","text":"keep"}]}}"""
            store.commitImport(store.inspectPackage(original.toByteArray(Charsets.UTF_8), "orig.gmocard.json").getOrThrow()).getOrThrow()
            val colliding = """{"manifest":{"schemaVersion":1,"id":"foo bar","name":"Intruder"},"spec":{"body":[{"type":"text","text":"new"}]}}"""
            val stagedIntruder = store.inspectPackage(colliding.toByteArray(Charsets.UTF_8), "intruder.gmocard.json").getOrThrow()
            assertFalse(stagedIntruder.manifest.id == "foo.bar")
            store.commitImport(stagedIntruder).getOrThrow()
            assertEquals("keep", store.loadCard("foo.bar")?.spec?.body?.firstOrNull()?.text)
            assertEquals("new", store.loadCard(stagedIntruder.manifest.id)?.spec?.body?.firstOrNull()?.text)
        }
    }

    @Test
    fun untrustedPreviewStripsSensitivePermissionsAndDomainsBeforeImport() {
        val riskyManifest = CustomCardManifest(
            id = "user.risky.preview",
            name = "Risky",
            runtime = CustomCardRuntime.WEBVIEW,
            entry = "index.html",
            permissions = listOf("notes.read", "notes.write", "clipboard.read", "network", "storage", "system.metrics"),
            allowedDomains = listOf("api.example.com")
        )
        val sanitized = sanitizeStagedForUntrustedPreview(StagedCustomCardPackage(riskyManifest, emptyMap(), null))
        assertEquals(listOf("storage", "system.metrics"), sanitized.manifest.permissions)
        assertTrue(sanitized.manifest.allowedDomains.isEmpty())
    }

    @Test
    fun networkSecurityAllowsFakeIpProxyWhileBlockingPrivateSsrfRanges() {
        assertFalse(CustomCardHostGatewayFakeIpProbe.isBlocked("198.18.0.5"))
        assertFalse(CustomCardHostGatewayFakeIpProbe.isBlocked("198.19.128.10"))
        assertFalse(CustomCardHostGatewayFakeIpProbe.isBlocked("8.8.8.8"))

        val stillBlocked = listOf("127.0.0.1", "10.0.0.1", "172.16.0.1", "192.168.1.1", "100.64.0.1", "169.254.169.254", "::1", "fc00::1")
        stillBlocked.forEach { ip ->
            assertTrue("Expected block for $ip", CustomCardHostGatewayFakeIpProbe.isBlocked(ip))
        }
    }

    @Test
    fun webSdkScriptAndBridgeSupportExpandedApisAndPreviewStorageIsolation() {
        val tokens = WebCardThemeTokens("#fff", "#eee", "#111", "#666", "#2196f3", "#ccc", 14, isDark = false)
        val script = CustomCardWebSecurity.buildGmoSdkInitScript(tokens)
        assertTrue(script.contains("fetchJson:function"))
        assertTrue(script.contains("clipboardHistory:function"))
        assertTrue(script.contains("stashList:function"))
        assertTrue(script.contains("installMemStorage('localStorage')"))
        assertTrue(script.contains("reportDiagnostic"))

        withLocalTempDir { dir ->
            runBlocking {
                val store = CustomCardPackageStore.forAppFilesDir(dir)
                val manifest = CustomCardManifest(
                    id = "user.full.sdk",
                    name = "FullSDK",
                    runtime = CustomCardRuntime.WEBVIEW,
                    entry = "index.html",
                    permissions = listOf("storage", "clipboard.read", "notes.read", "notes.write", "stash.read")
                )
                val cb = ExtendedRecordingCallbacks()
                val previewMem = mutableMapOf<String, String>()

                CustomCardWebBridgeHandler.dispatch(
                    "storage.set", """{"key":"k","value":"preview-only"}""", manifest, emptyMap(), store, cb, previewStorage = previewMem
                ).getOrThrow()
                assertEquals("preview-only", previewMem["k"])
                assertTrue(store.readStorage(manifest.id).isEmpty())

                val hist = CustomCardWebBridgeHandler.dispatch(
                    "clipboardHistory", """{"limit":1}""", manifest, emptyMap(), store, cb
                ).getOrThrow().jsonArray
                assertEquals(1, hist.size)

                assertEquals("initial note", CustomCardWebBridgeHandler.dispatch("notes.get", "{}", manifest, emptyMap(), store, cb).getOrThrow().jsonPrimitive.content)
                CustomCardWebBridgeHandler.dispatch("notes.set", """{"text":"updated"}""", manifest, emptyMap(), store, cb).getOrThrow()
                assertEquals("updated", cb.noteText)

                CustomCardWebBridgeHandler.dispatch("todos.add", """{"text":"Task 2"}""", manifest, emptyMap(), store, cb).getOrThrow()
                assertEquals(2, cb.todos.size)
                CustomCardWebBridgeHandler.dispatch("todos.toggle", """{"id":"t1"}""", manifest, emptyMap(), store, cb).getOrThrow()
                assertTrue(cb.todos.first().third)

                val deniedManifest = manifest.copy(permissions = emptyList())
                assertTrue(CustomCardWebBridgeHandler.dispatch("notes.get", "{}", deniedManifest, emptyMap(), store, cb).isFailure)
                assertTrue(CustomCardWebBridgeHandler.dispatch("apps.list", "{}", deniedManifest, emptyMap(), store, cb).isFailure)
                assertTrue(CustomCardWebBridgeHandler.dispatch("media.status", "{}", deniedManifest, emptyMap(), store, cb).isFailure)
            }
        }
    }

    @Test
    fun dragTrashZoneHitTestingAndStateLifecycleWorkAcrossTransitions() {
        val zone = Rect(left = 100f, top = 20f, right = 300f, bottom = 90f)
        assertTrue(isPointInTrashZone(Offset(200f, 50f), zone, 16f))
        assertTrue(isPointInTrashZone(Offset(85f, 50f), zone, 16f))
        assertFalse(isPointInTrashZone(Offset(50f, 50f), zone, 16f))
        assertFalse(isPointInTrashZone(Offset(Float.NaN, 50f), zone, 16f))

        val state = CardDragTrashState()
        state.trashBoundsInRoot = zone
        state.hitSlopPx = 18f
        state.beginDrag("测试卡片", Offset(200f, 200f))
        assertFalse(state.isHoveringTrash)

        state.moveBy(Offset(0f, -150f))
        assertTrue(state.isHoveringTrash)
        assertTrue(state.consumeDropOnTrash())
        assertFalse(state.isHoveringTrash)
        assertFalse(state.consumeDropOnTrash())

        state.beginDrag("测试卡片", Offset(150f, 50f))
        assertTrue(state.isHoveringTrash)
        state.cancelDrag()
        assertFalse(state.isHoveringTrash)
    }

    @Test
    fun aiPromptsIncludeExactSdkAndSchemaContracts() {
        assertTrue(AI_HTML_CARD_PROMPT.contains("res.json()"))
        assertTrue(AI_HTML_CARD_PROMPT.contains("GMO.metrics()"))
        assertTrue(AI_HTML_CARD_PROMPT.contains("allowedDomains"))
        assertTrue(AI_HTML_CARD_PROMPT.contains("严禁编造其他未列出 API"))
        assertTrue(AI_JSON_CARD_PROMPT.contains("propsSchema"))
        assertTrue(AI_JSON_CARD_PROMPT.contains("expandedBody"))
        assertTrue(AI_JSON_CARD_PROMPT.contains("严禁自创未列出字段或节点"))
    }

    private object CustomCardHostGatewayFakeIpProbe {
        fun isBlocked(ip: String): Boolean = CustomCardNetworkSecurity.isDisallowedAddress(InetAddress.getByName(ip))
    }
}
