package com.example.globalminusone

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.agent.AgentSafetyTier
import com.example.globalminusone.data.agent.AgentToolRegistry
import com.example.globalminusone.data.agent.PendingAgentAction
import com.example.globalminusone.data.storage.StashArtifactCleanupCoordinator
import com.example.globalminusone.data.storage.StashWriteOutcome
import com.example.globalminusone.data.storage.TransferStashItem
import com.example.globalminusone.data.storage.TransferStashKind
import com.example.globalminusone.data.storage.TransferStashOperations
import com.example.globalminusone.data.storage.TransferStashStore
import com.example.globalminusone.data.storage.addUriToStashWithResult
import com.example.globalminusone.data.storage.flushTransferStashPersistenceForTest
import com.example.globalminusone.data.storage.resetTransferStashStoreForTest
import com.example.globalminusone.screenassistant.executeCancellableHttpRequest
import com.example.globalminusone.service.embedded.ApplicationWindowRegistration
import com.example.globalminusone.service.embedded.PendingWindowRemovalQueue
import com.example.globalminusone.service.overlay.ScenarioAdjustmentTracker
import com.example.globalminusone.service.overlay.ScenarioDimensionOwnership
import com.example.globalminusone.service.overlay.ScenarioPendingRestore
import com.example.globalminusone.service.overlay.ScenarioRestorePersistence
import com.example.globalminusone.system.agent.SelfAgentActionRunner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

private class R1FakePrefs(
    private val failCommits: AtomicBoolean = AtomicBoolean(false),
    private val onCommit: ((Map<String, Any?>) -> Unit)? = null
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
            onCommit?.invoke(pending)
            if (failCommits.get()) return false
            applySync()
            return true
        }
        override fun apply() { if (!failCommits.get()) applySync() }
        private fun applySync() {
            if (clearAll) map.clear()
            removals.forEach { map.remove(it) }
            pending.forEach { (k, v) -> if (v == null) map.remove(k) else map[k] = v }
        }
    }
}

private class R1FakeContext(
    private val rootDir: File,
    private val prefsFactory: (String) -> SharedPreferences
) : ContextWrapper(null) {
    private val prefsMap = ConcurrentHashMap<String, SharedPreferences>()
    override fun getApplicationContext(): Context = this
    override fun getFilesDir(): File = rootDir
    override fun getPackageName(): String = "com.example.globalminusone"
    override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences =
        prefsMap.getOrPut(name ?: "default") { prefsFactory(name ?: "default") }
}

class V2340CodeRabbitR1RegressionTest {

    @After
    fun tearDown() {
        resetTransferStashStoreForTest()
    }

    private fun readAppSource(relPath: String): String {
        val normalized = relPath.trimStart('/')
        val candidates = listOf(File(normalized), File("app", normalized))
        return candidates.firstOrNull { it.isFile }?.readText()
            ?: error("Source file not found from cwd=${File(".").absolutePath}: $relPath")
    }

