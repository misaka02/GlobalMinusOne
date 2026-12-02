package com.example.globalminusone

import com.example.globalminusone.data.backup.PanelBackupPageImportBridge
import com.example.globalminusone.data.customcard.CustomCardPackageStore
import com.example.globalminusone.data.customcard.CustomCardPanelImportBridge
import com.example.globalminusone.data.customcard.CustomCardPermission
import com.example.globalminusone.data.customcard.DeclarativeAction
import com.example.globalminusone.data.customcard.DeclarativeCardSpec
import com.example.globalminusone.data.customcard.DeclarativeEvalContext
import com.example.globalminusone.data.customcard.DeclarativeNode
import com.example.globalminusone.data.customcard.DeclarativeSpecValidator
import com.example.globalminusone.data.customcard.DeclarativeTemplateEvaluator
import com.example.globalminusone.data.customcard.PanelCustomCardImportTarget
import com.example.globalminusone.system.customcard.CustomCardBridgeGuard
import com.example.globalminusone.system.customcard.DeclarativeHostActionExecutor
import com.example.globalminusone.system.customcard.DeclarativeHostCallbacks
import com.example.globalminusone.ui.panel.customcard.WebCustomCardSlotRegistry
import com.example.globalminusone.ui.panel.customcard.formatSliderNumber
import com.example.globalminusone.ui.panel.customcard.requiresExplicitInputSubmit
import com.example.globalminusone.ui.panel.customcard.snapToSliderStep
import com.example.globalminusone.ui.panel.layout.canFreeCanvasScrollVertically
import com.example.globalminusone.ui.panel.layout.resolveFreeCanvasViewportExtentPx
import java.io.File
import java.util.UUID
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class V2180ExperienceAndCustomCardUpgradeTest {

    private fun withLocalTempDir(block: (File) -> Unit) {
        val dir = File("build/tmp/test-v2180-${UUID.randomUUID()}")
        dir.mkdirs()
        try {
            block(dir)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun freeLayoutViewportExtentAndScrollEligibilityHandleOverflowCleanly() {
        // Non-overflow content outside edit mode gets exact viewport height and does not scroll.
        val fitsExtent = resolveFreeCanvasViewportExtentPx(
            baseCanvasHeightPx = 420f,
            scrollValue = 0,
            viewportMaxHeightPx = 800f,
            isEditMode = false,
            overflowBottomClearancePx = 32f
        )
        assertEquals(800f, fitsExtent, 0.001f)
        assertFalse(canFreeCanvasScrollVertically(0, 0, fitsExtent, 800f))

        // Overflowing content outside edit mode receives bottom breathing room and unlocks scroll immediately.
        val overflowExtent = resolveFreeCanvasViewportExtentPx(
            baseCanvasHeightPx = 920f,
            scrollValue = 0,
            viewportMaxHeightPx = 800f,
            isEditMode = false,
            overflowBottomClearancePx = 32f
        )
        assertEquals(952f, overflowExtent, 0.001f)
        assertTrue(canFreeCanvasScrollVertically(0, 0, overflowExtent, 800f))
        assertTrue(canFreeCanvasScrollVertically(0, 48, 800f, 800f))
    }

    @Test
    fun webCardSlotRegistryAcquiresSynchronouslyAndEvictsLruOnPromote() {
        WebCustomCardSlotRegistry.resetForTest()
        assertTrue(WebCustomCardSlotRegistry.tryAcquire("c1:inline"))
        assertTrue("c1:inline" in WebCustomCardSlotRegistry.activeSlots.value)
        assertTrue(WebCustomCardSlotRegistry.tryAcquire("c2:inline"))
        assertFalse(WebCustomCardSlotRegistry.tryAcquire("c3:inline"))
        assertEquals(setOf("c1:inline", "c2:inline"), WebCustomCardSlotRegistry.activeSlots.value)

        // Promote c3 evicts oldest active slot c1 cleanly.
        WebCustomCardSlotRegistry.promote("c3:inline")
        assertEquals(setOf("c2:inline", "c3:inline"), WebCustomCardSlotRegistry.activeSlots.value)
        WebCustomCardSlotRegistry.release("c2:inline")
        assertEquals(setOf("c3:inline"), WebCustomCardSlotRegistry.activeSlots.value)
        WebCustomCardSlotRegistry.resetForTest()
    }

    @Test
    fun declarativeEvaluatorSupportsConditionsInputsAndHostOrStorageLists() {
        val todos = buildJsonArray {
            add(buildJsonObject { put("id", "t1"); put("content", "买牛奶"); put("done", false) })
            add(buildJsonObject { put("id", "t2"); put("content", "交水电"); put("done", true) })
        }
        val ctx = DeclarativeEvalContext(
            props = mapOf("mode" to "pro"),
            storage = mapOf("flag" to "true", "tags" to "[\"A\",\"B\"]"),
            host = mapOf("isCharging" to "false"),
            hostLists = mapOf("todos" to todos),
            inputValue = "hello"
        )
        assertTrue(DeclarativeTemplateEvaluator.evaluateCondition("", ctx))
        assertTrue(DeclarativeTemplateEvaluator.evaluateCondition("{{storage.flag}}", ctx))
        assertFalse(DeclarativeTemplateEvaluator.evaluateCondition("{{host.isCharging}}", ctx))
        assertTrue(DeclarativeTemplateEvaluator.evaluateCondition("!{{host.isCharging}}", ctx))
        assertTrue(DeclarativeTemplateEvaluator.evaluateCondition("{{props.mode}} == pro", ctx))
        assertTrue(DeclarativeTemplateEvaluator.evaluateCondition("{{props.mode}} != free", ctx))
        assertEquals("msg:hello", DeclarativeTemplateEvaluator.renderText("msg:{{input}}", ctx))
        assertEquals("val:hello", DeclarativeTemplateEvaluator.renderText("val:{{value}}", ctx))
        assertEquals(2, DeclarativeTemplateEvaluator.resolveList("host.todos", ctx, 10).size)
        val storageTags = DeclarativeTemplateEvaluator.resolveList("storage.tags", ctx, 10)
        assertEquals(listOf("A", "B"), storageTags.map { (it as JsonPrimitive).content })

        val specJson = """
            {"hideHeader":true,"body":[
              {"type":"grid","columns":2,"children":[
                {"type":"icon","icon":"note","tone":"accent"},
                {"type":"textarea","key":"memo","visibleIf":"{{storage.flag}}"}
              ]}
            ]}
        """.trimIndent()
        val parsed = Json { ignoreUnknownKeys = true }.decodeFromString(DeclarativeCardSpec.serializer(), specJson)
        assertTrue(parsed.hideHeader)
        DeclarativeSpecValidator.validate(parsed)

        val badGrid = DeclarativeCardSpec(body = listOf(DeclarativeNode(type = "grid", columns = 9)))
        assertTrue(runCatching { DeclarativeSpecValidator.validate(badGrid) }.isFailure)
        val badSlider = DeclarativeCardSpec(body = listOf(DeclarativeNode(type = "slider", min = 10.0, max = 5.0)))
        assertTrue(runCatching { DeclarativeSpecValidator.validate(badSlider) }.isFailure)
    }

    @Test
    fun declarativeExtendedActionsEnforcePermissionsAndMutateStorageOrCallbacks() {
        withLocalTempDir { filesDir ->
            val store = CustomCardPackageStore.forAppFilesDir(filesDir)
            val cardJson = """
                {
                  "manifest": {
                    "schemaVersion":1,"id":"user.v218.note","name":"交互测试卡",
                    "version":"1.0.0","runtime":"DECLARATIVE","entry":"card.json",
                    "permissions":["storage","notes.write"]
                  },
                  "spec":{"hideHeader":true,"body":[{"type":"textarea","key":"k"}]}
                }
            """.trimIndent().toByteArray(Charsets.UTF_8)
            val staged = store.inspectPackage(cardJson, "note.gmocard.json").getOrThrow()
            store.commitImport(staged).getOrThrow()

            var noteSaved = ""
            val addedTodos = mutableListOf<String>()
            val toggledIds = mutableListOf<String>()
            val callbacks = object : DeclarativeHostCallbacks {
                override fun writeNoteText(text: String): Boolean { noteSaved = text; return true }
                override fun addTodo(content: String): Boolean { addedTodos.add(content); return true }
                override fun toggleTodo(id: String): Boolean { toggledIds.add(id); return true }
            }
            val fullPerms = setOf(CustomCardPermission.STORAGE, CustomCardPermission.NOTES_WRITE)
            val ctx = DeclarativeEvalContext(inputValue = "新内容")

            val toggled1 = DeclarativeHostActionExecutor.tryExecuteExtendedAction(
                null, store, "user.v218.note", fullPerms,
                DeclarativeAction(type = "storage_toggle", key = "done"), ctx, callbacks
            )
            assertEquals("true", toggled1?.updatedStorage?.get("done"))

            val listAdded = DeclarativeHostActionExecutor.tryExecuteExtendedAction(
                null, store, "user.v218.note", fullPerms,
                DeclarativeAction(type = "storage_list_add", key = "items", value = "{{input}}"), ctx, callbacks
            )
            assertEquals("[\"新内容\"]", listAdded?.updatedStorage?.get("items"))

            val listRemoved = DeclarativeHostActionExecutor.tryExecuteExtendedAction(
                null, store, "user.v218.note", fullPerms,
                DeclarativeAction(type = "storage_list_remove", key = "items", value = "0"), ctx, callbacks
            )
            assertEquals("[]", listRemoved?.updatedStorage?.get("items"))

            DeclarativeHostActionExecutor.tryExecuteExtendedAction(
                null, store, "user.v218.note", fullPerms,
                DeclarativeAction(type = "notes_set", value = "{{input}}"), ctx, callbacks
            )
            assertEquals("新内容", noteSaved)

            DeclarativeHostActionExecutor.tryExecuteExtendedAction(
                null, store, "user.v218.note", fullPerms,
                DeclarativeAction(type = "todo_add", value = "复查"), ctx, callbacks
            )
            DeclarativeHostActionExecutor.tryExecuteExtendedAction(
                null, store, "user.v218.note", fullPerms,
                DeclarativeAction(type = "todo_toggle", value = "todo-9"), ctx, callbacks
            )
            assertEquals(listOf("复查"), addedTodos)
            assertEquals(listOf("todo-9"), toggledIds)

            // Missing permission must fail closed.
            assertTrue(
                runCatching {
                    DeclarativeHostActionExecutor.tryExecuteExtendedAction(
                        null, store, "user.v218.note", setOf(CustomCardPermission.STORAGE),
                        DeclarativeAction(type = "notes_set", value = "hack"), ctx, callbacks
                    )
                }.isFailure
            )
        }
    }

    @Test
    fun bridgeGuardRateLimitsPerCardFetchesAndRecoversAfterWindow() {
        var now = 1_000L
        val guard = CustomCardBridgeGuard(
            clockMs = { now },
            maxFetchesPerWindow = 3,
            fetchWindowMs = 1_000L,
            minFetchIntervalMs = 100L
        )
        assertTrue(guard.checkAndConsume("fetch").isSuccess)
        now += 50L
        assertTrue(guard.checkAndConsume("fetch").isFailure) // blocked by minFetchIntervalMs
        now += 100L
        assertTrue(guard.checkAndConsume("fetch").isSuccess)
        now += 150L
        assertTrue(guard.checkAndConsume("fetch").isSuccess)
        now += 150L
        assertTrue(guard.checkAndConsume("fetch").isFailure) // 4th call within 1s window blocked
        now += 1_200L
        assertTrue(guard.checkAndConsume("fetch").isSuccess) // window expired
    }

    @Test
    fun importBridgesPruneExpiredPayloadsAfterTtl() {
        PanelBackupPageImportBridge.clear()
        CustomCardPanelImportBridge.clear()

        PanelBackupPageImportBridge.publish(cancelled = true, publishedAtMs = 1_000L)
        assertFalse(PanelBackupPageImportBridge.pruneIfExpired(nowMs = 30_000L))
        assertNotNull(PanelBackupPageImportBridge.pending.value)
        assertTrue(PanelBackupPageImportBridge.pruneIfExpired(nowMs = 70_000L))
        assertNull(PanelBackupPageImportBridge.pending.value)

        CustomCardPanelImportBridge.publish(
            target = PanelCustomCardImportTarget(pageId = "p1"),
            cancelled = true,
            publishedAtMs = 5_000L
        )
        assertFalse(CustomCardPanelImportBridge.pruneIfExpired(nowMs = 60_000L))
        assertTrue(CustomCardPanelImportBridge.pruneIfExpired(nowMs = 70_000L))
        assertNull(CustomCardPanelImportBridge.pending.value)
    }

    @Test
    fun sliderFormatterRespectsFineStepsAndNarrowRanges() {
        assertEquals("25", formatSliderNumber(25.0f, 1.0))
        assertEquals("0.5", formatSliderNumber(0.5f, 0.1))
        assertEquals("0.25", formatSliderNumber(0.25f, 0.01))
        assertEquals("0.2", formatSliderNumber(0.20f, 0.01))
        assertEquals("0", formatSliderNumber(0.0f, 0.01))

        assertEquals(3f, snapToSliderStep(3.3f, 0f, 10f, 3.0), 0.001f)
        assertEquals(6f, snapToSliderStep(6.7f, 0f, 10f, 3.0), 0.001f)
        assertEquals(10f, snapToSliderStep(11f, 0f, 10f, 3.0), 0.001f)

        assertTrue(requiresExplicitInputSubmit(DeclarativeAction(type = "todo_add"), multiline = true))
        assertTrue(requiresExplicitInputSubmit(DeclarativeAction(type = "storage_list_add"), multiline = true))
        assertFalse(requiresExplicitInputSubmit(DeclarativeAction(type = "notes_set"), multiline = true))
        assertFalse(requiresExplicitInputSubmit(DeclarativeAction(type = "storage_set"), multiline = true))
    }

    @Test
    fun storageListRemoveMatchesExactValueBeforeNumericIndexFallback() {
        withLocalTempDir { filesDir ->
            val store = CustomCardPackageStore.forAppFilesDir(filesDir)
            val cardJson = """
                {
                  "manifest": {
                    "schemaVersion":1,"id":"user.v218.listrem","name":"列表移除测试",
                    "version":"1.0.0","runtime":"DECLARATIVE","entry":"card.json",
                    "permissions":["storage"]
                  },
                  "spec":{"body":[{"type":"text","text":"ok"}]}
                }
            """.trimIndent().toByteArray(Charsets.UTF_8)
            store.commitImport(store.inspectPackage(cardJson, "rem.gmocard.json").getOrThrow()).getOrThrow()
            val perms = setOf(CustomCardPermission.STORAGE)
            val emptyCtx = DeclarativeEvalContext()
            DeclarativeHostActionExecutor.tryExecuteExtendedAction(
                null, store, "user.v218.listrem", perms,
                DeclarativeAction(type = "storage_list_add", key = "items", value = "1"), emptyCtx, null
            )
            DeclarativeHostActionExecutor.tryExecuteExtendedAction(
                null, store, "user.v218.listrem", perms,
                DeclarativeAction(type = "storage_list_add", key = "items", value = "x"), emptyCtx, null
            )
            val res = DeclarativeHostActionExecutor.tryExecuteExtendedAction(
                null, store, "user.v218.listrem", perms,
                DeclarativeAction(type = "storage_list_remove", key = "items", value = "1"), emptyCtx, null
            )
            assertEquals("[\"x\"]", res?.updatedStorage?.get("items"))
        }
    }
}
