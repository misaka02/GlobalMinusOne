package com.example.globalminusone.data

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import com.example.globalminusone.browser.EmbeddedResizePolicy
import com.example.globalminusone.browser.parseManifestBoolean
import com.example.globalminusone.data.AppLaunchMode
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.data.agent.AgentSafetyTier
import com.example.globalminusone.data.agent.AgentToolRegistry
import com.example.globalminusone.data.agent.AppSettingsDictionary
import com.example.globalminusone.data.agent.PendingAgentAction
import com.example.globalminusone.data.backup.BackupManifest
import com.example.globalminusone.data.backup.BackupRecoveryCleanup
import com.example.globalminusone.data.backup.NativeBackupCodec
import com.example.globalminusone.data.backup.RestoreTransactionJournal
import com.example.globalminusone.data.backup.WebDavSyncCredentialsStore
import com.example.globalminusone.data.backup.resetWebDavFlagMirrorForTest
import com.example.globalminusone.data.storage.ConfigurationStore
import com.example.globalminusone.data.storage.StashSharePolicy
import com.example.globalminusone.data.storage.TransferStashItem
import com.example.globalminusone.data.storage.TransferStashKind
import com.example.globalminusone.data.storage.TransferStashOperations
import com.example.globalminusone.data.storage.TransferStashStore
import com.example.globalminusone.data.storage.addTextToStashWithResult
import com.example.globalminusone.data.storage.addUriToStashWithResult
import com.example.globalminusone.data.storage.clearUnpinnedStashSynchronously
import com.example.globalminusone.data.storage.flushTransferStashPersistenceForTest
import com.example.globalminusone.data.storage.resetTransferStashStoreForTest
import com.example.globalminusone.system.agent.SelfAgentActionRunner
import com.example.globalminusone.system.agent.SelfAgentLayoutInspector
import com.example.globalminusone.system.agent.SelfAgentMutationExecutors
import com.example.globalminusone.system.file.BrowserLocation
import com.example.globalminusone.system.file.FileAccessLaunchGuard
import com.example.globalminusone.ui.panel.file.FileBrowserDirectoryState
import java.io.File
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

private class Wave7FakePrefs(
    private val failCommits: AtomicBoolean = AtomicBoolean(false),
    private val throwOnApply: AtomicBoolean = AtomicBoolean(false)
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
            if (throwOnApply.get()) throw IllegalStateException("simulated apply failure")
            if (!failCommits.get()) applySync()
        }
        private fun applySync() {
            if (clearAll) map.clear()
            removals.forEach { map.remove(it) }
            pending.forEach { (k, v) -> if (v == null) map.remove(k) else map[k] = v }
        }
    }
}

private class Wave7FakeContext(
    private val rootDir: File,
    private val prefsMap: ConcurrentHashMap<String, SharedPreferences> = ConcurrentHashMap(),
    private val failCommits: AtomicBoolean = AtomicBoolean(false)
) : ContextWrapper(null) {
    override fun getApplicationContext(): Context = this
    override fun getFilesDir(): File = rootDir
    override fun getPackageName(): String = "com.example.globalminusone"
    override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences =
        prefsMap.getOrPut(name ?: "default") { Wave7FakePrefs(failCommits) }
}

class FileStashBackupAndFloatingWindowTest {

    @After
    fun tearDown() {
        resetTransferStashStoreForTest()
        resetWebDavFlagMirrorForTest()
        FileAccessLaunchGuard.resetForTest()
    }

