package com.example.globalminusone

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.ScenarioModeItem
import com.example.globalminusone.data.TriggerPosition
import com.example.globalminusone.data.TriggerStyle
import com.example.globalminusone.data.TriggerWay
import com.example.globalminusone.data.agent.AgentAttachedCaptureSummary
import com.example.globalminusone.data.agent.AgentChatUiMessage
import com.example.globalminusone.data.agent.AgentMessageRole
import com.example.globalminusone.data.agent.AgentPrivacySettings
import com.example.globalminusone.data.agent.AgentUndoSnapshot
import com.example.globalminusone.data.ai.AiModelPoolConfig
import com.example.globalminusone.data.ai.AiProviderProfile
import com.example.globalminusone.data.ai.AiTokenUsage
import com.example.globalminusone.data.ai.AiUsageSlot
import com.example.globalminusone.data.customcard.BuiltInCustomCardTemplates
import com.example.globalminusone.data.customcard.CustomCardManifest
import com.example.globalminusone.data.customcard.CustomCardPackageStore
import com.example.globalminusone.data.policy.ScenarioSystemCondition
import com.example.globalminusone.data.policy.ScenarioTriggerProtection
import com.example.globalminusone.system.agent.AgentStreamConfig
import com.example.globalminusone.system.agent.RuntimeHealthSnapshot
import com.example.globalminusone.system.agent.SelfAgentActionRunner
import com.example.globalminusone.system.agent.SelfAgentOrchestrator
import com.example.globalminusone.system.agent.SelfAgentSessionStore
import com.example.globalminusone.system.agent.applyTriggerPatch
import com.example.globalminusone.system.agent.buildUpsertedScenarioItem
import com.example.globalminusone.system.agent.execOpenSettingsAction
import com.example.globalminusone.system.agent.runStreamingAgentLoop
import com.example.globalminusone.system.ai.AiChatResponse
import com.example.globalminusone.system.ai.AiModelPoolStore
import com.example.globalminusone.system.ai.AiToolCallChunk
import com.example.globalminusone.system.ai.SharedAiLlmClient
import com.example.globalminusone.system.customcard.WebCardThemeTokens
import com.example.globalminusone.ui.panel.agent.loadDiagnosticsSnapshot
import com.example.globalminusone.ui.panel.customcard.WebCardMountConfig
import com.example.globalminusone.ui.panel.tools.UsageAiDestinationPreview
import com.example.globalminusone.ui.panel.tools.canSendUsageAiEvaluation
import com.example.globalminusone.ui.settings.AiProfileDraft
import com.example.globalminusone.ui.settings.resetDraftIfEditingDeleted
import com.example.globalminusone.ui.settings.resolvePoolActiveProfileId
import com.example.globalminusone.ui.settings.saveDraftProfileAction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap

private class Wave5BMemoryPrefs(initial: Map<String, Any?> = emptyMap()) : SharedPreferences {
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

private class Wave5BFakeContext(private val rootDir: File) : ContextWrapper(null) {
    private val prefsMap = ConcurrentHashMap<String, Wave5BMemoryPrefs>()
    override fun getApplicationContext(): Context = this
    override fun getFilesDir(): File = File(rootDir, "files").apply { mkdirs() }
    override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences =
        prefsMap.computeIfAbsent(name ?: "default") { Wave5BMemoryPrefs() }
}

class V2340Wave5BAiAgentModelPoolTest {

    private fun repoFile(rel: String): File = File(rel).takeIf { it.exists() } ?: File("..", rel)

