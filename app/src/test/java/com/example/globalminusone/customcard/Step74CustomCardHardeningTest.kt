package com.example.globalminusone.customcard

import android.content.ContextWrapper
import com.example.globalminusone.data.customcard.BuiltInCustomCardTemplates
import com.example.globalminusone.data.customcard.BuiltInRichCardTemplates
import com.example.globalminusone.data.customcard.CustomCardInstallRecord
import com.example.globalminusone.data.customcard.CustomCardManifest
import com.example.globalminusone.data.customcard.CustomCardPackageStore
import com.example.globalminusone.data.customcard.CustomCardPermission
import com.example.globalminusone.data.customcard.CustomCardRuntime
import com.example.globalminusone.data.customcard.CustomCardStoreRegistry
import com.example.globalminusone.data.customcard.CustomCardStorageReadResult
import com.example.globalminusone.data.customcard.DeclarativeAction
import com.example.globalminusone.data.customcard.DeclarativeEvalContext
import com.example.globalminusone.data.customcard.DeclarativeHttpSource
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.system.customcard.CustomCardBridgeGuard
import com.example.globalminusone.system.customcard.CustomCardHostGateway
import com.example.globalminusone.system.customcard.CustomCardNetworkSecurity
import com.example.globalminusone.system.customcard.CustomCardWebBridgeHandler
import com.example.globalminusone.system.customcard.CustomCardWebSecurity
import com.example.globalminusone.system.customcard.DeclarativeHostCallbacks
import com.example.globalminusone.system.customcard.WebCardHostCallbacks
import com.example.globalminusone.system.customcard.validateExternalHttpUri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.nio.file.Files
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class Step74CustomCardHardeningTest {

    @After
    fun tearDown() {
        CustomCardStoreRegistry.onCardsMutatedHook = null
        CustomCardStoreRegistry.onCardStorageMutatedHook = null
        AppRuntimeLogStore.clearLogs()
    }

    private fun buildZipBytes(entries: Map<String, ByteArray>): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            entries.forEach { (name, bytes) ->
                zos.putNextEntry(ZipEntry(name))
                zos.write(bytes)
                zos.closeEntry()
            }
        }
        return baos.toByteArray()
    }

    private fun dummyWebCallbacks(): WebCardHostCallbacks = object : WebCardHostCallbacks {
        override fun readActivePackage(): String = "com.example.demo"
        override fun readThemeJson(): JsonObject = buildJsonObject {}
        override fun showToast(message: String) = Unit
        override fun copyText(text: String) = Unit
        override fun readClipboard(): String = "secret-clip"
        override fun writeStash(text: String): Boolean = true
        override fun openUri(url: String): Boolean = true
        override fun requestExpandPod() = Unit
    }

    @Test
    fun builtInTemplatesInitializeSafelyWithoutStaticClinitCycle() {
        assertTrue(BuiltInRichCardTemplates.declarative.isNotEmpty())
        assertTrue(BuiltInCustomCardTemplates.all.isNotEmpty())
        assertEquals(
            BuiltInCustomCardTemplates.declarative.size +
                BuiltInRichCardTemplates.declarative.size +
                BuiltInCustomCardTemplates.web.size,
            BuiltInCustomCardTemplates.extendedAll.size
        )
    }

    @Test
    fun packageStoreRejectsMalformedZipsPathTraversalReservedFilesAndProtectsCorruptStorage() {
        val dir = Files.createTempDirectory("gmo-step74-cc-store-").toFile()
        try {
            val store = CustomCardPackageStore.forAppFilesDir(dir)

            // Malformed zip magic / empty zip fails cleanly with IO or missing manifest error.
            val brokenZipRes = store.inspectPackage(byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x00, 0x01), "broken.zip")
            assertTrue(brokenZipRes.isFailure)
            val brokenErr = brokenZipRes.exceptionOrNull()
            assertTrue(
                "Unexpected broken zip error: $brokenErr",
                brokenErr is IOException || brokenErr?.message.orEmpty().contains("manifest.json")
            )

            // Path traversal zip-slip entries (../ and backslashes) rejected.
            val traversalZip = buildZipBytes(
                mapOf(
                    "../evil.txt" to "pwn".toByteArray(),
                    "manifest.json" to """{"id":"bad.zip","name":"Bad","runtime":"DECLARATIVE","entry":"card.json"}""".toByteArray()
                )
            )
            val travRes = store.inspectPackage(traversalZip, "trav.zip")
            assertTrue(travRes.isFailure)
            assertTrue(travRes.exceptionOrNull()?.message.orEmpty().contains("路径不安全"))

            val backslashZip = buildZipBytes(
                mapOf(
                    "sub\\..\\evil.txt" to "pwn".toByteArray(),
                    "manifest.json" to """{"id":"bad.zip2","name":"Bad","runtime":"DECLARATIVE","entry":"card.json"}""".toByteArray()
                )
            )
            val bsRes = store.inspectPackage(backslashZip, "bs.zip")
            assertTrue(bsRes.isFailure)
            assertTrue(bsRes.exceptionOrNull()?.message.orEmpty().contains("路径不安全"))

            // Reserved meta.json / storage.json inside ZIP rejected.
            val reservedStorageZip = buildZipBytes(
                mapOf(
                    "manifest.json" to """{"id":"bad.res","name":"Bad","runtime":"DECLARATIVE","entry":"card.json"}""".toByteArray(),
                    "card.json" to """{"body":[{"type":"text","text":"hi"}]}""".toByteArray(),
                    "storage.json" to """{"injected":"1"}""".toByteArray()
                )
            )
            val resErr = store.inspectPackage(reservedStorageZip, "res.zip")
            assertTrue(resErr.isFailure)
            assertTrue(resErr.exceptionOrNull()?.message.orEmpty().contains("保留文件"))

            val reservedMetaZip = buildZipBytes(
                mapOf(
                    "manifest.json" to """{"id":"bad.res.meta","name":"Bad","runtime":"DECLARATIVE","entry":"card.json"}""".toByteArray(),
                    "card.json" to """{"body":[{"type":"text","text":"hi"}]}""".toByteArray(),
                    "meta.json" to """{"enabled":true}""".toByteArray()
                )
            )
            val metaResErr = store.inspectPackage(reservedMetaZip, "res_meta.zip")
            assertTrue(metaResErr.isFailure)
            assertTrue(metaResErr.exceptionOrNull()?.message.orEmpty().contains("保留文件"))

            // Corrupt manifest.json and corrupt declarative spec on disk log diagnostics instead of crashing.
            val brokenManifestDir = File(store.rootDir, "broken.manifest").apply { mkdirs() }
            File(brokenManifestDir, CustomCardPackageStore.FILE_MANIFEST).writeText("{corrupt_manifest")
            assertTrue(store.listInstalled().none { it.manifest.id == "broken.manifest" })
            assertTrue(
                AppRuntimeLogStore.query(category = RuntimeLogCategory.CUSTOM_CARD, limit = 10)
                    .any { it.code == "CARD_MANIFEST_DECODE_FAIL" }
            )

            // Valid install + corrupt storage.json refuses blind overwrite!
            val validJson = """
                {
                  "manifest": {"id": "safe.storage.card", "name": "Safe Card", "runtime": "DECLARATIVE", "entry": "card.json", "permissions": ["storage"]},
                  "spec": {"body": [{"type": "text", "text": "ok"}]}
                }
            """.trimIndent()
            store.commitImport(store.inspectPackage(validJson.toByteArray(), "safe.json").getOrThrow()).getOrThrow()
            val storageFile = File(File(store.rootDir, "safe.storage.card"), CustomCardPackageStore.FILE_STORAGE)
            storageFile.writeText("{corrupt_storage_keep_me")
            assertTrue(store.readStorageResult("safe.storage.card") is CustomCardStorageReadResult.Corrupt)
            val blindWrite = store.mutateStorage("safe.storage.card") { it["k"] = "v" }
            assertTrue("Mutating corrupt storage must fail instead of overwriting", blindWrite.isFailure)
            assertEquals("{corrupt_storage_keep_me", storageFile.readText())

            // Corrupt declarative entry spec logs CARD_SPEC_DECODE_FAIL.
            File(File(store.rootDir, "safe.storage.card"), "card.json").writeText("{bad_spec")
            assertNull(store.loadCard("safe.storage.card"))
            assertTrue(
                AppRuntimeLogStore.query(category = RuntimeLogCategory.CUSTOM_CARD, limit = 10)
                    .any { it.code == "CARD_SPEC_DECODE_FAIL" }
            )

            // Ensure no orphaned .staging-* dirs remain.
            val leftoverStaging = store.rootDir.listFiles().orEmpty().filter { it.name.contains(".staging-") }
            assertTrue("No staging dirs should remain: $leftoverStaging", leftoverStaging.isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun networkAndWebSecurityRejectIllegalUrlsPrivateAddressesAndCrossCardPaths() {
        val manifest = CustomCardManifest(
            id = "net.card",
            name = "Net Card",
            runtime = CustomCardRuntime.WEBVIEW,
            entry = "index.html",
            permissions = listOf(CustomCardPermission.NETWORK.key),
            allowedDomains = listOf("api.example.com")
        )
        assertTrue(CustomCardNetworkSecurity.validateHttpsUrlForCard("https://api.example.com/v1/data", manifest).isSuccess)
        val httpRes = CustomCardNetworkSecurity.validateHttpsUrlForCard("http://api.example.com/v1/data", manifest)
        assertTrue(httpRes.isFailure)
        assertTrue(httpRes.exceptionOrNull()?.message.orEmpty().contains("https://"))
        val credRes = CustomCardNetworkSecurity.validateHttpsUrlForCard("https://user:pass@api.example.com/v1", manifest)
        assertTrue(credRes.isFailure)
        assertTrue(credRes.exceptionOrNull()?.message.orEmpty().contains("凭据"))
        val evilRes = CustomCardNetworkSecurity.validateHttpsUrlForCard("https://evil.example.com/v1", manifest)
        assertTrue(evilRes.isFailure)
        assertTrue(evilRes.exceptionOrNull()?.message.orEmpty().contains("白名单"))

        assertTrue(CustomCardNetworkSecurity.isDisallowedAddress(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))))
        assertTrue(CustomCardNetworkSecurity.isDisallowedAddress(InetAddress.getByAddress(byteArrayOf(10, 0, 0, 1))))
        assertTrue(CustomCardNetworkSecurity.isDisallowedAddress(InetAddress.getByAddress(byteArrayOf(169.toByte(), 254.toByte(), 169.toByte(), 254.toByte()))))
        assertTrue(CustomCardNetworkSecurity.isDisallowedAddress(InetAddress.getByAddress(byteArrayOf(100, 64, 0, 1))))
        assertFalse(CustomCardNetworkSecurity.isDisallowedAddress(InetAddress.getByAddress(byteArrayOf(93, 184.toByte(), 216.toByte(), 34))))

        assertTrue(CustomCardWebSecurity.isAllowedCardDocumentUrl("https://card.gmo.local/cards/net.card/index.html", "net.card"))
        assertFalse(CustomCardWebSecurity.isAllowedCardDocumentUrl("https://card.gmo.local/cards/other.card/index.html", "net.card"))
        assertFalse(CustomCardWebSecurity.isAllowedCardDocumentUrl("https://card.gmo.local/cards/net.card/%2e%2e/other.card/index.html", "net.card"))
        assertFalse(CustomCardWebSecurity.isAllowedCardDocumentUrl("http://card.gmo.local/cards/net.card/index.html", "net.card"))
        assertNull(CustomCardWebSecurity.extractRelativeAssetPath("https://card.gmo.local/cards/net.card/meta.json", "net.card"))
        assertNull(CustomCardWebSecurity.extractRelativeAssetPath("https://card.gmo.local/cards/net.card/storage.json", "net.card"))
        assertNull(CustomCardWebSecurity.extractRelativeAssetPath("https://card.gmo.local/cards/net.card/tmp.tmp", "net.card"))
    }

    @Test
    fun webBridgeAndHostGatewayEnforceAuthLimitsAndPropagateCancellationAndFatalError() = runBlocking {
        val noPermManifest = CustomCardManifest(
            id = "locked.card",
            name = "Locked",
            runtime = CustomCardRuntime.WEBVIEW,
            entry = "index.html",
            permissions = emptyList()
        )
        val callbacks = dummyWebCallbacks()

        // Oversized payload > 64KB rejected.
        val hugePayload = "{\"text\":\"${"a".repeat(CustomCardWebSecurity.MAX_BRIDGE_PAYLOAD_BYTES + 128)}\"}"
        val hugeRes = CustomCardWebBridgeHandler.dispatch("toast", hugePayload, noPermManifest, emptyMap(), null, callbacks, ioDispatcher = Dispatchers.Unconfined)
        assertTrue(hugeRes.isFailure)
        assertTrue(hugeRes.exceptionOrNull()?.message.orEmpty().contains("64 KB"))

        // Malformed JSON payload rejected cleanly.
        val badJson = CustomCardWebBridgeHandler.dispatch("toast", "{broken", noPermManifest, emptyMap(), null, callbacks, ioDispatcher = Dispatchers.Unconfined)
        assertTrue(badJson.isFailure)
        assertTrue(
            "Expected SerializationException/IllegalArgumentException, got ${badJson.exceptionOrNull()}",
            badJson.exceptionOrNull() is SerializationException || badJson.exceptionOrNull() is IllegalArgumentException
        )

        // Unauthorized bridge calls rejected with exact missing-permission reasons.
        val noStorage = CustomCardWebBridgeHandler.dispatch("storage.set", """{"key":"a","value":"b"}""", noPermManifest, emptyMap(), null, callbacks, ioDispatcher = Dispatchers.Unconfined)
        assertTrue(noStorage.isFailure)
        assertTrue(noStorage.exceptionOrNull()?.message.orEmpty().contains("缺少 storage 权限"))
        val noClip = CustomCardWebBridgeHandler.dispatch("readClipboard", "{}", noPermManifest, emptyMap(), null, callbacks, ioDispatcher = Dispatchers.Unconfined)
        assertTrue(noClip.isFailure)
        assertTrue(noClip.exceptionOrNull()?.message.orEmpty().contains("缺少 clipboard.read 权限"))
        val noNet = CustomCardWebBridgeHandler.dispatch("fetch", """{"url":"https://api.example.com/"}""", noPermManifest, emptyMap(), null, callbacks, ioDispatcher = Dispatchers.Unconfined)
        assertTrue(noNet.isFailure)
        assertTrue(noNet.exceptionOrNull()?.message.orEmpty().contains("缺少 network 权限"))

        // Illegal openUri scheme rejected even with OPEN_URI permission.
        val uriManifest = noPermManifest.copy(permissions = listOf(CustomCardPermission.OPEN_URI.key))
        val jsUri = CustomCardWebBridgeHandler.dispatch("openUri", """{"url":"javascript:alert(1)"}""", uriManifest, emptyMap(), null, callbacks, ioDispatcher = Dispatchers.Unconfined)
        assertTrue(jsUri.isFailure)
        assertTrue(jsUri.exceptionOrNull()?.message.orEmpty().contains("http/https"))

        // Bridge guard blocks gesture-gated calls without recent touch and enforces fetch rate limit.
        var nowMs = 1_000L
        val guard = CustomCardBridgeGuard(clockMs = { nowMs }, maxConcurrentFetches = 1, minFetchIntervalMs = 200L)
        assertTrue(guard.checkAndConsume("readClipboard").isFailure)
        guard.recordUserInteraction()
        assertTrue(guard.checkAndConsume("readClipboard").isSuccess)
        nowMs += 4_000L
        assertTrue("Expired gesture window must block again", guard.checkAndConsume("readClipboard").isFailure)

        assertTrue(guard.checkAndConsume("fetch").isSuccess)
        assertTrue("Too-fast second fetch must be rate limited", guard.checkAndConsume("fetch").isFailure)
        nowMs += 250L
        assertTrue(guard.checkAndConsume("fetch").isSuccess)

        // Host gateway propagates fatal Error (never swallowed) and CancellationException.
        val dir = Files.createTempDirectory("gmo-step74-gw-").toFile()
        try {
            val store = CustomCardPackageStore.forAppFilesDir(dir)
            val notesManifest = CustomCardManifest(
                id = "gw.card", name = "GW", runtime = CustomCardRuntime.DECLARATIVE,
                entry = "card.json", permissions = listOf(CustomCardPermission.NOTES_WRITE.key)
            )
            val fatalCallbacks = object : DeclarativeHostCallbacks {
                override fun writeNoteText(text: String): Boolean {
                    throw AssertionError("fatal gateway error")
                }
            }
            try {
                CustomCardHostGateway.executeAction(
                    context = ContextWrapper(null),
                    store = store,
                    manifest = notesManifest,
                    action = DeclarativeAction(type = "notes_set", value = "hi"),
                    evalCtx = DeclarativeEvalContext(),
                    hostCallbacks = fatalCallbacks
                )
                fail("Fatal Error must propagate from CustomCardHostGateway.executeAction")
            } catch (expected: AssertionError) {
                assertEquals("fatal gateway error", expected.message)
            }

            try {
                CustomCardHostGateway.executeActionChain(
                    context = ContextWrapper(null),
                    store = store,
                    manifest = notesManifest,
                    actions = listOf(DeclarativeAction(type = "refresh")),
                    evalCtx = DeclarativeEvalContext(),
                    ioDispatcher = Dispatchers.Unconfined,
                    manifestGuard = { throw CancellationException("chain cancelled") }
                )
                fail("CancellationException must propagate from executeActionChain")
            } catch (_: CancellationException) {
                // expected
            }

            // fetchHttpsJson with NETWORK permission rejects non-whitelisted URL cleanly before network.
            val netManifest = CustomCardManifest(
                id = "gw.net.card",
                name = "GW Net",
                runtime = CustomCardRuntime.DECLARATIVE,
                entry = "card.json",
                permissions = listOf(CustomCardPermission.NETWORK.key),
                allowedDomains = listOf("allowed.example.com")
            )
            val blockedFetch = CustomCardHostGateway.fetchHttpsJson(
                source = DeclarativeHttpSource(url = "https://unlisted.example.com/a.json"),
                manifest = netManifest,
                resolvedUrl = "https://unlisted.example.com/a.json",
                ioDispatcher = Dispatchers.Unconfined
            )
            assertTrue(blockedFetch.isFailure)
            assertTrue(
                "Expected domain whitelist rejection, got: ${blockedFetch.exceptionOrNull()?.message}",
                blockedFetch.exceptionOrNull()?.message.orEmpty().contains("不在卡片白名单内")
            )
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun corruptMetaFailsClosedAndRegistryHooksRunOutsideStoreLock() {
        val dir = Files.createTempDirectory("gmo-step74-meta-lock-").toFile()
        val helperExec = Executors.newSingleThreadExecutor()
        try {
            val store = CustomCardPackageStore.forAppFilesDir(dir)
            val cardJson = """
                {
                  "manifest": {
                    "id": "meta.guard.card",
                    "name": "Meta Guard",
                    "runtime": "DECLARATIVE",
                    "entry": "card.json",
                    "permissions": ["storage", "network"],
                    "allowedDomains": ["api.example.com"]
                  },
                  "spec": {"body": [{"type": "text", "text": "ok"}]}
                }
            """.trimIndent()
            store.commitImport(store.inspectPackage(cardJson.toByteArray(), "mg.json").getOrThrow()).getOrThrow()

            // Corrupt meta.json -> fail closed (disabled + all permissions revoked + corrupt file preserved).
            val metaFile = File(File(store.rootDir, "meta.guard.card"), CustomCardPackageStore.FILE_META)
            metaFile.writeText("{corrupt_meta_json")
            val loaded = store.loadCard("meta.guard.card")
            assertNotNull(loaded)
            assertFalse("Corrupt meta.json must fail closed to disabled", loaded!!.record.meta.enabled)
            assertTrue(loaded.record.effectivePermissions().isEmpty())
            assertEquals("{corrupt_meta_json", metaFile.readText())
            assertTrue(
                AppRuntimeLogStore.query(category = RuntimeLogCategory.CUSTOM_CARD, limit = 10)
                    .any { it.code == "CARD_META_DECODE_FAIL" }
            )

            // Verify hooks execute outside storeLock: a hook synchronously blocking on another thread
            // calling store.listInstalled() would deadlock if storeLock were held during hook invocation.
            val hookCalls = AtomicInteger(0)
            CustomCardStoreRegistry.onCardsMutatedHook = {
                val installedOnOtherThread: List<CustomCardInstallRecord> =
                    helperExec.submit<List<CustomCardInstallRecord>> { store.listInstalled() }.get(2, TimeUnit.SECONDS)
                assertNotNull(installedOnOtherThread)
                hookCalls.incrementAndGet()
            }
            CustomCardStoreRegistry.onCardStorageMutatedHook = {
                val storageOnOtherThread =
                    helperExec.submit<CustomCardStorageReadResult> { store.readStorageResult("meta.guard.card") }
                        .get(2, TimeUnit.SECONDS)
                assertTrue(storageOnOtherThread is CustomCardStorageReadResult.Available)
                hookCalls.incrementAndGet()
            }

            assertTrue(store.setEnabled("meta.guard.card", true))
            assertTrue(store.mutateStorage("meta.guard.card") { it["k"] = "v" }.isSuccess)
            assertTrue(store.deleteCard("meta.guard.card"))
            assertEquals(3, hookCalls.get())
        } finally {
            CustomCardStoreRegistry.onCardsMutatedHook = null
            CustomCardStoreRegistry.onCardStorageMutatedHook = null
            helperExec.shutdownNow()
            dir.deleteRecursively()
        }
    }

    @Test
    fun webBridgeCoversAuthorizedPathsCorruptStorageNullStoreUriAndGatewayPersistence() = runBlocking {
        val dir = Files.createTempDirectory("gmo-step74-bridge-full-").toFile()
        try {
            val store = CustomCardPackageStore.forAppFilesDir(dir)
            val cardId = "bridge.full.card"
            val html = """
                <script type="application/gmo-manifest+json">
                {
                  "id": "$cardId",
                  "name": "Bridge Full",
                  "permissions": ["storage", "clipboard.read", "clipboard.write", "stash.write", "notes.read", "notes.write", "open.uri", "apps.launch"]
                }
                </script><body>ok</body>
            """.trimIndent()
            val staged = store.inspectPackage(html.toByteArray(), "full.html").getOrThrow()
            store.commitImport(staged).getOrThrow()
            val manifest = staged.manifest

            val navCount = AtomicInteger(0)
            var noteText = "initial-note"
            var stashedText = ""
            var copiedText = ""
            val cb = object : WebCardHostCallbacks {
                override fun readActivePackage(): String = "com.example.demo"
                override fun readThemeJson(): JsonObject = buildJsonObject { put("isDark", true) }
                override fun showToast(message: String) = Unit
                override fun copyText(text: String) { copiedText = text }
                override fun readClipboard(): String = "clip-ok"
                override fun writeStash(text: String): Boolean { stashedText = text; return true }
                override fun openUri(url: String): Boolean = true
                override fun requestExpandPod() = Unit
                override fun onExternalNavigationLaunched() { navCount.incrementAndGet() }
                override fun readNoteText(): String = noteText
                override fun writeNoteText(text: String): Boolean { noteText = text; return true }
                override fun readTodos(): JsonArray = JsonArray(emptyList())
                override fun addTodo(content: String): Boolean = content == "buy milk"
            }

            // Authorized happy paths
            val caps = CustomCardWebBridgeHandler.dispatch("capabilities", "{}", manifest, emptyMap(), store, cb, ioDispatcher = Dispatchers.Unconfined).getOrThrow()
            assertTrue(caps.jsonObject["permissions"]!!.jsonArray.any { it.jsonPrimitive.content == "storage" })
            assertEquals("val1", CustomCardWebBridgeHandler.dispatch("getProps", "{}", manifest, mapOf("p" to "val1"), store, cb, ioDispatcher = Dispatchers.Unconfined).getOrThrow().jsonObject["p"]!!.jsonPrimitive.content)
            assertEquals("true", CustomCardWebBridgeHandler.dispatch("storage.set", """{"key":"k","value":"v1"}""", manifest, emptyMap(), store, cb, ioDispatcher = Dispatchers.Unconfined).getOrThrow().jsonPrimitive.content)
            assertEquals("v1", CustomCardWebBridgeHandler.dispatch("storage.get", """{"key":"k"}""", manifest, emptyMap(), store, cb, ioDispatcher = Dispatchers.Unconfined).getOrThrow().jsonPrimitive.content)
            assertEquals("true", CustomCardWebBridgeHandler.dispatch("storage.remove", """{"key":"k"}""", manifest, emptyMap(), store, cb, ioDispatcher = Dispatchers.Unconfined).getOrThrow().jsonPrimitive.content)
            assertEquals(JsonNull, CustomCardWebBridgeHandler.dispatch("storage.get", """{"key":"k"}""", manifest, emptyMap(), store, cb, ioDispatcher = Dispatchers.Unconfined).getOrThrow())
            assertEquals("clip-ok", CustomCardWebBridgeHandler.dispatch("readClipboard", "{}", manifest, emptyMap(), store, cb, ioDispatcher = Dispatchers.Unconfined).getOrThrow().jsonPrimitive.content)
            assertTrue(CustomCardWebBridgeHandler.dispatch("copy", """{"text":"copied-1"}""", manifest, emptyMap(), store, cb, ioDispatcher = Dispatchers.Unconfined).isSuccess)
            assertEquals("copied-1", copiedText)
            assertTrue(CustomCardWebBridgeHandler.dispatch("stash", """{"text":"stash-1"}""", manifest, emptyMap(), store, cb, ioDispatcher = Dispatchers.Unconfined).isSuccess)
            assertEquals("stash-1", stashedText)
            assertEquals("initial-note", CustomCardWebBridgeHandler.dispatch("notes.get", "{}", manifest, emptyMap(), store, cb, ioDispatcher = Dispatchers.Unconfined).getOrThrow().jsonPrimitive.content)
            assertEquals("true", CustomCardWebBridgeHandler.dispatch("notes.set", """{"text":"updated-note"}""", manifest, emptyMap(), store, cb, ioDispatcher = Dispatchers.Unconfined).getOrThrow().jsonPrimitive.content)
            assertEquals("updated-note", noteText)
            assertEquals("true", CustomCardWebBridgeHandler.dispatch("todos.add", """{"text":"buy milk"}""", manifest, emptyMap(), store, cb, ioDispatcher = Dispatchers.Unconfined).getOrThrow().jsonPrimitive.content)

            // openUri success fires onExternalNavigationLaunched once; missing host & userInfo are rejected.
            assertTrue(CustomCardWebBridgeHandler.dispatch("openUri", """{"url":"https://example.com/ok"}""", manifest, emptyMap(), store, cb, ioDispatcher = Dispatchers.Unconfined).isSuccess)
            assertEquals(1, navCount.get())

            val noHostUri = CustomCardWebBridgeHandler.dispatch("openUri", """{"url":"https:///no-host"}""", manifest, emptyMap(), store, cb, ioDispatcher = Dispatchers.Unconfined)
            assertTrue(noHostUri.isFailure)
            assertTrue(noHostUri.exceptionOrNull()?.message.orEmpty().contains("域名"))
            val phishUri = CustomCardWebBridgeHandler.dispatch("openUri", """{"url":"https://trusted.com@evil.com/login"}""", manifest, emptyMap(), store, cb, ioDispatcher = Dispatchers.Unconfined)
            assertTrue(phishUri.isFailure)
            assertTrue(phishUri.exceptionOrNull()?.message.orEmpty().contains("凭据"))
            assertEquals("Rejected openUri must not notify external navigation", 1, navCount.get())

            // Shared validateExternalHttpUri rejects invalid URIs directly too.
            try {
                validateExternalHttpUri("https://user@evil.com/x")
                fail("userInfo URI must fail")
            } catch (expected: IllegalArgumentException) {
                assertTrue(expected.message.orEmpty().contains("凭据"))
            }

            // apps.launch rejects blank packageName cleanly.
            val emptyPkg = CustomCardWebBridgeHandler.dispatch("apps.launch", """{"packageName":"   "}""", manifest, emptyMap(), store, cb, ioDispatcher = Dispatchers.Unconfined)
            assertTrue(emptyPkg.isFailure)
            assertTrue(emptyPkg.exceptionOrNull()?.message.orEmpty().contains("packageName"))

            // Both store and previewStorage null -> storage ops fail instead of silently returning true.
            val nullSet = CustomCardWebBridgeHandler.dispatch("storage.set", """{"key":"a","value":"b"}""", manifest, emptyMap(), null, cb, ioDispatcher = Dispatchers.Unconfined, previewStorage = null)
            assertTrue(nullSet.isFailure)
            assertTrue(nullSet.exceptionOrNull()?.message.orEmpty().contains("不可用"))
            val nullGet = CustomCardWebBridgeHandler.dispatch("storage.get", """{"key":"a"}""", manifest, emptyMap(), null, cb, ioDispatcher = Dispatchers.Unconfined, previewStorage = null)
            assertTrue(nullGet.isFailure)
            assertTrue(nullGet.exceptionOrNull()?.message.orEmpty().contains("不可用"))

            // Corrupt storage.json surfaces explicit error on storage.get instead of silent empty map.
            File(File(store.rootDir, cardId), CustomCardPackageStore.FILE_STORAGE).writeText("{corrupt_bridge_storage")
            val corruptGet = CustomCardWebBridgeHandler.dispatch("storage.get", "{}", manifest, emptyMap(), store, cb, ioDispatcher = Dispatchers.Unconfined)
            assertTrue(corruptGet.isFailure)
            assertTrue(corruptGet.exceptionOrNull()?.message.orEmpty().contains("损坏"))

            // Reset storage and test CustomCardHostGateway.persistHttpResponseStorageIfAllowed guards.
            File(File(store.rootDir, cardId), CustomCardPackageStore.FILE_STORAGE).delete()
            val perms = setOf(CustomCardPermission.STORAGE)
            try {
                CustomCardHostGateway.persistHttpResponseStorageIfAllowed(
                    store = store,
                    cardId = cardId,
                    perms = perms,
                    action = DeclarativeAction(type = "http_request", responseMap = mapOf("title" to "data.title")),
                    body = "{not-valid-json",
                    ioDispatcher = Dispatchers.Unconfined
                )
                fail("Invalid JSON with responseMap must fail instead of succeeding silently")
            } catch (expected: IllegalStateException) {
                assertTrue(expected.message.orEmpty().contains("非 JSON"))
            }
            try {
                CustomCardHostGateway.persistHttpResponseStorageIfAllowed(
                    store = store,
                    cardId = cardId,
                    perms = perms,
                    action = DeclarativeAction(type = "http_request", saveToKey = "raw"),
                    body = "<!DOCTYPE html><html><body>Login Portal</body></html>",
                    ioDispatcher = Dispatchers.Unconfined,
                    contentType = "text/html"
                )
                fail("HTML response must not be persisted via saveToKey")
            } catch (expected: IllegalArgumentException) {
                assertTrue(expected.message.orEmpty().contains("HTML"))
            }
            assertTrue(store.readStorage(cardId).isEmpty())

            val persisted = CustomCardHostGateway.persistHttpResponseStorageIfAllowed(
                store = store,
                cardId = cardId,
                perms = perms,
                action = DeclarativeAction(type = "http_request", saveToKey = "raw", responseMap = mapOf("title" to "data.title")),
                body = """{"title":"Sunny"}""",
                ioDispatcher = Dispatchers.Unconfined,
                contentType = "application/json"
            )
            assertEquals("Sunny", persisted?.get("title"))
            assertEquals("""{"title":"Sunny"}""", persisted?.get("raw"))
        } finally {
            dir.deleteRecursively()
        }
    }
}