    @Test
    fun `floating window manifest boolean parsing and agent appLaunchMode wiring`() {
        assertEquals(true, parseManifestBoolean("true"))
        assertEquals(true, parseManifestBoolean("-1"))
        assertEquals(false, parseManifestBoolean("false"))
        assertEquals(false, parseManifestBoolean("0"))
        assertEquals(null, parseManifestBoolean("@bool/foo"))
        assertTrue(EmbeddedResizePolicy.resizable(34, null, null))

        val layoutTool = AgentToolRegistry.specs.first { it.name == AgentToolRegistry.TOOL_UPDATE_LAYOUT }
        val props = layoutTool.parametersSchema["properties"]?.jsonObject.orEmpty()
        assertTrue("appLaunchMode" in props)
        assertTrue(AppSettingsDictionary.entries.any { it.key == "appLaunchMode" })

        val dir = Files.createTempDirectory("w7_agent_float_").toFile()
        try {
            val prefs = Wave7FakePrefs()
            val repo = MinusOneRepository(prefs)
            val addArgs = Json.parseToJsonElement(
                """{"operation":"add_card","componentType":"APP_ICON","packageName":"com.test.app","appLaunchMode":"FLOATING"}"""
            ).jsonObject
            SelfAgentMutationExecutors.applyLayoutMutation(repo, addArgs)
            val added = repo.state.value.pages.first().components.last { it.type == ComponentType.APP_ICON }
            assertEquals(AppLaunchMode.FLOATING, added.appLaunchMode)

            val inspected = SelfAgentLayoutInspector.inspectPanelStructure(Wave7FakeContext(dir), repo, JsonObject(emptyMap()))
            assertTrue(inspected.contains("\"appLaunchMode\":\"FLOATING\""))

            val updateArgs = Json.parseToJsonElement(
                """{"operation":"update_card","cardId":"${added.id}","appLaunchMode":"NORMAL"}"""
            ).jsonObject
            SelfAgentMutationExecutors.applyLayoutMutation(repo, updateArgs)
            val updated = repo.state.value.pages.first().components.first { it.id == added.id }
            assertEquals(AppLaunchMode.NORMAL, updated.appLaunchMode)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `a026 FileBrowserDirectoryState runs IO off caller dispatcher and publishes on caller`() = runBlocking {
        val ioExec = Executors.newSingleThreadExecutor { Thread(it, "w7-test-io") }
        val mainExec = Executors.newSingleThreadExecutor { Thread(it, "w7-test-main") }
        try {
            val ioDisp = ioExec.asCoroutineDispatcher()
            val mainDisp = mainExec.asCoroutineDispatcher()
            val dirState = FileBrowserDirectoryState(ioDispatcher = ioDisp, computeDispatcher = ioDisp)
            val loadThreads = mutableListOf<String>()
            runBlocking(mainDisp) {
                dirState.load(
                    current = BrowserLocation(title = "tmp", path = "/tmp"),
                    cached = { loadThreads.add(Thread.currentThread().name); null },
                    fresh = { false },
                    list = { loadThreads.add(Thread.currentThread().name); emptyList() },
                    invalidateCache = { },
                    filterCached = { it }
                )
            }
            assertTrue(loadThreads.isNotEmpty())
            assertTrue(loadThreads.all { it.startsWith("w7-test-io") })
            assertFalse(dirState.loading.value)
        } finally {
            ioExec.shutdownNow()
            mainExec.shutdownNow()
        }
    }

    @Test
    fun `a096 FileAccessLaunchGuard debounces rapid repeat launches cleanly`() {
        FileAccessLaunchGuard.resetForTest()
        assertTrue(FileAccessLaunchGuard.tryAcquire(1_000_000_000L))
        assertFalse(FileAccessLaunchGuard.tryAcquire(1_200_000_000L))
        assertTrue(FileAccessLaunchGuard.tryAcquire(1_700_000_000L))
    }

    @Test
    fun `r13_08 MinusOneRepository and SelfAgentActionRunner report save rejections`() = runBlocking {
        val dir = Files.createTempDirectory("w7_agent_fail_").toFile()
        try {
            val failCommits = AtomicBoolean(false)
            val throwOnApply = AtomicBoolean(false)
            val prefs = Wave7FakePrefs(failCommits, throwOnApply)
            val repo = MinusOneRepository(prefs)
            assertTrue(repo.updateNoteText(""))
            assertTrue(repo.appendNoteText("line1"))
            assertTrue(repo.appendNoteText("line2"))
            assertEquals("line1\nline2", repo.state.value.noteText)

            failCommits.set(true)
            throwOnApply.set(true)
            assertFalse(repo.appendNoteText("line3"))
            assertFalse(repo.addTodo("task"))
            val res = SelfAgentActionRunner.executeConfirmedBatch(
                context = Wave7FakeContext(dir, failCommits = failCommits),
                repository = repo,
                actions = listOf(
                    PendingAgentAction("a1", AgentToolRegistry.TOOL_MANAGE_CONTENT, "t", "s", AgentSafetyTier.WRITE_CONFIRM, """{"operation":"append_note","text":"bad"}"""),
                    PendingAgentAction("a2", AgentToolRegistry.TOOL_MANAGE_CONTENT, "t", "s", AgentSafetyTier.WRITE_CONFIRM, """{"operation":"clear_unpinned"}""")
                ),
                onOpenPanelPod = { false }
            )
            assertEquals(0, res.succeededCount)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `r14_07 r14_08 and r8_08 stash permission ownership, pending cleanup persistence, and atomic expire`() {
        val dir = Files.createTempDirectory("w7_stash_").toFile()
        try {
            val ownAuth = "com.example.globalminusone.files"
            val unowned = TransferStashItem("u1", TransferStashKind.URI, "ext", uriString = "content://ext/1", ownsPersistableUriGrant = false)
            val owned = TransferStashItem("u2", TransferStashKind.URI, "ext2", uriString = "content://ext/2", ownsPersistableUriGrant = true)
            assertFalse(StashSharePolicy.shouldReleaseExternalUriPermission(unowned, emptyList(), ownAuth, "ext"))
            assertTrue(StashSharePolicy.shouldReleaseExternalUriPermission(owned, emptyList(), ownAuth, "ext"))
            assertFalse(StashSharePolicy.shouldReleaseExternalUriPermission(owned, listOf(owned), ownAuth, "ext"))

            val failCommits = AtomicBoolean(false)
            val ctx = Wave7FakeContext(dir, failCommits = failCommits)
            TransferStashStore.ensureLoaded(ctx, 1_000L)
            val cacheDir = TransferStashStore.stashCacheDir(ctx)
            val lockedFile = File(cacheDir, "orphan.png").apply { writeBytes(byteArrayOf(1, 2)) }
            val prefs = ctx.getSharedPreferences("gmo_transfer_stash_v1", Context.MODE_PRIVATE)
            prefs.edit().putString(
                "pending_cleanup_json",
                TransferStashOperations.encode(listOf(TransferStashItem("p1", TransferStashKind.URI, "o", localCachePath = lockedFile.absolutePath)))
            ).commit()
            resetTransferStashStoreForTest()
            TransferStashStore.ensureLoaded(ctx, 2_000L)
            flushTransferStashPersistenceForTest()
            assertFalse(lockedFile.exists())

            assertTrue(addTextToStashWithResult(ctx, "expire-test") == com.example.globalminusone.data.storage.StashWriteOutcome.SAVED)
            assertTrue(addUriToStashWithResult(ctx, "content://other/doc", "doc", ownsPersistableUriGrant = false) == com.example.globalminusone.data.storage.StashWriteOutcome.SAVED)
            failCommits.set(true)
            TransferStashStore.setAutoExpireDays(ctx, 1)
            flushTransferStashPersistenceForTest()
            assertEquals(7, TransferStashStore.autoExpireDays.value)
            assertEquals(2, TransferStashStore.items.value.size)

            failCommits.set(false)
            TransferStashStore.setAutoExpireDays(ctx, 1)
            flushTransferStashPersistenceForTest()
            assertEquals(1, TransferStashStore.autoExpireDays.value)
            assertTrue(clearUnpinnedStashSynchronously(ctx))
            assertTrue(TransferStashStore.items.value.isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `r10_03 and r23_04 reject manifestless or tampered zips and empty or unrelated JSON`() {
        val dir = Files.createTempDirectory("w7_codec_").toFile()
        try {
            val noManifest = File(dir, "before-nomanifest.zip")
            val cfgBytes = """{"state":{}}""".toByteArray(Charsets.UTF_8)
            ZipOutputStream(noManifest.outputStream()).use { zos ->
                zos.putNextEntry(ZipEntry("configuration.json")); zos.write(cfgBytes); zos.closeEntry()
            }
            assertFalse(BackupRecoveryCleanup.isReadableRecoveryZip(noManifest))

            val assetBytes = byteArrayOf(1, 2, 3, 4)
            val assetPath = "assets/${NativeBackupCodec.sha256(assetBytes)}.bin"
            val manifestBytes = NativeBackupCodec.json.encodeToString(
                BackupManifest.serializer(),
                BackupManifest(hashes = mapOf("configuration.json" to NativeBackupCodec.sha256(cfgBytes), assetPath to NativeBackupCodec.sha256(assetBytes)))
            ).toByteArray(Charsets.UTF_8)
            val tamperedAsset = File(dir, "before-badasset.zip")
            ZipOutputStream(tamperedAsset.outputStream()).use { zos ->
                zos.putNextEntry(ZipEntry("manifest.json")); zos.write(manifestBytes); zos.closeEntry()
                zos.putNextEntry(ZipEntry("configuration.json")); zos.write(cfgBytes); zos.closeEntry()
                zos.putNextEntry(ZipEntry(assetPath)); zos.write(byteArrayOf(9, 9, 9, 9)); zos.closeEntry()
            }
            assertFalse(BackupRecoveryCleanup.isReadableRecoveryZip(tamperedAsset))

            assertThrows(IllegalArgumentException::class.java) {
                NativeBackupCodec.readCompatible("{}".byteInputStream(), emptyMap(), emptyMap())
            }
            assertThrows(IllegalArgumentException::class.java) {
                NativeBackupCodec.readCompatible("""{"foo":"bar"}""".byteInputStream(), emptyMap(), emptyMap())
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `r8_04 markPendingAutoSync clears cache on commit failure and respects generation`() {
        val dir = Files.createTempDirectory("w7_webdav_").toFile()
        try {
            val failCommits = AtomicBoolean(true)
            val ctx = Wave7FakeContext(dir, failCommits = failCommits)
            val gen = WebDavSyncCredentialsStore.currentConfigGeneration
            val latch = CountDownLatch(1)
            var result = true
            WebDavSyncCredentialsStore.markPendingAutoSync(ctx, true, expectedGeneration = gen) { ok ->
                result = ok
                latch.countDown()
            }
            assertTrue(latch.await(3, TimeUnit.SECONDS))
            assertFalse(result)
            assertFalse(WebDavSyncCredentialsStore.isPendingAutoSync(ctx))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `r8_06 and r8_07 corrupt journal surfaces unresolved and blocks zip pruning`() {
        val dir = Files.createTempDirectory("w7_journal_").toFile()
        try {
            val recoveryDir = File(dir, "native-backup-recovery").apply { mkdirs() }
            val zip1 = File(recoveryDir, "before-1.zip").apply { writeBytes(byteArrayOf(1, 2)) }
            val zip2 = File(recoveryDir, "before-2.zip").apply { writeBytes(byteArrayOf(3, 4)) }
            val corruptJournal = File(recoveryDir, "restore-tx-corrupt.journal").apply { writeText("{broken") }

            val unresolved = RestoreTransactionJournal.listUnresolved(dir)
            assertEquals(1, unresolved.size)
            assertEquals(RestoreTransactionJournal.PHASE_CORRUPT_JOURNAL, unresolved.first().phase)

            BackupRecoveryCleanup.pruneOldRecoveryZips(dir, keepCount = 1)
            assertTrue(zip1.isFile && zip2.isFile)

            assertFalse(RestoreTransactionJournal.dismissUnresolved(dir, "non-existent"))
            assertTrue(RestoreTransactionJournal.dismissUnresolved(dir, corruptJournal.name))
            assertFalse(corruptJournal.exists())
            assertTrue(RestoreTransactionJournal.listUnresolved(dir).isEmpty())

            val validTx = RestoreTransactionJournal.begin(dir, zip2.name, "asset")
            assertTrue(RestoreTransactionJournal.completeAndClear(dir, validTx.txId))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `r8_20 ConfigurationStore registers widget ids before flushAsync observes revision`() {
        val dir = Files.createTempDirectory("w7_cfgstore_").toFile()
        try {
            val prefs = Wave7FakePrefs()
            val file = File(dir, "state_v5.json")
            val committed = CountDownLatch(1)
            val store = ConfigurationStore(
                prefs = prefs,
                stateFile = file,
                debounceMs = 0L,
                onDiskRevisionCommitted = { committed.countDown() }
            )
            store.loadInitialState()
            val widgetState = GlobalMinusOneState(
                pages = listOf(
                    PageConfig(
                        id = "p1",
                        name = "P1",
                        components = listOf(
                            ComponentItem(
                                type = ComponentType.APP_WIDGET,
                                widgetId = 42
                            )
                        )
                    )
                )
            )
            store.accept(widgetState, flushSync = false).getOrThrow()
            store.flushAsync()
            assertTrue(committed.await(5, TimeUnit.SECONDS))
            assertEquals(setOf(42), store.diskWidgetSnapshot.committedWidgetIds)
            assertTrue(store.flushBlocking())
        } finally {
            dir.deleteRecursively()
        }
    }
}
