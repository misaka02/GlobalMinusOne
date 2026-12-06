package com.example.globalminusone

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.os.Build
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.TriggerPosition
import com.example.globalminusone.data.TriggerSide
import com.example.globalminusone.data.agent.AgentChatUiMessage
import com.example.globalminusone.data.agent.AgentMessageRole
import com.example.globalminusone.data.ai.AiModelPoolConfig
import com.example.globalminusone.data.ai.AiProviderProfile
import com.example.globalminusone.data.customcard.DeclarativeAction
import com.example.globalminusone.data.policy.TriggerPauseClock
import com.example.globalminusone.screenassistant.ScreenCaptureHub
import com.example.globalminusone.service.overlay.SecondSlideGuard
import com.example.globalminusone.service.overlay.SecondSlideStrokeResult
import com.example.globalminusone.service.overlay.TileCollapseStrategy
import com.example.globalminusone.service.overlay.WidgetAuthorizationGuard
import com.example.globalminusone.service.overlay.WidgetLifecycleReconciler
import com.example.globalminusone.service.overlay.resolveTileCollapseStrategy
import com.example.globalminusone.system.agent.POD_TARGET_FILE_BROWSER
import com.example.globalminusone.system.agent.SelfAgentOrchestrator
import com.example.globalminusone.system.ai.AiModelPoolStore
import com.example.globalminusone.system.file.BrowserEntry
import com.example.globalminusone.system.file.BrowserLocation
import com.example.globalminusone.system.file.FileManagerConditionalOps
import com.example.globalminusone.system.file.FileManagerTransferHelper
import com.example.globalminusone.system.file.MAX_EDIT_TEXT_BYTES
import com.example.globalminusone.system.file.textFingerprint
import com.example.globalminusone.ui.panel.PanelActions
import com.example.globalminusone.ui.panel.PanelPalette
import com.example.globalminusone.ui.panel.agent.PodDispatchStatus
import com.example.globalminusone.ui.panel.agent.dispatchAgentPanelPodDetailed
import com.example.globalminusone.ui.panel.customcard.CustomCardSlotState
import com.example.globalminusone.ui.panel.customcard.DeclarativeLifecycleCoordinator
import com.example.globalminusone.ui.panel.customcard.MountLifecycleState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedWriter
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.Writer
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

private class Wave1MemoryPrefs(initial: Map<String, Any?> = emptyMap()) : SharedPreferences {
    private val map = ConcurrentHashMap<String, Any?>(initial)
    override fun getAll(): MutableMap<String, *> = HashMap(map)
    override fun getString(key: String?, defValue: String?): String? = (map[key] as? String) ?: defValue
    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
        (map[key] as? Set<String>)?.toMutableSet() ?: defValues
    override fun getInt(key: String?, defValue: Int): Int = (map[key] as? Int) ?: defValue
    override fun getLong(key: String?, defValue: Long): Long = (map[key] as? Number)?.toLong() ?: defValue
    override fun getFloat(key: String?, defValue: Float): Float = (map[key] as? Float) ?: defValue
    override fun getBoolean(key: String?, defValue: Boolean): Boolean = (map[key] as? Boolean) ?: defValue
    override fun contains(key: String?): Boolean = key != null && map.containsKey(key)
    override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
        private val pending = LinkedHashMap<String, Any?>()
        private val removals = HashSet<String>()
        private var cleared = false
        override fun putString(key: String?, value: String?) = apply { if (key != null) pending[key] = value }
        override fun putStringSet(key: String?, values: MutableSet<String>?) =
            apply { if (key != null) pending[key] = values?.toSet() }
        override fun putInt(key: String?, value: Int) = apply { if (key != null) pending[key] = value }
        override fun putLong(key: String?, value: Long) = apply { if (key != null) pending[key] = value }
        override fun putFloat(key: String?, value: Float) = apply { if (key != null) pending[key] = value }
        override fun putBoolean(key: String?, value: Boolean) = apply { if (key != null) pending[key] = value }
        override fun remove(key: String?) = apply { if (key != null) removals.add(key) }
        override fun clear() = apply { cleared = true }
        override fun commit(): Boolean {
            if (cleared) map.clear()
            removals.forEach { map.remove(it) }
            pending.forEach { (k, v) -> if (v == null) map.remove(k) else map[k] = v }
            return true
        }
        override fun apply() {
            commit()
        }
    }
}

