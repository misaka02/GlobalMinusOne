package com.example.globalminusone

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import com.example.globalminusone.data.FileBrowserPolicy
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.PageLayoutType
import com.example.globalminusone.data.ScreenAssistantConfig
import com.example.globalminusone.data.ScreenTranslateEngine
import com.example.globalminusone.data.TraditionalTranslateProvider
import com.example.globalminusone.data.agent.AgentSafetyTier
import com.example.globalminusone.data.agent.AgentToolRegistry
import com.example.globalminusone.data.agent.PendingAgentAction
import com.example.globalminusone.data.backup.DecodedNativeBackup
import com.example.globalminusone.data.backup.NativeBackupCodec
import com.example.globalminusone.data.backup.NativeBackupPayload
import com.example.globalminusone.data.backup.WebDavAutoSyncCoordinator
import com.example.globalminusone.data.backup.WebDavSyncClient
import com.example.globalminusone.data.backup.WebDavSyncConfig
import com.example.globalminusone.data.backup.WebDavUploadOutcome
import com.example.globalminusone.data.customcard.CustomCardInstallMeta
import com.example.globalminusone.data.customcard.CustomCardPackageStore
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.data.policy.AppQuickSearchMatcher
import com.example.globalminusone.data.policy.PinyinIndexProvider
import com.example.globalminusone.screenassistant.ScreenTranslateNetworkDisclosure
import com.example.globalminusone.system.agent.SelfAgentActionRunner
import com.example.globalminusone.ui.panel.keyboard.KeyboardCandidateEntry
import com.example.globalminusone.ui.panel.keyboard.KeyboardSharedAppIndexCache
import com.example.globalminusone.ui.settings.FileAccessCapability
import com.example.globalminusone.ui.settings.PersistedTreeGrantInfo
import com.example.globalminusone.ui.settings.resolveFileAccessCapability
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger

class V2310Wave5CrossLayerAndPerfTest {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private inline fun withTempDir(block: (File) -> Unit) {
        val dir = Files.createTempDirectory("gmo-wave5-test").toFile()
        try {
            block(dir)
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun stubContext(root: File): Context = object : ContextWrapper(null) {
        private val files = File(root, "files").apply { mkdirs() }
        private val cache = File(root, "cache").apply { mkdirs() }
        private val prefsByName = LinkedHashMap<String, Wave5MemoryPreferences>()
        override fun getApplicationContext(): Context = this
        override fun getFilesDir(): File = files
        override fun getCacheDir(): File = cache
        override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences =
            prefsByName.getOrPut(name.orEmpty()) { Wave5MemoryPreferences() }
    }

    @Test
    fun e1_1_keyboardSharedIndexBoundedTopKWindowLimitsResultCount() {
        val fakeApps = (1..300).map { i ->
            KeyboardCandidateEntry(packageName = "com.example.app$i", label = "AppDemo $i", iconUri = "")
        }
        val indexed = AppQuickSearchMatcher.indexApps(
            apps = fakeApps,
            label = { it.label },
            packageName = { it.packageName },
            provider = PinyinIndexProvider()
        )
        val collapsed = KeyboardSharedAppIndexCache.computeBoundedMatchWindow(
            indexedApps = indexed, query = "a", isT9 = false, recentPackages = emptyList(), maxWindow = 24
        )
        assertTrue(collapsed.isReady)
        assertEquals(24, collapsed.candidates.size)
        assertNotNull(collapsed.reachableKeys)

        val empty = KeyboardSharedAppIndexCache.computeBoundedMatchWindow(
            indexedApps = emptyList(), query = "a", isT9 = false, recentPackages = emptyList()
        )
        assertFalse(empty.isReady)
        assertTrue(empty.candidates.isEmpty())
    }

    @Test
    fun e1_2_translateDisclosureRevealsDefaultAutoAndFallbackEngines() {
        val defaultCfg = ScreenAssistantConfig()
        val desc = ScreenTranslateNetworkDisclosure.describeActiveDestination(defaultCfg)
        assertTrue(desc.contains("Bing") && desc.contains("Google") && desc.contains("MyMemory"))
        assertNotNull(ScreenTranslateNetworkDisclosure.buildFirstTimeOnlineNotice(defaultCfg))

        val offlineCfg = ScreenAssistantConfig(translateEngine = ScreenTranslateEngine.OFFLINE_LEXICON)
        assertNull(ScreenTranslateNetworkDisclosure.buildFirstTimeOnlineNotice(offlineCfg))

        val llmCfg = ScreenAssistantConfig(
            translateEngine = ScreenTranslateEngine.LLM_API,
            llmBaseUrl = "https://api.deepseek.com/v1"
        )
        assertTrue(ScreenTranslateNetworkDisclosure.describeActiveDestination(llmCfg).contains("api.deepseek.com"))
        assertTrue(
            ScreenTranslateNetworkDisclosure.describeActiveDestination(
                ScreenAssistantConfig(traditionalProvider = TraditionalTranslateProvider.CUSTOM_LIBRE)
            ).contains("LibreTranslate")
        )
    }

    @Test
    fun e1_3_safCapabilityMatchesSavedRootsAndDistinguishesReadWriteAndAllFiles() {
        val savedRoot = "content://com.android.externalstorage.documents/tree/primary%3ADocuments"
        val unrelatedRoot = "content://com.android.externalstorage.documents/tree/primary%3ADCIM"

        // API 29 with only an unrelated tree grant must NOT be treated as file browser access.
        assertEquals(
            FileAccessCapability.NONE,
            resolveFileAccessCapability(
                sdkInt = 29, isExternalStorageManager = false,
                savedSafRootUris = setOf(savedRoot),
                persistedGrants = listOf(PersistedTreeGrantInfo(unrelatedRoot, true, isReadPermission = true, isWritePermission = true))
            )
        )
        // API 30+ with saved read-only SAF root (no MANAGE_EXTERNAL_STORAGE) reports SAF_READ_ONLY.
        assertEquals(
            FileAccessCapability.SAF_READ_ONLY,
            resolveFileAccessCapability(
                sdkInt = 34, isExternalStorageManager = false,
                savedSafRootUris = setOf(savedRoot),
                persistedGrants = listOf(PersistedTreeGrantInfo(savedRoot, true, isReadPermission = true, isWritePermission = false))
            )
        )
        // API 30+ with saved read+write SAF root reports SAF_READ_WRITE.
        assertEquals(
            FileAccessCapability.SAF_READ_WRITE,
            resolveFileAccessCapability(
                sdkInt = 34, isExternalStorageManager = false,
                savedSafRootUris = setOf(savedRoot),
                persistedGrants = listOf(PersistedTreeGrantInfo(savedRoot, true, isReadPermission = true, isWritePermission = true))
            )
        )
        // API 30+ with MANAGE_EXTERNAL_STORAGE reports ALL_FILES.
        assertEquals(
            FileAccessCapability.ALL_FILES,
            resolveFileAccessCapability(
                sdkInt = 34, isExternalStorageManager = true,
                savedSafRootUris = emptySet(), persistedGrants = emptyList()
            )
        )
    }

    @Test
    fun e1_4_diagnosticsClearVerifiesDiskDeletionAndReportsFailure() = runBlocking {
        withTempDir { root ->
            val diagDir = File(root, "diagnostics").apply { mkdirs() }
            AppRuntimeLogStore.initDiskDirForTest(diagDir)
            try {
                // Normal case: error log exists on disk and is verified deleted.
                val errFile = File(diagDir, "errors.log").apply { writeText("err line\n") }
                AppRuntimeLogStore.error(RuntimeLogCategory.STORAGE, "TEST_ERR", "sample")
                val okReceipt = AppRuntimeLogStore.clearLogsAndVerifyDisk()
                assertTrue(okReceipt.memoryCleared)
                assertTrue(okReceipt.diskConfirmed)
                assertFalse(errFile.exists())

                // Fault injection: non-empty directory named errors.log makes File.delete() return false!
                val blockedDir = File(diagDir, "errors.log").apply { mkdirs() }
                File(blockedDir, "lock.txt").writeText("busy")
                val failReceipt = AppRuntimeLogStore.clearLogsAndVerifyDisk()
                assertTrue(failReceipt.memoryCleared)
                assertFalse(failReceipt.diskConfirmed)
                assertTrue(failReceipt.diskError.contains("errors.log"))
            } finally {
                AppRuntimeLogStore.initDiskDirForTest(null)
            }
        }
    }

    @Test
    fun e1_5_legacyPersistedUnredactedCardErrorScrubbedOnReadAndDisk() = withTempDir { filesDir ->
        val store = CustomCardPackageStore.forAppFilesDir(filesDir)
        val cardJson = """
            {"manifest":{"schemaVersion":1,"id":"user.legacy.err","name":"Legacy","version":"1.0.0",
              "runtime":"DECLARATIVE","entry":"card.json"},"spec":{"body":[{"type":"text","text":"ok"}]}}
        """.trimIndent().toByteArray(Charsets.UTF_8)
        store.commitImport(store.inspectPackage(cardJson, "legacy.gmocard.json").getOrThrow()).getOrThrow()

        // Inject legacy unredacted meta.json containing an API secret.
        val metaFile = File(filesDir, "custom_cards/user.legacy.err/meta.json")
        val dirtyMeta = CustomCardInstallMeta(
            enabled = true,
            lastError = "Authorization: Bearer sk-secret9876543210abcdef123456 failed"
        )
        metaFile.writeText(json.encodeToString(CustomCardInstallMeta.serializer(), dirtyMeta), Charsets.UTF_8)

        val listed = store.listInstalled().first { it.manifest.id == "user.legacy.err" }
        assertFalse(listed.meta.lastError.contains("sk-secret9876543210abcdef123456"))
        assertFalse(metaFile.readText(Charsets.UTF_8).contains("sk-secret9876543210abcdef123456"))
    }

    @Test
    fun e2_3_crossLayerProductionEntryFaultInjectionWebDavRetryAndBackupRoundTrip() = runBlocking {
        withTempDir { root ->
            val ctx = stubContext(root)
            val repo = MinusOneRepository(Wave5MemoryPreferences())
            repo.addPage(PageLayoutType.GRID, name = "跨层验证页")
            repo.updateNoteText("wave5-note-body")

            // 1) Production-entry WebDAV upload against real loopback HttpServer with 503 -> 201 retry + 412 conflict.
            val putAttempts = AtomicInteger(0)
            var currentEtag = "\"etag-v1\""
            val handle = startLoopbackHttpServer { server ->
                server.createContext("/dav/") { exchange ->
                    val method = exchange.requestMethod.uppercase()
                    val reqBody = exchange.requestBody.readBytes()
                    when (method) {
                        "MKCOL" -> exchange.sendResponseHeaders(201, -1)
                        "HEAD" -> {
                            exchange.responseHeaders.add("ETag", currentEtag)
                            exchange.sendResponseHeaders(200, -1)
                        }
                        "PUT" -> {
                            val n = putAttempts.incrementAndGet()
                            val ifMatch = exchange.requestHeaders.getFirst("If-Match")
                            when {
                                n == 1 -> exchange.sendResponseHeaders(503, -1) // transient fault -> must retry!
                                ifMatch != null && ifMatch != currentEtag -> exchange.sendResponseHeaders(412, -1)
                                else -> {
                                    currentEtag = "\"etag-v2\""
                                    exchange.responseHeaders.add("ETag", currentEtag)
                                    exchange.sendResponseHeaders(201, -1)
                                }
                            }
                        }
                        else -> exchange.sendResponseHeaders(200, reqBody.size.toLong())
                    }
                    exchange.close()
                }
            }
            val server = handle.server
            try {
                val baseUrl = "http://127.0.0.1:${server.address.port}/dav"
                val cfg = WebDavSyncConfig(
                    serverUrl = baseUrl,
                    remotePath = "/gmo-backup.enc",
                    encryptionPassphrase = "strong-passphrase-123",
                    lastRemoteValidator = "\"etag-v1\""
                )
                val firstAttempt = WebDavSyncClient.uploadEncryptedSnapshot(ctx, repo, cfg)
                assertTrue("First PUT 503 must fail with retryable WebDavHttpException", firstAttempt.isFailure)
                assertTrue(
                    "Real WebDavSyncClient 503 must classify as retryable in WebDavAutoSyncCoordinator",
                    WebDavAutoSyncCoordinator.isRetryableAutoSyncFailure(firstAttempt.exceptionOrNull()!!)
                )
                val secondAttempt = WebDavSyncClient.uploadEncryptedSnapshot(ctx, repo, cfg).getOrThrow()
                assertTrue("Retry after 503 must succeed, got $secondAttempt", secondAttempt is WebDavUploadOutcome.Success)
                assertEquals(2, putAttempts.get())

                // Now simulate stale ETag -> server returns 412 -> must report Conflict!
                val conflictCfg = cfg.copy(lastRemoteValidator = "\"etag-stale\"")
                val conflictOutcome = WebDavSyncClient.uploadEncryptedSnapshot(ctx, repo, conflictCfg).getOrThrow()
                assertTrue("Expected Conflict on stale ETag 412, got $conflictOutcome", conflictOutcome is WebDavUploadOutcome.Conflict)
            } finally {
                handle.stop()
            }

            // 2) Production-entry SelfAgentActionRunner executeConfirmedBatch + concurrent post-edit hash guard on undo.
            val batchAction = PendingAgentAction(
                actionId = "act-1",
                toolName = AgentToolRegistry.TOOL_MANAGE_CONTENT,
                title = "更新便签",
                summary = "更新便签",
                tier = AgentSafetyTier.WRITE_CONFIRM,
                argumentsJson = buildJsonObject { put("operation", "set_note"); put("text", "agent-updated") }.toString()
            )
            val commit = SelfAgentActionRunner.executeConfirmedBatch(ctx, repo, listOf(batchAction)) { true }
            assertEquals(1, commit.succeededCount)
            assertNotNull(commit.undoSnapshot)
            assertEquals("agent-updated", repo.state.value.noteText)

            // Mutate repository concurrently after batch -> undoSnapshot MUST fail closed via postMutationConfigHash!
            repo.updateNoteText("user-newer-edit")
            val blockedUndo = SelfAgentActionRunner.undoSnapshot(ctx, repo, commit.undoSnapshot!!)
            assertTrue(blockedUndo.isFailure)
            assertEquals("user-newer-edit", repo.state.value.noteText)

            // 3) Production-entry NativeBackupCodec full write -> read -> verify integrity + tamper rejection.
            val baos = java.io.ByteArrayOutputStream()
            NativeBackupCodec.write(baos, DecodedNativeBackup(NativeBackupPayload(state = repo.state.value), emptyMap()))
            val archiveBytes = baos.toByteArray()
            val decoded = NativeBackupCodec.read(java.io.ByteArrayInputStream(archiveBytes))
            assertEquals("user-newer-edit", decoded.payload.state.noteText)
            val tampered = archiveBytes.copyOf().also { it[it.size / 2] = (it[it.size / 2].toInt() xor 0xFF).toByte() }
            assertTrue(runCatching { NativeBackupCodec.read(java.io.ByteArrayInputStream(tampered)) }.isFailure)

            // 4) Production-entry FileBrowserPolicy canonical path boundary rejects traversal outside root.
            val safeRoot = File(root, "sandbox").apply { mkdirs() }
            val outside = File(root, "outside.txt").apply { writeText("nope") }
            assertFalse(FileBrowserPolicy.allowsSharedPath(safeRoot, outside))
            assertTrue(FileBrowserPolicy.allowsSharedPath(safeRoot, File(safeRoot, "inside.txt")))
        }
    }
}

private class Wave5MemoryPreferences : SharedPreferences {
    private val map = LinkedHashMap<String, Any?>()
    override fun getAll(): MutableMap<String, *> = LinkedHashMap(map)
    override fun getString(key: String?, defValue: String?): String? = map[key] as? String ?: defValue
    override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = defValues
    override fun getInt(key: String?, defValue: Int): Int = map[key] as? Int ?: defValue
    override fun getLong(key: String?, defValue: Long): Long = map[key] as? Long ?: defValue
    override fun getFloat(key: String?, defValue: Float): Float = map[key] as? Float ?: defValue
    override fun getBoolean(key: String?, defValue: Boolean): Boolean = map[key] as? Boolean ?: defValue
    override fun contains(key: String?): Boolean = map.containsKey(key)
    override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
        private val pending = LinkedHashMap<String, Any?>()
        private var clearAll = false
        override fun putString(key: String?, value: String?) = apply { if (key != null) pending[key] = value }
        override fun putStringSet(key: String?, values: MutableSet<String>?) = apply { if (key != null) pending[key] = values }
        override fun putInt(key: String?, value: Int) = apply { if (key != null) pending[key] = value }
        override fun putLong(key: String?, value: Long) = apply { if (key != null) pending[key] = value }
        override fun putFloat(key: String?, value: Float) = apply { if (key != null) pending[key] = value }
        override fun putBoolean(key: String?, value: Boolean) = apply { if (key != null) pending[key] = value }
        override fun remove(key: String?) = apply { if (key != null) pending[key] = null }
        override fun clear() = apply { clearAll = true }
        override fun commit(): Boolean { apply(); return true }
        override fun apply() {
            if (clearAll) map.clear()
            pending.forEach { (k, v) -> if (v == null) map.remove(k) else map[k] = v }
        }
    }
}
