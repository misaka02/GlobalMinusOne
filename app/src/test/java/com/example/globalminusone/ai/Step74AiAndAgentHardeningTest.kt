package com.example.globalminusone.ai

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.SharedPreferences
import com.example.globalminusone.AppOverlayHostBridge
import com.example.globalminusone.FileAccessActivity
import com.example.globalminusone.FileAccessIntentSpec
import com.example.globalminusone.core.ports.ActivityEntryRequests
import com.example.globalminusone.core.ports.ActivityEntryRequestsOwner
import com.example.globalminusone.core.ports.FileAccessRequest
import com.example.globalminusone.core.ports.PhotoCubePickerRequest
import com.example.globalminusone.core.ports.WidgetPickerRequest
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.agent.AgentChatUiMessage
import com.example.globalminusone.data.agent.AgentDeletedCardBackup
import com.example.globalminusone.data.agent.AgentMessageRole
import com.example.globalminusone.data.agent.AgentPrivacySettings
import com.example.globalminusone.data.agent.AgentSafetyTier
import com.example.globalminusone.data.agent.AgentSessionSummary
import com.example.globalminusone.data.agent.AgentToolRegistry
import com.example.globalminusone.data.agent.AgentUndoSnapshot
import com.example.globalminusone.data.agent.PendingAgentAction
import com.example.globalminusone.data.ai.AiModelPoolConfig
import com.example.globalminusone.data.ai.AiProviderProfile
import com.example.globalminusone.data.customcard.CustomCardPackageStore
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.data.security.SecretBox
import com.example.globalminusone.data.storage.AppPrefs
import com.example.globalminusone.data.storage.TransferStashStore
import com.example.globalminusone.system.PanelVisibilityRequests
import com.example.globalminusone.system.PanelVisibilityRequestsOwner
import com.example.globalminusone.system.agent.BatchExecutionState
import com.example.globalminusone.system.agent.PendingSessionPersist
import com.example.globalminusone.system.agent.SelfAgentActionRunner
import com.example.globalminusone.system.agent.SelfAgentOrchestrator
import com.example.globalminusone.system.agent.SelfAgentSessionPersistQueue
import com.example.globalminusone.system.agent.SelfAgentSessionStore
import com.example.globalminusone.system.agent.SelfAgentUndoAndApprovalSupport
import com.example.globalminusone.system.agent.UNVERIFIED_STASH_HASH
import com.example.globalminusone.system.agent.loadAgentPrivacyPrefs
import com.example.globalminusone.system.agent.runConfirmedBatchStep
import com.example.globalminusone.system.agent.saveAgentPrivacyPrefs
import com.example.globalminusone.system.ai.AiCaptureReturnTarget
import com.example.globalminusone.system.ai.AiChatMessage
import com.example.globalminusone.system.ai.AiChatRequest
import com.example.globalminusone.system.ai.AiLivePricingStore
import com.example.globalminusone.system.ai.AiModelPoolStore
import com.example.globalminusone.system.ai.AiUsageStatsStore
import com.example.globalminusone.system.ai.ScreenCaptureAiBridge
import com.example.globalminusone.system.ai.SharedAiLlmClient
import com.example.globalminusone.system.ai.launchAiAttachmentPicker
import com.example.globalminusone.testsupport.FakeTestContext
import com.example.globalminusone.testsupport.MemoryPreferences
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class Step74AiAndAgentHardeningTest {

    @After
    fun tearDown() {
        ScreenCaptureAiBridge.clearAll()
        AiModelPoolStore.resetForTest()
        AiUsageStatsStore.resetForTest()
        AiLivePricingStore.resetForTests()
        SelfAgentUndoAndApprovalSupport.resetForTests()
        AppRuntimeLogStore.clearLogs()
    }

    private class FailingCommitPreferences(
        initial: Map<String, Any?> = emptyMap(),
        var allowCommit: Boolean = true
    ) : SharedPreferences {
        private val delegate = MemoryPreferences(initial)
        override fun getAll(): MutableMap<String, *> = delegate.all
        override fun getString(key: String?, defValue: String?): String? = delegate.getString(key, defValue)
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            delegate.getStringSet(key, defValues)
        override fun getInt(key: String?, defValue: Int): Int = delegate.getInt(key, defValue)
        override fun getLong(key: String?, defValue: Long): Long = delegate.getLong(key, defValue)
        override fun getFloat(key: String?, defValue: Float): Float = delegate.getFloat(key, defValue)
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = delegate.getBoolean(key, defValue)
        override fun contains(key: String?): Boolean = delegate.contains(key)
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

        override fun edit(): SharedPreferences.Editor {
            val inner = delegate.edit()
            return object : SharedPreferences.Editor by inner {
                override fun putString(key: String?, value: String?): SharedPreferences.Editor = apply { inner.putString(key, value) }
                override fun remove(key: String?): SharedPreferences.Editor = apply { inner.remove(key) }
                override fun clear(): SharedPreferences.Editor = apply { inner.clear() }
                override fun commit(): Boolean = if (allowCommit) inner.commit() else false
                override fun apply() {
                    if (allowCommit) inner.apply()
                }
            }
        }
    }

    @Test
    fun aiAttachmentPickerRoutesThroughActivityEntryRequestsPortAndRollsBackOnFailure() {
        val capturedCode = AtomicInteger(-1)
        val capturedSpec = AtomicReference<FileAccessIntentSpec?>(null)
        val bridge = AppOverlayHostBridge(
            appContext = ContextWrapper(null),
            launchFileAccessSpec = { spec, code ->
                capturedSpec.set(spec)
                capturedCode.set(code)
                true
            }
        )
        assertTrue(bridge.openFileAccess(FileAccessRequest.PickAiAttachment(isImage = true, returnTargetName = "PANEL_AI_POD")))
        assertEquals(0x474D6A, capturedCode.get())
        assertEquals(FileAccessActivity.ACTION_PICK_AI_IMAGE, capturedSpec.get()?.action)
        assertEquals("PANEL_AI_POD", capturedSpec.get()?.extras?.get(FileAccessActivity.EXTRA_AI_RETURN_TARGET))
        assertEquals(
            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS or Intent.FLAG_ACTIVITY_NO_ANIMATION,
            capturedSpec.get()?.flags
        )

        assertTrue(bridge.openFileAccess(FileAccessRequest.PickAiAttachment(isImage = false, returnTargetName = "SETTINGS_AI")))
        assertEquals(FileAccessActivity.ACTION_PICK_AI_FILE, capturedSpec.get()?.action)
        assertEquals("SETTINGS_AI", capturedSpec.get()?.extras?.get(FileAccessActivity.EXTRA_AI_RETURN_TARGET))

        val seenRequests = mutableListOf<FileAccessRequest.PickAiAttachment>()
        val panelOpened = AtomicInteger(0)
        var portResult = true
        val portCtx = object : ContextWrapper(null), ActivityEntryRequestsOwner, PanelVisibilityRequestsOwner {
            override fun getApplicationContext(): Context = this
            override val activityEntryRequests: ActivityEntryRequests = object : ActivityEntryRequests {
                override fun openMainSettings(openScreen: String?, forceSettings: Boolean): Boolean = false
                override fun openWidgetPicker(request: WidgetPickerRequest): Boolean = false
                override fun openPhotoCubePicker(request: PhotoCubePickerRequest): Boolean = false
                override fun openFileAccess(request: FileAccessRequest): Boolean {
                    if (request is FileAccessRequest.PickAiAttachment) seenRequests += request
                    return portResult
                }
            }
            override val panelVisibilityRequests: PanelVisibilityRequests = object : PanelVisibilityRequests {
                override fun open(context: Context) { panelOpened.incrementAndGet() }
                override fun close(context: Context) = Unit
            }
        }

        assertTrue(launchAiAttachmentPicker(portCtx, isImage = true, returnTarget = AiCaptureReturnTarget.PANEL_AI_POD, targetSessionId = "s-1"))
        assertEquals(1, seenRequests.size)
        assertEquals(true, seenRequests.single().isImage)
        assertEquals("PANEL_AI_POD", seenRequests.single().returnTargetName)
        assertEquals("s-1", ScreenCaptureAiBridge.peekPendingRequest()?.targetSessionId)
        assertEquals(0, panelOpened.get())

        portResult = false
        assertFalse(launchAiAttachmentPicker(portCtx, isImage = false, returnTarget = AiCaptureReturnTarget.PANEL_AI_POD, targetSessionId = "s-2"))
        assertNull("Pending capture must roll back on launch failure", ScreenCaptureAiBridge.peekPendingRequest())
        assertTrue("Panel pod reopen must be requested on PANEL_AI_POD failure", ScreenCaptureAiBridge.consumeReopenPanelPodRequest())
        assertEquals("Panel visibility must reopen on failure", 1, panelOpened.get())

        val noOwnerCtx = object : ContextWrapper(null) {
            override fun getApplicationContext(): Context = this
        }
        assertFalse(launchAiAttachmentPicker(noOwnerCtx, isImage = true, returnTarget = AiCaptureReturnTarget.SETTINGS_AI))
        assertTrue(
            AppRuntimeLogStore.query(category = RuntimeLogCategory.AI_AGENT, limit = 10)
                .any { it.code == "AI_ATTACHMENT_PICKER_LAUNCH_FAIL" }
        )
    }

    @Test
    fun sharedAiLlmClientClassifiesHttpErrorsHtmlPagesAndTruncatedJson() = runBlocking {
        val executor = Executors.newFixedThreadPool(4)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 16).apply { this.executor = executor }
        server.createContext("/err401/chat/completions") { ex ->
            ex.requestBody.use { it.readBytes() }
            val body = """{"error":{"message":"invalid_api_key"}}""".toByteArray(Charsets.UTF_8)
            ex.responseHeaders.set("Content-Type", "application/json")
            ex.sendResponseHeaders(401, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.createContext("/err403/chat/completions") { ex ->
            ex.requestBody.use { it.readBytes() }
            val body = "<!DOCTYPE html><html><head><title>Cloudflare Block</title></head><body>Blocked</body></html>"
                .toByteArray(Charsets.UTF_8)
            ex.responseHeaders.set("Content-Type", "text/html; charset=utf-8")
            ex.sendResponseHeaders(403, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.createContext("/err429/chat/completions") { ex ->
            ex.requestBody.use { it.readBytes() }
            val body = """{"error":{"message":"rate_limit_exceeded"}}""".toByteArray(Charsets.UTF_8)
            ex.responseHeaders.set("Content-Type", "application/json")
            ex.sendResponseHeaders(429, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.createContext("/err502/chat/completions") { ex ->
            ex.requestBody.use { it.readBytes() }
            val body = "<html><head><title>502 Bad Gateway</title></head><body>nginx</body></html>".toByteArray(Charsets.UTF_8)
            ex.responseHeaders.set("Content-Type", "text/html")
            ex.sendResponseHeaders(502, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.createContext("/portal/models") { ex ->
            ex.requestBody.use { it.readBytes() }
            val body = "<!DOCTYPE html><html><head><title>WiFi Portal</title></head><body>Login</body></html>"
                .toByteArray(Charsets.UTF_8)
            ex.responseHeaders.set("Content-Type", "text/html")
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.createContext("/corrupt/chat/completions") { ex ->
            ex.requestBody.use { it.readBytes() }
            val body = """{"choices":[{"message":{"content":"truncated""".toByteArray(Charsets.UTF_8)
            ex.responseHeaders.set("Content-Type", "application/json")
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            val port = server.address.port
            val msg = listOf(AiChatMessage("user", "ping"))

            val r401 = SharedAiLlmClient.chatCompletion(AiChatRequest("http://127.0.0.1:$port/err401", "k", "m", msg))
            val m401 = r401.exceptionOrNull()?.message.orEmpty()
            assertTrue(m401, m401.startsWith("HTTP 401:") && m401.contains("鉴权失败") && m401.contains("invalid_api_key"))

            val r403 = SharedAiLlmClient.chatCompletion(AiChatRequest("http://127.0.0.1:$port/err403", "k", "m", msg))
            val m403 = r403.exceptionOrNull()?.message.orEmpty()
            assertTrue(m403, m403.startsWith("HTTP 403:") && m403.contains("HTML 错误页") && m403.contains("Cloudflare Block"))
            assertFalse(m403.contains("<html>"))

            val r429 = SharedAiLlmClient.chatCompletion(AiChatRequest("http://127.0.0.1:$port/err429", "k", "m", msg))
            val m429 = r429.exceptionOrNull()?.message.orEmpty()
            assertTrue(m429, m429.startsWith("HTTP 429:") && m429.contains("请求过于频繁"))

            val r502 = SharedAiLlmClient.chatCompletionStream(AiChatRequest("http://127.0.0.1:$port/err502", "k", "m", msg))
            val m502 = r502.exceptionOrNull()?.message.orEmpty()
            assertTrue(m502, m502.startsWith("HTTP 502:") && m502.contains("服务端暂时不可用") && m502.contains("502 Bad Gateway"))

            val rPortal = SharedAiLlmClient.fetchAvailableModels("http://127.0.0.1:$port/portal", "k")
            val mPortal = rPortal.exceptionOrNull()?.message.orEmpty()
            assertTrue(mPortal, mPortal.contains("HTML 网页而非 JSON") && mPortal.contains("WiFi Portal"))

            val rCorrupt = SharedAiLlmClient.chatCompletion(AiChatRequest("http://127.0.0.1:$port/corrupt", "k", "m", msg))
            assertTrue(rCorrupt.isFailure)
            assertTrue(
                "Truncated JSON must fail with SerializationException, got ${rCorrupt.exceptionOrNull()}",
                rCorrupt.exceptionOrNull() is SerializationException
            )
        } finally {
            server.stop(0)
            executor.shutdownNow()
        }
    }

    @Test
    fun sharedAiLlmClientSseRejectsTruncatedEmptyStreamAndHtmlBodyAndUnblocksNonStreamingCancel() = runBlocking {
        try {
            SharedAiLlmClient.parseSseResponseForTest("")
            fail("Empty SSE stream without [DONE] must fail")
        } catch (expected: IllegalStateException) {
            assertTrue(expected.message.orEmpty().contains("意外中断"))
        }

        try {
            SharedAiLlmClient.parseSseResponseForTest("<!DOCTYPE html><html><body>503</body></html>\n")
            fail("HTML body on SSE stream must fail")
        } catch (expected: IllegalStateException) {
            assertTrue(expected.message.orEmpty().contains("HTML 网页"))
        }

        try {
            SharedAiLlmClient.parseSseResponseForTest("data: {\"choices\":[{\"delta\":{\"content\":\"half\n")
            fail("Truncated JSON chunk without valid payloads must fail")
        } catch (expected: IllegalStateException) {
            assertTrue(expected.message.orEmpty().contains("流式响应解析失败"))
        }

        val ok = SharedAiLlmClient.parseSseResponseForTest(
            "data: {\"choices\":[{\"delta\":{\"content\":\"Hel\"}}]}\n\n" +
                "data: {\"choices\":[{\"delta\":{\"content\":\"lo\"}}]}\n\n" +
                "data: [DONE]\n\n"
        )
        assertEquals("Hello", ok.text)

        // Partial SSE chunks ending abruptly without [DONE] or finish_reason must fail (mid-stream drop).
        try {
            SharedAiLlmClient.parseSseResponseForTest(
                "data: {\"choices\":[{\"delta\":{\"content\":\"Hel\"},\"finish_reason\":null}]}\n\n"
            )
            fail("Mid-stream EOF without [DONE] or finish_reason must fail")
        } catch (expected: IllegalStateException) {
            assertTrue(expected.message.orEmpty().contains("中途意外中断"))
        }

        // Stream ending with explicit finish_reason (e.g. stop) without [DONE] succeeds cleanly.
        val finishReasonOk = SharedAiLlmClient.parseSseResponseForTest(
            "data: {\"choices\":[{\"delta\":{\"content\":\"Hi\"}}]}\n\n" +
                "data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\"}]}\n\n"
        )
        assertEquals("Hi", finishReasonOk.text)

        val requestArrived = CountDownLatch(1)
        val serverRelease = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        val singleThreadIo = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 8).apply { this.executor = executor }
        server.createContext("/slow/chat/completions") { ex ->
            ex.requestBody.use { it.readBytes() }
            requestArrived.countDown()
            serverRelease.await(5, TimeUnit.SECONDS)
            runCatching { ex.close() }
        }
        server.start()
        try {
            val t0 = System.currentTimeMillis()
            val caughtCancel = AtomicInteger(0)
            // Single-threaded ioDispatcher proves disconnect is decoupled and never self-blocks.
            val job = launch(Dispatchers.Default) {
                try {
                    SharedAiLlmClient.chatCompletion(
                        AiChatRequest(
                            "http://127.0.0.1:${server.address.port}/slow",
                            "k", "m", listOf(AiChatMessage("user", "hi")), timeoutMs = 15_000
                        ),
                        ioDispatcher = singleThreadIo
                    )
                } catch (c: CancellationException) {
                    caughtCancel.incrementAndGet()
                    throw c
                }
            }
            assertTrue(requestArrived.await(3, TimeUnit.SECONDS))
            job.cancel()
            job.join()
            val elapsed = System.currentTimeMillis() - t0
            assertTrue("Single-thread IO HTTP cancel must unblock fast without self-blocking (elapsed=${elapsed}ms)", elapsed < 2500L)
            assertEquals("CancellationException must propagate", 1, caughtCancel.get())
        } finally {
            serverRelease.countDown()
            server.stop(0)
            executor.shutdownNow()
            singleThreadIo.close()
        }
    }

    @Test
    fun aiStoresGuardCommitFailuresAndCorruptDiskLedgersWithoutWipingExistingData() {
        val p1 = AiProviderProfile("p1", "Provider 1", "https://api.example.com/v1", listOf("m1"), "m1")
        val initialCfg = AiModelPoolConfig(profiles = listOf(p1), activeAgentProfileId = "p1", activeAgentModel = "m1")
        val prefs = FailingCommitPreferences(allowCommit = true)
        assertTrue(AiModelPoolStore.persistConfigLocked(prefs, initialCfg))
        prefs.edit().putString(AiModelPoolStore.KEY_API_PREFIX + "p1", "enc_v1:keep_me").commit()

        // Simulate disk commit failure -> memory state must NOT publish dirty update, and log must record AI_POOL_COMMIT_FAIL.
        prefs.allowCommit = false
        val dirtyCfg = initialCfg.copy(profiles = emptyList(), activeAgentProfileId = "")
        assertFalse(AiModelPoolStore.persistConfigLocked(prefs, dirtyCfg))
        assertEquals(initialCfg, AiModelPoolStore.config.value)
        assertTrue(
            AppRuntimeLogStore.query(category = RuntimeLogCategory.AI_AGENT, limit = 10)
                .any { it.code == "AI_POOL_COMMIT_FAIL" }
        )

        val dir = Files.createTempDirectory("gmo-step74-stores-").toFile()
        try {
            val failingDeleteCtx = object : FakeTestContext(dir) {
                private val poolPrefs = FailingCommitPreferences(
                    initial = mapOf(
                        AiModelPoolStore.KEY_CONFIG_JSON to prefs.getString(AiModelPoolStore.KEY_CONFIG_JSON, ""),
                        AiModelPoolStore.KEY_API_PREFIX + "p1" to "enc_v1:must_survive"
                    ),
                    allowCommit = false
                )
                override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences =
                    if (name == AppPrefs.AI_MODEL_POOL.name) poolPrefs else super.getSharedPreferences(name, mode)
            }
            AiModelPoolStore.resetForTest()
            assertFalse("deleteProfile must fail when config commit fails", AiModelPoolStore.deleteProfile(failingDeleteCtx, "p1"))
            assertEquals(
                "API key must NOT be deleted when config commit fails",
                "enc_v1:must_survive",
                AppPrefs.open(failingDeleteCtx, AppPrefs.AI_MODEL_POOL).getString(AiModelPoolStore.KEY_API_PREFIX + "p1", null)
            )

            // Corrupt AI usage ledger recovers cleanly and logs AI_USAGE_DECODE_FAIL.
            val usageCtx = FakeTestContext(dir)
            AppPrefs.open(usageCtx, AppPrefs.AI_USAGE_STATS).edit().putString("ledger_json", "{broken_usage").commit()
            AiUsageStatsStore.resetForTest()
            AiUsageStatsStore.ensureLoaded(usageCtx)
            assertEquals(0, AiUsageStatsStore.snapshot.value.allTime.requestCount)
            assertTrue(
                AppRuntimeLogStore.query(category = RuntimeLogCategory.AI_AGENT, limit = 10)
                    .any { it.code == "AI_USAGE_DECODE_FAIL" }
            )
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun selfAgentPrivacyUsesAppPrefsAndBatchRunnerPropagatesCancellationAndFatalError() = runBlocking {
        val dir = Files.createTempDirectory("gmo-step74-agent-").toFile()
        try {
            val ctx = FakeTestContext(dir)
            val savedPrivacy = AgentPrivacySettings(allowReadNotes = true, allowReadClipboard = false, allowReadTodos = true, allowReadStash = false)
            saveAgentPrivacyPrefs(ctx, savedPrivacy)
            val rawPrefs = AppPrefs.open(ctx, AppPrefs.AI_AGENT_PRIVACY)
            assertTrue(rawPrefs.getBoolean("allow_notes", false))
            assertTrue(rawPrefs.getBoolean("allow_todos", false))
            assertFalse(rawPrefs.getBoolean("allow_clipboard", true))
            assertEquals(savedPrivacy, loadAgentPrivacyPrefs(ctx))

            val action = PendingAgentAction("a1", AgentToolRegistry.TOOL_MANAGE_CONTENT, "t", "s", AgentSafetyTier.WRITE_CONFIRM, "{}")
            val state = BatchExecutionState(emptySet())

            try {
                runConfirmedBatchStep(state, action, JsonObject(emptyMap())) {
                    throw CancellationException("user cancelled")
                }
                fail("CancellationException must propagate out of runConfirmedBatchStep")
            } catch (_: CancellationException) {
                // expected
            }

            try {
                runConfirmedBatchStep(state, action, JsonObject(emptyMap())) {
                    throw AssertionError("fatal vm assertion")
                }
                fail("Fatal Error must propagate out of runConfirmedBatchStep")
            } catch (expected: AssertionError) {
                assertEquals("fatal vm assertion", expected.message)
            }

            // Regular Exception is recorded cleanly in batch logs without crashing.
            runConfirmedBatchStep(state, action, JsonObject(emptyMap())) {
                throw IllegalStateException("recoverable step error")
            }
            assertEquals(0, state.okCount)
            assertTrue(state.logs.single().contains("recoverable step error"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun selfAgentCardUpdateRollbacksOnPageWriteFailureAndSessionQueueGuardsCorruptOrTombstonedSessions() = runBlocking {
        val dir = Files.createTempDirectory("gmo-step74-rollback-").toFile()
        try {
            val ctx = FakeTestContext(dir)
            val store = CustomCardPackageStore.forAppFilesDir(dir)
            val v1Json = """
                {
                  "manifest": {"id": "agent.rollback.card", "name": "Old Card", "version": "1.0.0", "runtime": "DECLARATIVE", "entry": "card.json", "permissions": ["storage"]},
                  "spec": {"body": [{"type": "text", "text": "v1"}]}
                }
            """.trimIndent()
            val v2Json = """
                {
                  "manifest": {"id": "agent.rollback.card", "name": "New Card", "version": "2.0.0", "runtime": "DECLARATIVE", "entry": "card.json", "permissions": ["storage"]},
                  "spec": {"body": [{"type": "text", "text": "v2"}]}
                }
            """.trimIndent()
            store.commitImport(store.inspectPackage(v1Json.toByteArray(), "v1.json").getOrThrow()).getOrThrow()
            store.writeStorage("agent.rollback.card", mapOf("k" to "v1-data")).getOrThrow()

            val stagedV2 = store.inspectPackage(v2Json.toByteArray(), "v2.json").getOrThrow()
            // Build repository with an invalid page where addComponentToPage fails (or locked immediately? Use read-only repo that rejects writes).
            val corruptPrefs = FailingCommitPreferences(
                initial = mapOf("state_json_v5" to "{corrupt_state_read_only"),
                allowCommit = false
            )
            val repo = MinusOneRepository(corruptPrefs)
            val pageId = repo.state.value.pages.first().id
            val updateAction = PendingAgentAction(
                actionId = "act-upd",
                toolName = AgentToolRegistry.TOOL_BUILD_CUSTOM_CARD,
                title = "Update Card",
                summary = "Update",
                tier = AgentSafetyTier.WRITE_CONFIRM,
                argumentsJson = "{}",
                stagedCustomCard = stagedV2,
                targetPageId = pageId
            )
            try {
                SelfAgentActionRunner.applyCustomCardInstallForDir(dir, repo, updateAction)
                fail("Expected failure when repository rejects page write")
            } catch (expected: IllegalStateException) {
                assertTrue(expected.message.orEmpty().contains("写入页面失败"))
            }
            val afterRollback = store.loadCard("agent.rollback.card")
            assertNotNull(afterRollback)
            assertEquals("1.0.0", afterRollback!!.record.manifest.version)
            assertEquals("Old Card", afterRollback.record.manifest.name)
            assertEquals("v1-data", store.readStorage("agent.rollback.card")["k"])

            // Corrupt session JSON decodes safely and logs AGENT_SESSION_DECODE_FAIL.
            assertTrue(SelfAgentSessionStore.decodeSessions("{not-valid-session-json").isEmpty())
            assertTrue(
                AppRuntimeLogStore.query(category = RuntimeLogCategory.AI_AGENT, limit = 10)
                    .any { it.code == "AGENT_SESSION_DECODE_FAIL" }
            )

            // Tombstoned session ignores stale persist calls.
            val sessionsFlow = MutableStateFlow<List<AgentSessionSummary>>(emptyList())
            val ticket = SelfAgentSessionPersistQueue.nextTicket("sess-dead")
            SelfAgentSessionPersistQueue.markTombstoned("sess-dead")
            SelfAgentSessionPersistQueue.persistOrdered(
                context = ctx,
                sessionId = "sess-dead",
                messages = listOf(AgentChatUiMessage(1L, AgentMessageRole.USER, "ghost")),
                ticket = ticket,
                sessionsFlow = sessionsFlow,
                ioDispatcher = Dispatchers.Unconfined
            )
            assertTrue(SelfAgentSessionStore.loadState(ctx).second.none { it.id == "sess-dead" })
            SelfAgentSessionPersistQueue.clearTombstone("sess-dead")

            // Partial undo failure keeps failed items in retrySnapshot and logs warning.
            val opId = "op-partial"
            val missingBackup = File(SelfAgentUndoAndApprovalSupport.undoStashDirForOperation(ctx, opId), "missing_backup.bin").absolutePath
            val inBoundsOrig = File(TransferStashStore.stashCacheDir(ctx), "orig.bin").absolutePath
            val partialSnap = AgentUndoSnapshot(
                description = "partial",
                preMutationConfigJson = "{}",
                preTransferStashFilePaths = mapOf(inBoundsOrig to missingBackup),
                deletedCards = listOf(AgentDeletedCardBackup("bad.card", "not-a-zip".toByteArray(), emptyMap(), true, emptyList())),
                operationId = opId
            )
            val report = SelfAgentUndoAndApprovalSupport.restoreSecondaryUndoState(ctx, partialSnap)
            assertFalse(report.isComplete)
            assertNotNull(report.retrySnapshot)
            assertEquals(1, report.retrySnapshot!!.deletedCards.size)
            assertEquals(1, report.retrySnapshot!!.preTransferStashFilePaths.size)
            assertTrue(
                AppRuntimeLogStore.query(category = RuntimeLogCategory.AI_AGENT, limit = 10)
                    .any { it.code == "AGENT_UNDO_CARD_RESTORE_FAIL" }
            )
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun aiModelPoolProtectsCorruptDiskAtomicityAndUpdateConfigFailureReturn() {
        val fakeBox = object : SecretBox {
            override fun encryptOrNull(raw: String): String = "enc:$raw"
            override fun decryptResult(stored: String): Result<String> = Result.success(stored.removePrefix("enc:"))
        }
        val dir = Files.createTempDirectory("gmo-step74-pool-p1-").toFile()
        try {
            // 1. upsertProfileInPrefs commits config + API key atomically: commit failure leaves NO orphan key.
            val failPrefs = FailingCommitPreferences(allowCommit = false)
            AiModelPoolStore.resetForTest()
            val pNew = AiProviderProfile("p_atom", "Atom", "https://api.example.com/v1", listOf("m1"), "m1")
            assertFalse(AiModelPoolStore.upsertProfileInPrefs(failPrefs, pNew, newApiKey = "sk-secret", secretBox = fakeBox))
            assertNull("API key must not be left orphaned on commit failure", failPrefs.getString(AiModelPoolStore.KEY_API_PREFIX + "p_atom", null))
            assertTrue(AiModelPoolStore.config.value.profiles.isEmpty())

            // Allow commit -> both config and key saved atomically.
            failPrefs.allowCommit = true
            assertTrue(AiModelPoolStore.upsertProfileInPrefs(failPrefs, pNew, newApiKey = "sk-secret", secretBox = fakeBox))
            assertEquals("enc:sk-secret", failPrefs.getString(AiModelPoolStore.KEY_API_PREFIX + "p_atom", null))
            assertEquals(1, AiModelPoolStore.config.value.profiles.size)

            // 2. updateConfig returning real persisted state when commit fails.
            val updateFailPrefs = FailingCommitPreferences(
                initial = mapOf(AiModelPoolStore.KEY_CONFIG_JSON to failPrefs.getString(AiModelPoolStore.KEY_CONFIG_JSON, "")),
                allowCommit = false
            )
            val updateFailCtx = object : FakeTestContext(dir) {
                override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences =
                    if (name == AppPrefs.AI_MODEL_POOL.name) updateFailPrefs else super.getSharedPreferences(name, mode)
            }
            AiModelPoolStore.resetForTest()
            val returned = AiModelPoolStore.updateConfig(updateFailCtx) { it.copy(dailyCostAlertUsd = 99.0) }
            assertEquals(0.0, returned.dailyCostAlertUsd, 0.0001)
            assertEquals(0.0, AiModelPoolStore.config.value.dailyCostAlertUsd, 0.0001)

            // 3. Corrupt disk config blocks subsequent writes instead of silently overwriting disk JSON.
            val corruptRaw = "{corrupt_pool_must_survive"
            val corruptPrefs = FailingCommitPreferences(
                initial = mapOf(
                    AiModelPoolStore.KEY_CONFIG_JSON to corruptRaw,
                    AiModelPoolStore.KEY_API_PREFIX + "old" to "enc:keep"
                ),
                allowCommit = true
            )
            val corruptCtx = object : FakeTestContext(dir) {
                override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences =
                    if (name == AppPrefs.AI_MODEL_POOL.name) corruptPrefs else super.getSharedPreferences(name, mode)
            }
            AiModelPoolStore.resetForTest()
            AiModelPoolStore.loadFromPrefs(corruptPrefs)
            assertTrue(AiModelPoolStore.isDiskConfigCorrupt())
            assertFalse(AiModelPoolStore.upsertProfileInPrefs(corruptPrefs, pNew, newApiKey = "sk-2", secretBox = fakeBox))
            val updatedCorrupt = AiModelPoolStore.updateConfig(corruptCtx) { it.copy(dailyCostAlertCny = 88.0) }
            assertEquals(0.0, updatedCorrupt.dailyCostAlertCny, 0.0001)
            assertFalse(AiModelPoolStore.deleteProfile(corruptCtx, "old"))
            assertEquals(corruptRaw, corruptPrefs.getString(AiModelPoolStore.KEY_CONFIG_JSON, null))
            assertEquals("enc:keep", corruptPrefs.getString(AiModelPoolStore.KEY_API_PREFIX + "old", null))
            assertTrue(
                AppRuntimeLogStore.query(category = RuntimeLogCategory.AI_AGENT, limit = 10)
                    .any { it.code == "AI_POOL_CORRUPT_WRITE_BLOCKED" }
            )
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun agentGuardsPreBackupFailureListFailureUnverifiedStashUndoBoundariesCleanupAndQueueMetadata() = runBlocking {
        val dir = Files.createTempDirectory("gmo-step74-agent-p1-").toFile()
        try {
            val ctx = FakeTestContext(dir)
            val store = CustomCardPackageStore.forAppFilesDir(ctx.filesDir)
            val v1Json = """
                {
                  "manifest": {"id": "guard.overwrite.card", "name": "Old V1", "version": "1.0.0", "runtime": "DECLARATIVE", "entry": "card.json", "permissions": ["storage"]},
                  "spec": {"body": [{"type": "text", "text": "v1"}]}
                }
            """.trimIndent()
            val v2Json = """
                {
                  "manifest": {"id": "guard.overwrite.card", "name": "New V2", "version": "2.0.0", "runtime": "DECLARATIVE", "entry": "card.json", "permissions": ["storage"]},
                  "spec": {"body": [{"type": "text", "text": "v2"}]}
                }
            """.trimIndent()
            store.commitImport(store.inspectPackage(v1Json.toByteArray(), "v1.json").getOrThrow()).getOrThrow()

            // 1. Pre-update backup failure (> 5MB incompressible blob inside card dir) aborts overwrite before mutating v1.
            val oversizedFile = File(File(store.rootDir, "guard.overwrite.card"), "bloated.bin")
            val incompressibleBytes = ByteArray(CustomCardPackageStore.MAX_PACKAGE_BYTES + 4096)
            java.util.Random(42L).nextBytes(incompressibleBytes)
            oversizedFile.writeBytes(incompressibleBytes)
            val repo = MinusOneRepository(MemoryPreferences())
            val stagedV2 = store.inspectPackage(v2Json.toByteArray(), "v2.json").getOrThrow()
            val overwriteAction = PendingAgentAction(
                actionId = "act-ov",
                toolName = AgentToolRegistry.TOOL_BUILD_CUSTOM_CARD,
                title = "Overwrite",
                summary = "Overwrite",
                tier = AgentSafetyTier.WRITE_CONFIRM,
                argumentsJson = "{}",
                stagedCustomCard = stagedV2,
                targetPageId = repo.state.value.pages.first().id
            )
            try {
                SelfAgentActionRunner.applyCustomCardInstallForDir(ctx.filesDir, repo, overwriteAction)
                fail("Overwrite must abort when pre-update backup fails")
            } catch (expected: IllegalStateException) {
                assertTrue(expected.message.orEmpty().contains("备份旧版本失败"))
            }
            assertEquals("1.0.0", store.loadCard("guard.overwrite.card")!!.record.manifest.version)
            assertTrue(
                AppRuntimeLogStore.query(category = RuntimeLogCategory.AI_AGENT, limit = 10)
                    .any { it.code == "AGENT_CARD_PREBACKUP_FAIL" }
            )
            oversizedFile.delete()

            // 2. Unknown existingIdsBefore (null on listInstalled failure) must NOT schedule card for undo deletion.
            val unknownListState = BatchExecutionState(existingIdsBefore = null)
            runConfirmedBatchStep(unknownListState, overwriteAction, JsonObject(emptyMap())) { "ok" }
            assertTrue(unknownListState.installedCardsToRemove.isEmpty())

            // 3. Unverified / blank postMutationStashHash rejects stash undo instead of bypassing check.
            val unverifiedStashSnap = AgentUndoSnapshot(
                description = "unverified-stash",
                preMutationConfigJson = repo.exportConfigCode(),
                preTransferStashJson = "[]",
                postMutationStashHash = UNVERIFIED_STASH_HASH,
                operationId = "op-unverified"
            )
            val unverifiedRes = SelfAgentActionRunner.undoSnapshot(ctx, repo, unverifiedStashSnap)
            assertTrue(unverifiedRes.isFailure)
            assertTrue(unverifiedRes.exceptionOrNull()?.message.orEmpty().contains("无法校验中转站执行后状态"))

            // 4. Out-of-bounds stash restore paths are rejected without touching host files.
            val outsideTarget = File(dir, "outside_target.txt")
            val outsideBackup = File(dir, "outside_backup.txt").apply { writeText("keep-backup") }
            val boundarySnap = AgentUndoSnapshot(
                description = "boundary",
                preMutationConfigJson = "{}",
                preTransferStashFilePaths = mapOf(outsideTarget.absolutePath to outsideBackup.absolutePath),
                operationId = "op-boundary"
            )
            val boundaryReport = SelfAgentUndoAndApprovalSupport.restoreSecondaryUndoState(ctx, boundarySnap)
            assertFalse(boundaryReport.isComplete)
            assertFalse("Out-of-bounds target must not be written", outsideTarget.exists())
            assertTrue("Out-of-bounds backup must not be deleted", outsideBackup.isFile)
            assertTrue(
                AppRuntimeLogStore.query(category = RuntimeLogCategory.AI_AGENT, limit = 10)
                    .any { it.code == "AGENT_UNDO_FILE_BOUNDARY_REJECT" }
            )

            // 5. restoreDeletedCardBackups cleans up half-installed card when storage restoration fails.
            val validZip = store.exportCardZipBytes("guard.overwrite.card").getOrThrow()
            assertTrue(store.deleteCard("guard.overwrite.card"))
            val oversizedStorage = mapOf("huge" to "x".repeat(CustomCardPackageStore.MAX_STORAGE_BYTES + 1024))
            val halfInstallSnap = AgentUndoSnapshot(
                description = "half-install",
                preMutationConfigJson = "{}",
                deletedCards = listOf(
                    AgentDeletedCardBackup("guard.overwrite.card", validZip, oversizedStorage, true, emptyList())
                ),
                operationId = "op-half"
            )
            val halfReport = SelfAgentUndoAndApprovalSupport.restoreSecondaryUndoState(ctx, halfInstallSnap)
            assertFalse(halfReport.isComplete)
            assertNull(
                "Half-installed card must be cleaned up when post-import storage restore fails",
                store.loadCard("guard.overwrite.card")
            )

            // 6. Failed/missing background notice must not pollute rollback memory sets, and provider metadata forwards cleanly.
            val flow = MutableStateFlow<List<AgentSessionSummary>>(emptyList())
            val missingSid = "sess-missing-bg"
            SelfAgentSessionPersistQueue.appendNoticeToBackgroundSession(
                context = ctx,
                sessionId = missingSid,
                notice = AgentChatUiMessage(99L, AgentMessageRole.SYSTEM_NOTICE, "orphan"),
                sessionsFlow = flow,
                ioDispatcher = Dispatchers.Unconfined,
                rollbackConfirmedMessageId = 10L
            )
            val t1 = SelfAgentSessionPersistQueue.nextTicket(missingSid)
            val confirmedMsg = AgentChatUiMessage(10L, AgentMessageRole.ASSISTANT, "action", actionsConfirmed = true)
            SelfAgentSessionPersistQueue.persistConfirmResult(
                context = ctx,
                sessionId = missingSid,
                notice = AgentChatUiMessage(100L, AgentMessageRole.SYSTEM_NOTICE, "ok"),
                foregroundPersist = PendingSessionPersist(
                    sessionId = missingSid,
                    messages = listOf(confirmedMsg),
                    ticket = t1,
                    lastOutboundProviderKey = "prov-alpha",
                    providerIsolationCutoffMessageId = 42L
                ),
                appendToBackground = false,
                sessionsFlow = flow,
                ioDispatcher = Dispatchers.Unconfined
            )
            val persisted = SelfAgentSessionStore.loadState(ctx).second.first { it.id == missingSid }
            assertTrue(
                "Failed background notice must not leak rollbackConfirmedMessageId into future persist",
                persisted.messages.first { it.id == 10L }.actionsConfirmed
            )
            assertEquals("prov-alpha", persisted.lastOutboundProviderKey)
            assertEquals(42L, persisted.providerIsolationCutoffMessageId)

            val t2 = SelfAgentSessionPersistQueue.nextTicket(missingSid)
            SelfAgentSessionPersistQueue.recordPrivacyRevocationOrdered(
                context = ctx,
                activeSessionId = missingSid,
                activeLastMessageId = 10L,
                pending = PendingSessionPersist(
                    sessionId = missingSid,
                    messages = listOf(confirmedMsg),
                    ticket = t2,
                    lastOutboundProviderKey = "prov-beta",
                    providerIsolationCutoffMessageId = 55L
                ),
                sessionsFlow = flow
            )
            val afterRevoke = SelfAgentSessionStore.loadState(ctx).second.first { it.id == missingSid }
            assertEquals("prov-beta", afterRevoke.lastOutboundProviderKey)
            assertEquals(55L, afterRevoke.providerIsolationCutoffMessageId)
        } finally {
            dir.deleteRecursively()
        }
    }
}