private class Wave1FakeContext(private val rootDir: File) : ContextWrapper(null) {
    private val prefsMap = ConcurrentHashMap<String, Wave1MemoryPrefs>()
    override fun getApplicationContext(): Context = this
    override fun getFilesDir(): File = File(rootDir, "files").apply { mkdirs() }
    override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences =
        prefsMap.computeIfAbsent(name ?: "default") { Wave1MemoryPrefs() }
}

private fun invokeShutdownDaemonReflection(
    process: Process?,
    writer: BufferedWriter?,
    readExec: java.util.concurrent.ExecutorService?,
    graceful: Boolean
) {
    val method = Class.forName("com.example.globalminusone.screenassistant.ShizukuOcrProcessSupport")
        .getDeclaredMethod(
            "shutdownDaemon",
            Process::class.java,
            BufferedWriter::class.java,
            java.util.concurrent.ExecutorService::class.java,
            Boolean::class.javaPrimitiveType
        )
    method.isAccessible = true
    method.invoke(null, process, writer, readExec, graceful)
}

class V2320Wave1CoreRemediationTest {
    private fun samplePalette(): PanelPalette = PanelPalette(
        panelBackgroundBrush = SolidColor(Color.Black),
        cardBackground = Color.DarkGray,
        cardBorder = Color.Gray,
        accent = Color.Cyan,
        textPrimary = Color.White,
        textSecondary = Color.LightGray,
        isDark = true
    )

    @Test
    fun `w1_01 second slide guard anchors at start edge after long inward stroke`() {
        val guard = SecondSlideGuard()
        // Swipe from x=12 inward to x=192 (> 48dp / 96px at density=2f).
        guard.beginPriming(12f, 400f)
        assertTrue(guard.updatePriming(192f, 404f, TriggerPosition.LEFT, minDistanceDp = 36, density = 2f))
        val armed = guard.finishPriming(192f, 404f, "com.app", TriggerPosition.LEFT, 36, 2f, 1_000L)
        assertEquals(SecondSlideStrokeResult.ARMED, armed)

        // Second stroke starting back at edge (x=20, y=410) succeeds!
        assertTrue(guard.tryConsumeArmed(20f, 410f, "com.app", nowMs = 1_400L, timeoutMs = 1_200L, maxDriftPx = 96f))

        // Re-arm and verify starting far away at old lift-off position (x=192) is rejected.
        guard.beginPriming(12f, 400f)
        assertEquals(
            SecondSlideStrokeResult.ARMED,
            guard.finishPriming(192f, 404f, "com.app", TriggerPosition.LEFT, 36, 2f, 2_000L)
        )
        assertFalse(guard.tryConsumeArmed(192f, 404f, "com.app", nowMs = 2_300L, timeoutMs = 1_200L, maxDriftPx = 96f))
    }

    @Test
    fun `w1_02 ocr non-graceful shutdown does not block on locked writer and bumps service version`() {
        assertTrue(ScreenCaptureHub.USER_SERVICE_VERSION >= 12)

        val writerEntered = CountDownLatch(1)
        val releaseWriter = CountDownLatch(1)
        val blockedWriter = BufferedWriter(object : Writer() {
            override fun write(cbuf: CharArray, off: Int, len: Int) {
                writerEntered.countDown()
                releaseWriter.await(5, TimeUnit.SECONDS)
            }
            override fun flush() = Unit
            override fun close() = Unit
        })
        val stuckThread = Executors.newSingleThreadExecutor()
        stuckThread.submit {
            blockedWriter.write("stuck")
            blockedWriter.flush()
        }
        assertTrue(writerEntered.await(2, TimeUnit.SECONDS))

        val destroyed = AtomicBoolean(false)
        val fakeProcess = object : Process() {
            override fun getOutputStream(): OutputStream = ByteArrayOutputStream()
            override fun getInputStream(): InputStream = ByteArrayInputStream(ByteArray(0))
            override fun getErrorStream(): InputStream = ByteArrayInputStream(ByteArray(0))
            override fun waitFor(): Int = 0
            override fun exitValue(): Int = throw IllegalThreadStateException("alive")
            override fun destroy() {
                destroyed.set(true)
            }
            override fun destroyForcibly(): Process {
                destroyed.set(true)
                return this
            }
        }
        val readExec = Executors.newSingleThreadExecutor()
        try {
            val done = CountDownLatch(1)
            val cleaner = Executors.newSingleThreadExecutor()
            cleaner.submit {
                invokeShutdownDaemonReflection(fakeProcess, blockedWriter, readExec, false)
                done.countDown()
            }
            assertTrue("Non-graceful shutdown must bypass blocked writer lock", done.await(1, TimeUnit.SECONDS))
            assertTrue(destroyed.get())
            assertTrue(readExec.isShutdown)
            cleaner.shutdownNow()
        } finally {
            releaseWriter.countDown()
            stuckThread.shutdownNow()
            readExec.shutdownNow()
        }
    }

