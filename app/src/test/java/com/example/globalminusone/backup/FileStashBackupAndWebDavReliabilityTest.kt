package com.example.globalminusone.backup

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.data.backup.BackupExportMode
import com.example.globalminusone.data.backup.BackupImportSelection
import com.example.globalminusone.data.backup.BackupSourceSummary
import com.example.globalminusone.data.backup.CustomCardBackupState
import com.example.globalminusone.data.backup.DecodedNativeBackup
import com.example.globalminusone.data.backup.NativeBackupCodec
import com.example.globalminusone.data.backup.NativeBackupPayload
import com.example.globalminusone.data.backup.PageImportMode
import com.example.globalminusone.data.backup.PendingBackupExportSpec
import com.example.globalminusone.data.backup.WebDavAutoSyncCoordinator
import com.example.globalminusone.data.backup.WebDavSyncClient
import com.example.globalminusone.data.backup.WebDavSyncConfig
import com.example.globalminusone.data.backup.WebDavSyncCredentialsStore
import com.example.globalminusone.data.backup.WebDavUploadOutcome
import com.example.globalminusone.data.backup.decodePendingBackupExportSpec
import com.example.globalminusone.data.backup.encodePendingBackupExportSpec
import com.example.globalminusone.data.backup.isFullRemoteBaselineRestore
import com.example.globalminusone.data.storage.StashWriteOutcome
import com.example.globalminusone.data.storage.TransferStashStore
import com.example.globalminusone.data.storage.addTextToStashWithResult
import com.example.globalminusone.data.storage.addUriToStashWithResult
import com.example.globalminusone.data.storage.awaitStashPersistFuture
import com.example.globalminusone.data.storage.resetTransferStashStoreForTest
import com.example.globalminusone.service.screenassistant.stashTextToTransfer
import com.example.globalminusone.system.file.FileManagerConditionalOps
import com.example.globalminusone.system.file.FileManagerTransferHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import com.example.globalminusone.testsupport.startLoopbackHttpServer

private class Wave1FakePrefs(
    private val failCommits: AtomicBoolean = AtomicBoolean(false)
) : SharedPreferences {
    private val map = ConcurrentHashMap<String, Any>()
    override fun getAll(): MutableMap<String, *> = HashMap(map)
    override fun getString(key: String?, defValue: String?): String? = (map[key] as? String) ?: defValue
    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
        (map[key] as? Set<String>)?.toMutableSet() ?: defValues
    override fun getInt(key: String?, defValue: Int): Int = (map[key] as? Int) ?: defValue
    override fun getLong(key: String?, defValue: Long): Long = (map[key] as? Long) ?: defValue
    override fun getFloat(key: String?, defValue: Float): Float = (map[key] as? Float) ?: defValue
    override fun getBoolean(key: String?, defValue: Boolean): Boolean = (map[key] as? Boolean) ?: defValue
    override fun contains(key: String?): Boolean = key != null && map.containsKey(key)
    override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
        private val pending = LinkedHashMap<String, Any?>()
        private val removals = HashSet<String>()
        private var clearAll = false
        override fun putString(key: String?, value: String?) = apply { if (key != null) pending[key] = value }
        override fun putStringSet(key: String?, values: MutableSet<String>?) =
            apply { if (key != null) pending[key] = values?.toSet() }
        override fun putInt(key: String?, value: Int) = apply { if (key != null) pending[key] = value }
        override fun putLong(key: String?, value: Long) = apply { if (key != null) pending[key] = value }
        override fun putFloat(key: String?, value: Float) = apply { if (key != null) pending[key] = value }
        override fun putBoolean(key: String?, value: Boolean) = apply { if (key != null) pending[key] = value }
        override fun remove(key: String?) = apply { if (key != null) removals += key }
        override fun clear() = apply { clearAll = true }
        override fun commit(): Boolean {
            if (failCommits.get()) return false
            applySync()
            return true
        }
        override fun apply() {
            if (!failCommits.get()) applySync()
        }
        private fun applySync() {
            if (clearAll) map.clear()
            removals.forEach { map.remove(it) }
            pending.forEach { (k, v) -> if (v == null) map.remove(k) else map[k] = v }
        }
    }
}