    @Test
    fun `A-118 model pool targets requested slot without clobbering AGENT`() = runBlocking {
        val dir = Files.createTempDirectory("gmo-w5b-a118-").toFile()
        try {
            val ctx = Wave5BFakeContext(dir)
            val pAgent = AiProviderProfile("p-agent", "Agent", "http://127.0.0.1:11434/v1", listOf("qwen2.5"), "qwen2.5")
            val pTrans = AiProviderProfile("p-trans", "Trans", "http://127.0.0.1:11434/v1", listOf("tr-a", "tr-b"), "tr-a")
            val pVision = AiProviderProfile(
                "p-vis", "Vision", "http://127.0.0.1:11434/v1", listOf("vl-1"), "vl-1", supportsVision = true
            )
            AiModelPoolStore.saveConfig(
                ctx,
                AiModelPoolConfig(
                    profiles = listOf(pAgent, pTrans, pVision),
                    activeAgentProfileId = "p-agent",
                    activeAgentModel = "qwen2.5",
                    activeTranslateProfileId = "p-trans",
                    activeTranslateModel = "tr-a",
                    activeVisionProfileId = "p-vis",
                    activeVisionModel = "vl-1"
                )
            )
            val cfg = AiModelPoolStore.config.value
            assertEquals("p-agent", resolvePoolActiveProfileId(cfg, AiUsageSlot.AGENT))
            assertEquals("p-trans", resolvePoolActiveProfileId(cfg, AiUsageSlot.TRANSLATE))
            assertEquals("p-vis", resolvePoolActiveProfileId(cfg, AiUsageSlot.VISION_OCR))

            val (_, msgTrans) = saveDraftProfileAction(
                context = ctx,
                draft = AiProfileDraft(
                    editingId = "p-trans", name = "Trans", baseUrl = "http://127.0.0.1:11434/v1",
                    modelsText = "tr-a, tr-b", selectedModel = "tr-b", supportsVision = false
                ),
                targetSlot = AiUsageSlot.TRANSLATE,
                onNotify = {}
            )
            assertTrue(msgTrans.contains("识屏翻译"))
            assertEquals("p-agent", AiModelPoolStore.config.value.activeAgentProfileId)
            assertEquals("tr-b", AiModelPoolStore.config.value.activeTranslateModel)

            val (_, msgBlockedVision) = saveDraftProfileAction(
                context = ctx,
                draft = AiProfileDraft(
                    editingId = "p-trans", name = "Trans", baseUrl = "http://127.0.0.1:11434/v1",
                    modelsText = "tr-b", selectedModel = "tr-b", supportsVision = false
                ),
                targetSlot = AiUsageSlot.VISION_OCR,
                onNotify = {}
            )
            assertTrue(msgBlockedVision.contains("未开启识图"))
            assertEquals("p-vis", AiModelPoolStore.config.value.activeVisionProfileId)
            assertEquals("p-agent", AiModelPoolStore.config.value.activeAgentProfileId)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `A-102 draft resets when editing deleted profile and dialog gates busy actions`() {
        val editingDraft = AiProfileDraft(editingId = "p-del", name = "Custom", selectedModel = "m1")
        val reset = resetDraftIfEditingDeleted(editingDraft, "p-del", AiUsageSlot.VISION_OCR)
        assertEquals("", reset.editingId)
        assertTrue(reset.supportsVision)

        val other = resetDraftIfEditingDeleted(editingDraft, "p-other", AiUsageSlot.AGENT)
        assertSame(editingDraft, other)

        val dlgSrc = repoFile("app/src/main/java/com/example/globalminusone/ui/settings/AiModelPoolDialog.kt").readText()
        assertTrue(dlgSrc.contains("if (busy) return"))
        assertTrue(dlgSrc.contains("enabled = !busy, onClick = onUseForAgent"))
        assertTrue(dlgSrc.contains("enabled = !busy,\n                    onClick = onDelete"))
    }

    @Test
    fun `A-024 A-025 scenario upsert preserves pod fields with clamped bounds and open_settings closes panel first`() {
        val existing = ScenarioModeItem(
            packageName = "com.demo.app",
            appLabel = "Demo",
            volumePercent = 40,
            brightnessPercent = 70,
            enabled = true,
            targetPageId = "page-1",
            targetPodComponentId = "pod-keep-99",
            triggerProtection = ScenarioTriggerProtection.NARROW_EDGE,
            systemCondition = ScenarioSystemCondition.ANY
        )
        val updated = buildUpsertedScenarioItem(
            existing = existing,
            pkg = "com.demo.app",
            cond = ScenarioSystemCondition.ANY,
            currentPageId = "page-2",
            args = buildJsonObject {
                put("volumePercent", 150)
                put("brightnessPercent", -20)
            }
        )
        assertEquals("pod-keep-99", updated.targetPodComponentId)
        assertEquals(ScenarioTriggerProtection.NARROW_EDGE, updated.triggerProtection)
        assertEquals("page-1", updated.targetPageId)
        assertEquals(100, updated.volumePercent)
        assertEquals(-1, updated.brightnessPercent)

        val dir = Files.createTempDirectory("gmo-w5b-a025-").toFile()
        try {
            val ctx = Wave5BFakeContext(dir)
            val trace = mutableListOf<String>()
            val msg = execOpenSettingsAction(
                context = ctx,
                args = buildJsonObject { put("settingsScreen", "SCREEN_ASSISTANT") },
                onDismissAiWindow = { trace += "dismiss_ai" },
                launchSettings = { _, screen ->
                    trace += "launch:$screen"
                    true
                }
            )
            assertEquals(listOf("dismiss_ai", "launch:SCREEN_ASSISTANT"), trace)
            assertTrue(msg.contains("已关闭悬浮面板"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `A-107 parseChatResponse and parseSseResponseForTest fail on HTTP 200 error bodies`() {
        val errObjJson = """{"error":{"message":"Quota exceeded","code":"insufficient_quota"}}"""
        val ex1 = assertThrows(IllegalStateException::class.java) {
            SharedAiLlmClient.parseChatResponse(errObjJson)
        }
        assertTrue(ex1.message.orEmpty().contains("Quota exceeded"))

        val sseWithDataError = "data: {\"error\":\"bad upstream key\"}\n\ndata: [DONE]\n"
        val ex2 = assertThrows(IllegalStateException::class.java) {
            SharedAiLlmClient.parseSseResponseForTest(sseWithDataError)
        }
        assertTrue(ex2.message.orEmpty().contains("bad upstream key"))

        val sseRawJsonError = "{\"error\":{\"message\":\"Rate limit reached\"}}"
        val ex3 = assertThrows(IllegalStateException::class.java) {
            SharedAiLlmClient.parseSseResponseForTest(sseRawJsonError)
        }
        assertTrue(ex3.message.orEmpty().contains("Rate limit reached"))

        val ok = SharedAiLlmClient.parseChatResponse("""{"error":null,"choices":[{"message":{"content":"hi"}}]}""")
        assertEquals("hi", ok.text)
    }

    @Test
    fun `A-125 applyTriggerPatch switches mode profile first and syncs updated geometry`() {
        val initial = com.example.globalminusone.data.TriggerConfig(
            triggerWay = TriggerWay.SLIDE,
            style = TriggerStyle.EDGE_BAR,
            triggerPosition = TriggerPosition.LEFT
        )
        val switchedToBall = applyTriggerPatch(
            initial,
            buildJsonObject {
                put("triggerWay", "SUSPENSION_BALL")
                put("touchWidthPercent", 6)
                put("vibrate", false)
            }
        )
        assertEquals(TriggerWay.SUSPENSION_BALL, switchedToBall.triggerWay)
        assertEquals(TriggerStyle.FLOATING_BALL, switchedToBall.style)
        assertEquals(6, switchedToBall.touchWidthPercent)
        assertFalse(switchedToBall.vibrateOnTrigger)

        val backToEdge = applyTriggerPatch(
            switchedToBall,
            buildJsonObject {
                put("triggerWay", "SIDE_PULLDOWN")
                put("touchHeightPercent", 35)
            }
        )
        assertEquals(TriggerWay.SIDE_PULLDOWN, backToEdge.triggerWay)
        assertEquals(TriggerStyle.EDGE_BAR, backToEdge.style)
        assertEquals(35, backToEdge.modeProfiles[TriggerWay.SIDE_PULLDOWN.name]?.touchHeightPercent)
    }

    @Test
    fun `R13-03 undoSnapshot restores layoutLocked=true when config import fails`() {
        val dir = Files.createTempDirectory("gmo-w5b-r1303-").toFile()
        try {
            val ctx = Wave5BFakeContext(dir)
            val repo = MinusOneRepository(ctx.getSharedPreferences("repo_r1303", Context.MODE_PRIVATE))
            assertTrue(repo.setLayoutLocked(true))
            val snap = AgentUndoSnapshot(
                description = "invalid restore",
                preMutationConfigJson = "{not-valid-config-json",
                hadPreviousLayoutLock = true
            )
            val res = SelfAgentActionRunner.undoSnapshot(ctx, repo, snap)
            assertTrue(res.isFailure)
            assertTrue(repo.state.value.advancedConfig.layoutLocked)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `R13-04 R13-06 session persists image-only message and regenerate preserves history on invalid model config`() = runBlocking {
        val att = AgentAttachedCaptureSummary("区域截屏", 720, 480, hasImage = true, ocrPreview = "")
        val msgs = listOf(AgentChatUiMessage(id = 1L, role = AgentMessageRole.USER, text = "", attachment = att))
        val persisted = SelfAgentSessionStore.toPersistedMessages(msgs)
        assertEquals(1, persisted.size)
        val restored = SelfAgentSessionStore.toUiMessages(persisted)
        assertNotNull(restored[0].attachment)
        assertTrue(SelfAgentSessionStore.deriveTitle(msgs).contains("区域截屏"))

        val dir = Files.createTempDirectory("gmo-w5b-r1306-").toFile()
        try {
            val ctx = Wave5BFakeContext(dir)
            val repo = MinusOneRepository(ctx.getSharedPreferences("repo_r1306", Context.MODE_PRIVATE))
            AiModelPoolStore.saveConfig(ctx, AiModelPoolConfig())
            SelfAgentOrchestrator.startNewSession(ctx)

            val msgField = Class.forName("com.example.globalminusone.system.agent.SelfAgentOrchestratorKt")
                .getDeclaredField("_messages").apply { isAccessible = true }
            @Suppress("UNCHECKED_CAST")
            val msgFlow = msgField.get(null) as MutableStateFlow<List<AgentChatUiMessage>>
            msgFlow.value = listOf(
                AgentChatUiMessage(id = 20L, role = AgentMessageRole.USER, text = "检查一下布局"),
                AgentChatUiMessage(id = 21L, role = AgentMessageRole.ASSISTANT, text = "旧的完整分析结果")
            )

            SelfAgentOrchestrator.regenerateLastReply(ctx, repo)
            val after = SelfAgentOrchestrator.messages.value
            assertEquals(3, after.size)
            assertEquals("旧的完整分析结果", after[1].text)
            assertEquals(AgentMessageRole.SYSTEM_NOTICE, after[2].role)
            assertTrue(after[2].text.contains("已保留原有回复"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `R13-07 cancellation during multi-step tool loop still preserves accumulated usage`() = runBlocking {
        val dir = Files.createTempDirectory("gmo-w5b-r1307-").toFile()
        try {
            val ctx = Wave5BFakeContext(dir)
            val repo = MinusOneRepository(ctx.getSharedPreferences("repo_r1307", Context.MODE_PRIVATE))
            val profile = AiProviderProfile(
                id = "p-usage", name = "Test", baseUrl = "https://api.example.com/v1",
                models = listOf("m1"), selectedModel = "m1",
                inputPricePerMillion = 1.0, outputPricePerMillion = 2.0
            )
            var bubble = AgentChatUiMessage(id = 5L, role = AgentMessageRole.ASSISTANT, text = "")
            val cfg = AgentStreamConfig(
                context = ctx,
                repo = repo,
                privacy = AgentPrivacySettings(),
                profile = profile,
                model = "m1",
                apiKey = "sk-test",
                latestUserText = "check",
                attachment = null,
                readToolExecutor = { _, _, _, _ -> """{"ok":true}""" }
            )
            var step = 0
            val cancelled = runCatching {
                runStreamingAgentLoop(
                    cfg = cfg,
                    assistantId = 5L,
                    historySnapshot = listOf(AgentChatUiMessage(id = 4L, role = AgentMessageRole.USER, text = "check")),
                    streamExecutor = { _, _ ->
                        if (step++ == 0) {
                            Result.success(
                                AiChatResponse(
                                    text = "",
                                    toolCalls = listOf(AiToolCallChunk("call_1", "get_runtime_health", "{}")),
                                    rawBody = "",
                                    usage = AiTokenUsage(promptTokens = 100, completionTokens = 25, totalTokens = 125)
                                )
                            )
                        } else {
                            throw CancellationException("user stopped")
                        }
                    },
                    patchBubble = { _, transform -> bubble = transform(bubble) }
                )
            }
            assertTrue(cancelled.exceptionOrNull() is CancellationException)
            assertEquals(AiTokenUsage(100, 25, 125), bubble.usage)
            assertTrue(bubble.costAmount > 0.0)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `R8-17 R11-05 A-084 usage gate web props provider and off-thread diagnostics snapshot behave properly`() {
        assertFalse(canSendUsageAiEvaluation(hasApps = true, destination = null))
        assertFalse(
            canSendUsageAiEvaluation(
                hasApps = true,
                destination = UsageAiDestinationPreview("无", "", "", "未配置", isConfigured = false)
            )
        )
        assertTrue(
            canSendUsageAiEvaluation(
                hasApps = true,
                destination = UsageAiDestinationPreview("DeepSeek", "deepseek-chat", "api.deepseek.com", "AI 模型池", isConfigured = true)
            )
        )

        var currentProps = mapOf("theme" to "light")
        val mount = WebCardMountConfig(
            cardId = "c1",
            entry = "index.html",
            manifest = CustomCardManifest(id = "c1", name = "Card", entry = "index.html"),
            props = currentProps,
            isPodView = false,
            scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined),
            themeProvider = { WebCardThemeTokens("#000000", "#111111", "#FFFFFF", "#888888", "#0000FF", "#222222", 12, true) },
            propsProvider = { currentProps }
        )
        currentProps = mapOf("theme" to "dark")
        assertEquals("dark", mount.propsProvider()["theme"])

        val webSrc = repoFile("app/src/main/java/com/example/globalminusone/ui/panel/customcard/WebCustomCardRenderer.kt").readText()
        assertTrue(webSrc.contains("item.customCardPropsJson"))
        assertTrue(webSrc.contains("propsProvider = { latestProps }"))

        val dir = Files.createTempDirectory("gmo-w5b-a084-").toFile()
        try {
            val ctx = Wave5BFakeContext(dir)
            val repo = MinusOneRepository(ctx.getSharedPreferences("repo_a084", Context.MODE_PRIVATE))
            val store = CustomCardPackageStore.forAppFilesDir(ctx.filesDir)
            val tpl = BuiltInCustomCardTemplates.all.first()
            val staged = store.inspectPackage(tpl.rawContent.toByteArray(Charsets.UTF_8), tpl.fileName).getOrThrow()
            val installed = store.commitImport(staged).getOrThrow()
            store.recordError(installed.manifest.id, "JS Error")
            val snap = loadDiagnosticsSnapshot(ctx, repo) { _, _ ->
                RuntimeHealthSnapshot(
                    true, true, true, true, true, true, true, true,
                    "ok", "pkg", null, "", 1, 1, false, false, 16, 256
                )
            }
            assertEquals(1, snap.brokenCards.size)
            assertEquals(installed.manifest.id, snap.brokenCards.first().manifest.id)
        } finally {
            dir.deleteRecursively()
        }

        val diagSrc = repoFile("app/src/main/java/com/example/globalminusone/ui/panel/agent/RuntimeDiagnosticsPanel.kt").readText()
        assertFalse(diagSrc.contains("remember(repository, entries.size, cardRefreshNonce)"))
        assertTrue(diagSrc.contains("produceState(DiagnosticsSnapshotState()"))

        val usagePodSrc = repoFile("app/src/main/java/com/example/globalminusone/ui/panel/tools/AppUsageDetailPod.kt").readText()
        assertTrue(usagePodSrc.contains("produceState<UsageAiDestinationPreview?>(null, assistantConfig, pool)"))
    }
}