    @Test
    fun `w1_03 cross-storage move detects source mutation, closes input on output failure, and rethrows cancel`() =
        runBlocking {
            val dir = Files.createTempDirectory("gmo-w1-move-").toFile()
            try {
                val srcDir = File(dir, "src").apply { mkdirs() }
                val dstDir = File(dir, "dst").apply { mkdirs() }
                val fileA = File(srcDir, "a.txt").apply { writeText("hello") }
                val srcRootLoc = BrowserLocation("src", path = srcDir.absolutePath)
                val dstRootLoc = BrowserLocation("dst", path = dstDir.absolutePath)
                val srcEntry = BrowserEntry(srcRootLoc, "src", true, "inode/directory", null, 1L)
                val deleted = AtomicBoolean(false)

                fun listDir(loc: BrowserLocation): List<BrowserEntry> =
                    File(loc.path!!).listFiles()?.map { f ->
                        BrowserEntry(BrowserLocation(f.name, path = f.absolutePath), f.name, f.isDirectory, "text/plain", f.length(), 1L)
                    } ?: emptyList()

                val adapter = object : FileManagerTransferHelper.TreeCopyAdapter {
                    override suspend fun createNode(
                        parent: BrowserLocation,
                        name: String,
                        isDir: Boolean,
                        mime: String
                    ): BrowserLocation {
                        val f = File(parent.path!!, name)
                        if (isDir) f.mkdirs()
                        return BrowserLocation(name, path = f.absolutePath)
                    }
                    override suspend fun listChildren(location: BrowserLocation): List<BrowserEntry> = listDir(location)
                    override fun openInput(location: BrowserLocation): InputStream = File(location.path!!).inputStream()
                    override fun openOutput(location: BrowserLocation): OutputStream = File(location.path!!).outputStream()
                    override suspend fun deletePartial(entry: BrowserEntry) = Unit
                    override suspend fun onProgress(name: String) = Unit
                }

                val manifest = FileManagerTransferHelper.VerifiedCopyManifest()
                FileManagerTransferHelper.copyTreeComputingManifest(srcEntry, dstRootLoc, 0, adapter, manifest)
                // Add a brand-new file into source AFTER copy finished.
                File(srcDir, "new_arrival.txt").writeText("must not be deleted")

                val err = assertThrows(IOException::class.java) {
                    runBlocking {
                        FileManagerTransferHelper.verifyAndDeleteMovedSource(
                            srcEntry, manifest,
                            { File(it.path!!).inputStream() }, { listDir(it) },
                            { deleted.set(true) }, {}
                        )
                    }
                }
                assertFalse(deleted.get())
                assertTrue(fileA.exists())
                assertTrue(File(srcDir, "new_arrival.txt").exists())
                assertTrue(err.message.orEmpty().contains("校验未通过"))

                // Verify input stream closes if openOutput throws.
                val inputClosed = AtomicBoolean(false)
                val failingAdapter = object : FileManagerTransferHelper.TreeCopyAdapter {
                    override suspend fun createNode(p: BrowserLocation, n: String, d: Boolean, m: String) =
                        BrowserLocation(n, path = File(p.path!!, n).absolutePath)
                    override suspend fun listChildren(location: BrowserLocation) = emptyList<BrowserEntry>()
                    override fun openInput(location: BrowserLocation): InputStream = object : InputStream() {
                        override fun read(): Int = -1
                        override fun close() {
                            inputClosed.set(true)
                        }
                    }
                    override fun openOutput(location: BrowserLocation): OutputStream = throw IOException("disk full")
                    override suspend fun deletePartial(entry: BrowserEntry) = Unit
                    override suspend fun onProgress(name: String) = Unit
                }
                val fileEntry = BrowserEntry(BrowserLocation("a.txt", path = fileA.absolutePath), "a.txt", false, "text/plain", 5L, 1L)
                assertThrows(IOException::class.java) {
                    runBlocking {
                        FileManagerTransferHelper.copyTreeComputingManifest(
                            fileEntry, dstRootLoc, 0, failingAdapter, FileManagerTransferHelper.VerifiedCopyManifest()
                        )
                    }
                }
                assertTrue("openInput must close even if openOutput fails", inputClosed.get())

                // Verify CancellationException is NOT wrapped into IOException / invalidateDest.
                val invalidated = AtomicBoolean(false)
                var cancelledPropagated = false
                try {
                    FileManagerTransferHelper.verifyAndDeleteMovedSource(
                        srcEntry, manifest,
                        { File(it.path!!).inputStream() },
                        { throw CancellationException("cancelled") },
                        { deleted.set(true) },
                        { invalidated.set(true) }
                    )
                } catch (_: CancellationException) {
                    cancelledPropagated = true
                }
                assertTrue(cancelledPropagated)
                assertFalse(invalidated.get())
            } finally {
                dir.deleteRecursively()
            }
        }

