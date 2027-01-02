package com.example.globalminusone.system

import android.content.SharedPreferences
import android.os.Build
import android.view.View
import android.view.WindowManager
import com.example.globalminusone.browser.PrivateWebProfile
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.CorruptStateBackup
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.ScreenAssistantConfig
import com.example.globalminusone.data.SuspensionBallConfig
import com.example.globalminusone.data.agent.AgentChatUiMessage
import com.example.globalminusone.data.agent.AgentMessageRole
import com.example.globalminusone.data.agent.AgentPrivacySettings
import com.example.globalminusone.data.agent.AgentSessionSummary
import com.example.globalminusone.data.agent.AgentToolRegistry
import com.example.globalminusone.data.ai.AiProviderProfile
import com.example.globalminusone.data.backup.CompanionBackupRegistry
import com.example.globalminusone.data.backup.GitHubHttpResult
import com.example.globalminusone.data.backup.GitHubSyncClient
import com.example.globalminusone.data.backup.WebDavEncryptedArchiveCodec
import com.example.globalminusone.data.backup.WebDavSyncClient
import com.example.globalminusone.data.backup.archiveCorruptStateRaw
import com.example.globalminusone.data.backup.ensurePrivateRepositoryWithExecutor
import com.example.globalminusone.data.customcard.CustomCardFileOps
import com.example.globalminusone.data.policy.EndpointUrlPolicy
import com.example.globalminusone.data.security.ScreenAssistantSecretStore
import com.example.globalminusone.data.security.SecretBox
import com.example.globalminusone.data.storage.AppPrefs
import com.example.globalminusone.data.storage.UiAppearanceStore
import com.example.globalminusone.data.style.GmoAccentPreset
import com.example.globalminusone.service.LastAppDoubleRecentsScheduler
import com.example.globalminusone.service.accessibility.AccessibilityMouseController
import com.example.globalminusone.service.executeScenarioApplySafely
import com.example.globalminusone.service.readNodePackageNameAndRecycle
import com.example.globalminusone.system.agent.AgentStreamConfig
import com.example.globalminusone.system.agent.SelfAgentOrchestrator
import com.example.globalminusone.system.agent.SelfAgentSessionPersistQueue
import com.example.globalminusone.system.agent.SelfAgentSessionStore
import com.example.globalminusone.system.agent.awaitSelfAgentSessionIoForTest
import com.example.globalminusone.system.agent.resetSelfAgentColdStartForTest
import com.example.globalminusone.system.agent.runStreamingAgentLoop
import com.example.globalminusone.system.ai.AiChatMessage
import com.example.globalminusone.system.ai.AiChatRequest
import com.example.globalminusone.system.ai.AiChatResponse
import com.example.globalminusone.system.ai.AiClientCompatPolicy
import com.example.globalminusone.system.ai.AiModelPoolStore
import com.example.globalminusone.system.ai.AiRequestCompatFlags
import com.example.globalminusone.system.ai.AiToolCallChunk
import com.example.globalminusone.system.ai.SharedAiLlmClient
import com.example.globalminusone.system.file.BrowserEntry
import com.example.globalminusone.system.file.BrowserLocation
import com.example.globalminusone.system.file.FileStorageAnalyzerEngine
import com.example.globalminusone.system.file.decodeRootListing
import com.example.globalminusone.system.privilege.RootProcessOutcome
import com.example.globalminusone.system.privilege.UserRootSession
import com.example.globalminusone.system.update.AppUpdateChannel
import com.example.globalminusone.system.update.AppUpdateManager
import com.example.globalminusone.system.update.GitHubReleaseApiClient
import com.example.globalminusone.testsupport.FakeTestContext
import com.example.globalminusone.testsupport.MemoryPreferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class Step93eWave4BackendAuditTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class CommitControlledPrefs(
        private val onBeforeCommit: (Map<String, Any?>) -> Unit = {},
        private val commitResult: () -> Boolean
    ) : SharedPreferences {
        private val delegate = MemoryPreferences()
        val commitCalls = AtomicInteger(0)
        val applyCalls = AtomicInteger(0)
        val commitThreads = CopyOnWriteArrayList<String>()

        override fun getAll(): MutableMap<String, *> = delegate.all
        override fun getString(key: String?, defValue: String?): String? = delegate.getString(key, defValue)
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            delegate.getStringSet(key, defValues)
        override fun getInt(key: String?, defValue: Int): Int = delegate.getInt(key, defValue)
        override fun getLong(key: String?, defValue: Long): Long = delegate.getLong(key, defValue)
        override fun getFloat(key: String?, defValue: Float): Float = delegate.getFloat(key, defValue)
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = delegate.getBoolean(key, defValue)
        override fun contains(key: String?): Boolean = delegate.contains(key)
        override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun edit(): SharedPreferences.Editor {
            val inner = delegate.edit()
            val staged = LinkedHashMap<String, Any?>()
            return object : SharedPreferences.Editor {
                override fun putString(key: String?, value: String?): SharedPreferences.Editor {
                    if (key != null) staged[key] = value
                    inner.putString(key, value); return this
                }
                override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor {
                    if (key != null) staged[key] = values
                    inner.putStringSet(key, values); return this
                }
                override fun putInt(key: String?, value: Int): SharedPreferences.Editor {
                    if (key != null) staged[key] = value
                    inner.putInt(key, value); return this
                }
                override fun putLong(key: String?, value: Long): SharedPreferences.Editor {
                    if (key != null) staged[key] = value
                    inner.putLong(key, value); return this
                }
                override fun putFloat(key: String?, value: Float): SharedPreferences.Editor {
                    if (key != null) staged[key] = value
                    inner.putFloat(key, value); return this
                }
                override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor {
                    if (key != null) staged[key] = value
                    inner.putBoolean(key, value); return this
                }
                override fun remove(key: String?): SharedPreferences.Editor {
                    if (key != null) staged[key] = null
                    inner.remove(key); return this
                }
                override fun clear(): SharedPreferences.Editor {
                    staged.clear()
                    inner.clear(); return this
                }
                override fun commit(): Boolean {
                    commitCalls.incrementAndGet()
                    commitThreads.add(Thread.currentThread().name)
                    onBeforeCommit(staged)
                    if (!commitResult()) return false
                    return inner.commit()
                }
                override fun apply() {
                    applyCalls.incrementAndGet()
                    inner.apply()
                }
            }
        }
    }

    @Test
    fun selfAgentOrchestrator_offloadsCredentialsAndToolsOffCallerThread() = runBlocking {
        val ctx = FakeTestContext(tempFolder.newFolder("agent-thread"))
        val repo = MinusOneRepository(MemoryPreferences())
        resetSelfAgentColdStartForTest()

        val callerExecutor = Executors.newSingleThreadExecutor { Thread(it, "test-agent-caller") }
        val ioExecutor = Executors.newSingleThreadExecutor { Thread(it, "test-agent-io") }
        val callerDispatcher = callerExecutor.asCoroutineDispatcher()
        val ioDispatcher = ioExecutor.asCoroutineDispatcher()
        try {
            val credThread = AtomicReference<String>()
            val profile = AiProviderProfile(
                id = "p1",
                name = "Test",
                baseUrl = "https://api.example.com/v1",
                models = listOf("gpt-4o-mini"),
                selectedModel = "gpt-4o-mini",
                supportsTools = true
            )
            val result = withContext(callerDispatcher) {
                SelfAgentOrchestrator.sendUserMessage(
                    context = ctx,
                    repository = repo,
                    userText = "hello",
                    llmDispatcher = ioDispatcher,
                    credentialResolver = { _, _ ->
                        credThread.set(Thread.currentThread().name)
                        Result.success(Triple(profile, "gpt-4o-mini", "sk-test"))
                    },
                    streamExecutor = { _, _ ->
                        Result.success(AiChatResponse(text = "done", toolCalls = emptyList(), rawBody = "{}"))
                    }
                )
            }
            assertTrue(result.succeeded)
            assertTrue(
                "Credential resolver must run on test-agent-io (was ${credThread.get()})",
                credThread.get().orEmpty().startsWith("test-agent-io")
            )

            // Verify read tool AND write tool staging run on ioDispatcher inside runStreamingAgentLoop.
            val readToolThread = AtomicReference<String>()
            val writeFilesDirThread = AtomicReference<String>()
            val callCounter = AtomicInteger(0)
            val trackingCtx = object : FakeTestContext(ctx.filesDir.parentFile!!) {
                override fun getFilesDir(): File {
                    writeFilesDirThread.compareAndSet(null, Thread.currentThread().name)
                    return super.getFilesDir()
                }
            }
            val cfg = AgentStreamConfig(
                context = trackingCtx,
                repo = repo,
                privacy = AgentPrivacySettings(),
                profile = profile,
                model = "gpt-4o-mini",
                apiKey = "sk-test",
                latestUserText = "check state",
                attachment = null,
                customCardFilesDir = null,
                ioDispatcher = ioDispatcher,
                readToolExecutor = { _, _, _, _ ->
                    readToolThread.set(Thread.currentThread().name)
                    """{"ok":true}"""
                }
            )
            val history = listOf(
                AgentChatUiMessage(1L, AgentMessageRole.USER, "check state"),
                AgentChatUiMessage(2L, AgentMessageRole.ASSISTANT, "", isStreaming = true)
            )
            withContext(callerDispatcher) {
                runStreamingAgentLoop(cfg, 2L, history, { _, _ ->
                    when (callCounter.getAndIncrement()) {
                        0 -> Result.success(
                            AiChatResponse(
                                text = "",
                                toolCalls = listOf(
                                    AiToolCallChunk("tc1", AgentToolRegistry.TOOL_GET_HEALTH, "{}"),
                                    AiToolCallChunk("tc2", AgentToolRegistry.TOOL_BUILD_CUSTOM_CARD, """{"code":"{}","format":"json"}""")
                                ),
                                rawBody = "{}"
                            )
                        )
                        else -> Result.success(AiChatResponse("all set", emptyList(), "{}"))
                    }
                }) { _, _ -> }
            }
            assertTrue(
                "Read tool must run on test-agent-io (was ${readToolThread.get()})",
                readToolThread.get().orEmpty().startsWith("test-agent-io")
            )
            assertTrue(
                "Write tool staging must never run on caller thread (was ${writeFilesDirThread.get()})",
                writeFilesDirThread.get().orEmpty().startsWith("test-agent-io")
            )
        } finally {
            callerDispatcher.close()
            ioDispatcher.close()
            callerExecutor.shutdownNow()
            ioExecutor.shutdownNow()
            resetSelfAgentColdStartForTest()
        }
    }

    @Test
    fun selfAgentSessionStore_recordPrivacyRevocationUsesCommitAndThrowsOnFailure() = runBlocking {
        val allowCommit = AtomicBoolean(true)
        val controlled = CommitControlledPrefs { allowCommit.get() }
        val ctx = FakeTestContext(tempFolder.newFolder("agent-session-commit")) { controlled }

        val ts = SelfAgentSessionStore.recordPrivacyRevocation(ctx, "s1", 10L, nowMs = 12345L)
        assertEquals(12345L, ts)
        assertTrue("Must persist synchronously via commit()", controlled.commitCalls.get() > 0)
        assertEquals("Must not rely on async apply()", 0, controlled.applyCalls.get())

        allowCommit.set(false)
        val err = runCatching {
            SelfAgentSessionStore.recordPrivacyRevocation(ctx, "s1", 20L, nowMs = 23456L)
        }.exceptionOrNull()
        assertTrue("Commit failure must surface as IOException", err is IOException)

        // P2-A: saveSession empty-message branch must also throw IOException on active_session_id commit failure.
        val emptySaveErr = runCatching {
            SelfAgentSessionStore.saveSession(ctx, "s-empty", emptyList(), updateActiveId = true)
        }.exceptionOrNull()
        assertTrue("Empty-session active ID commit failure must throw IOException", emptySaveErr is IOException)

        // P2-A: recordPrivacyRevocationOrdered must propagate IOException instead of returning a fake timestamp.
        val sessionsFlow = MutableStateFlow<List<AgentSessionSummary>>(emptyList())
        val queueRevokeErr = runCatching {
            SelfAgentSessionPersistQueue.recordPrivacyRevocationOrdered(
                ctx, "s1", 20L, pending = null, sessionsFlow = sessionsFlow, nowMs = 34567L
            )
        }.exceptionOrNull()
        assertTrue("recordPrivacyRevocationOrdered must not swallow commit failure", queueRevokeErr is IOException)

        // P2-A: persistPrivacyPrefsOrdered returns false on commit failure instead of discarding result.
        assertFalse(
            "persistPrivacyPrefsOrdered must report false when commit fails",
            SelfAgentSessionPersistQueue.persistPrivacyPrefsOrdered(ctx, AgentPrivacySettings(allowReadNotes = true))
        )
    }

    @Test
    fun selfAgentOrchestrator_switchAndDeleteDoNotHoldConfirmLockDuringCommitAndPreventStaleOverwrite() = runBlocking {
        resetSelfAgentColdStartForTest()
        val blockActiveIdTarget = AtomicReference<String?>(null)
        val commitEntered = AtomicReference(CountDownLatch(1))
        val commitRelease = AtomicReference(CountDownLatch(1))
        val prefs = CommitControlledPrefs(
            onBeforeCommit = { staged ->
                val activeId = staged["active_session_id"] as? String
                if (activeId != null && activeId == blockActiveIdTarget.get()) {
                    commitEntered.get().countDown()
                    commitRelease.get().await(5, TimeUnit.SECONDS)
                }
            },
            commitResult = { true }
        )
        val ctx = FakeTestContext(tempFolder.newFolder("agent-lock-free-commit")) { prefs }
        val ioExec = Executors.newFixedThreadPool(2) { Thread(it, "test-agent-session-io") }
        val ioDisp = ioExec.asCoroutineDispatcher()
        try {
            val s1Msgs = listOf(AgentChatUiMessage(1L, AgentMessageRole.USER, "first session"))
            val s2Msgs = listOf(AgentChatUiMessage(2L, AgentMessageRole.USER, "second session"))
            SelfAgentSessionStore.saveSession(ctx, "s1", s1Msgs, nowMs = 1000L, updateActiveId = false)
            SelfAgentSessionStore.saveSession(ctx, "s2", s2Msgs, nowMs = 2000L, updateActiveId = true)
            SelfAgentOrchestrator.ensureSessionsLoaded(ctx, ioDisp)
            assertEquals("s2", SelfAgentOrchestrator.activeSessionId.value)

            // 1) switchSession("s1") blocks inside SharedPreferences.commit(); Main-thread UI mutations
            //    competing for confirmLock must NOT block, and newer activeSessionId must win on disk.
            blockActiveIdTarget.set("s1")
            SelfAgentOrchestrator.switchSession(ctx, "s1", ioDisp)
            assertTrue("switchSession must reach active_session_id commit", commitEntered.get().await(3, TimeUnit.SECONDS))

            val uiCompleted = CountDownLatch(1)
            val newerSessionId = AtomicReference<String>()
            val uiThread = Thread({
                SelfAgentOrchestrator.startNewSession(ctx, ioDisp)
                newerSessionId.set(SelfAgentOrchestrator.activeSessionId.value)
                SelfAgentOrchestrator.clearConversation()
                uiCompleted.countDown()
            }, "test-main-ui")
            uiThread.start()
            assertTrue(
                "startNewSession/clearConversation must not block on confirmLock while switchSession commits",
                uiCompleted.await(1, TimeUnit.SECONDS)
            )
            uiThread.join(1000L)
            assertNotEquals("s1", newerSessionId.get())

            // Release the slow s1 commit and wait for persist queue to finish; newer session must win on disk.
            commitRelease.get().countDown()
            awaitSelfAgentSessionIoForTest()
            assertEquals(newerSessionId.get(), prefs.getString("active_session_id", null))

            // 2) deleteSession("s2") falling back to "s1" must also commit outside confirmLock and avoid stale overwrite.
            blockActiveIdTarget.set(null)
            SelfAgentOrchestrator.switchSession(ctx, "s2", ioDisp)
            awaitSelfAgentSessionIoForTest()
            assertEquals("s2", SelfAgentOrchestrator.activeSessionId.value)

            commitEntered.set(CountDownLatch(1))
            commitRelease.set(CountDownLatch(1))
            blockActiveIdTarget.set("s1")
            SelfAgentOrchestrator.deleteSession(ctx, "s2", ioDisp)
            assertTrue("deleteSession fallback must reach active_session_id commit", commitEntered.get().await(3, TimeUnit.SECONDS))

            val uiAfterDelete = CountDownLatch(1)
            val newestSessionId = AtomicReference<String>()
            val uiThread2 = Thread({
                SelfAgentOrchestrator.startNewSession(ctx, ioDisp)
                newestSessionId.set(SelfAgentOrchestrator.activeSessionId.value)
                uiAfterDelete.countDown()
            }, "test-main-ui-2")
            uiThread2.start()
            assertTrue(
                "startNewSession must not block on confirmLock while deleteSession commits fallback active ID",
                uiAfterDelete.await(1, TimeUnit.SECONDS)
            )
            uiThread2.join(1000L)

            commitRelease.get().countDown()
            awaitSelfAgentSessionIoForTest()
            assertEquals(newestSessionId.get(), prefs.getString("active_session_id", null))
        } finally {
            commitRelease.get().countDown()
            ioDisp.close()
            ioExec.shutdownNow()
            resetSelfAgentColdStartForTest()
        }
    }

    @Test
    fun minusOneRepository_bindNoteCardMarkdownFileRespectsLayoutLockAndRoundsWidth() {
        val repo = MinusOneRepository(MemoryPreferences())
        val pageId = repo.state.value.pages.first().id
        val note = ComponentItem(id = "note-1", type = ComponentType.NOTE_CARD, title = "Note")
        repo.addComponentToPage(0, note)

        assertTrue(repo.bindNoteCardMarkdownFile(pageId, "note-1", "a.md", "content://doc/1"))
        assertEquals("content://doc/1", repo.state.value.pages.first().components.first { it.id == "note-1" }.markdownUri)

        assertTrue(repo.setLayoutLocked(true))
        assertFalse(
            "bindNoteCardMarkdownFile must be rejected while layoutLocked is true",
            repo.bindNoteCardMarkdownFile(pageId, "note-1", "b.md", "content://doc/2")
        )
        assertEquals("content://doc/1", repo.state.value.pages.first().components.first { it.id == "note-1" }.markdownUri)

        // Rounding + non-finite guard in updateAppearanceConfig.
        assertTrue(repo.updateAppearanceConfig { it.copy(panelWidthFraction = 0.85f) })
        assertEquals(85, repo.state.value.themeConfig.panelWidthPercent)

        assertTrue(repo.updateAppearanceConfig { it.copy(panelWidthFraction = Float.NaN) })
        assertEquals(85, repo.state.value.themeConfig.panelWidthPercent)

        assertTrue(repo.updateAppearanceConfig { it.copy(panelWidthFraction = Float.POSITIVE_INFINITY) })
        assertEquals(85, repo.state.value.themeConfig.panelWidthPercent)
    }

    @Test
    fun customCardFileOps_atomicWriteBytesSafeUnderConcurrencyAndCreatesParents() {
        val nestedDir = File(tempFolder.newFolder("atomic-write"), "a/b/c")
        val target = File(nestedDir, "storage.json")
        val threads = 8
        val perThread = 20
        val pool = Executors.newFixedThreadPool(threads)
        val errors = AtomicReference<Throwable?>()
        val startGate = CountDownLatch(1)
        val doneGate = CountDownLatch(threads)
        try {
            for (t in 0 until threads) {
                pool.execute {
                    try {
                        startGate.await(5, TimeUnit.SECONDS)
                        for (i in 0 until perThread) {
                            val payload = "thread-$t-iter-$i-payload"
                            CustomCardFileOps.atomicWriteBytes(target, payload.toByteArray(StandardCharsets.UTF_8))
                        }
                    } catch (e: Throwable) {
                        errors.compareAndSet(null, e)
                    } finally {
                        doneGate.countDown()
                    }
                }
            }
            startGate.countDown()
            assertTrue(doneGate.await(15, TimeUnit.SECONDS))
        } finally {
            pool.shutdownNow()
        }
        assertNull("Concurrent atomicWriteBytes must not fail: ${errors.get()}", errors.get())
        assertTrue(target.isFile)
        assertTrue(target.readText().matches(Regex("thread-\\d+-iter-\\d+-payload")))
        val leftoverTmps = nestedDir.listFiles().orEmpty().filter { it.name.endsWith(".tmp") }
        assertTrue("No temp files should remain", leftoverTmps.isEmpty())
    }

    @Test
    fun corruptStateArchive_concurrentArchivingProducesSingleVerifiedFile() {
        val dir = tempFolder.newFolder("corrupt-archive")
        val backup = CorruptStateBackup(preferenceKey = "state_json_v5", raw = "{\"corrupt\": true, \"broken\": [1,2,3")
        val threads = 8
        val pool = Executors.newFixedThreadPool(threads)
        val errors = AtomicReference<Throwable?>()
        val startGate = CountDownLatch(1)
        val doneGate = CountDownLatch(threads)
        val archivedPaths = Array(threads) { "" }
        try {
            for (t in 0 until threads) {
                pool.execute {
                    try {
                        startGate.await(5, TimeUnit.SECONDS)
                        archivedPaths[t] = archiveCorruptStateRaw(dir, backup).absolutePath
                    } catch (e: Throwable) {
                        errors.compareAndSet(null, e)
                    } finally {
                        doneGate.countDown()
                    }
                }
            }
            startGate.countDown()
            assertTrue(doneGate.await(15, TimeUnit.SECONDS))
        } finally {
            pool.shutdownNow()
        }
        assertNull("Concurrent archiveCorruptStateRaw must not fail: ${errors.get()}", errors.get())
        assertEquals(1, archivedPaths.toSet().size)
        assertEquals(backup.raw, File(archivedPaths[0]).readText())
        assertTrue(dir.listFiles().orEmpty().none { it.name.endsWith(".tmp") })
    }

    @Test
    fun endpointUrlPolicy_blocksZeroSlash8AndCgnat10064Slash10() {
        assertTrue(EndpointUrlPolicy.isPrivateOrLocalInetAddress(InetAddress.getByName("0.0.0.0")))
        assertTrue(EndpointUrlPolicy.isPrivateOrLocalInetAddress(InetAddress.getByName("0.1.2.3")))
        assertTrue(EndpointUrlPolicy.isPrivateOrLocalInetAddress(InetAddress.getByName("100.64.0.1")))
        assertTrue(EndpointUrlPolicy.isPrivateOrLocalInetAddress(InetAddress.getByName("100.127.255.254")))
        assertFalse(EndpointUrlPolicy.isPrivateOrLocalInetAddress(InetAddress.getByName("100.63.255.255")))
        assertFalse(EndpointUrlPolicy.isPrivateOrLocalInetAddress(InetAddress.getByName("100.128.0.1")))

        // Cleartext HTTP to 0.0.0.0/8 and CGNAT 100.64.0.0/10 must remain rejected.
        assertTrue(EndpointUrlPolicy.validateSyntactic("http://0.1.2.3/api", "bad", "https").isFailure)
        assertTrue(EndpointUrlPolicy.validateSyntactic("http://100.64.0.1/api", "bad", "https").isFailure)

        // Cross-origin redirects to 0.0.0.0/8 and 100.64.0.0/10 literals or DNS must be rejected.
        val origin = URL("https://cdn.example.com/file")
        assertTrue(EndpointUrlPolicy.verifyRedirectTarget(origin, URL("https://0.1.2.3/x"), "https").isFailure)
        assertTrue(EndpointUrlPolicy.verifyRedirectTarget(origin, URL("https://100.64.10.2/x"), "https").isFailure)
        assertTrue(
            EndpointUrlPolicy.verifyRedirectTarget(origin, URL("https://evil.example/x"), "https") {
                arrayOf(InetAddress.getByName("0.2.3.4"))
            }.isFailure
        )
        assertTrue(
            EndpointUrlPolicy.verifyRedirectTarget(origin, URL("https://evil.example/x"), "https") {
                arrayOf(InetAddress.getByName("100.64.1.2"))
            }.isFailure
        )
    }

    @Test
    fun gitHubSyncClient_validatesVerificationUriAndRechecks422RepoPrivacy() {
        assertEquals(
            "https://github.com/login/device",
            GitHubSyncClient.validateGitHubVerificationUri("https://github.com/login/device")
        )
        assertTrue(runCatching { GitHubSyncClient.validateGitHubVerificationUri("http://github.com/login/device") }.isFailure)
        assertTrue(runCatching { GitHubSyncClient.validateGitHubVerificationUri("https://evil.example/login/device") }.isFailure)
        assertTrue(runCatching { GitHubSyncClient.validateGitHubVerificationUri("https://u:p@github.com/login/device") }.isFailure)

        // 422 followed by GET returning public repo MUST throw.
        val publicCalls = AtomicInteger(0)
        val publicErr = runCatching {
            ensurePrivateRepositoryWithExecutor("https://api.github.com", "alice", "gmo-sync", "tok") { _, method, _, _ ->
                when (publicCalls.getAndIncrement()) {
                    0 -> GitHubHttpResult(404, "{}")
                    1 -> {
                        assertEquals("POST", method)
                        GitHubHttpResult(422, """{"message":"Repository creation failed"}""")
                    }
                    else -> {
                        assertEquals("GET", method)
                        GitHubHttpResult(200, """{"private":false}""")
                    }
                }
            }
        }.exceptionOrNull()
        assertTrue("Public repo on 422 recheck must fail", publicErr is IllegalStateException)

        // 422 followed by GET returning private repo MUST succeed.
        val privateCalls = AtomicInteger(0)
        ensurePrivateRepositoryWithExecutor("https://api.github.com", "alice", "gmo-sync", "tok") { _, _, _, _ ->
            when (privateCalls.getAndIncrement()) {
                0 -> GitHubHttpResult(404, "{}")
                1 -> GitHubHttpResult(422, """{"message":"name already exists"}""")
                else -> GitHubHttpResult(200, """{"private":true}""")
            }
        }
        assertEquals(3, privateCalls.get())
    }

    @Test
    fun gitHubReleaseApiClient_rejectsRawUserInfoAndCancelsCopyLoop() {
        val userInfoErr = runCatching {
            GitHubReleaseApiClient.getWithAuth("https://user:pass@api.github.com/repos/a/b", "application/json", 1024, null)
        }.exceptionOrNull()
        assertTrue("rawUserInfo must be rejected", userInfoErr is IllegalArgumentException)

        // Cancellation checked every chunk even before 256 KB progress interval.
        val cancelled = AtomicBoolean(false)
        val chunksRead = AtomicInteger(0)
        val chunkedStream = object : InputStream() {
            override fun read(): Int = 0
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                val idx = chunksRead.incrementAndGet()
                if (idx >= 2) cancelled.set(true)
                return minOf(len, 16 * 1024)
            }
        }
        val dest = File(tempFolder.newFolder("gh-cancel"), "pkg.apk")
        val cancelErr = runCatching {
            GitHubReleaseApiClient.copyStreamWithSha256(
                input = chunkedStream,
                dest = dest,
                maxBytes = 10L * 1024 * 1024,
                isCancelled = { cancelled.get() }
            )
        }.exceptionOrNull()
        assertTrue("Copy loop must throw CancellationException promptly", cancelErr is CancellationException)
        assertEquals("Should stop right after cancel flipped on chunk 2", 2, chunksRead.get())
    }

    @Test
    fun rootFileIo_decodeRootListingToleratesInvalidUtf8Filename() {
        val out = ByteArrayOutputStream()
        out.write("GMO_BATCH_V1\u0000".toByteArray(StandardCharsets.US_ASCII))
        out.write("\u001e81a4 12 1700000000\u001f/data/local/tmp/good1.txt\n".toByteArray(StandardCharsets.UTF_8))
        out.write("\u001e81a4 34 1700000001\u001f/data/local/tmp/bad_".toByteArray(StandardCharsets.UTF_8))
        out.write(byteArrayOf(0xFF.toByte(), 0xFE.toByte()))
        out.write(".bin\n".toByteArray(StandardCharsets.UTF_8))
        out.write("\u001e81a4 56 1700000002\u001f/data/local/tmp/good2.txt\n".toByteArray(StandardCharsets.UTF_8))
        out.write("\u001eGMO_BATCH_END\u0000".toByteArray(StandardCharsets.US_ASCII))

        val entries = decodeRootListing(out.toByteArray()) { "application/octet-stream" }
        assertEquals(3, entries.size)
        assertEquals("good1.txt", entries[0].name)
        assertNull(entries[0].blockedReason)
        assertTrue(entries[1].blockedReason.orEmpty().contains("UTF-8"))
        assertEquals("good2.txt", entries[2].name)
        assertNull(entries[2].blockedReason)
    }

    @Test
    fun userRootSession_openStreamingFileStreamsAndDestroysProcessOnCloseOrOverflow() = runBlocking {
        try {
            UserRootSession.resetForTests(
                executor = { req ->
                    val stderr = req.entryMarker?.let { "$it:0\n" }.orEmpty()
                    RootProcessOutcome(0, "0\n".toByteArray(StandardCharsets.UTF_8), stderr)
                },
                probe = { "/system/bin/su" }
            )
            assertTrue(UserRootSession.requestAuthorization().succeeded)

            // 1) Early close after reading 4 KB immediately destroys child process without draining whole file.
            val destroyedOnClose = AtomicBoolean(false)
            val totalProduced = AtomicInteger(0)
            UserRootSession.directSuProcessFactoryForTests = { _ ->
                object : Process() {
                    override fun getOutputStream(): OutputStream = ByteArrayOutputStream()
                    override fun getInputStream(): InputStream = object : InputStream() {
                        override fun read(): Int = if (destroyedOnClose.get()) -1 else 'Z'.code
                        override fun read(b: ByteArray, off: Int, len: Int): Int {
                            if (destroyedOnClose.get()) return -1
                            val n = minOf(len, 4096)
                            for (i in 0 until n) b[off + i] = 'Z'.code.toByte()
                            totalProduced.addAndGet(n)
                            return n
                        }
                    }
                    override fun getErrorStream(): InputStream = ByteArrayInputStream(ByteArray(0))
                    override fun waitFor(): Int = if (destroyedOnClose.get()) 137 else 0
                    override fun waitFor(timeout: Long, unit: TimeUnit): Boolean = true
                    override fun exitValue(): Int = if (destroyedOnClose.get()) 137 else 0
                    override fun destroy() { destroyedOnClose.set(true) }
                    override fun destroyForcibly(): Process { destroyedOnClose.set(true); return this }
                }
            }
            UserRootSession.openStreamingFile("/data/local/tmp/huge.bin", 32L * 1024 * 1024).use { stream ->
                val buf = ByteArray(4096)
                assertEquals(4096, stream.read(buf))
            }
            assertTrue("Closing Root stream early must forcibly kill child process", destroyedOnClose.get())
            assertEquals("Must not buffer entire file in memory", 4096, totalProduced.get())

            // 2) Overflowing maxBytes throws IOException and kills process.
            val destroyedOnOverflow = AtomicBoolean(false)
            UserRootSession.directSuProcessFactoryForTests = { _ ->
                object : Process() {
                    override fun getOutputStream(): OutputStream = ByteArrayOutputStream()
                    override fun getInputStream(): InputStream = ByteArrayInputStream(ByteArray(2048))
                    override fun getErrorStream(): InputStream = ByteArrayInputStream(ByteArray(0))
                    override fun waitFor(): Int = 0
                    override fun waitFor(timeout: Long, unit: TimeUnit): Boolean = true
                    override fun exitValue(): Int = 0
                    override fun destroy() { destroyedOnOverflow.set(true) }
                    override fun destroyForcibly(): Process { destroyedOnOverflow.set(true); return this }
                }
            }
            val overflowErr = runCatching {
                UserRootSession.openStreamingFile("/data/local/tmp/over.bin", 1024L).use { stream ->
                    stream.readBytes()
                }
            }.exceptionOrNull()
            assertTrue(overflowErr is IOException)
            assertTrue(destroyedOnOverflow.get())
        } finally {
            UserRootSession.directSuProcessFactoryForTests = null
            UserRootSession.resetForTests()
        }
    }

    @Test
    fun userRootSession_streamingReadAbortsOnRevokeAndWatchdogAndFailsClosedWithoutTimeout() = runBlocking {
        try {
            fun grantSession() = runBlocking {
                UserRootSession.resetForTests(
                    executor = { req ->
                        val stderr = req.entryMarker?.let { "$it:0\n" }.orEmpty()
                        RootProcessOutcome(0, "0\n".toByteArray(StandardCharsets.UTF_8), stderr)
                    },
                    probe = { "/system/bin/su" }
                )
                assertTrue(UserRootSession.requestAuthorization().succeeded)
            }

            // 1) Revoking authorization while stdout.read() is blocked immediately kills su and unregisters listener.
            grantSession()
            val baselineListeners = UserRootSession.revocationListenerCountForTests()
            val readEntered = CountDownLatch(1)
            val streamClosedOrKilled = CountDownLatch(1)
            val killedOnRevoke = AtomicBoolean(false)
            UserRootSession.directSuProcessFactoryForTests = { _ ->
                object : Process() {
                    override fun getOutputStream(): OutputStream = ByteArrayOutputStream()
                    override fun getInputStream(): InputStream = object : InputStream() {
                        override fun read(): Int = read(ByteArray(1), 0, 1)
                        override fun read(b: ByteArray, off: Int, len: Int): Int {
                            readEntered.countDown()
                            streamClosedOrKilled.await(5, TimeUnit.SECONDS)
                            throw IOException("pipe closed")
                        }
                        override fun close() { streamClosedOrKilled.countDown() }
                    }
                    override fun getErrorStream(): InputStream = ByteArrayInputStream(ByteArray(0))
                    override fun waitFor(): Int = 137
                    override fun waitFor(timeout: Long, unit: TimeUnit): Boolean = true
                    override fun exitValue(): Int = 137
                    override fun destroy() { killedOnRevoke.set(true); streamClosedOrKilled.countDown() }
                    override fun destroyForcibly(): Process {
                        killedOnRevoke.set(true)
                        streamClosedOrKilled.countDown()
                        return this
                    }
                }
            }
            val revokingStream = UserRootSession.openStreamingFile("/data/local/tmp/slow.bin", 1024L)
            assertEquals(baselineListeners + 1, UserRootSession.revocationListenerCountForTests())
            val readErr = AtomicReference<Throwable?>()
            val readerThread = Thread({
                try {
                    revokingStream.read(ByteArray(16))
                } catch (e: Throwable) {
                    readErr.set(e)
                }
            }, "test-root-blocking-read")
            readerThread.start()
            assertTrue("Reader must block inside stdout.read()", readEntered.await(2, TimeUnit.SECONDS))

            UserRootSession.revokeAuthorization()
            readerThread.join(2000L)
            assertFalse("Blocked reader must unblock promptly after revokeAuthorization", readerThread.isAlive)
            assertTrue("revokeAuthorization must forcibly destroy child su process", killedOnRevoke.get())
            assertTrue("Blocked read must fail with IOException on revoke", readErr.get() is IOException)
            assertEquals(
                "Revocation listener must be unregistered on close without leak",
                baselineListeners,
                UserRootSession.revocationListenerCountForTests()
            )

            // 2) Missing /system/bin/timeout must fail-closed without spawning su.
            grantSession()
            val spawnedWhenMissingTimeout = AtomicInteger(0)
            UserRootSession.timeoutBinaryAvailableForTests = { false }
            UserRootSession.directSuProcessFactoryForTests = { _ ->
                spawnedWhenMissingTimeout.incrementAndGet()
                error("should not spawn su when timeout binary is unavailable")
            }
            val noTimeoutErr = runCatching {
                UserRootSession.openStreamingFile("/data/local/tmp/no_timeout.bin", 1024L)
            }.exceptionOrNull()
            assertTrue("Missing /system/bin/timeout must fail-closed with IOException", noTimeoutErr is IOException)
            assertTrue(noTimeoutErr?.message.orEmpty().contains("timeout"))
            assertEquals(0, spawnedWhenMissingTimeout.get())

            // 3) Client-side watchdog timeout kills blocked process and wraps command with /system/bin/timeout.
            grantSession()
            val capturedArgs = AtomicReference<List<String>>()
            val watchdogUnblock = CountDownLatch(1)
            val killedByWatchdog = AtomicBoolean(false)
            UserRootSession.timeoutBinaryAvailableForTests = { true }
            UserRootSession.streamingTimeoutMsForTests = 150L
            UserRootSession.directSuProcessFactoryForTests = { args ->
                capturedArgs.set(args)
                object : Process() {
                    override fun getOutputStream(): OutputStream = ByteArrayOutputStream()
                    override fun getInputStream(): InputStream = object : InputStream() {
                        override fun read(): Int = read(ByteArray(1), 0, 1)
                        override fun read(b: ByteArray, off: Int, len: Int): Int {
                            watchdogUnblock.await(5, TimeUnit.SECONDS)
                            return -1
                        }
                        override fun close() { watchdogUnblock.countDown() }
                    }
                    override fun getErrorStream(): InputStream = ByteArrayInputStream(ByteArray(0))
                    override fun waitFor(): Int = 137
                    override fun waitFor(timeout: Long, unit: TimeUnit): Boolean = true
                    override fun exitValue(): Int = 137
                    override fun destroy() { killedByWatchdog.set(true); watchdogUnblock.countDown() }
                    override fun destroyForcibly(): Process {
                        killedByWatchdog.set(true)
                        watchdogUnblock.countDown()
                        return this
                    }
                }
            }
            val watchdogErr = runCatching {
                UserRootSession.openStreamingFile("/data/local/tmp/hung.bin", 1024L).use { it.read(ByteArray(16)) }
            }.exceptionOrNull()
            assertTrue(
                "Wrapped command must include /system/bin/timeout",
                capturedArgs.get()?.lastOrNull().orEmpty().contains("/system/bin/timeout -k 1s 30s")
            )
            assertTrue("Watchdog expiry must throw IOException", watchdogErr is IOException)
            assertTrue(watchdogErr?.message.orEmpty().contains("超时"))
            assertTrue("Watchdog must forcibly destroy hung child process", killedByWatchdog.get())
            assertEquals(baselineListeners, UserRootSession.revocationListenerCountForTests())

            // 4) P2-A: After verifyExitOnEof() fails with non-zero exit code, subsequent read() must still throw IOException (not -1).
            grantSession()
            UserRootSession.directSuProcessFactoryForTests = { _ ->
                object : Process() {
                    override fun getOutputStream(): OutputStream = ByteArrayOutputStream()
                    override fun getInputStream(): InputStream = ByteArrayInputStream(ByteArray(0))
                    override fun getErrorStream(): InputStream =
                        ByteArrayInputStream("permission denied".toByteArray(StandardCharsets.UTF_8))
                    override fun waitFor(): Int = 1
                    override fun waitFor(timeout: Long, unit: TimeUnit): Boolean = true
                    override fun exitValue(): Int = 1
                    override fun destroy() = Unit
                    override fun destroyForcibly(): Process = this
                }
            }
            val failingEofStream = UserRootSession.openStreamingFile("/data/local/tmp/denied.bin", 1024L)
            val firstErr = runCatching { failingEofStream.read(ByteArray(8)) }.exceptionOrNull()
            val secondErr = runCatching { failingEofStream.read(ByteArray(8)) }.exceptionOrNull()
            assertTrue("First read at failed EOF must throw IOException", firstErr is IOException)
            assertTrue("Second read after failed EOF must still throw IOException instead of returning -1", secondErr is IOException)
        } finally {
            UserRootSession.directSuProcessFactoryForTests = null
            UserRootSession.resetForTests()
        }
    }

    @Test
    fun companionBackupRegistry_emptySessionsArrayClearsActiveSessionId() {
        val ctx = FakeTestContext(tempFolder.newFolder("backup-empty-sessions"))
        val sp = AppPrefs.open(ctx, AppPrefs.AI_SESSIONS)
        assertTrue(sp.edit().putString(CompanionBackupRegistry.KEY_AI_ACTIVE_SESSION_ID, "stale-session").commit())

        assertTrue(CompanionBackupRegistry.restoreAiSessionsJson(ctx, "[]"))
        assertNull(
            "Restoring empty [] must remove stale active_session_id",
            sp.getString(CompanionBackupRegistry.KEY_AI_ACTIVE_SESSION_ID, null)
        )
    }

    @Test
    fun webDavSyncClient_isSameWebDavSnapshotPathUsesCanonicalUrlKey() {
        val server = "https://dav.example.com/root/"
        val target = WebDavEncryptedArchiveCodec.resolveWebDavRemoteFileUrl(
            server, "/GlobalMinusOne//my snap.gmo.enc", verifyDnsOnConnect = false
        ).getOrThrow()
        assertTrue(
            WebDavSyncClient.isSameWebDavSnapshotPath(
                server, target, "/GlobalMinusOne//my snap.gmo.enc", "GlobalMinusOne/my snap.gmo.enc"
            )
        )
        assertTrue(
            WebDavSyncClient.isSameWebDavSnapshotPath(
                server, target, "/GlobalMinusOne//my snap.gmo.enc", "/GlobalMinusOne/my snap.gmo.enc/"
            )
        )
        assertFalse(
            WebDavSyncClient.isSameWebDavSnapshotPath(
                server, target, "/GlobalMinusOne//my snap.gmo.enc", "GlobalMinusOne/other.gmo.enc"
            )
        )
    }

    @Test
    fun sharedAiLlmClient_compatRetryStopsAtMaxFourAttempts() = runBlocking {
        AiClientCompatPolicy.resetForTests()
        try {
            val attempts = AtomicInteger(0)
            val seenFlags = mutableListOf<AiRequestCompatFlags>()
            val req = AiChatRequest(
                baseUrl = "https://api.example.com/v1",
                apiKey = "sk-test",
                model = "o3-mini",
                messages = listOf(AiChatMessage("user", "hi"))
            )
            val errors = listOf(
                "HTTP 400: unsupported parameter: stream_options",
                "HTTP 400: unsupported parameter: max_completion_tokens",
                "HTTP 400: unsupported parameter: temperature",
                "HTTP 400: unsupported parameter: reasoning_effort",
                "HTTP 400: should never make 5th attempt"
            )
            val res = SharedAiLlmClient.executeWithCompatRetry(req) { flags ->
                val idx = attempts.getAndIncrement()
                seenFlags += flags
                Result.failure(IllegalStateException(errors[idx]))
            }
            assertTrue(res.isFailure)
            assertEquals("Compat retry must execute exactly 4 attempts (initial + 3 fallbacks, no 5th)", 4, attempts.get())
            assertTrue(seenFlags[0].sendStreamOptions && seenFlags[0].useMaxCompletionTokens && seenFlags[0].sendTemperature)
            assertFalse(seenFlags[1].sendStreamOptions)
            assertFalse(seenFlags[2].useMaxCompletionTokens)
            assertFalse(seenFlags[3].sendTemperature)
            assertTrue("4th failure must return directly without dropping reasoning_effort for a 5th attempt", seenFlags[3].sendReasoningParams)
        } finally {
            AiClientCompatPolicy.resetForTests()
        }
    }

    @Test
    fun aiModelPoolStore_bootstrapCommitFailureLeavesNoOrphanKeys() {
        AiModelPoolStore.resetForTest()
        val prefs = CommitControlledPrefs { false }
        val sa = ScreenAssistantConfig(
            llmBaseUrl = "https://api.example.com/v1",
            llmModel = "gpt-4o-mini"
        )
        val fakeBox = object : SecretBox {
            override fun encryptOrNull(plainText: String): String = "ENC:$plainText"
            override fun decryptResult(storedValue: String): Result<String> = Result.success(storedValue.removePrefix("ENC:"))
        }
        try {
            val loaded = AiModelPoolStore.loadFromPrefsWithKeys(prefs, sa) { cfg ->
                AiModelPoolStore.prepareBootstrapBundle(cfg, llmKey = "sk-secret", visionKey = "", secretBox = fakeBox)
            }
            assertTrue(loaded.profiles.isEmpty())
            assertNull("No orphan API key may remain when atomic commit fails", prefs.getString("api_key_migrated_llm", null))
            assertNull(prefs.getString(AiModelPoolStore.KEY_CONFIG_JSON, null))
        } finally {
            AiModelPoolStore.resetForTest()
        }
    }

    @Test
    fun screenAssistantSecretStore_andAppUpdateManagerHandleWriteFailuresExplicitly() {
        val prefs = MemoryPreferences(mapOf(ScreenAssistantSecretStore.KEY_LLM_API to "  sk-plain-123  "))
        val brokenBox = object : SecretBox {
            override fun encryptOrNull(plainText: String): String? = null
            override fun decryptResult(storedValue: String): Result<String> = Result.failure(IOException("broken"))
        }
        // Returns trimmed plaintext without crashing or deleting plaintext when KeyStore encryption fails.
        assertEquals("sk-plain-123", ScreenAssistantSecretStore.getSecretFromPrefs(prefs, ScreenAssistantSecretStore.KEY_LLM_API, brokenBox))
        assertEquals("  sk-plain-123  ", prefs.getString(ScreenAssistantSecretStore.KEY_LLM_API, null))

        // AppUpdateManager.savePreferences uses commit() and throws IOException on commit failure.
        val failPrefs = CommitControlledPrefs { false }
        val ctx = FakeTestContext(tempFolder.newFolder("update-commit-fail")) { failPrefs }
        val saveErr = runCatching {
            AppUpdateManager.savePreferences(ctx, channel = AppUpdateChannel.PRERELEASE)
        }.exceptionOrNull()
        assertTrue(saveErr is IOException)
        assertEquals(1, failPrefs.commitCalls.get())
        assertEquals(0, failPrefs.applyCalls.get())
    }

    @Test
    fun fileStorageAnalyzerEngine_exposesTruncationFlagWhenBucketExceedsLimit() = runBlocking {
        val root = BrowserLocation("root", path = "/storage/emulated/0/dups")
        val entries = (1..25).map { idx ->
            BrowserEntry(
                location = BrowserLocation("f$idx.bin", path = "/storage/emulated/0/dups/f$idx.bin"),
                name = "f$idx.bin",
                isDirectory = false,
                mimeType = "application/octet-stream",
                size = 1024L,
                modified = idx.toLong()
            )
        }
        val engine = FileStorageAnalyzerEngine(
            permissionKey = { "perm-1" },
            checkRead = {},
            listDirectory = { if (it.key == root.key) entries else emptyList() },
            openStream = { ByteArrayInputStream(ByteArray(1024) { 7 }) },
            scanCache = linkedMapOf(),
            duplicateCache = linkedMapOf()
        )
        val scan = engine.findDuplicateFilesDetailed(root, force = true)
        assertTrue("Scan with 25 same-size files must report truncated=true", scan.truncated)
        assertTrue(scan.truncationReasons.isNotEmpty())
        assertEquals(1, scan.groups.size)
        assertEquals(20, scan.groups[0].entries.size)
    }

    @Test
    fun accessibilityMouseController_restoreFailureTriggersCallbackOnlyOnce() {
        val ctx = FakeTestContext(tempFolder.newFolder("mouse-ctrl"))
        val wm = java.lang.reflect.Proxy.newProxyInstance(
            WindowManager::class.java.classLoader,
            arrayOf(WindowManager::class.java)
        ) { _, _, _ -> null } as WindowManager
        val view = View(ctx)
        val lp = WindowManager.LayoutParams().apply { flags = WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE }

        val restoreFailureCallbacks = AtomicInteger(0)
        val controller = AccessibilityMouseController(
            context = ctx,
            windows = wm,
            screenSize = { 1080 to 2400 },
            config = { SuspensionBallConfig(mouseMode = true) },
            onModeChanged = {},
            onBallRestoreFailure = { restoreFailureCallbacks.incrementAndGet() },
            updateSourceLayout = { _, _ -> throw IllegalStateException("wm rejected") },
            touchSlopPx = 24f,
            postDelayedAction = { _, _ -> },
            removeCallbacksAction = {},
            readLayoutParams = { lp },
            isViewAttached = { true },
            readVisibility = { View.VISIBLE },
            writeVisibility = { _, _ -> }
        )
        controller.seedPendingClickForTest(view, wasNotTouchable = true, serial = 1)
        controller.finishClickForTest(1)

        assertFalse(controller.active)
        assertEquals("onBallRestoreFailure must fire exactly once", 1, restoreFailureCallbacks.get())
    }

    @Test
    fun globalAccessibilityServiceHelpers_cancelDelayedLastAppGuardScenarioAndRecycleNode() {
        val scheduled = mutableListOf<Runnable>()
        val removed = mutableListOf<Runnable>()
        val scheduler = LastAppDoubleRecentsScheduler(
            postDelayed = { r, _ -> scheduled += r },
            removeCallbacks = { r -> removed += r }
        )
        val recentsCalls = AtomicInteger(0)
        var alive = true
        assertTrue(scheduler.trigger({ alive }) { recentsCalls.incrementAndGet(); true })
        assertEquals(1, recentsCalls.get())
        assertEquals(1, scheduled.size)

        // Cancel removes pending callback and prevents late execution.
        scheduler.cancel()
        assertEquals(1, removed.size)
        scheduled.first().run()
        assertEquals(1, recentsCalls.get())

        // Liveness guard prevents delayed fire after disconnect.
        scheduled.clear()
        assertTrue(scheduler.trigger({ alive }) { recentsCalls.incrementAndGet(); true })
        alive = false
        scheduled.first().run()
        assertEquals(2, recentsCalls.get())

        // Scenario apply guard catches runtime failure and rethrows CancellationException.
        assertFalse(executeScenarioApplySafely("com.demo", "test") { error("boom") })
        val cancelled = runCatching {
            executeScenarioApplySafely("com.demo", "test") { throw CancellationException("cancel") }
        }.exceptionOrNull()
        assertTrue(cancelled is CancellationException)

        // Node recycle helper recycles on API < 33 and skips recycle on API >= 33.
        val legacyRecycled = AtomicInteger(0)
        assertEquals(
            "com.demo.legacy",
            readNodePackageNameAndRecycle({ "com.demo.legacy" }, { legacyRecycled.incrementAndGet() }, Build.VERSION_CODES.S_V2)
        )
        assertEquals(1, legacyRecycled.get())

        val modernRecycled = AtomicInteger(0)
        assertEquals(
            "com.demo.modern",
            readNodePackageNameAndRecycle({ "com.demo.modern" }, { modernRecycled.incrementAndGet() }, Build.VERSION_CODES.TIRAMISU)
        )
        assertEquals(0, modernRecycled.get())
    }

    @Test
    fun privateWebProfile_andUiAppearanceStorePersistOffCallerThread() = runBlocking {
        PrivateWebProfile.resetCacheForTest()
        val privatePrefs = CommitControlledPrefs { true }
        val privateCtx = FakeTestContext(tempFolder.newFolder("private-profile")) { privatePrefs }
        val callerExec = Executors.newSingleThreadExecutor { Thread(it, "test-prefs-caller") }
        val callerDisp = callerExec.asCoroutineDispatcher()
        val ioExec = Executors.newSingleThreadExecutor { Thread(it, "test-appearance-io") }
        val ioDisp = ioExec.asCoroutineDispatcher()
        try {
            val profileName = "globalminusone_ephemeral_test_1"
            withContext(callerDisp) {
                PrivateWebProfile.addPending(privateCtx, profileName)
                assertTrue(profileName in PrivateWebProfile.pendingNames(privateCtx))
            }
            PrivateWebProfile.awaitPendingPersistenceForTest()
            val storedAfterAdd = privatePrefs.getStringSet("pending_profile_names", mutableSetOf()).orEmpty()
            assertTrue(profileName in storedAfterAdd)

            withContext(callerDisp) {
                PrivateWebProfile.removePending(privateCtx, profileName)
                assertFalse(profileName in PrivateWebProfile.pendingNames(privateCtx))
            }
            PrivateWebProfile.awaitPendingPersistenceForTest()
            val storedAfterRemove = privatePrefs.getStringSet("pending_profile_names", mutableSetOf()).orEmpty()
            assertFalse(profileName in storedAfterRemove)

            assertEquals("PrivateWebProfile must commit twice asynchronously", 2, privatePrefs.commitCalls.get())
            assertEquals(2, privatePrefs.commitThreads.size)
            assertTrue(
                "PrivateWebProfile commits must run on dedicated IO thread, not caller thread (was ${privatePrefs.commitThreads})",
                privatePrefs.commitThreads.all {
                    !it.startsWith("test-prefs-caller") && it.startsWith("gmo-private-web-profile-io")
                }
            )

            // UiAppearanceStore.setAccentPresetAsync executes commit() on the supplied IO dispatcher, not caller thread.
            UiAppearanceStore.resetForTest()
            val appearancePrefs = CommitControlledPrefs { true }
            val appearanceCtx = FakeTestContext(tempFolder.newFolder("appearance-store")) { appearancePrefs }
            val saved = withContext(callerDisp) {
                UiAppearanceStore.setAccentPresetAsync(appearanceCtx, GmoAccentPreset.AMBER, ioDisp)
            }
            assertTrue(saved)
            assertEquals(GmoAccentPreset.AMBER, UiAppearanceStore.accentPreset.value)
            assertTrue("UiAppearanceStore must persist via commit()", appearancePrefs.commitCalls.get() >= 1)
            assertTrue(
                "UiAppearanceStore commit must run on test-appearance-io, not test-prefs-caller (was ${appearancePrefs.commitThreads})",
                appearancePrefs.commitThreads.all {
                    it.startsWith("test-appearance-io") && !it.startsWith("test-prefs-caller")
                }
            )
        } finally {
            callerDisp.close()
            callerExec.shutdownNow()
            ioDisp.close()
            ioExec.shutdownNow()
            PrivateWebProfile.resetCacheForTest()
            UiAppearanceStore.resetForTest()
        }
    }
}
