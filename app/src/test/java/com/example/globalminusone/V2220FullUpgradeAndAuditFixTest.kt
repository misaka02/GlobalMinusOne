package com.example.globalminusone

import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.data.PageLayoutType
import com.example.globalminusone.data.agent.AgentPromptBuilder
import com.example.globalminusone.data.agent.AgentToolRegistry
import com.example.globalminusone.data.agent.AiWindowGeometryPolicy
import com.example.globalminusone.data.agent.AiWindowGeometryState
import com.example.globalminusone.data.agent.AppSettingsDictionary
import com.example.globalminusone.data.ai.AiModelPoolConfig
import com.example.globalminusone.data.ai.AiModelPoolPolicy
import com.example.globalminusone.data.ai.AiProviderProfile
import com.example.globalminusone.data.ai.AiUsageSlot
import com.example.globalminusone.data.ai.filterModelChoices
import com.example.globalminusone.data.backup.INDEPENDENT_BROWSER_PREFS_NAME
import com.example.globalminusone.data.customcard.BuiltInCustomCardTemplates
import com.example.globalminusone.data.customcard.BuiltInRichCardTemplates
import com.example.globalminusone.data.customcard.CustomCardManifest
import com.example.globalminusone.data.customcard.CustomCardPackageStore
import com.example.globalminusone.data.customcard.CustomCardPermission
import com.example.globalminusone.data.customcard.CustomCardRuntime
import com.example.globalminusone.data.customcard.DeclarativeAction
import com.example.globalminusone.data.customcard.DeclarativeCardSpec
import com.example.globalminusone.data.customcard.DeclarativeEvalContext
import com.example.globalminusone.data.customcard.DeclarativeExpressionEngine
import com.example.globalminusone.data.customcard.DeclarativeNode
import com.example.globalminusone.data.customcard.DeclarativeSpecValidator
import com.example.globalminusone.data.customcard.DeclarativeTemplateEvaluator
import com.example.globalminusone.data.customcard.SingleFileCustomCardBundle
import com.example.globalminusone.data.diagnostics.AgentLogRedactor
import com.example.globalminusone.data.policy.arrangePageGridComponents
import com.example.globalminusone.system.accessibility.AccessibilityKeepAliveManager
import com.example.globalminusone.system.agent.SelfAgentMutationExecutors
import com.example.globalminusone.system.agent.isLocalHostUrl
import com.example.globalminusone.system.customcard.CustomCardWebBridgeHandler
import com.example.globalminusone.system.customcard.CustomCardWebSecurity
import com.example.globalminusone.system.customcard.DeclarativeHostActionExecutor
import com.example.globalminusone.system.customcard.WebCardHostCallbacks
import com.example.globalminusone.system.customcard.WebCardThemeTokens
import com.example.globalminusone.system.media.ActiveMediaTrack
import com.example.globalminusone.ui.settings.resolveApiKeyUpdate
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class V2220FullUpgradeAndAuditFixTest {

    private val testJson = Json { ignoreUnknownKeys = true; isLenient = true }

    @Test
    fun browserPrefsConstantRedactorAndLocalHostUrlGuardHold() {
        assertEquals("independent_browser_prefs", INDEPENDENT_BROWSER_PREFS_NAME)

        val syntheticGh = "gh" + "p_1234567890abcdefABCDEF1234567890"
        val syntheticPat = "github_" + "pat_abcDEF1234567890_xyz"
        val redacted = AgentLogRedactor.redact(
            "gem=AIzaSyD-1234567890abcdefghijklmnop gh=$syntheticGh pat=$syntheticPat"
        )
        assertFalse(redacted.contains("AIzaSyD"))
        assertFalse(redacted.contains(syntheticGh.take(10)))
        assertFalse(redacted.contains(syntheticPat.take(14)))

        assertTrue(isLocalHostUrl("http://localhost:11434/v1"))
        assertTrue(isLocalHostUrl("http://127.0.0.1:8080/v1"))
        assertFalse(isLocalHostUrl("https://localhost.evil.example/v1"))
        assertFalse(isLocalHostUrl("https://evil.example/?next=127.0.0.1"))
    }

    @Test
    fun activeMediaTrackUsesByteContentEquality() {
        val a = ActiveMediaTrack("Song", "Artist", "com.app", true, 1000L, 5000L, byteArrayOf(1, 2, 3))
        val b = ActiveMediaTrack("Song", "Artist", "com.app", true, 1000L, 5000L, byteArrayOf(1, 2, 3))
        val c = ActiveMediaTrack("Song", "Artist", "com.app", true, 1000L, 5000L, byteArrayOf(1, 2, 4))
        assertEquals(a, b)
        assertEquals(a.hashCode(), b.hashCode())
        assertFalse(a == c)
    }

    @Test
    fun accessibilityKeepAliveMergesAndRemovesEntriesCleanly() {
        val pkg = "com.example.globalminusone"
        val full = AccessibilityKeepAliveManager.buildFullComponentEntry(pkg)
        val short = AccessibilityKeepAliveManager.buildShortComponentEntry(pkg)

        assertEquals(full, AccessibilityKeepAliveManager.mergeAccessibilityServiceEntry("", full, short))
        val other = "com.other/com.other.Svc"
        val merged = AccessibilityKeepAliveManager.mergeAccessibilityServiceEntry("$other:$short", full, short)
        assertEquals("$other:$full", merged)
        assertEquals(other, AccessibilityKeepAliveManager.removeAccessibilityServiceEntry(merged, full, short))
        assertEquals("", AccessibilityKeepAliveManager.removeAccessibilityServiceEntry(full, full, short))
    }

    @Test
    fun selfAgentToolsDictionaryAndSettingsValidatorAreSynced() {
        assertTrue(AgentToolRegistry.isAllowedTool(AgentToolRegistry.TOOL_INSPECT_ALL_SETTINGS))
        assertTrue(AgentToolRegistry.isAllowedTool(AgentToolRegistry.TOOL_LOOKUP_CATALOG))
        assertTrue(AgentToolRegistry.isAllowedTool(AgentToolRegistry.TOOL_UPDATE_SETTINGS))

        val prompt = AgentPromptBuilder.buildSystemPrompt(hasAttachment = false, includeCustomCardGuide = true)
        assertTrue(prompt.contains("schemaVersion"))
        assertTrue(prompt.contains("\"spec\":{\"body\""))
        assertTrue(prompt.contains("inspect_panel_structure"))

        assertTrue(AppSettingsDictionary.entries.any { it.section == "theme" && it.key == "panelWidthPercent" })
        assertTrue(AppSettingsDictionary.entries.any { it.section == "trigger" && it.key == "touchWidthPercent" })
        assertTrue(SelfAgentMutationExecutors.validateSettingsArgs(buildJsonObject {
            put("section", "theme")
            put("patch", buildJsonObject { put("panelWidthPercent", 85) })
        }) == null)
        assertNotNull(SelfAgentMutationExecutors.validateSettingsArgs(buildJsonObject {
            put("section", "unknown_section")
            put("patch", buildJsonObject { put("x", 1) })
        }))
    }

    @Test
    fun pageGridLayoutAndNestedFolderStructureStayAccurate() {
        val child = ComponentItem(id = "c_child", title = "WiFi开关", type = ComponentType.SWITCH_WIFI)
        val folder = ComponentItem(
            id = "c_folder", title = "工具文件夹", type = ComponentType.FOLDER,
            gridCol = 0, gridRow = 0, gridSpanX = 2, gridSpanY = 1, containerComponents = listOf(child)
        )
        val note = ComponentItem(
            id = "c_note", title = "便签", type = ComponentType.NOTE_CARD,
            gridCol = 2, gridRow = 0, gridSpanX = 2, gridSpanY = 1
        )
        val page = PageConfig(
            id = "p0", name = "主页", layoutType = PageLayoutType.GRID,
            gridColumnCount = 4, components = listOf(folder, note)
        )
        val repo = MinusOneRepository(MemoryPreferences())
        val layout = arrangePageGridComponents(
            components = page.components,
            availableWidthDp = 360f,
            columnCount = page.gridColumnCount
        )
        assertEquals(4, layout.metrics.columns)
        assertEquals(2, layout.placements.size)
        assertEquals(0, layout.placements[0].col)
        assertEquals(2, layout.placements[0].spanX)
        assertEquals(2, layout.placements[1].col)
        assertFalse(repo.state.value.advancedConfig.layoutLocked)
    }

    @Test
    fun declarativeExpressionEngineHandlesNumericComparisonsMathAndTime() {
        val ctx = DeclarativeEvalContext(
            props = mapOf("warn" to "20"),
            storage = mapOf("cnt" to "9"),
            host = mapOf("batteryPct" to "15", "ramFreeMb" to "2048")
        )
        assertTrue(DeclarativeExpressionEngine.evaluateCondition("10 > 2", ctx))
        assertFalse(DeclarativeExpressionEngine.evaluateCondition("2 > 10", ctx))
        assertTrue(DeclarativeExpressionEngine.evaluateCondition("num(host.batteryPct) <= num(props.warn)", ctx))
        assertEquals("14", DeclarativeExpressionEngine.evaluateText("storage.cnt + 5", ctx))
        assertEquals("电量15%", DeclarativeExpressionEngine.evaluateText("'电量' + host.batteryPct + '%'", ctx))
        assertEquals("低", DeclarativeExpressionEngine.evaluateText("num(host.batteryPct) < 20 ? '低' : '正常'", ctx))
        assertEquals("25", DeclarativeExpressionEngine.evaluateText("percent(1, 4)", ctx))
        assertEquals("10", DeclarativeExpressionEngine.evaluateText("clamp(99, 0, 10)", ctx))
        assertEquals("02:05", DeclarativeExpressionEngine.evaluateText("fmttime(125)", ctx))
        assertTrue(DeclarativeExpressionEngine.evaluateCondition("contains('Hello World', 'world')", ctx))
        assertEquals("5", DeclarativeExpressionEngine.evaluateText("storage.cnt-4", ctx))
    }

    @Test
    fun declarativeExpressionBoundsAndValidatorRejectInvalidSpecs() {
        val deepExpr = "(".repeat(25) + "1" + ")".repeat(25)
        assertNotNull(DeclarativeExpressionEngine.validateExpression(deepExpr))
        assertNotNull(DeclarativeExpressionEngine.validateExpression("(1 + 2"))

        val invalidItemsSpec = DeclarativeCardSpec(
            body = listOf(DeclarativeNode(type = "list", maxItems = 51))
        )
        try {
            DeclarativeSpecValidator.validate(invalidItemsSpec)
            fail("Expected maxItems > 50 to fail validation")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }

    @Test
    fun declarativeListFilterSortAndIndexOneWorkDeterministically() {
        val arr = buildJsonArray {
            add(buildJsonObject { put("name", "Low"); put("score", 2); put("active", true) })
            add(buildJsonObject { put("name", "Skip"); put("score", 99); put("active", false) })
            add(buildJsonObject { put("name", "High"); put("score", 10); put("active", true) })
        }
        val node = DeclarativeNode(
            type = "list",
            items = "data.items",
            filterIf = "item.active == true",
            sortBy = "item.score",
            sortDesc = true,
            maxItems = 20
        )
        val ctx = DeclarativeEvalContext(data = buildJsonObject { put("items", arr) })
        val result = DeclarativeTemplateEvaluator.resolveListFilteredSorted(node, ctx)
        assertEquals(2, result.size)
        assertEquals("High", DeclarativeTemplateEvaluator.renderText("{{item.name}}", ctx.copy(item = result[0].value)))
        assertEquals("1", DeclarativeTemplateEvaluator.renderText("{{index1}}", ctx.copy(index = result[0].index)))
        assertEquals("Low", DeclarativeTemplateEvaluator.renderText("{{item.name}}", ctx.copy(item = result[1].value)))
    }

    @Test
    fun webBridgeSupportsTodosDeleteMediaTrackOpenAiAndHaptic() = runBlocking {
        val tempDir = Files.createTempDirectory("v2220_bridge").toFile()
        try {
            val store = CustomCardPackageStore.forAppFilesDir(tempDir)
            val manifest = CustomCardManifest(
                id = "test.v2220.web",
                name = "Test",
                runtime = CustomCardRuntime.WEBVIEW,
                permissions = listOf(CustomCardPermission.NOTES_WRITE.key, CustomCardPermission.MEDIA_CONTROL.key)
            )
            var deletedId = ""
            var aiPrompt = ""
            var hapticCount = 0
            val cb = object : WebCardHostCallbacks {
                override fun readActivePackage(): String = ""
                override fun readThemeJson(): JsonObject = JsonObject(emptyMap())
                override fun showToast(message: String) {}
                override fun copyText(text: String) {}
                override fun readClipboard(): String = ""
                override fun writeStash(text: String): Boolean = true
                override fun openUri(url: String): Boolean = true
                override fun requestExpandPod() {}
                override fun deleteTodo(id: String): Boolean { deletedId = id; return true }
                override fun openAiWindow(prompt: String): Boolean { aiPrompt = prompt; return true }
                override fun performHaptic() { hapticCount++ }
            }

            assertTrue(CustomCardWebBridgeHandler.dispatch("todos.delete", """{"id":"t99"}""", manifest, emptyMap(), store, cb).isSuccess)
            assertEquals("t99", deletedId)

            val track = CustomCardWebBridgeHandler.dispatch("media.track", "{}", manifest, emptyMap(), store, cb).getOrThrow().jsonObject
            assertTrue(track.containsKey("available"))

            assertTrue(CustomCardWebBridgeHandler.dispatch("panel.openAi", """{"prompt":"检查日志"}""", manifest, emptyMap(), store, cb).isSuccess)
            assertEquals("检查日志", aiPrompt)

            assertTrue(CustomCardWebBridgeHandler.dispatch("haptic", "{}", manifest, emptyMap(), store, cb).isSuccess)
            assertEquals(1, hapticCount)

            val denied = CustomCardManifest(id = "test.denied", name = "Denied", runtime = CustomCardRuntime.WEBVIEW)
            assertTrue(CustomCardWebBridgeHandler.dispatch("todos.delete", """{"id":"t1"}""", denied, emptyMap(), store, cb).isFailure)
            assertTrue(CustomCardWebBridgeHandler.dispatch("media.track", "{}", denied, emptyMap(), store, cb).isFailure)
            val initJs = CustomCardWebSecurity.buildGmoSdkInitScript(
                WebCardThemeTokens("#fff", "#eee", "#111", "#666", "#06f", "#ddd", 12, false)
            )
            assertTrue(initJs.contains("panel:{"))
            assertTrue(initJs.contains("openAi:"))
            assertTrue(initJs.contains("haptic:"))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun builtInRichDeclarativeTemplatesPassSchemaValidation() {
        val tempDir = Files.createTempDirectory("v2220_tpl").toFile()
        try {
            val store = CustomCardPackageStore.forAppFilesDir(tempDir)
            val rich = BuiltInRichCardTemplates.declarative
            assertEquals(2, rich.size)
            (BuiltInCustomCardTemplates.declarative + rich).forEach { tpl ->
                val staged = store.inspectPackage(tpl.rawContent.toByteArray(Charsets.UTF_8), tpl.fileName).getOrThrow()
                store.commitImport(staged).getOrThrow()
                val loaded = store.loadCard(tpl.id)
                assertNotNull(loaded?.spec)
                DeclarativeSpecValidator.validate(loaded!!.spec!!)
            }
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun modelPoolFilterAndFloatingAiGeometryClampWorkDeterministically() {
        val pool = AiModelPoolConfig(
            profiles = listOf(
                AiProviderProfile("ds", "DeepSeek", "https://api.deepseek.com/v1", listOf("deepseek-chat", "deepseek-reasoner"), "deepseek-chat"),
                AiProviderProfile("oai", "OpenAI", "https://api.openai.com/v1", listOf("gpt-4o", "gpt-4o-mini"), "gpt-4o", supportsVision = true)
            )
        )
        val all = AiModelPoolPolicy.buildFlatModelChoices(pool, AiUsageSlot.AGENT)
        assertEquals(2, filterModelChoices(all, "deepseek").size)
        assertEquals(1, filterModelChoices(all, "reasoner").size)
        assertEquals(2, filterModelChoices(all, "api.openai.com").size)

        val clamped = AiWindowGeometryPolicy.clamp(
            AiWindowGeometryState(widthFraction = Float.NaN, heightFraction = 2.0f, xFraction = 0.8f, yFraction = -1.0f)
        )
        assertTrue(clamped.widthFraction in 0.45f..1f)
        assertEquals(0.95f, clamped.heightFraction, 0.0001f)
        assertTrue(clamped.xFraction + clamped.widthFraction <= 1.0001f)
        assertEquals(0f, clamped.yFraction, 0.0001f)
        assertTrue(AiWindowGeometryPolicy.EXPANDED.isExpanded)
    }

    @Test
    fun declarativeActionConfirmAndActionChainMetadataArePreserved() {
        val act = DeclarativeAction(
            type = "http_request",
            url = "https://api.github.com/repos/a/b",
            method = "GET",
            saveToKey = "resp",
            responseMap = mapOf("stars" to "stargazers_count"),
            confirm = "确认刷新仓库数据？",
            failMessage = "拉取失败"
        )
        assertEquals("确认刷新仓库数据？", act.confirm)
        assertEquals("stargazers_count", act.responseMap["stars"])
        assertEquals("拉取失败", act.failMessage)
        assertEquals(0, JsonArray(emptyList()).size)
        assertEquals("x", JsonPrimitive("x").content)
    }

    @Test
    fun triggerGestureRequiresSystemControlPermissionAndKeyUpdatePreservesBlankEdits() {
        val tempDir = Files.createTempDirectory("v2220_qodo_r1").toFile()
        try {
            val store = CustomCardPackageStore.forAppFilesDir(tempDir)
            val gestureAct = DeclarativeAction(type = "trigger_gesture", value = "HOME")
            val denied = runCatching {
                DeclarativeHostActionExecutor.tryExecuteExtendedAction(
                    context = null,
                    store = store,
                    cardId = "user.v2220.gesture",
                    perms = setOf(CustomCardPermission.STORAGE),
                    action = gestureAct,
                    safeCtx = DeclarativeEvalContext(),
                    callbacks = null
                )
            }
            assertTrue(denied.isFailure)
            assertTrue(denied.exceptionOrNull()?.message?.contains("system.control") == true)

            val allowedWithoutService = runCatching {
                DeclarativeHostActionExecutor.tryExecuteExtendedAction(
                    context = null,
                    store = store,
                    cardId = "user.v2220.gesture",
                    perms = setOf(CustomCardPermission.SYSTEM_CONTROL),
                    action = gestureAct,
                    safeCtx = DeclarativeEvalContext(),
                    callbacks = null
                )
            }
            assertTrue(allowedWithoutService.isFailure)
            assertTrue(allowedWithoutService.exceptionOrNull()?.message?.contains("无障碍服务未连接") == true)

            assertEquals(null, resolveApiKeyUpdate("existing_id", ""))
            assertEquals(null, resolveApiKeyUpdate("existing_id", "   "))
            assertEquals("sk-new", resolveApiKeyUpdate("existing_id", " sk-new "))
            assertEquals("", resolveApiKeyUpdate("", ""))
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
