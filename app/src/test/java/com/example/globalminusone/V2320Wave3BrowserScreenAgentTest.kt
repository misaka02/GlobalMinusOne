package com.example.globalminusone

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import com.example.globalminusone.browser.BrowserDataClearStatus
import com.example.globalminusone.browser.BrowserDataCleaner
import com.example.globalminusone.browser.BrowserJsDialogController
import com.example.globalminusone.browser.BrowserJsDialogState
import com.example.globalminusone.browser.PrivateGraceController
import com.example.globalminusone.browser.PrivateHideAction
import com.example.globalminusone.browser.resolvePrivateHideAction
import com.example.globalminusone.data.agent.AgentChatUiMessage
import com.example.globalminusone.data.agent.AgentMessageRole
import com.example.globalminusone.data.ai.AiCostSource
import com.example.globalminusone.data.ai.AiPricingCatalog
import com.example.globalminusone.data.ai.AiProviderProfile
import com.example.globalminusone.data.ai.AiTokenUsage
import com.example.globalminusone.data.ai.AiUsageBucket
import com.example.globalminusone.screenassistant.FallbackRequestBudget
import com.example.globalminusone.screenassistant.ScreenOcrCoordinator
import com.example.globalminusone.screenassistant.ScreenTextBlock
import com.example.globalminusone.screenassistant.translateChunkWithRequestBudget
import com.example.globalminusone.screenassistant.translateItemsWithBoundedFallback
import com.example.globalminusone.screenassistant.translateLlmBatchesConcurrently
import com.example.globalminusone.service.overlay.resolveEffectiveImeBottomPx
import com.example.globalminusone.service.screenassistant.ManagedBitmapLease
import com.example.globalminusone.system.ShizukuShellService
import com.example.globalminusone.system.agent.SelfAgentSessionStore
import com.example.globalminusone.system.agent.SelfAgentUndoAndApprovalSupport
import com.example.globalminusone.system.agent.computeEffectiveHistoryCutoff
import com.example.globalminusone.system.agent.evaluateProviderSwitch
import com.example.globalminusone.system.agent.loadSessionGuardMetadata
import com.example.globalminusone.system.ai.AiUsageParser
import com.example.globalminusone.system.ai.CapturedScreenAttachment
import com.example.globalminusone.ui.panel.agent.SessionDraftState
import com.example.globalminusone.ui.panel.agent.summarizeSessionUsageBucket
import com.example.globalminusone.ui.panel.cards.clearPendingJobIfCurrent
import com.example.globalminusone.ui.panel.keyboard.KeyboardSharedAppIndexCache
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

private class Wave3MemoryPrefs : SharedPreferences {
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
        override fun remove(key: String?) = apply { if (key != null) removals.add(key) }
        override fun clear() = apply { clearAll = true }
        override fun commit(): Boolean {
            synchronized(map) {
                if (clearAll) map.clear()
                removals.forEach { map.remove(it) }
                pending.forEach { (k, v) -> if (v == null) map.remove(k) else map[k] = v }
            }
            return true
        }
        override fun apply() {
            commit()
        }
    }
}

private class Wave3PrefsContext : ContextWrapper(null) {
    private val stores = ConcurrentHashMap<String, SharedPreferences>()
    override fun getApplicationContext(): Context = this
    override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
        stores.computeIfAbsent(name) { Wave3MemoryPrefs() }
}

class V2320Wave3BrowserScreenAgentTest {

    @After
    fun tearDown() {
        SelfAgentUndoAndApprovalSupport.resetForTests()
        KeyboardSharedAppIndexCache.resetForTests()
    }

    @Test
    fun w3_01_jsDialogControllerAndPrivateGracePeriod() {
        val ctrl = BrowserJsDialogController()
        var cancelledCount = 0
        var confirmedPrompt = ""

        ctrl.showConfirm("https://a.test", "Continue?", confirm = {}, cancel = { cancelledCount++ })
        assertTrue(ctrl.activeDialog is BrowserJsDialogState.Confirm)

        // Replacing active dialog must auto-cancel prior JsResult once.
        ctrl.showPrompt(
            "https://b.test",
            "Code?",
            "123",
            confirm = { confirmedPrompt = it },
            cancel = { cancelledCount++ }
        )
        assertEquals(1, cancelledCount)
        ctrl.confirm("9999")
        ctrl.cancel() // idempotent no-op after confirm
        assertEquals("9999", confirmedPrompt)
        assertEquals(1, cancelledCount)
        assertNull(ctrl.activeDialog)

        ctrl.showAlert("https://c.test", "Notice", confirm = {}, cancel = { cancelledCount++ })
        ctrl.dismissAll()
        assertEquals(2, cancelledCount)
        assertNull(ctrl.activeDialog)

        assertEquals(PrivateHideAction.CLEAR_IMMEDIATELY, resolvePrivateHideAction(false, true, 0))
        assertEquals(PrivateHideAction.START_GRACE_TIMER, resolvePrivateHideAction(false, true, 60))
        assertEquals(PrivateHideAction.KEEP_ACTIVE, resolvePrivateHideAction(true, true, 60))

        val grace = PrivateGraceController()
        grace.schedule(60, 1_000L)
        assertFalse(grace.isExpired(60_999L))
        assertTrue(grace.isExpired(61_000L))
        grace.cancelOnVisible()
        assertFalse(grace.isExpired(120_000L))
    }