    @Test
    fun `r1_stash setAutoExpireDays does not overwrite concurrent remove during commit`() {
        val dir = Files.createTempDirectory("cr_r1_expire_").toFile()
        try {
            resetTransferStashStoreForTest()
            val nowMs = System.currentTimeMillis()
            val twoDaysMs = 2L * 86_400_000L
            val expiredItem = TransferStashItem(
                id = "old_a", kind = TransferStashKind.TEXT, title = "old",
                textPayload = "A", createdAtMs = nowMs - twoDaysMs - 10_000L
            )
            val recentItem = TransferStashItem(
                id = "new_b", kind = TransferStashKind.TEXT, title = "new",
                textPayload = "B", createdAtMs = nowMs - 1_000L
            )
            val expireCommitEntered = CountDownLatch(1)
            val releaseExpireCommit = CountDownLatch(1)
            val hookEnabled = AtomicBoolean(false)
            val stashPrefs = R1FakePrefs(onCommit = {
                if (hookEnabled.get() && Thread.currentThread().stackTrace.any {
                        it.methodName.contains("commitAutoExpireDaysOnExecutor")
                    }
                ) {
                    expireCommitEntered.countDown()
                    releaseExpireCommit.await(5, TimeUnit.SECONDS)
                }
            })
            stashPrefs.edit().putString("items_json", TransferStashOperations.encode(listOf(expiredItem, recentItem))).commit()
            hookEnabled.set(true)
            val ctx = R1FakeContext(dir) { name -> if (name == "gmo_transfer_stash_v1") stashPrefs else R1FakePrefs() }
            TransferStashStore.ensureLoaded(ctx, nowMs)
            assertEquals(setOf("old_a", "new_b"), TransferStashStore.items.value.map { it.id }.toSet())

            TransferStashStore.setAutoExpireDays(ctx, 1)
            assertTrue(expireCommitEntered.await(5, TimeUnit.SECONDS))
            // Concurrent edit removes recentItem while expire commit is still in flight.
            TransferStashStore.remove(ctx, "new_b")
            assertFalse(TransferStashStore.items.value.any { it.id == "new_b" })
            releaseExpireCommit.countDown()
            flushTransferStashPersistenceForTest()
            flushTransferStashPersistenceForTest()

            // B must NEVER be resurrected; A must also be expired once repruned against 1-day policy.
            assertEquals(1, TransferStashStore.autoExpireDays.value)
            assertTrue(TransferStashStore.items.value.isEmpty())
            resetTransferStashStoreForTest()
            TransferStashStore.ensureLoaded(ctx, System.currentTimeMillis())
            assertTrue(TransferStashStore.items.value.isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `r1_stash retains dropped cache cleanup records across superseded saveItems calls`() {
        val dir = Files.createTempDirectory("cr_r1_superseded_").toFile()
        try {
            resetTransferStashStoreForTest()
            val gateCommit = AtomicBoolean(false)
            val firstEntered = CountDownLatch(1)
            val releaseFirst = CountDownLatch(1)
            val gatedPrefs = R1FakePrefs(onCommit = {
                if (gateCommit.compareAndSet(true, false)) {
                    firstEntered.countDown()
                    releaseFirst.await(5, TimeUnit.SECONDS)
                }
            })
            val ctx = R1FakeContext(dir) { name -> if (name == "gmo_transfer_stash_v1") gatedPrefs else R1FakePrefs() }
            TransferStashStore.ensureLoaded(ctx, 1_000L)
            val cacheDir = TransferStashStore.stashCacheDir(ctx)
            val fileA = File(cacheDir, "a.bin").apply { writeBytes(byteArrayOf(1, 2)) }
            val fileB = File(cacheDir, "b.bin").apply { writeBytes(byteArrayOf(3, 4)) }
            assertEquals(StashWriteOutcome.SAVED, addUriToStashWithResult(ctx, "content://a", "A", localCachePath = fileA.absolutePath))
            assertEquals(StashWriteOutcome.SAVED, addUriToStashWithResult(ctx, "content://b", "B", localCachePath = fileB.absolutePath))
            flushTransferStashPersistenceForTest()
            val items = TransferStashStore.items.value
            val idA = items.first { it.localCachePath == fileA.absolutePath }.id
            val idB = items.first { it.localCachePath == fileB.absolutePath }.id

            // Hold executor busy on an unrelated burn-after-read write so both removes queue behind it.
            gateCommit.set(true)
            TransferStashStore.setBurnAfterRead(ctx, true)
            assertTrue(firstEntered.await(5, TimeUnit.SECONDS))

            // Both removes supersede seq on main while executor is blocked.
            TransferStashStore.remove(ctx, idA)
            TransferStashStore.remove(ctx, idB)
            releaseFirst.countDown()
            flushTransferStashPersistenceForTest()

            assertFalse("First dropped cache file must not leak", fileA.exists())
            assertFalse("Second dropped cache file must not leak", fileB.exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `r1_translate executeCancellableHttpRequest disconnects immediately on coroutine cancellation`() = runBlocking {
        val blockingEntered = CountDownLatch(1)
        val disconnected = AtomicBoolean(false)
        val conn = object : HttpURLConnection(URL("https://example.com/translate")) {
            override fun connect() = Unit
            override fun usingProxy() = false
            override fun disconnect() {
                disconnected.set(true)
            }
            override fun getResponseCode(): Int = 200
            override fun getInputStream(): InputStream = object : ByteArrayInputStream(ByteArray(0)) {
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    blockingEntered.countDown()
                    while (!disconnected.get()) {
                        Thread.sleep(10)
                    }
                    throw IOException("Socket closed on disconnect")
                }
            }
        }
        val job = launch(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) {
            executeCancellableHttpRequest(
                url = "https://example.com/translate",
                method = "GET",
                headers = emptyMap(),
                connectMs = 1000,
                readMs = 1000,
                connectionOpener = { conn }
            )
        }
        assertTrue(blockingEntered.await(5, TimeUnit.SECONDS))
        job.cancel(CancellationException("user cancelled"))
        job.join()
        assertTrue("conn.disconnect() must be triggered on cancellation", disconnected.get())
    }

    @Test
    fun `r1_embedded PendingWindowRemovalQueue cancels queued removal when window is shown again`() {
        val reg = ApplicationWindowRegistration()
        reg.show(add = {}, update = {})
        val queue = PendingWindowRemovalQueue()
        val failNextRemove = AtomicBoolean(true)
        val removeCalls = AtomicInteger(0)

        assertFalse(queue.enqueueOrRemove(reg, remove = {
            removeCalls.incrementAndGet()
            if (failNextRemove.get()) error("transient wm failure")
        }))
        assertEquals(1, queue.pendingCount())
        assertTrue(reg.registered)

        // Window is minimized/shown again before drain runs.
        reg.show(add = { error("already registered") }, update = {})
        failNextRemove.set(false)
        assertEquals(0, queue.drain())
        assertEquals(0, queue.pendingCount())
        assertTrue("Reshown registration must remain active", reg.registered)
        assertEquals(1, removeCalls.get())
    }

    @Test
    fun `r1_scenario write-ahead preserves previousApplied across rule transition crashes`() {
        val savedStates = mutableListOf<ScenarioPendingRestore>()
        var currentPersisted: ScenarioPendingRestore? = null
        val store = object : ScenarioRestorePersistence {
            override fun save(snapshot: ScenarioPendingRestore) { saveSync(snapshot) }
            override fun saveSync(snapshot: ScenarioPendingRestore): Boolean {
                currentPersisted = snapshot
                savedStates += snapshot
                return true
            }
            override fun load(): ScenarioPendingRestore? = currentPersisted
            override fun clear() { clearSync() }
            override fun clearSync(): Boolean { currentPersisted = null; return true }
        }
        val tracker = ScenarioAdjustmentTracker(store)
        var vol = 20
        tracker.apply("com.a", 40, -1, { vol }, { vol = it; true }, { 50 }, { true })
        assertEquals(40, vol)

        // Transition to 60 aborts BEFORE write(60) takes effect (process dies with vol=40 on system).
        tracker.apply("com.b", 60, -1, { vol }, { false }, { 50 }, { true })
        val writeAhead = savedStates.last { it.volume?.lastRequested == 60 }
        assertEquals(20, writeAhead.volume?.baseline)
        assertEquals(40, writeAhead.volume?.lastApplied)
        assertEquals(60, writeAhead.volume?.transitionTarget)

        // Restart recovery with vol=40 (crash before hardware write) restores baseline 20.
        val crashBeforeWriteStore = object : ScenarioRestorePersistence {
            override fun save(snapshot: ScenarioPendingRestore) { saveSync(snapshot) }
            override fun saveSync(snapshot: ScenarioPendingRestore): Boolean = true
            override fun load(): ScenarioPendingRestore? = writeAhead
            override fun clear() = Unit
        }
        var volBefore = 40
        assertTrue(ScenarioAdjustmentTracker(crashBeforeWriteStore).recoverPendingOnStartup(
            { volBefore }, { volBefore = it; true }, { 50 }, { true }
        ))
        assertEquals(20, volBefore)

        // Restart recovery with vol=60 (crash after hardware write, before steady sync) also restores 20.
        var volAfter = 60
        assertTrue(ScenarioAdjustmentTracker(crashBeforeWriteStore).recoverPendingOnStartup(
            { volAfter }, { volAfter = it; true }, { 50 }, { true }
        ))
        assertEquals(20, volAfter)
    }

    @Test
    fun `r1_agent clear_unpinned retains undo snapshot when clipboard cleared before stash failure`() = runBlocking {
        val dir = Files.createTempDirectory("cr_r1_agent_undo_").toFile()
        try {
            resetTransferStashStoreForTest()
            val repoPrefs = R1FakePrefs(failCommits = AtomicBoolean(false))
            val stashFail = AtomicBoolean(false)
            val ctx = R1FakeContext(dir) { name ->
                if (name == "gmo_transfer_stash_v1") R1FakePrefs(failCommits = stashFail) else R1FakePrefs()
            }
            TransferStashStore.ensureLoaded(ctx, 1_000L)
            assertEquals(StashWriteOutcome.SAVED, addUriToStashWithResult(ctx, "content://k", "K"))
            flushTransferStashPersistenceForTest()

            val repo = MinusOneRepository(repoPrefs)
            repo.recordClipboardText("must-undo-clipboard")
            val beforeClipboard = repo.state.value.clipboardHistory.map { it.text }
            assertTrue(beforeClipboard.contains("must-undo-clipboard"))

            // Clipboard clears via repoPrefs (succeeds), then stash clear fails commit via stashFail=true.
            stashFail.set(true)
            val action = PendingAgentAction(
                actionId = "c1", toolName = AgentToolRegistry.TOOL_MANAGE_CONTENT,
                title = "清空未置顶", summary = "清空", tier = AgentSafetyTier.WRITE_CONFIRM,
                argumentsJson = """{"operation":"clear_unpinned"}"""
            )
            val commit = SelfAgentActionRunner.executeConfirmedBatch(ctx, repo, listOf(action)) { false }
            assertEquals(0, commit.succeededCount)
            assertFalse(repo.state.value.clipboardHistory.any { it.text == "must-undo-clipboard" })
            assertTrue(repo.state.value.clipboardHistory.all { it.pinned })
            val undoSnap = commit.undoSnapshot
            assertNotNull("Partial clipboard mutation must retain undo snapshot", undoSnap)

            stashFail.set(false)
            val undoRes = SelfAgentActionRunner.undoSnapshot(ctx, repo, undoSnap!!)
            assertTrue(undoRes.isSuccess)
            assertEquals(beforeClipboard, repo.state.value.clipboardHistory.map { it.text })
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `r1_preview PdfFilePreview disposes previous bitmap on composition exit rather than mid-render`() {
        val src = readAppSource("src/main/java/com/example/globalminusone/ui/panel/file/FileRichPreview.kt")
        val fnIdx = src.indexOf("internal fun PdfFilePreview(")
        assertTrue(fnIdx >= 0)
        val fnBody = src.substring(fnIdx, src.indexOf("internal fun MediaFilePreview("))
        assertFalse("Old synchronous releasePdfBitmap must be removed", fnBody.contains("releasePdfBitmap"))
        assertTrue(fnBody.contains("key(activeBitmap)"))
        assertTrue(fnBody.contains("DisposableEffect(activeBitmap)"))
        assertTrue(fnBody.contains("mainHandler.post"))
    }

    @Test
    fun `r2_stash expire finalizer preserves concurrent in-flight sync addText`() {
        val dir = Files.createTempDirectory("cr_r2_sync_expire_").toFile()
        try {
            resetTransferStashStoreForTest()
            val nowMs = System.currentTimeMillis()
            val expiredItem = TransferStashItem(
                id = "old_a", kind = TransferStashKind.TEXT, title = "old",
                textPayload = "A", createdAtMs = nowMs - 3L * 86_400_000L
            )
            val expireCommitEntered = CountDownLatch(1)
            val releaseExpireCommit = CountDownLatch(1)
            val hookEnabled = AtomicBoolean(false)
            val stashPrefs = R1FakePrefs(onCommit = {
                if (hookEnabled.get() && Thread.currentThread().stackTrace.any {
                        it.methodName.contains("commitAutoExpireDaysOnExecutor")
                    }
                ) {
                    expireCommitEntered.countDown()
                    releaseExpireCommit.await(5, TimeUnit.SECONDS)
                }
            })
            stashPrefs.edit().putString("items_json", TransferStashOperations.encode(listOf(expiredItem))).commit()
            hookEnabled.set(true)
            val ctx = R1FakeContext(dir) { name -> if (name == "gmo_transfer_stash_v1") stashPrefs else R1FakePrefs() }
            TransferStashStore.ensureLoaded(ctx, nowMs)

            TransferStashStore.setAutoExpireDays(ctx, 1)
            assertTrue(expireCommitEntered.await(5, TimeUnit.SECONDS))

            val addResult = AtomicBoolean(false)
            val syncAddThread = Thread {
                addResult.set(TransferStashStore.addText(ctx, "B"))
            }.apply { start() }
            // Wait deterministically until sync addText reaches awaitStashPersistFuture (TIMED_WAITING on future.get).
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
            while (syncAddThread.state != Thread.State.TIMED_WAITING && System.nanoTime() < deadline) {
                Thread.sleep(2)
            }
            assertEquals(Thread.State.TIMED_WAITING, syncAddThread.state)

            releaseExpireCommit.countDown()
            syncAddThread.join(5_000)
            flushTransferStashPersistenceForTest()

            assertTrue(addResult.get())
            assertEquals(1, TransferStashStore.autoExpireDays.value)
            assertEquals(listOf("B"), TransferStashStore.items.value.map { it.textPayload })
            resetTransferStashStoreForTest()
            TransferStashStore.ensureLoaded(ctx, System.currentTimeMillis())
            assertEquals(listOf("B"), TransferStashStore.items.value.map { it.textPayload })
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `r2_cleanup runCleanupPass skips uncommitted future removals by maxCommittedSeq`() {
        val dir = Files.createTempDirectory("cr_r2_cleanup_seq_").toFile()
        try {
            resetTransferStashStoreForTest()
            val prefs = R1FakePrefs()
            val ctx = R1FakeContext(dir) { prefs }
            val cacheDir = TransferStashStore.stashCacheDir(ctx)
            val fileA = File(cacheDir, "committed.bin").apply { writeBytes(byteArrayOf(1, 2)) }
            val fileB = File(cacheDir, "uncommitted.bin").apply { writeBytes(byteArrayOf(3, 4)) }
            val itemA = TransferStashItem("a1", TransferStashKind.URI, "A", uriString = "content://a", localCachePath = fileA.absolutePath)
            val itemB = TransferStashItem("b2", TransferStashKind.URI, "B", uriString = "content://b", localCachePath = fileB.absolutePath)

            StashArtifactCleanupCoordinator.mergePending(listOf(itemA), droppedAtSeq = 1L)
            StashArtifactCleanupCoordinator.mergePending(listOf(itemB), droppedAtSeq = 2L)

            StashArtifactCleanupCoordinator.runCleanupPass(
                appContext = ctx,
                prefs = prefs,
                remaining = listOf(itemB),
                maxCommittedSeq = 1L
            )

            assertFalse("Committed removal A cache must be deleted", fileA.exists())
            assertTrue("Uncommitted removal B cache must remain untouched", fileB.exists())
            assertEquals(listOf("b2"), StashArtifactCleanupCoordinator.snapshotPendingUpTo(2L).map { it.id })
            assertEquals(null, prefs.getString("pending_cleanup_json", null))
        } finally {
            dir.deleteRecursively()
        }
    }
}
