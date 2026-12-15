package com.example.globalminusone

import com.example.globalminusone.browser.IndependentBrowserSession
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.agent.AgentChatUiMessage
import com.example.globalminusone.data.agent.AgentMessageRole
import com.example.globalminusone.data.agent.AgentPrivacySettings
import com.example.globalminusone.data.ai.AiProviderProfile
import com.example.globalminusone.data.customcard.CustomCardPackageStore
import com.example.globalminusone.data.operations.insertCardAbove
import com.example.globalminusone.screenassistant.NativeOcrRunner
import com.example.globalminusone.screenassistant.ScreenAssistantAttachmentManager
import com.example.globalminusone.screenassistant.ScreenAssistantPolicy
import com.example.globalminusone.screenassistant.ScreenImageExtractor
import com.example.globalminusone.screenassistant.ScreenTextBlock
import com.example.globalminusone.service.embedded.ApplicationWindowPlacement
import com.example.globalminusone.service.embedded.ApplicationWindowRect
import com.example.globalminusone.system.agent.AgentStreamConfig
import com.example.globalminusone.system.agent.runStreamingAgentLoop
import com.example.globalminusone.system.agent.shouldAttemptFallbackCardExtraction
import com.example.globalminusone.system.ai.AiChatResponse
import com.example.globalminusone.ui.panel.customcard.MAX_SINGLE_CARD_ASSET_BYTES
import com.example.globalminusone.ui.panel.customcard.readBoundedCardAssetBytes
import com.example.globalminusone.ui.panel.file.floatingWindowPresentationBounds
import com.example.globalminusone.ui.panel.file.workspaceWindowBounds
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class V2240OverlaySafetyAndAuditFixTest {

    private fun resolveSourceRoot(): File {
        val candidates = listOf(
            File("src/main/java/com/example/globalminusone"),
            File("app/src/main/java/com/example/globalminusone")
        )
        return candidates.first { it.isDirectory }
    }

    private fun sampleProfile(): AiProviderProfile = AiProviderProfile(
        id = "ds",
        name = "DeepSeek",
        baseUrl = "https://api.deepseek.com/v1",
        models = listOf("deepseek-chat"),
        selectedModel = "deepseek-chat",
        supportsVision = false,
        supportsTools = true
    )

    @Test
    fun overlayContextSafetyStaticGuardrail() {
        val root = resolveSourceRoot()
        val scanDirs = listOf(File(root, "ui/panel"), File(root, "browser"))
        val dialogAllowlist = setOf("CustomCardGuideDialog.kt")
        val dialogRegex = Regex("""(?<![A-Za-z0-9_])(AlertDialog|Dialog|ModalBottomSheet)\(""")
        val backRegex = Regex("""(?<![A-Za-z0-9_])BackHandler\(""")

        scanDirs.forEach { dir ->
            dir.walkTopDown().filter { it.isFile && it.extension == "kt" }.forEach { file ->
                val lines = file.readLines()
                lines.forEachIndexed { idx, line ->
                    if (backRegex.containsMatchIn(line)) {
                        val window = lines.subList((idx - 5).coerceAtLeast(0), idx + 1).joinToString("\n")
                        assertTrue(
                            "Unguarded BackHandler in ${file.name}:${idx + 1}",
                            window.contains("LocalOnBackPressedDispatcherOwner.current != null")
                        )
                    }
                    if (dialogRegex.containsMatchIn(line) && file.name !in dialogAllowlist) {
                        throw AssertionError("Unexpected native Dialog/AlertDialog in ${file.name}:${idx + 1}")
                    }
                }
            }
        }

        val pickerText = File(root, "ui/settings/AiModelPoolPickerDialog.kt").readText()
        assertTrue(pickerText.contains("LocalPanelModalHostOrNull.current != null"))
        assertFalse(pickerText.contains("LocalPanelOpen"))

        val browserHomeText = File(root, "browser/BrowserHome.kt").readText()
        assertFalse(browserHomeText.contains("DropdownMenu("))

        val saOverlayText = File(root, "service/capture/ScreenAssistantOverlay.kt").readText()
        assertTrue(saOverlayText.contains("runCatching { windowManager.addView(container, params) }"))
    }

    @Test
    fun fallbackCardExtractionGatedByUserIntent() = runBlocking {
        assertFalse(shouldAttemptFallbackCardExtraction("请介绍一下常见配置格式", hasStagedActions = false))
        assertTrue(shouldAttemptFallbackCardExtraction("帮我写一个自定义卡片", hasStagedActions = false))
        assertFalse(shouldAttemptFallbackCardExtraction("帮我写一个自定义卡片", hasStagedActions = true))

        val tempDir = Files.createTempDirectory("v2240_fallback_gate").toFile()
        try {
            val fencedCardReply = """
                示例结构如下：
                ```json
                {
                  "manifest": { "schemaVersion": 1, "id": "v2240.sample.card", "name": "示例卡", "runtime": "DECLARATIVE" },
                  "spec": { "body": [ { "type": "text", "text": "Hello" } ] }
                }
                ```
            """.trimIndent()
            val repo = MinusOneRepository(MemoryPreferences())

            var infoBubble = AgentChatUiMessage(id = 2L, role = AgentMessageRole.ASSISTANT, text = "", isStreaming = true)
            val infoConfig = AgentStreamConfig(
                context = null, repo = repo, privacy = AgentPrivacySettings(), profile = sampleProfile(),
                model = "deepseek-chat", apiKey = "sk-test",
                latestUserText = "请解释一下这段配置的字段含义", attachment = null, customCardFilesDir = tempDir
            )
            runStreamingAgentLoop(
                infoConfig, 2L,
                listOf(AgentChatUiMessage(1L, AgentMessageRole.USER, infoConfig.latestUserText), infoBubble),
                { _, _ -> Result.success(AiChatResponse(fencedCardReply, emptyList(), "{}")) }
            ) { id, transform -> if (id == 2L) infoBubble = transform(infoBubble) }
            assertTrue("Informational Q&A must not stage fallback install card", infoBubble.pendingActions.isEmpty())

            var buildBubble = AgentChatUiMessage(id = 4L, role = AgentMessageRole.ASSISTANT, text = "", isStreaming = true)
            val buildConfig = AgentStreamConfig(
                context = null, repo = repo, privacy = AgentPrivacySettings(), profile = sampleProfile(),
                model = "deepseek-chat", apiKey = "sk-test",
                latestUserText = "帮我写一个天气自定义卡片", attachment = null, customCardFilesDir = tempDir
            )
            runStreamingAgentLoop(
                buildConfig, 4L,
                listOf(AgentChatUiMessage(3L, AgentMessageRole.USER, buildConfig.latestUserText), buildBubble),
                { _, _ -> Result.success(AiChatResponse(fencedCardReply, emptyList(), "{}")) }
            ) { id, transform -> if (id == 4L) buildBubble = transform(buildBubble) }
            assertEquals(1, buildBubble.pendingActions.size)
            assertEquals("v2240.sample.card", buildBubble.pendingActions.first().stagedCustomCard?.manifest?.id)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun boundedLexiconFileReadRejectsOversizedAndReadsValid() {
        val tempDir = Files.createTempDirectory("v2240_lexicon_cap").toFile()
        try {
            val validFile = File(tempDir, "small.tsv").apply { writeText("hello\t你好\n", Charsets.UTF_8) }
            assertEquals("hello\t你好\n", ScreenAssistantAttachmentManager.readBoundedUtf8File(validFile, maxBytes = 64L))

            val largeFile = File(tempDir, "huge.tsv").apply { writeText("a".repeat(128), Charsets.UTF_8) }
            val rejected = runCatching { ScreenAssistantAttachmentManager.readBoundedUtf8File(largeFile, maxBytes = 64L) }.exceptionOrNull()
            assertTrue(rejected is IllegalArgumentException)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun boundedCardAssetReadEnforcesCap() {
        assertEquals(CustomCardPackageStore.MAX_EXTRACTED_BYTES.toLong(), MAX_SINGLE_CARD_ASSET_BYTES)
        val tempDir = Files.createTempDirectory("v2240_asset_cap").toFile()
        try {
            val payload = ByteArray(32) { 0x41 }
            val smallFile = File(tempDir, "index.html").apply { writeBytes(payload) }
            assertArrayEquals(payload, readBoundedCardAssetBytes(smallFile, maxBytes = 64L))

            val largeFile = File(tempDir, "big.bin").apply { writeBytes(ByteArray(128) { 0x42 }) }
            assertNull(readBoundedCardAssetBytes(largeFile, maxBytes = 64L))
            assertNull(readBoundedCardAssetBytes(File(tempDir, "missing.js"), maxBytes = 64L))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun widgetReconfigurePolicyNeverReleasesExistingIdsOnCancel() {
        assertTrue(WidgetBindingPolicy.canReconfigureWidget(42, hasConfigureComponent = true))
        assertFalse(WidgetBindingPolicy.canReconfigureWidget(0, hasConfigureComponent = true))
        assertFalse(WidgetBindingPolicy.canReconfigureWidget(42, hasConfigureComponent = false))

        assertEquals(emptySet<Int>(), WidgetBindingPolicy.idsToReleaseOnCancel(listOf(42), emptySet(), isReconfigureMode = true))
        assertEquals(setOf(42), WidgetBindingPolicy.idsToReleaseOnCancel(listOf(42), emptySet(), isReconfigureMode = false))
    }

    @Test
    fun coerceInBoundaryHardeningHandlesDegenerateInputs() {
        val anchor = ComponentItem(id = "anchor", type = ComponentType.NOTE_CARD, x = 5, y = 2, w = 8, h = 4)
        val newItem = ComponentItem(id = "added", type = ComponentType.NOTE_CARD, w = 6, h = 2)
        val inserted = insertCardAbove(listOf(anchor), newItem, beforeId = "anchor", free = true, columns = 2)
        assertNotNull(inserted)
        assertEquals(0, inserted!!.first().x)

        val badPrefs = MemoryPreferences().apply {
            edit().putFloat("window_width_fraction", 2.5f).putFloat("window_x_fraction", 0.9f).commit()
        }
        val browserSession = IndependentBrowserSession(context = null, sharedPrefsOverride = badPrefs)
        browserSession.reloadSavedPreferences()
        assertTrue(browserSession.windowXFraction in 0f..1f)

        val wb = workspaceWindowBounds(0f, 0f, 0f, 300f, 300f, 1.5f, 1.5f, 2f, 2f)
        assertTrue(wb.x >= 0f && wb.y >= 0f && wb.width >= 1f && wb.height >= 1f)
        val collapsed = floatingWindowPresentationBounds(wb, 0f, 0f, 100f, 2f, contentVisible = false)
        assertTrue(collapsed.y >= 0f && collapsed.height >= 1f)

        val placement = ApplicationWindowPlacement(0, 0, 3f)
        placement.restoreSavedWindow(ApplicationWindowRect(-10, -10, 5000, 5000))
        assertTrue(placement.window.x >= 0 && placement.window.y >= 0)

        val drag = ScreenAssistantPolicy.applySubImageHandleDrag(0, 0, 10, 10, handle = 1, dxPx = 50, dyPx = 50, maxW = 0, maxH = 0)
        assertEquals(4, drag.size)

        val lasso = ScreenImageExtractor.snapObject(36, 36, listOf(1 to 1, 20 to 20, 35 to 35), emptyList())
        assertNotNull(lasso)
        assertTrue(lasso!!.leftPx in 0..36 && lasso.rightPx in 0..36)

        assertNull(NativeOcrRunner.encodeSkipBoxes(listOf(ScreenTextBlock("1", "a", 0, 0, 10, 10)), 100, 100, 1, 1))
    }
}