    @Test
    fun w3_02_browserDataCleanerTreatsNullMessageFlushExceptionAsFailure() {
        var receipt: com.example.globalminusone.browser.BrowserDataClearReceipt? = null
        BrowserDataCleaner.clearBrowserWebData(
            hasWebView = true,
            clearCacheAction = {},
            clearFormDataAction = {},
            removeCookiesAsync = { cb -> cb(true) },
            flushCookies = { throw IOException() },
            onResult = { receipt = it }
        )
        assertNotNull(receipt)
        assertEquals(BrowserDataClearStatus.FAILED, receipt!!.status)
        assertTrue(receipt!!.detailMessage.contains("Cookie 持久化失败"))
    }

    @Test
    fun w3_03_llmBatchConcurrentPartialSuccessAndBoundedMyMemoryFallback() = runBlocking {
        val blocks = (0 until 5).map { idx ->
            ScreenTextBlock(id = "b$idx", text = "Text $idx", leftPx = 0, topPx = idx * 10, rightPx = 50, bottomPx = idx * 10 + 8)
        }
        val outcome = translateLlmBatchesConcurrently(blocks, batchSize = 3, maxConcurrency = 2) { batch ->
            if (batch.first().id == "b0") {
                delay(40L)
                Result.success(batch.map { it.copy(translatedText = "译_${it.text}") })
            } else {
                Result.failure(IllegalStateException("batch 2 failed"))
            }
        }
        assertEquals(1, outcome.succeededBatches)
        assertEquals(1, outcome.failedBatches)
        assertEquals(5, outcome.blocks.size)
        assertEquals("译_Text 0", outcome.blocks[0].translatedText)
        assertEquals("译_Text 2", outcome.blocks[2].translatedText)
        assertNull(outcome.blocks[3].translatedText)

        val fallback = translateItemsWithBoundedFallback(
            items = listOf("a", "b", "c", "d", "e", "f"),
            maxConcurrency = 3,
            totalBudgetMs = 200L
        ) { item ->
            if (item == "a") {
                "甲"
            } else {
                delay(800L)
                "慢_$item"
            }
        }
        assertTrue(fallback.timedOut)
        assertEquals("甲", fallback.items[0])
        assertEquals("f", fallback.items.last())
    }

    @Test
    fun w3_04_postJsonWithAuthCancellableDisconnectsOnCancel() = runBlocking {
        val entered = CountDownLatch(1)
        val released = CountDownLatch(1)
        val disconnected = AtomicBoolean(false)

        val opener: (URL) -> HttpURLConnection = { targetUrl ->
            object : HttpURLConnection(targetUrl) {
                override fun connect() = Unit
                override fun usingProxy(): Boolean = false
                override fun getOutputStream(): OutputStream = ByteArrayOutputStream()
                override fun getResponseCode(): Int {
                    entered.countDown()
                    released.await(5, TimeUnit.SECONDS)
                    throw IOException("disconnected")
                }
                override fun disconnect() {
                    disconnected.set(true)
                    released.countDown()
                }
            }
        }

        val job = launch(Dispatchers.Default) {
            ScreenOcrCoordinator.postJsonWithAuthCancellable(
                endpoint = "http://127.0.0.1:18080/v1/chat/completions",
                bearerKey = "k",
                jsonBody = "{}",
                timeoutMs = 5_000,
                connectionOpener = opener
            )
        }
        assertTrue("HTTP call should reach responseCode wait", entered.await(3, TimeUnit.SECONDS))
        job.cancel()
        job.join()
        assertTrue("Cancellation must trigger HttpURLConnection.disconnect()", disconnected.get())
    }

    @Test
    fun w3_07_sessionDraftPrunesDeletedAndKeyboardCacheClear() {
        var active = "s1"
        val draft = SessionDraftState { active }
        draft.text = "draft s1"
        draft.attachment = CapturedScreenAttachment(1L, 100L, "src", "ocr", "", width = 100, height = 100)
        active = "s2"
        draft.switchTo("s2")
        draft.text = "draft s2"

        draft.pruneDeletedSessions(setOf("s2"))
        active = "s1"
        draft.switchTo("s1")
        assertEquals("", draft.text)
        assertNull(draft.attachment)

        KeyboardSharedAppIndexCache.clear()
        assertNull(KeyboardSharedAppIndexCache.peekCached(0, 0))
    }

