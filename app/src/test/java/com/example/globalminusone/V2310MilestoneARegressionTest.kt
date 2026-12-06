package com.example.globalminusone

import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.ServiceConnection
import android.content.SharedPreferences
import android.os.IBinder
import android.os.IInterface
import android.os.Parcel
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.ai.AiProviderProfile
import com.example.globalminusone.data.ai.ResolvedAiTarget
import com.example.globalminusone.data.backup.BackupManifest
import com.example.globalminusone.data.backup.BackupRecoveryCleanup
import com.example.globalminusone.data.backup.NativeBackupCodec
import com.example.globalminusone.data.backup.NativeBackupPayload
import com.example.globalminusone.data.backup.WebDavSyncClient
import com.example.globalminusone.data.backup.WebDavSyncConfig
import com.example.globalminusone.data.backup.WebDavUploadOutcome
import com.example.globalminusone.data.backup.hasLengthConflict
import com.example.globalminusone.data.backup.parseUncompressedPositiveLength
import com.example.globalminusone.screenassistant.CatalogHttp
import com.example.globalminusone.screenassistant.CatalogHttpResponse
import com.example.globalminusone.screenassistant.ExtractedSubImageCandidate
import com.example.globalminusone.screenassistant.NativeOcrCatalog
import com.example.globalminusone.screenassistant.NativeOcrPublishedCatalog
import com.example.globalminusone.screenassistant.OcrModelStore
import com.example.globalminusone.service.overlay.extractNotificationVerificationCodeFromFields
import com.example.globalminusone.service.screenassistant.ScreenAssistantSubImageCropPolicy
import com.example.globalminusone.system.ai.CapturedScreenAttachment
import com.example.globalminusone.system.launch.QuickActionIntentGuard
import com.example.globalminusone.system.privilege.ShizukuUserServiceClient
import com.example.globalminusone.ui.panel.agent.SessionDraftState
import com.example.globalminusone.ui.panel.agent.shouldPromptCrossProviderSwitch
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.async
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.FileDescriptor
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URL
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class V2310MilestoneARegressionTest {

    private class FakeBinder(var alive: Boolean = true) : IBinder {
        override fun getInterfaceDescriptor(): String = "fake.descriptor"
        override fun pingBinder(): Boolean = alive
        override fun isBinderAlive(): Boolean = alive
        override fun queryLocalInterface(descriptor: String): IInterface? = null
        override fun dump(fd: FileDescriptor, args: Array<out String>?) = Unit
        override fun dumpAsync(fd: FileDescriptor, args: Array<out String>?) = Unit
        override fun transact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean = true
        override fun linkToDeath(recipient: IBinder.DeathRecipient, flags: Int) = Unit
        override fun unlinkToDeath(recipient: IBinder.DeathRecipient, flags: Int): Boolean = true
    }

    private class MemPrefs : SharedPreferences {
        private val map = ConcurrentHashMap<String, Any>()
        override fun getAll(): MutableMap<String, *> = HashMap(map)
        override fun getString(key: String?, defValue: String?): String? = map[key] as? String ?: defValue
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            (map[key] as? Set<String>)?.toMutableSet() ?: defValues
        override fun getInt(key: String?, defValue: Int): Int = map[key] as? Int ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = map[key] as? Long ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = map[key] as? Float ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = map[key] as? Boolean ?: defValue
        override fun contains(key: String?): Boolean = key != null && map.containsKey(key)
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val updates = LinkedHashMap<String, Any?>()
            private var clearAll = false
            override fun putString(key: String?, value: String?) = put(key, value)
            override fun putStringSet(key: String?, values: MutableSet<String>?) = put(key, values?.toSet())
            override fun putInt(key: String?, value: Int) = put(key, value)
            override fun putLong(key: String?, value: Long) = put(key, value)
            override fun putFloat(key: String?, value: Float) = put(key, value)
            override fun putBoolean(key: String?, value: Boolean) = put(key, value)
            override fun remove(key: String?) = put(key, null)
            override fun clear(): SharedPreferences.Editor = apply { clearAll = true }
            override fun commit(): Boolean { apply(); return true }
            override fun apply() {
                if (clearAll) map.clear()
                updates.forEach { (k, v) -> if (v == null) map.remove(k) else map[k] = v }
            }
            private fun put(key: String?, value: Any?): SharedPreferences.Editor = apply { updates[requireNotNull(key)] = value }
        }
    }

    private class FakeAppContext(private val pkg: String = "com.example.globalminusone") : ContextWrapper(null) {
        private val prefsMap = ConcurrentHashMap<String, MemPrefs>()
        override fun getApplicationContext(): Context = this
        override fun getPackageName(): String = pkg
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
            prefsMap.computeIfAbsent(name) { MemPrefs() }
    }

    @Test
    fun `A1-1 R5-20 extracts split-field OTP codes while still blocking order number and digit fusion`() {
        assertEquals(
            "482910",
            extractNotificationVerificationCodeFromFields(listOf("【XX银行】登录验证码", "482910，5分钟内有效，请勿泄露"))
        )
        assertEquals(
            "739201",
            extractNotificationVerificationCodeFromFields(listOf("Verification Code", "739201"))
        )
        assertNull(extractNotificationVerificationCodeFromFields(listOf("验证码", "281828 是订单编号")))
        assertNull(extractNotificationVerificationCodeFromFields(listOf("验证码 12", "345")))
    }

    @Test
    fun `A1-2 R6-05 draft state preserves capture across cold-start session switch and onNewChat`() {
        var active = "temp-uuid"
        val draft = SessionDraftState { active }
        val snap = CapturedScreenAttachment(1L, 2L, "截屏", "ocr", "abc", 100, 100)

        // Switching to persisted ID BEFORE writing incoming capture/prefill preserves both on the real session.
        active = "persisted-id"
        draft.switchTo(active)
        draft.attachment = snap
        draft.text = "帮我总结截图"
        assertEquals("persisted-id", draft.lastSessionId)
        assertEquals("帮我总结截图", draft.text)
        assertNotNull(draft.attachment)

        // Starting a new chat switches first then clears only the new session, keeping old session draft intact.
        active = "new-chat-id"
        draft.switchTo(active)
        draft.clearCurrent()
        assertEquals("", draft.text)
        assertNull(draft.attachment)

        active = "persisted-id"
        draft.switchTo(active)
        assertEquals("帮我总结截图", draft.text)
        assertEquals(1L, draft.attachment?.id)
    }

    @Test
    fun `A1-3 R4-16 weak ETag post-PUT verification sends identity encoding and tolerates zero or compressed HEAD length`() =
        runBlocking {
            val headAcceptEncoding = AtomicReference<String?>(null)
            val rangeGetAcceptEncoding = AtomicReference<String?>(null)
            val headLengthMode = AtomicReference("zero")
            val handle = startLoopbackHttpServer(useLoopbackInetAddress = true) { server ->
                server.createContext("/") { ex ->
                    ex.requestBody.use { it.readBytes() }
                    when (ex.requestMethod) {
                        "PUT" -> {
                            ex.responseHeaders.add("ETag", "W/\"weak-1\"")
                            ex.sendResponseHeaders(201, -1)
                        }
                        "HEAD" -> {
                            headAcceptEncoding.set(ex.requestHeaders.getFirst("Accept-Encoding"))
                            ex.responseHeaders.add("ETag", "W/\"weak-1\"")
                            when (headLengthMode.get()) {
                                "zero" -> ex.sendResponseHeaders(200, -1)
                                "gzip" -> {
                                    ex.responseHeaders.add("Content-Encoding", "gzip")
                                    ex.sendResponseHeaders(200, -1)
                                }
                                else -> ex.sendResponseHeaders(405, -1)
                            }
                        }
                        "GET" -> {
                            rangeGetAcceptEncoding.set(ex.requestHeaders.getFirst("Accept-Encoding"))
                            ex.responseHeaders.add("ETag", "W/\"weak-1\"")
                            ex.responseHeaders.add("Content-Range", "bytes 0-0/12")
                            ex.sendResponseHeaders(206, 1)
                            ex.responseBody.use { it.write('x'.code) }
                        }
                        else -> ex.sendResponseHeaders(405, -1)
                    }
                    ex.close()
                }
            }
            val server = handle.server
            try {
                assertNull(parseUncompressedPositiveLength(null, 0L))
                assertNull(parseUncompressedPositiveLength("gzip", 12L))
                assertEquals(12L, parseUncompressedPositiveLength("identity", 12L))
                assertEquals(12L, parseUncompressedPositiveLength(null, 12L))
                assertFalse(hasLengthConflict(100L, null))
                assertFalse(hasLengthConflict(100L, 0L))
                assertTrue(hasLengthConflict(100L, 12L))
                assertFalse(hasLengthConflict(100L, 100L))

                val ctx = FakeAppContext()
                val repo = MinusOneRepository(ctx.getSharedPreferences("repo", Context.MODE_PRIVATE))
                val cfg = WebDavSyncConfig(
                    serverUrl = "http://127.0.0.1:${server.address.port}/dav",
                    remotePath = "snap.enc",
                    encryptionPassphrase = "strong-passphrase"
                )
                val probeUrl = URL("http://127.0.0.1:${server.address.port}/dav/snap.enc")
                val snap = NativeBackupPayload(state = GlobalMinusOneState()) to byteArrayOf(1, 2, 3, 4, 5)

                headLengthMode.set("zero")
                val zeroRes = WebDavSyncClient.uploadEncryptedSnapshot(ctx, repo, cfg, forceOverwrite = true, preCapturedSnapshot = snap)
                assertTrue("zeroRes=$zeroRes", zeroRes.getOrNull() is WebDavUploadOutcome.Success)
                assertEquals("identity", headAcceptEncoding.get())

                headLengthMode.set("gzip")
                assertNull(WebDavSyncClient.probeRemoteValidator(probeUrl, cfg).contentLength)
                val gzipRes = WebDavSyncClient.uploadEncryptedSnapshot(ctx, repo, cfg, forceOverwrite = true, preCapturedSnapshot = snap)
                assertTrue("gzipRes=$gzipRes", gzipRes.getOrNull() is WebDavUploadOutcome.Success)

                headLengthMode.set("mismatch")
                assertEquals(12L, WebDavSyncClient.probeRemoteValidator(probeUrl, cfg).contentLength)
                val mismatchRes = WebDavSyncClient.uploadEncryptedSnapshot(ctx, repo, cfg, forceOverwrite = true, preCapturedSnapshot = snap)
                assertTrue("mismatchRes=$mismatchRes", mismatchRes.getOrNull() is WebDavUploadOutcome.Conflict)
                assertEquals("identity", rangeGetAcceptEncoding.get())
            } finally {
                handle.stop()
            }
        }

    @Test
    fun `A1-4 R5-12 cross-provider prompt triggers only when provider changes on non-empty session`() {
        val p1 = AiProviderProfile(id = "p1", name = "A", baseUrl = "https://a.example.com/v1")
        val p2 = AiProviderProfile(id = "p2", name = "B", baseUrl = "https://b.example.com/v1")
        assertFalse(shouldPromptCrossProviderSwitch(ResolvedAiTarget(p1, "m1"), ResolvedAiTarget(p1, "m2"), hasMessages = true))
        assertFalse(shouldPromptCrossProviderSwitch(ResolvedAiTarget(p1, "m1"), ResolvedAiTarget(p2, "m1"), hasMessages = false))
        assertTrue(shouldPromptCrossProviderSwitch(ResolvedAiTarget(p1, "m1"), ResolvedAiTarget(p2, "m1"), hasMessages = true))
    }

    @Test
    fun `A1-5 R5-07 recovery zip check verifies manifest and header entries without decoding binary assets`() {
        val dir = Files.createTempDirectory("gmo_a15_zip_").toFile()
        try {
            val cfgBytes = "{\"state\":{}}".toByteArray(Charsets.UTF_8)
            val assetBytes = byteArrayOf(9, 8, 7, 6)
            val assetPath = "assets/${NativeBackupCodec.sha256(assetBytes)}.bin"
            val manifestJson = NativeBackupCodec.json.encodeToString(
                BackupManifest.serializer(),
                BackupManifest(
                    hashes = mapOf(
                        "configuration.json" to NativeBackupCodec.sha256(cfgBytes),
                        assetPath to NativeBackupCodec.sha256(assetBytes)
                    )
                )
            ).toByteArray(Charsets.UTF_8)

            val goodZip = File(dir, "before-good.zip")
            ZipOutputStream(goodZip.outputStream()).use { zos ->
                zos.putNextEntry(ZipEntry("manifest.json")); zos.write(manifestJson); zos.closeEntry()
                zos.putNextEntry(ZipEntry("configuration.json")); zos.write(cfgBytes); zos.closeEntry()
                zos.putNextEntry(ZipEntry(assetPath)); zos.write(assetBytes); zos.closeEntry()
            }
            assertTrue(BackupRecoveryCleanup.isReadableRecoveryZip(goodZip))

            // Missing declared asset entry must be rejected.
            val missingAssetZip = File(dir, "before-missing.zip")
            ZipOutputStream(missingAssetZip.outputStream()).use { zos ->
                zos.putNextEntry(ZipEntry("manifest.json")); zos.write(manifestJson); zos.closeEntry()
                zos.putNextEntry(ZipEntry("configuration.json")); zos.write(cfgBytes); zos.closeEntry()
            }
            assertFalse(BackupRecoveryCleanup.isReadableRecoveryZip(missingAssetZip))

            // Tampered configuration hash must be rejected.
            val badCfgZip = File(dir, "before-badcfg.zip")
            ZipOutputStream(badCfgZip.outputStream()).use { zos ->
                zos.putNextEntry(ZipEntry("manifest.json")); zos.write(manifestJson); zos.closeEntry()
                zos.putNextEntry(ZipEntry("configuration.json")); zos.write("{\"state\":{\"pages\":[]}}".toByteArray()); zos.closeEntry()
                zos.putNextEntry(ZipEntry(assetPath)); zos.write(assetBytes); zos.closeEntry()
            }
            assertFalse(BackupRecoveryCleanup.isReadableRecoveryZip(badCfgZip))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `A1-6 R4-10 intent guard allows third-party intent URIs and rejects dangerous schemes or own FileProvider`() {
        val pkg = "com.example.globalminusone"
        QuickActionIntentGuard.validateUriAndAuthority(
            pkg,
            "intent:#Intent;package=com.tencent.mm;action=android.intent.action.VIEW;end",
            null,
            null
        )
        assertThrows(IllegalArgumentException::class.java) {
            QuickActionIntentGuard.validateUriAndAuthority(pkg, "intent:#Intent;scheme=javascript;end", "javascript", null)
        }
        assertThrows(IllegalArgumentException::class.java) {
            QuickActionIntentGuard.validateUriAndAuthority(pkg, "intent:#Intent;scheme=content;end", "content", "$pkg.fileprovider")
        }
    }

    @Test
    fun `A2-1 R5-02 onServiceDisconnected clears binder without calling unbindAction to kill Shizuku service`() =
        runBlocking {
            val unbinds = AtomicInteger(0)
            val capturedConns = CopyOnWriteArrayList<ServiceConnection>()
            val firstBind = CompletableDeferred<Unit>()
            val client = ShizukuUserServiceClient(
                serviceClassName = "FakeService",
                tag = "test",
                processSuffix = "priv",
                version = 11,
                connectTimeoutMs = 5_000L,
                bindAction = { _, conn -> capturedConns += conn; firstBind.complete(Unit) },
                unbindAction = { _, _ -> unbinds.incrementAndGet() },
                mainDispatcherProvider = { Dispatchers.Unconfined }
            )
            val ctx = FakeAppContext()
            val pending = async { client.connect(ctx) }
            firstBind.await()
            val conn = capturedConns.single()
            conn.onServiceConnected(ComponentName(ctx.packageName, "FakeService"), FakeBinder(alive = true))
            assertNotNull(pending.await())
            assertNotNull(client.peekLiveBinder())

            // Transient disconnect must detach state without invoking remote remove=true unbind.
            conn.onServiceDisconnected(ComponentName(ctx.packageName, "FakeService"))
            assertNull(client.peekLiveBinder())
            assertEquals(0, unbinds.get())

            // Explicit close() on live connection still performs full unbind.
            val reconnect = async { client.connect(ctx) }
            delay(20L)
            capturedConns[1].onServiceConnected(ComponentName(ctx.packageName, "FakeService"), FakeBinder(alive = true))
            assertNotNull(reconnect.await())
            client.close()
            assertEquals(1, unbinds.get())
        }

    @Test
    fun `A2-2 R5-01 GlobalAccessibilityService no longer rewrites capabilities dynamically around capture`() {
        val src = listOf(
            File("src/main/java/com/example/globalminusone/service/GlobalAccessibilityService.kt"),
            File("app/src/main/java/com/example/globalminusone/service/GlobalAccessibilityService.kt")
        ).first { it.isFile }.readText()
        assertFalse(src.contains("inspectionDepth"))
        val captureSection = src.substringAfter("fun captureAccessibilitySnapshot")
        assertFalse(captureSection.contains("applyServiceCapabilities"))
    }

    @Test
    fun `A2-3 R4-36 NativeOcrPublishedCatalog rejects Atom spoofing on mirror and requires GitHub API SHA-256 verification`() =
        runBlocking {
            val dir = Files.createTempDirectory("gmo_a23_catalog_").toFile()
            try {
                val validCatalog = """
                    {
                      "schemaVersion": 1,
                      "revision": 7,
                      "minAppVersionCode": 100,
                      "abi": "arm64-v8a",
                      "version": "1.0.7",
                      "ortVersion": "1.22.0",
                      "archive": {
                        "name": "gmo-native-ocr-arm64-v7.zip",
                        "url": "https://github.com/misaka02/GlobalMinusOne/releases/download/ocr-native-arm64-v7/gmo-native-ocr-arm64-v7.zip",
                        "bytes": 1234,
                        "sha256": "${"a".repeat(64)}"
                      },
                      "files": [
                        {"name": "gmo-ocr-native", "executable": true, "bytes": 1000, "sha256": "${"b".repeat(64)}"},
                        {"name": "libonnxruntime.so", "executable": false, "bytes": 234, "sha256": "${"c".repeat(64)}"}
                      ]
                    }
                """.trimIndent().toByteArray(Charsets.UTF_8)
                val validSha = OcrModelStore.sha256Hex(validCatalog)
                val tamperedCatalog = validCatalog.decodeToString().replace("\"1.0.7\"", "\"9.9.9\"").toByteArray(Charsets.UTF_8)

                val apiJson = """
                    [{
                      "tag_name": "ocr-native-arm64-v7",
                      "draft": false,
                      "prerelease": false,
                      "assets": [{
                        "name": "native-ocr-catalog-v1.json",
                        "state": "uploaded",
                        "size": ${validCatalog.size},
                        "digest": "sha256:$validSha",
                        "browser_download_url": "https://github.com/misaka02/GlobalMinusOne/releases/download/ocr-native-arm64-v7/native-ocr-catalog-v1.json"
                      }]
                    }]
                """.trimIndent().toByteArray(Charsets.UTF_8)

                val seenUrls = CopyOnWriteArrayList<String>()
                val serveTamperedFromMirror = AtomicReference(true)
                val http = CatalogHttp { url, _, _ ->
                    seenUrls += url
                    when {
                        url.endsWith(".atom") -> error("Atom feed must never be queried")
                        url.startsWith("https://api.github.com/") -> CatalogHttpResponse(200, apiJson)
                        url.startsWith("https://mirror.example.com/") ->
                            CatalogHttpResponse(200, if (serveTamperedFromMirror.get()) tamperedCatalog else validCatalog)
                        else -> CatalogHttpResponse(200, validCatalog)
                    }
                }
                val catalog = NativeOcrPublishedCatalog(
                    directory = dir,
                    appVersionCode = 171L,
                    http = http,
                    mirrorPrefixProvider = { "https://mirror.example.com" }
                )

                // Mirror returning tampered catalog fails SHA check against GitHub API metadata!
                assertThrows(IllegalStateException::class.java) {
                    runBlocking { catalog.refresh() }
                }
                assertTrue(seenUrls.none { it.endsWith(".atom") })

                // When mirror returns matching catalog, SHA verification passes and caches revision 7.
                serveTamperedFromMirror.set(false)
                val parsed: NativeOcrCatalog? = catalog.refresh()
                assertNotNull(parsed)
                assertEquals(7L, parsed?.revision)
            } finally {
                dir.deleteRecursively()
            }
        }

    @Test
    fun `A2-4 R4-37 resolveSubImageCropTarget binds crop to stable candidate ID and skips vanished items`() {
        val candidates = listOf(
            ExtractedSubImageCandidate("c_a", 10, 10, 110, 110, "A"),
            ExtractedSubImageCandidate("c_b", 200, 10, 300, 110, "B")
        )
        val reordered = listOf(candidates[1], candidates[0])
        val hit = ScreenAssistantSubImageCropPolicy.resolve(
            reordered, "c_a", -20, 15, 250, 999, bitmapWidth = 500, bitmapHeight = 400
        )
        assertNotNull(hit)
        assertEquals(1, hit?.index)
        assertEquals(0, hit?.left)
        assertEquals(15, hit?.top)
        assertEquals(250, hit?.right)
        assertEquals(400, hit?.bottom)

        assertNull(ScreenAssistantSubImageCropPolicy.resolve(reordered, "c_missing", 0, 0, 100, 100, 500, 400))
    }
}