    @Test
    fun `w1_04 conditional text write rejects oversized file safely`() {
        val dir = Files.createTempDirectory("gmo-w1-cond-").toFile()
        try {
            val target = File(dir, "huge.txt")
            val initialBytes = "hello".toByteArray()
            target.writeBytes(initialBytes)
            val expectedFp = textFingerprint(initialBytes)

            // Replace externally with oversized file > MAX_EDIT_TEXT_BYTES.
            target.writeBytes(ByteArray(MAX_EDIT_TEXT_BYTES + 1024) { 'x'.code.toByte() })
            assertThrows(IllegalStateException::class.java) {
                FileManagerConditionalOps.writeLocalTextConditionally(target, expectedFp, "new".toByteArray())
            }
            assertEquals((MAX_EDIT_TEXT_BYTES + 1024).toLong(), target.length())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `w1_05 pod router runs onPrepareHost before opener and onAfterOpenSuccess only on true`() {
        val repo = MinusOneRepository(Wave1MemoryPrefs())
        val trace = ArrayList<String>()

        val ok = dispatchAgentPanelPodDetailed(
            context = ContextWrapper(null),
            repository = repo,
            overlayHost = null,
            panelActions = PanelActions(openFileBrowser = { trace += "open"; true }),
            palette = samplePalette(),
            activeSide = TriggerSide.LEFT,
            ownerToken = Any(),
            target = POD_TARGET_FILE_BROWSER,
            isMainThread = { true },
            onPrepareHost = { trace += "prepare" },
            onAfterOpenSuccess = { trace += "afterSuccess" },
            onClosePanel = {}
        )
        assertEquals(PodDispatchStatus.SHOWN, ok.status)
        assertEquals(listOf("prepare", "open", "afterSuccess"), trace)

        trace.clear()
        val failed = dispatchAgentPanelPodDetailed(
            context = ContextWrapper(null),
            repository = repo,
            overlayHost = null,
            panelActions = PanelActions(openFileBrowser = { trace += "openFalse"; false }),
            palette = samplePalette(),
            activeSide = TriggerSide.LEFT,
            ownerToken = Any(),
            target = POD_TARGET_FILE_BROWSER,
            isMainThread = { true },
            onPrepareHost = { trace += "prepare" },
            onAfterOpenSuccess = { trace += "afterSuccess" },
            onClosePanel = {}
        )
        assertEquals(PodDispatchStatus.REJECTED, failed.status)
        assertEquals(listOf("prepare", "openFalse"), trace)
    }

    @Test
    fun `w1_06 w1_07 double regenerate trims only once and stream IOException enters crash notice`() = runBlocking {
        val dir = Files.createTempDirectory("gmo-w1-agent-").toFile()
        try {
            val ctx = Wave1FakeContext(dir)
            val repo = MinusOneRepository(ctx.getSharedPreferences("repo_w1_agent", Context.MODE_PRIVATE))
            val localProfile = AiProviderProfile(
                id = "p-local",
                name = "Ollama",
                baseUrl = "http://127.0.0.1:11434/v1",
                models = listOf("qwen2.5"),
                selectedModel = "qwen2.5"
            )
            AiModelPoolStore.saveConfig(
                ctx,
                AiModelPoolConfig(
                    profiles = listOf(localProfile),
                    activeAgentProfileId = "p-local",
                    activeAgentModel = "qwen2.5"
                )
            )

            SelfAgentOrchestrator.startNewSession(ctx)
            val msgField = Class.forName("com.example.globalminusone.system.agent.SelfAgentOrchestratorKt")
                .getDeclaredField("_messages").apply { isAccessible = true }
            @Suppress("UNCHECKED_CAST")
            val msgFlow = msgField.get(null) as kotlinx.coroutines.flow.MutableStateFlow<List<AgentChatUiMessage>>
            msgFlow.value = listOf(
                AgentChatUiMessage(id = 100L, role = AgentMessageRole.USER, text = "first"),
                AgentChatUiMessage(id = 101L, role = AgentMessageRole.ASSISTANT, text = "reply1"),
                AgentChatUiMessage(id = 102L, role = AgentMessageRole.USER, text = "second"),
                AgentChatUiMessage(id = 103L, role = AgentMessageRole.ASSISTANT, text = "reply2")
            )

            val firstEntered = CompletableDeferred<Unit>()
            val releaseStream = CompletableDeferred<Unit>()
            val streamCalls = AtomicInteger(0)

            val job1 = async(Dispatchers.Default) {
                SelfAgentOrchestrator.regenerateLastReply(ctx, repo) { _, _ ->
                    streamCalls.incrementAndGet()
                    firstEntered.complete(Unit)
                    releaseStream.await()
                    throw IOException("socket reset")
                }
            }
            firstEntered.await()
            val job2 = async(Dispatchers.Default) {
                SelfAgentOrchestrator.regenerateLastReply(ctx, repo) { _, _ ->
                    streamCalls.incrementAndGet()
                    throw IOException("should not run")
                }
            }
            job2.await()
            releaseStream.complete(Unit)
            job1.await()

            assertEquals(1, streamCalls.get())
            assertFalse(SelfAgentOrchestrator.isBusy.value)
            val finalMsgs = SelfAgentOrchestrator.messages.value
            // "first" user + reply1 must still exist; only "second" was regenerated and recorded IO crash.
            assertEquals("first", finalMsgs.first().text)
            assertTrue(finalMsgs.last().text.contains("socket reset"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `w1_08 tile collapse strategy prefers accessibility on API 31+ when online`() {
        assertEquals(
            TileCollapseStrategy.ACCESSIBILITY_GLOBAL_ACTION,
            resolveTileCollapseStrategy(Build.VERSION_CODES.S, accessibilityDismissAvailable = true)
        )
        assertEquals(
            TileCollapseStrategy.TRAMPOLINE_ACTIVITY,
            resolveTileCollapseStrategy(Build.VERSION_CODES.S, accessibilityDismissAvailable = false)
        )
        assertEquals(
            TileCollapseStrategy.TRAMPOLINE_ACTIVITY,
            resolveTileCollapseStrategy(Build.VERSION_CODES.R, accessibilityDismissAvailable = true)
        )
    }

    @Test
    fun `w1_09 custom card retries cancelled onMount and does not drop cancelled onPanelOpen`() = runBlocking {
        val slot = CustomCardSlotState(emptyMap())
        val mountAction = listOf(DeclarativeAction(type = "toast", message = "m"))
        val openAction = listOf(DeclarativeAction(type = "toast", message = "o"))
        val log = ArrayList<String>()

        var caughtCancel = false
        try {
            DeclarativeLifecycleCoordinator.runOrderedLifecycleStep(
                panelActive = true, initialDataReady = true,
                onMountActions = mountAction, onPanelOpenActions = openAction, slotState = slot
            ) { actions ->
                log += "start:${actions.first().message}"
                throw CancellationException("fast dismiss")
            }
        } catch (_: CancellationException) {
            caughtCancel = true
        }
        assertTrue(caughtCancel)
        assertEquals(MountLifecycleState.CANCELLED, slot.mountState)
        assertFalse(slot.mountedExecuted)

        // Next reopen retries onMount, then fails mid-onPanelOpen; subsequent reopen still fires onPanelOpen!
        caughtCancel = false
        try {
            DeclarativeLifecycleCoordinator.runOrderedLifecycleStep(
                panelActive = true, initialDataReady = true,
                onMountActions = mountAction, onPanelOpenActions = openAction, slotState = slot
            ) { actions ->
                val msg = actions.first().message
                log += msg
                if (msg == "o") throw CancellationException("panel closed mid-open")
            }
        } catch (_: CancellationException) {
            caughtCancel = true
        }
        assertTrue(caughtCancel)
        assertEquals(MountLifecycleState.COMPLETED, slot.mountState)
        assertFalse(slot.lastPanelActive)

        DeclarativeLifecycleCoordinator.runOrderedLifecycleStep(
            panelActive = true, initialDataReady = true,
            onMountActions = mountAction, onPanelOpenActions = openAction, slotState = slot
        ) { actions ->
            log += "done:${actions.first().message}"
        }
        assertEquals(listOf("start:m", "m", "o", "done:o"), log)
    }

    @Test
    fun `w1_10 widget reconciler handles reversed signal order and retries failed host delete`() {
        val allowDelete = AtomicBoolean(false)
        val deleted = ArrayList<Int>()
        val reconciler = WidgetLifecycleReconciler { id ->
            if (!allowDelete.get()) false else {
                deleted += id; true
            }
        }

        // Case 1: Disk revision 5 arrives BEFORE memory-retained removal event.
        reconciler.onDiskRevisionCommitted(committedRevision = 5L, committedDiskWidgetIds = emptySet(), currentMemoryRetainedIds = setOf(70))
        // Memory removal arrives next requiring revision 5 -> immediately attempts delete (currently returns false -> kept pending!).
        reconciler.onMemoryRetainedChanged(setOf(70), emptySet(), requiredDiskRevision = 5L)
        assertTrue(deleted.isEmpty())

        // Retry succeeds on subsequent disk or memory event once host stops throwing/failing.
        allowDelete.set(true)
        val retried = reconciler.onDiskRevisionCommitted(committedRevision = 5L, committedDiskWidgetIds = emptySet(), currentMemoryRetainedIds = emptySet())
        assertEquals(listOf(70), retried)
        assertEquals(listOf(70), deleted)
    }

    @Test
    fun `w1_11 trigger pause clock stays unpaused after monotonic expiry despite wall-clock rollback`() {
        val clock = TriggerPauseClock()
        val deadline = clock.recordSessionPause(durationMs = 30_000L, wallNowMs = 1_000_000L, monotonicNowMs = 10_000L)
        assertTrue(clock.evaluate(deadline, wallNowMs = 1_010_000L, monotonicNowMs = 20_000L).paused)

        // Monotonic clock passes deadline -> expired.
        assertFalse(clock.evaluate(deadline, wallNowMs = 1_031_000L, monotonicNowMs = 45_000L).paused)

        // Wall clock rolls back while repo still holds stale deadline -> subsequent readonly evaluate must remain unpaused!
        val rolledBack = clock.evaluate(deadline, wallNowMs = 900_000L, monotonicNowMs = 50_000L)
        assertFalse(rolledBack.paused)
        assertEquals(0L, rolledBack.remainingMs)
    }

    @Test
    fun `w1_12 widget authorization guard persists across simulated process restart and expires cleanly`() {
        val prefs = Wave1MemoryPrefs()
        val now = AtomicLong(1_000L)
        try {
            WidgetAuthorizationGuard.configureStore(prefs) { now.get() }
            WidgetAuthorizationGuard.markAuthorizing(303)
            assertTrue(WidgetAuthorizationGuard.isAuthorizing(303))

            // Simulate process restart with empty memory and same SharedPreferences store.
            WidgetAuthorizationGuard.configureStore(prefs) { now.get() + 5_000L }
            assertTrue(WidgetAuthorizationGuard.isAuthorizing(303))

            val reconciler = WidgetLifecycleReconciler { true }
            val orphans = reconciler.reconcileStartupOrphans(setOf(303, 304), emptySet(), emptySet())
            assertEquals(listOf(304), orphans)

            // Past TTL -> expired and no longer protected.
            now.set(1_000L + WidgetAuthorizationGuard.DEFAULT_TTL_MS + 1L)
            assertFalse(WidgetAuthorizationGuard.isAuthorizing(303))
        } finally {
            WidgetAuthorizationGuard.configureStore(null)
        }
    }
}