private class Wave1TestContext(
    private val rootDir: File,
    private val failCommits: AtomicBoolean = AtomicBoolean(false)
) : ContextWrapper(null) {
    private val prefsByName = ConcurrentHashMap<String, Wave1FakePrefs>()
    override fun getApplicationContext(): Context = this
    override fun getFilesDir(): File = File(rootDir, "files").apply { mkdirs() }
    override fun getCacheDir(): File = File(rootDir, "cache").apply { mkdirs() }
    override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences =
        prefsByName.computeIfAbsent(name ?: "default") { Wave1FakePrefs(failCommits) }
}

class FileStashBackupAndWebDavReliabilityTest {

    @After
    fun tearDown() {
        resetTransferStashStoreForTest()
    }

    private fun withTempDir(block: (File) -> Unit) {
        val dir = Files.createTempDirectory("gmo-w1-test").toFile()
        try {
            block(dir)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `R14_01 fallback replacement preserves original when backup copy fails`() = withTempDir { dir ->
        val orig = File(dir, "note.txt").apply { writeText("original-content") }
        val temp = File(dir, ".tmp").apply { writeText("new-content") }

        assertThrows(IOException::class.java) {
            FileManagerConditionalOps.fallbackReplaceWithBackupImpl(
                temporary = temp,
                file = orig,
                copyOriginal = { _, _ -> throw IOException("simulated disk full") }
            )
        }
        assertEquals("original-content", orig.readText())
        assertEquals(0, dir.listFiles()?.count { it.name.startsWith(".gmo-original-") } ?: 0)
    }

    @Test
    fun `R14_01 fallback replacement restores original when move fails after backup copy`() = withTempDir { dir ->
        val orig = File(dir, "note.txt").apply { writeText("original-content") }
        val temp = File(dir, ".tmp").apply { writeText("new-content") }

        assertThrows(IOException::class.java) {
            FileManagerConditionalOps.fallbackReplaceWithBackupImpl(
                temporary = temp,
                file = orig,
                moveReplacement = { _, _ -> throw IOException("simulated move fail") }
            )
        }
        assertEquals("original-content", orig.readText())
    }

    @Test
    fun `R14_02 same volume move refuses overwrite and supports same-volume directory move`() = withTempDir { dir ->
        val destDir = File(dir, "dest").apply { mkdirs() }
        val src = File(dir, "a.txt").apply { writeText("src-data") }
        val existing = File(destDir, "a.txt").apply { writeText("keep-me") }

        assertThrows(IllegalStateException::class.java) {
            FileManagerTransferHelper.tryAtomicLocalMove(src, destDir, "a.txt")
        }
        assertEquals("src-data", src.readText())
        assertEquals("keep-me", existing.readText())

        val cleanDest = File(dir, "dest2").apply { mkdirs() }
        val moved = FileManagerTransferHelper.tryAtomicLocalMove(src, cleanDest, "moved.txt")
        assertNotNull(moved)
        assertFalse(src.exists())
        assertEquals("src-data", File(cleanDest, "moved.txt").readText())

        val subDir = File(dir, "folder").apply {
            mkdirs()
            File(this, "inner.txt").writeText("inside-dir")
        }
        val movedDir = FileManagerTransferHelper.tryAtomicLocalMove(subDir, cleanDest, "folder")
        assertNotNull(movedDir)
        assertFalse(subDir.exists())
        assertEquals("inside-dir", File(cleanDest, "folder/inner.txt").readText())

        val srcConflictDir = File(dir, "folder-dup").apply {
            mkdirs()
            File(this, "new.txt").writeText("new-content")
        }
        val destConflictDir = File(cleanDest, "folder-dup").apply {
            mkdirs()
            File(this, "old.txt").writeText("keep-old-dir")
        }
        assertThrows(IllegalStateException::class.java) {
            FileManagerTransferHelper.tryAtomicLocalMove(srcConflictDir, cleanDest, "folder-dup")
        }
        assertTrue(srcConflictDir.isDirectory)
        assertEquals("keep-old-dir", File(destConflictDir, "old.txt").readText())
    }

    @Test
    fun `R14_03 saf cursor rejects incomplete loading and provider errors`() {
        assertThrows(IOException::class.java) {
            FileManagerConditionalOps.validateSafCursorComplete(isLoading = true, errorMessage = null)
        }
        assertThrows(IOException::class.java) {
            FileManagerConditionalOps.validateSafCursorComplete(isLoading = false, errorMessage = "network error")
        }
        FileManagerConditionalOps.validateSafCursorComplete(isLoading = false, errorMessage = null)
    }

    @Test
    fun `R14_04 deleteEmptyLocalDirectoryOnly removes empty dir and aborts if child added`() = withTempDir { dir ->
        val empty = File(dir, "empty").apply { mkdirs() }
        FileManagerConditionalOps.deleteEmptyLocalDirectoryOnly(empty, "empty")
        assertFalse(empty.exists())

        val nonEmpty = File(dir, "nonEmpty").apply { mkdirs() }
        val freshChild = File(nonEmpty, "new.txt").apply { writeText("important") }
        assertThrows(IllegalStateException::class.java) {
            FileManagerConditionalOps.deleteEmptyLocalDirectoryOnly(nonEmpty, "nonEmpty")
        }
        assertTrue(freshChild.exists())
        assertEquals("important", freshChild.readText())
    }

    @Test
    fun `A010_and_R8_05 transfer stash add commits synchronously and avoids ghost items on failure`() = withTempDir { dir ->
        val failCommits = AtomicBoolean(false)
        val ctx = Wave1TestContext(dir, failCommits)
        TransferStashStore.ensureLoaded(ctx, 1_000L)

        // Immediately durable without needing flushTransferStashPersistenceForTest
        assertEquals(StashWriteOutcome.SAVED, addTextToStashWithResult(ctx, "durable-text"))
        resetTransferStashStoreForTest()
        TransferStashStore.ensureLoaded(ctx, 1_100L)
        assertEquals(listOf("durable-text"), TransferStashStore.items.value.map { it.textPayload })

        // Failed commit must return PERSIST_FAILED, leave in-memory list unchanged, and clean orphan cache file
        failCommits.set(true)
        val cacheFile = File(TransferStashStore.stashCacheDir(ctx), "temp.png").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val outcome = addUriToStashWithResult(ctx, "content://local/temp.png", "temp.png", "image/png", cacheFile.absolutePath)
        assertEquals(StashWriteOutcome.PERSIST_FAILED, outcome)
        assertFalse(cacheFile.exists())
        assertEquals(1, TransferStashStore.items.value.size)

        var uiMsg: String? = null
        stashTextToTransfer(
            context = ctx,
            rawText = "from-assistant",
            feedback = { uiMsg = it },
            ioDispatcher = Dispatchers.Unconfined,
            mainDispatcher = Dispatchers.Unconfined
        )
        assertTrue(uiMsg?.contains("落盘失败") == true)
    }

    @Test
    fun `R10_01 pending backup export spec roundtrips and rejects missing or corrupt specs`() {
        val spec = PendingBackupExportSpec(
            mode = BackupExportMode.SELECTED_PAGES,
            selectedPageIds = listOf("p2", "p5"),
            includeCustomCards = false,
            includeCustomCardStorage = false
        )
        val decoded = decodePendingBackupExportSpec(encodePendingBackupExportSpec(spec))
        assertEquals(spec, decoded)
        assertNull(decodePendingBackupExportSpec(null))
        assertNull(decodePendingBackupExportSpec("{corrupt"))
    }

    @Test
    fun `R10_02 auto sync aborts when snapshot has incomplete reasons or warnings`() = withTempDir { dir ->
        val ctx = Wave1TestContext(dir)
        val repo = MinusOneRepository(ctx.getSharedPreferences("gmo", Context.MODE_PRIVATE), File(ctx.filesDir, "state.json"))
        val cfg = WebDavSyncConfig(
            serverUrl = "https://dav.example.com/dav",
            encryptionPassphrase = "strong-password-1",
            autoSyncWifiEnabled = true
        )
        val uploadCalls = AtomicInteger(0)
        val badSnapshot = DecodedNativeBackup(
            payload = NativeBackupPayload(state = repo.state.value, warnings = listOf("图片 1 未打包：读取失败")),
            assets = emptyMap(),
            incompleteDataReasons = listOf("图片 1 未打包：读取失败")
        )
        val result = runBlocking {
            WebDavAutoSyncCoordinator.runAutoSyncIfEligible(
                context = ctx,
                isUnmeteredWifiCheck = { true },
                snapshotCapture = { _, _ -> badSnapshot },
                uploader = { _, _, _, _ ->
                    uploadCalls.incrementAndGet()
                    Result.success(WebDavUploadOutcome.Success("should-not-run"))
                },
                ioDispatcher = Dispatchers.Unconfined,
                configLoader = {
                    com.example.globalminusone.data.backup.VersionedWebDavConfig(
                        WebDavSyncCredentialsStore.currentConfigGeneration, cfg
                    )
                },
                repositoryProvider = { repo }
            )
        }
        assertEquals("FAILED", result)
        assertEquals(0, uploadCalls.get())
    }

    @Test
    fun `R10_04_and_R10_05 upload stops post-PUT side effects on config switch and enforces conditional overwrite`() =
        withTempDir { dir ->
            val ctx = Wave1TestContext(dir)
            val repo = MinusOneRepository(ctx.getSharedPreferences("gmo", Context.MODE_PRIVATE), File(ctx.filesDir, "state.json"))
            val currentEtag = java.util.concurrent.atomic.AtomicReference("\"etag-v1\"")
            val historyPutCount = AtomicInteger(0)
            val standaloneCopyCount = AtomicInteger(0)
            val generationSwitched = AtomicBoolean(false)
            val switchMidUpload = AtomicBoolean(false)

            val handle = startLoopbackHttpServer(useLoopbackInetAddress = true) { server ->
                server.createContext("/dav") { ex ->
                    val path = ex.requestURI.rawPath
                    val method = ex.requestMethod
                    ex.requestBody.use { it.readBytes() }
                    ex.responseHeaders.set("Connection", "close")
                    when {
                        path.contains("/history/snapshot-conflict-") && method == "PUT" -> {
                            val ifNoneMatch = ex.requestHeaders.getFirst("If-None-Match")
                            if (ifNoneMatch == "*") {
                                standaloneCopyCount.incrementAndGet()
                                ex.sendResponseHeaders(201, -1)
                            } else {
                                ex.sendResponseHeaders(400, -1)
                            }
                        }
                        path.contains("/history/") && method == "PUT" -> {
                            historyPutCount.incrementAndGet()
                            ex.sendResponseHeaders(201, -1)
                        }
                        method == "HEAD" -> {
                            ex.responseHeaders.add("ETag", currentEtag.get())
                            ex.sendResponseHeaders(200, -1)
                        }
                        method == "PUT" -> {
                            val ifMatch = ex.requestHeaders.getFirst("If-Match")
                            if (ifMatch != null && ifMatch != currentEtag.get()) {
                                ex.sendResponseHeaders(412, -1)
                            } else {
                                if (switchMidUpload.get() && generationSwitched.compareAndSet(false, true)) {
                                    WebDavSyncCredentialsStore.save(
                                        ctx,
                                        WebDavSyncConfig(
                                            serverUrl = "http://127.0.0.1:${server.address.port}/dav",
                                            remotePath = "/other.enc"
                                        )
                                    )
                                }
                                currentEtag.set("\"etag-v2\"")
                                ex.responseHeaders.add("ETag", "\"etag-v2\"")
                                ex.sendResponseHeaders(201, -1)
                            }
                        }
                        else -> ex.sendResponseHeaders(404, -1)
                    }
                    ex.close()
                }
            }
            val server = handle.server
            try {
                val baseUrl = "http://127.0.0.1:${server.address.port}/dav"
                assertTrue(
                    WebDavSyncCredentialsStore.save(
                        ctx,
                        WebDavSyncConfig(serverUrl = baseUrl, remotePath = "/main.enc")
                    )
                )
                val gen0 = WebDavSyncCredentialsStore.currentConfigGeneration
                val initialCfg = WebDavSyncConfig(
                    serverUrl = baseUrl,
                    remotePath = "/main.enc",
                    encryptionPassphrase = "password-123",
                    lastRemoteValidator = "\"etag-v1\"",
                    historyRetentionCount = 3
                )
                val dummyZip = ByteArrayOutputStream().also {
                    NativeBackupCodec.write(it, DecodedNativeBackup(NativeBackupPayload(repo.state.value), emptyMap()))
                }.toByteArray()

                // R10-04: config switch during primary PUT aborts history write and returns StaleConfig
                switchMidUpload.set(true)
                val staleOutcome = runBlocking {
                    WebDavSyncClient.uploadEncryptedSnapshot(
                        ctx, repo, initialCfg,
                        forceOverwrite = true,
                        preCapturedSnapshot = NativeBackupPayload(repo.state.value) to dummyZip,
                        expectedGeneration = gen0
                    ).getOrThrow()
                }
                assertTrue(staleOutcome is WebDavUploadOutcome.StaleConfig)
                assertTrue((staleOutcome as WebDavUploadOutcome.StaleConfig).primaryPutCompleted)
                assertEquals(0, historyPutCount.get())

                // R10-05: forceOverwrite with confirmed ETag enforces If-Match and detects concurrent 412 update
                switchMidUpload.set(false)
                currentEtag.set("\"etag-v3-remote\"")
                val genLive = WebDavSyncCredentialsStore.currentConfigGeneration
                val liveCfg = initialCfg.copy(remotePath = "/other.enc")
                val conflictOnOverwrite = runBlocking {
                    WebDavSyncClient.uploadEncryptedSnapshot(
                        ctx, repo, liveCfg,
                        forceOverwrite = true,
                        preCapturedSnapshot = NativeBackupPayload(repo.state.value) to dummyZip,
                        expectedGeneration = genLive,
                        expectedRemoteEtag = "\"etag-v1\""
                    ).getOrThrow()
                }
                assertTrue(conflictOnOverwrite is WebDavUploadOutcome.Conflict)

                // R10-05: standalone copy saves with If-None-Match: *
                val copyOutcome = runBlocking {
                    WebDavSyncClient.uploadEncryptedSnapshot(
                        ctx, repo, liveCfg,
                        forceOverwrite = false,
                        preCapturedSnapshot = NativeBackupPayload(repo.state.value) to dummyZip,
                        expectedGeneration = genLive,
                        overrideRemotePath = "history/snapshot-conflict-test.gmo.enc"
                    ).getOrThrow()
                }
                assertTrue(copyOutcome is WebDavUploadOutcome.Success)
                assertEquals(1, standaloneCopyCount.get())
            } finally {
                handle.stop()
            }
        }

    @Test
    fun `R10_06 partial remote restore does not satisfy full baseline contract`() {
        val pageIds = listOf(PageConfig(id = "p1", name = "A"), PageConfig(id = "p2", name = "B"))
        val payload = NativeBackupPayload(
            state = GlobalMinusOneState(pages = pageIds),
            exportSummary = BackupSourceSummary(exportMode = "FULL", includesBrowserData = true, includesProfiles = true),
            customCardPackages = mapOf("card.demo" to "custom_cards/card.demo.gmocard.zip"),
            customCardStates = mapOf("card.demo" to CustomCardBackupState())
        )
        val fullSelection = BackupImportSelection(
            importThemeAndPanel = true,
            importTriggersAndBall = true,
            importBrowserData = true,
            importProfiles = true,
            importCustomCards = true,
            includeCustomCardStorage = true,
            selectedPageIds = setOf("p1", "p2"),
            pageImportMode = PageImportMode.REPLACE_ALL,
            restoreFullUserData = true
        )
        assertTrue(isFullRemoteBaselineRestore(payload, fullSelection))
        assertFalse(isFullRemoteBaselineRestore(payload, fullSelection.copy(selectedPageIds = setOf("p1"))))
        assertFalse(isFullRemoteBaselineRestore(payload, fullSelection.copy(pageImportMode = PageImportMode.APPEND)))
        assertFalse(isFullRemoteBaselineRestore(payload, fullSelection.copy(importBrowserData = false)))
        assertFalse(isFullRemoteBaselineRestore(payload, fullSelection.copy(importCustomCards = false)))
        assertFalse(isFullRemoteBaselineRestore(payload, fullSelection.copy(restoreFullUserData = false)))
    }

    @Test
    fun `R10_07 repository restore aborts on stale baseline revision and preserves concurrent update`() = withTempDir { dir ->
        val ctx = Wave1TestContext(dir)
        val repo = MinusOneRepository(ctx.getSharedPreferences("gmo", Context.MODE_PRIVATE), File(ctx.filesDir, "state.json"))
        val (rev, snapshot) = repo.currentStateSnapshot()

        // Concurrent modification happens before backup restore commits
        repo.updateNoteText("newer-concurrent-note")

        val staleTargetJson = NativeBackupCodec.json.encodeToString(
            GlobalMinusOneState.serializer(),
            snapshot.copy(noteText = "old-backup-note")
        )
        var companionCommitted = false
        assertThrows(IllegalStateException::class.java) {
            repo.restoreNativeBackup(
                stateJson = staleTargetJson,
                commitCompanion = { companionCommitted = true },
                rollbackCompanion = {},
                expectedStateRevision = rev
            )
        }
        assertFalse(companionCommitted)
        assertEquals("newer-concurrent-note", repo.state.value.noteText)
    }

    @Test
    fun `cr_r1 webdav preconditions enforce Last-Modified, resolvedUrl binding, If-None-Match on 404, and standalone isolation`() =
        withTempDir { dir ->
            val ctx = Wave1TestContext(dir)
            val repo = MinusOneRepository(ctx.getSharedPreferences("gmo", Context.MODE_PRIVATE), File(ctx.filesDir, "s.json"))
            val headMode = AtomicReference("last_mod")
            val lastPutIfUnmodified = AtomicReference<String?>(null)
            val lastPutIfNoneMatch = AtomicReference<String?>(null)
            val primaryPutCount = AtomicInteger(0)
            val lastModValue = "Wed, 21 Oct 2026 07:28:00 GMT"

            val handle = startLoopbackHttpServer(useLoopbackInetAddress = true) { server ->
                server.createContext("/dav/") { ex ->
                    ex.requestBody.use { it.readBytes() }
                    ex.responseHeaders.add("Connection", "close")
                    val p = ex.requestURI.path
                    when {
                        ex.requestMethod == "HEAD" && p == "/dav/main.enc" -> when (headMode.get()) {
                            "last_mod" -> {
                                ex.responseHeaders.add("Last-Modified", lastModValue)
                                ex.sendResponseHeaders(200, -1)
                            }
                            "weak_only" -> {
                                ex.responseHeaders.add("ETag", "W/\"weak-only\"")
                                ex.sendResponseHeaders(200, -1)
                            }
                            "redirect_a" -> {
                                ex.responseHeaders.add("Location", "/dav/node-a/main.enc")
                                ex.sendResponseHeaders(302, -1)
                            }
                            "redirect_b" -> {
                                ex.responseHeaders.add("Location", "/dav/node-b/main.enc")
                                ex.sendResponseHeaders(302, -1)
                            }
                            else -> ex.sendResponseHeaders(404, -1)
                        }
                        ex.requestMethod == "HEAD" && p == "/dav/node-a/main.enc" -> {
                            ex.responseHeaders.add("ETag", "\"strong-a\"")
                            ex.sendResponseHeaders(200, -1)
                        }
                        ex.requestMethod == "HEAD" && p == "/dav/node-b/main.enc" -> {
                            ex.responseHeaders.add("ETag", "\"strong-a\"")
                            ex.sendResponseHeaders(200, -1)
                        }
                        ex.requestMethod == "PUT" && p == "/dav/copy-redir.enc" -> {
                            ex.responseHeaders.add("Location", "/dav/main.enc")
                            ex.sendResponseHeaders(307, -1)
                        }
                        ex.requestMethod == "PUT" && p == "/dav/main.enc" -> {
                            primaryPutCount.incrementAndGet()
                            lastPutIfUnmodified.set(ex.requestHeaders.getFirst("If-Unmodified-Since"))
                            lastPutIfNoneMatch.set(ex.requestHeaders.getFirst("If-None-Match"))
                            if (headMode.get() == "last_mod") ex.sendResponseHeaders(412, -1)
                            else {
                                ex.responseHeaders.add("ETag", "\"created-after-404\"")
                                ex.sendResponseHeaders(201, -1)
                            }
                        }
                        else -> ex.sendResponseHeaders(404, -1)
                    }
                    ex.close()
                }
            }
            try {
                val cfg = WebDavSyncConfig(
                    serverUrl = "http://127.0.0.1:${handle.server.address.port}/dav",
                    remotePath = "/main.enc",
                    encryptionPassphrase = "password-123"
                )
                val dummyZip = ByteArrayOutputStream().also {
                    NativeBackupCodec.write(it, DecodedNativeBackup(NativeBackupPayload(repo.state.value), emptyMap()))
                }.toByteArray()
                val snap = NativeBackupPayload(repo.state.value) to dummyZip

                // 1) Last-Modified recheck sends If-Unmodified-Since on PUT and maps 412 to Conflict
                headMode.set("last_mod")
                val lmOutcome = runBlocking {
                    WebDavSyncClient.uploadEncryptedSnapshot(
                        ctx, repo, cfg, forceOverwrite = true, preCapturedSnapshot = snap,
                        expectedRemoteValidator = lastModValue
                    ).getOrThrow()
                }
                assertTrue(lmOutcome is WebDavUploadOutcome.Conflict)
                assertEquals(lastModValue, lastPutIfUnmodified.get())

                // 2) Weak ETag without Last-Modified returns Conflict (cannot lock PUT)
                headMode.set("weak_only")
                val weakOutcome = runBlocking {
                    WebDavSyncClient.uploadEncryptedSnapshot(
                        ctx, repo, cfg, forceOverwrite = true, preCapturedSnapshot = snap,
                        expectedRemoteValidator = "W/\"weak-only\""
                    ).getOrThrow()
                }
                assertTrue(weakOutcome is WebDavUploadOutcome.Conflict)

                // 3) 404 on validator recheck enforces If-None-Match: *
                headMode.set("missing")
                val missingOutcome = runBlocking {
                    WebDavSyncClient.uploadEncryptedSnapshot(
                        ctx, repo, cfg, forceOverwrite = true, preCapturedSnapshot = snap,
                        expectedRemoteValidator = lastModValue
                    ).getOrThrow()
                }
                assertTrue(missingOutcome is WebDavUploadOutcome.Success)
                assertEquals("*", lastPutIfNoneMatch.get())

                // 4) Redirect-bound Conflict captures resolvedUrl and detects route shift A -> B
                headMode.set("redirect_a")
                val initialConflict = runBlocking {
                    WebDavSyncClient.uploadEncryptedSnapshot(ctx, repo, cfg, preCapturedSnapshot = snap).getOrThrow()
                } as WebDavUploadOutcome.Conflict
                assertTrue(initialConflict.resolvedUrl.endsWith("/dav/node-a/main.enc"))

                headMode.set("redirect_b")
                val routeChanged = runBlocking {
                    WebDavSyncClient.uploadEncryptedSnapshot(
                        ctx, repo, cfg, forceOverwrite = true, preCapturedSnapshot = snap,
                        expectedRemoteEtag = initialConflict.remoteEtag,
                        expectedResolvedUrl = initialConflict.resolvedUrl
                    ).getOrThrow()
                }
                assertTrue(routeChanged is WebDavUploadOutcome.Conflict)

                // 5) Standalone copy rejects primary-equivalent path and aborts redirect onto primary path
                val beforePrimaryPuts = primaryPutCount.get()
                val samePathRes = runBlocking {
                    WebDavSyncClient.uploadEncryptedSnapshot(
                        ctx, repo, cfg, preCapturedSnapshot = snap, overrideRemotePath = "main.enc"
                    )
                }
                assertTrue(samePathRes.isFailure)
                val redirectRes = runBlocking {
                    WebDavSyncClient.uploadEncryptedSnapshot(
                        ctx, repo, cfg, preCapturedSnapshot = snap, overrideRemotePath = "copy-redir.enc"
                    )
                }
                assertTrue(redirectRes.isFailure)
                assertEquals(beforePrimaryPuts, primaryPutCount.get())
            } finally {
                handle.stop()
            }
        }

    @Test
    fun `cr_r1 awaitStashPersistFuture distinguishes queued abort, in-flight wait expiration, and late completion`() {
        val queuedFuture = CompletableFuture<Boolean>()
        val queuedState = AtomicInteger(0)
        assertEquals(false to false, awaitStashPersistFuture(queuedFuture, queuedState, timeoutMs = 5L))
        assertEquals(2, queuedState.get())

        val runningFuture = CompletableFuture<Boolean>()
        val runningState = AtomicInteger(1)
        assertEquals(false to true, awaitStashPersistFuture(runningFuture, runningState, timeoutMs = 5L))
        assertEquals(5, runningState.get())

        val doneOkFuture = CompletableFuture<Boolean>()
        val doneOkState = AtomicInteger(3)
        assertEquals(true to false, awaitStashPersistFuture(doneOkFuture, doneOkState, timeoutMs = 5L))
    }
}