    @Test
    fun w3_08_edgeTriggerImeFallbackResolvesMaxInset() {
        assertEquals(720, resolveEffectiveImeBottomPx(avoidInputMethod = true, callbackImeBottomPx = 0, windowMetricsImeBottomPx = 720))
        assertEquals(840, resolveEffectiveImeBottomPx(avoidInputMethod = true, callbackImeBottomPx = 840, windowMetricsImeBottomPx = 720))
        assertEquals(0, resolveEffectiveImeBottomPx(avoidInputMethod = false, callbackImeBottomPx = 720, windowMetricsImeBottomPx = 720))
    }

    @Test
    fun w3_09_shellCommandPendingJobGuardPreservesNewJob() {
        val oldJob = Job()
        val newJob = Job()
        assertSame(newJob, clearPendingJobIfCurrent(newJob, oldJob))
        assertNull(clearPendingJobIfCurrent(newJob, newJob))
    }

    @Test
    fun w3_10_shizukuShellServiceDestroysProcessImmediatelyOnTruncation() {
        val destroyed = AtomicBoolean(false)
        val exitLatch = CountDownLatch(1)
        val fakeProc = object : java.lang.Process() {
            override fun getOutputStream(): OutputStream = ByteArrayOutputStream()
            override fun getInputStream(): InputStream = object : InputStream() {
                override fun read(): Int = if (destroyed.get()) -1 else 'A'.code
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    if (destroyed.get()) return -1
                    val n = minOf(len, 512)
                    for (i in 0 until n) b[off + i] = 'A'.code.toByte()
                    return n
                }
            }
            override fun getErrorStream(): InputStream = ByteArrayInputStream(ByteArray(0))
            override fun waitFor(): Int {
                exitLatch.await(5, TimeUnit.SECONDS)
                return 137
            }
            override fun waitFor(timeout: Long, unit: TimeUnit): Boolean =
                exitLatch.await(timeout, unit)
            override fun exitValue(): Int {
                if (!destroyed.get()) throw IllegalThreadStateException("still running")
                return 137
            }
            override fun destroy() {
                destroyed.set(true)
                exitLatch.countDown()
            }
            override fun destroyForcibly(): java.lang.Process {
                destroy()
                return this
            }
        }
        val t0 = System.nanoTime()
        val result = ShizukuShellService.executeProcess(fakeProc, 10, 1024)
        val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0)
        assertTrue("Process must be destroyed on output overflow", destroyed.get())
        assertTrue(result.truncated)
        assertFalse("Truncation SIGKILL must not be reported as timeout", result.timedOut)
        assertTrue(result.text.contains("（输出已截断）"))
        assertTrue("Truncation kill should finish well before timeout (elapsed=${elapsedMs}ms)", elapsedMs < 2000L)
    }

    @Test
    fun w3_11_managedBitmapLeaseRecyclesOnlyWhenRetiredAndZeroReaders() {
        val recycleCount = AtomicInteger(0)
        val lease = ManagedBitmapLease("bmp-token") { recycleCount.incrementAndGet() }

        assertTrue(lease.tryAcquire())
        assertTrue(lease.tryAcquire())
        lease.retire()
        assertFalse("Must not recycle while 2 active readers hold leases", lease.isRecycled)
        assertEquals(0, recycleCount.get())

        assertFalse("New readers must be rejected after retire", lease.tryAcquire())
        lease.release()
        assertEquals(0, recycleCount.get())
        lease.release()
        assertTrue(lease.isRecycled)
        assertEquals(1, recycleCount.get())
    }

    @Test
    fun w3_12_aiCostSourceDistinguishesCustomZeroLocalFreeAndLegacy() {
        val usage = AiTokenUsage(promptTokens = 1000, completionTokens = 500, totalTokens = 1500)
        val customZero = AgentChatUiMessage(
            id = 1L, role = AgentMessageRole.ASSISTANT, text = "ok", usage = usage,
            costAmount = 0.0, currencySymbol = "¥", costSource = AiCostSource.CUSTOM
        )
        val localFree = AgentChatUiMessage(
            id = 2L, role = AgentMessageRole.ASSISTANT, text = "ok", usage = usage,
            costAmount = 0.0, currencySymbol = "¥", costSource = AiCostSource.LOCAL_FREE
        )
        val legacyZero = AgentChatUiMessage(
            id = 3L, role = AgentMessageRole.ASSISTANT, text = "ok", usage = usage,
            costAmount = 0.0, currencySymbol = "¥", costEstimated = false, costSource = null
        )

        assertTrue(
            AiUsageParser.formatCompactMessageUsage(usage, 0.0, "¥", false, costSource = AiCostSource.CUSTOM)
                .contains("¥0.00")
        )
        assertTrue(
            AiUsageParser.formatCompactMessageUsage(usage, 0.0, "¥", false, costSource = AiCostSource.LOCAL_FREE)
                .contains("本地免费")
        )
        val legacyFormatted = AiUsageParser.formatCompactMessageUsage(usage, 0.0, "¥", false, costSource = null)
        assertTrue(legacyFormatted.contains("未分类"))
        assertFalse(legacyFormatted.contains("本地免费"))

        assertEquals("¥0.00", AiPricingCatalog.formatBucketCost(summarizeSessionUsageBucket(listOf(customZero))))
        assertEquals("本地免费", AiPricingCatalog.formatBucketCost(summarizeSessionUsageBucket(listOf(localFree))))
        assertEquals("未分类", AiPricingCatalog.formatBucketCost(summarizeSessionUsageBucket(listOf(legacyZero))))

        val zeroRateProfile = AiProviderProfile(
            id = "p", name = "Local", baseUrl = "http://127.0.0.1:11434/v1"
        )
        assertEquals(AiCostSource.LOCAL_FREE, AiPricingCatalog.computeCost(zeroRateProfile, "qwen2.5:7b", usage).costSource)
        assertEquals("¥0.00", AiPricingCatalog.formatBucketCost(AiUsageBucket(requestCount = 1, zeroCustomRequests = 1)))
    }

    @Test
    fun w3_13_privacyRevocationPersistsAcrossReloadAndProviderSwitchIsolates() {
        val ctx = Wave3PrefsContext()
        val oldMsgs = listOf(
            AgentChatUiMessage(10L, AgentMessageRole.USER, "old secret", createdAtMs = 1_000L),
            AgentChatUiMessage(11L, AgentMessageRole.ASSISTANT, "old reply", createdAtMs = 1_100L)
        )
        SelfAgentSessionStore.saveSession(ctx, "s-priv", oldMsgs, nowMs = 1_200L)
        SelfAgentSessionStore.recordPrivacyRevocation(ctx, "s-priv", 11L, nowMs = 2_000L)

        // Simulate cold process restart by clearing in-memory cutoff cache.
        SelfAgentUndoAndApprovalSupport.resetForTests()
        val (meta, revokedAt) = loadSessionGuardMetadata(ctx, "s-priv")
        assertEquals(2_000L, revokedAt)
        assertTrue(meta.privacyCutoffMessageId >= 11L)

        val postMsgs = oldMsgs + AgentChatUiMessage(12L, AgentMessageRole.USER, "new msg", createdAtMs = 3_000L)
        val effectiveCutoff = computeEffectiveHistoryCutoff(
            sessionId = "s-priv",
            messages = postMsgs,
            persistedPrivacyCutoffId = meta.privacyCutoffMessageId,
            globalPrivacyRevocationAtMs = revokedAt,
            providerIsolationCutoffId = meta.providerIsolationCutoffMessageId
        )
        assertEquals(11L, effectiveCutoff)

        val switchDecision = evaluateProviderSwitch(
            previousProviderKey = "api.openai.com|openai_chat",
            targetProviderKey = "api.deepseek.com|openai_chat",
            historyBeforeTurn = postMsgs,
            existingIsolationCutoffId = 0L
        )
        assertTrue(switchDecision.switched)
        assertEquals(12L, switchDecision.isolationCutoffMessageId)

        val sameDecision = evaluateProviderSwitch(
            previousProviderKey = "api.openai.com|openai_chat",
            targetProviderKey = "api.openai.com|openai_chat",
            historyBeforeTurn = postMsgs,
            existingIsolationCutoffId = 0L
        )
        assertFalse(sameDecision.switched)
    }

    @Test
    fun qodo_r1_regression_fallbackRequestBudgetSharedAcrossMultipleChunks() = runBlocking {
        val budget = FallbackRequestBudget(totalBudgetMs = 150L)
        val first = translateChunkWithRequestBudget(listOf("x", "y"), 2, budget) {
            delay(300L)
            "slow_$it"
        }
        assertTrue(first.timedOut)
        assertEquals(0L, budget.remainingBudgetMs())

        var secondInvoked = false
        val second = translateChunkWithRequestBudget(listOf("z"), 2, budget) {
            secondInvoked = true
            "never_$it"
        }
        assertTrue(second.timedOut)
        assertFalse(secondInvoked)
        assertEquals(listOf("z"), second.items)
    }
}
