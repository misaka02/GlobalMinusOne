package com.example.globalminusone.backup

import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.data.ThemeConfig
import com.example.globalminusone.data.agent.AgentSafetyTier
import com.example.globalminusone.data.agent.AgentToolRegistry
import com.example.globalminusone.data.agent.PendingAgentAction
import com.example.globalminusone.data.backup.BackupExportMode
import com.example.globalminusone.data.backup.BackupImportSelection
import com.example.globalminusone.data.backup.BackupRecoveryCleanup
import com.example.globalminusone.data.backup.CustomCardBackupState
import com.example.globalminusone.data.backup.DecodedNativeBackup
import com.example.globalminusone.data.backup.NativeBackupCodec
import com.example.globalminusone.data.backup.NativeBackupPayload
import com.example.globalminusone.data.backup.RemoteProbe
import com.example.globalminusone.data.backup.WebDavAutoSyncCoordinator
import com.example.globalminusone.data.backup.WebDavUploadOutcome
import com.example.globalminusone.data.backup.buildBackupSourceSummary
import com.example.globalminusone.data.backup.detectWebDavPreUploadConflict
import com.example.globalminusone.data.backup.includesBrowserData
import com.example.globalminusone.data.backup.includesProfiles
import com.example.globalminusone.data.backup.isStrongWebDavEtag
import com.example.globalminusone.data.backup.isWebDavEndpointOrAccountChanged
import com.example.globalminusone.data.backup.sanitizeForPayload
import com.example.globalminusone.data.backup.scopeStateForExport
import com.example.globalminusone.data.customcard.CustomCardInstallMeta
import com.example.globalminusone.data.customcard.CustomCardInstallRecord
import com.example.globalminusone.data.customcard.CustomCardManifest
import com.example.globalminusone.data.customcard.CustomCardRuntime
import com.example.globalminusone.data.customcard.DeclarativeCardSpec
import com.example.globalminusone.data.customcard.DeclarativeHttpSource
import com.example.globalminusone.data.customcard.DeclarativeNode
import com.example.globalminusone.data.customcard.LoadedCustomCard
import com.example.globalminusone.data.storage.ConfigurationCodec
import com.example.globalminusone.service.overlay.ScenarioAdjustmentTracker
import com.example.globalminusone.system.ClipboardCopyStatus
import com.example.globalminusone.system.agent.SelfAgentLayoutExtraExecutors
import com.example.globalminusone.system.ai.AiChatMessage
import com.example.globalminusone.system.ai.AiClientCompatPolicy
import com.example.globalminusone.system.ai.AiUsageParser
import com.example.globalminusone.system.clearSensitiveClipboardGuardForTest
import com.example.globalminusone.system.customcard.CustomCardImageLoader
import com.example.globalminusone.system.customcard.CustomCardNetworkSecurity
import com.example.globalminusone.system.customcard.CustomCardWebBridgeHandler
import com.example.globalminusone.system.customcard.WebCardHostCallbacks
import com.example.globalminusone.system.isLocallyRecordedSensitiveText
import com.example.globalminusone.system.recordSensitiveClipboardText
import com.example.globalminusone.ui.panel.customcard.resolveCountdownOrTimerText
import com.example.globalminusone.ui.panel.customcard.stageLoadedCardForPreview
import com.example.globalminusone.ui.panel.tools.dispatchStashTextCopyStatus
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.net.URL
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.example.globalminusone.testsupport.MemoryPreferences

class BackupWebDavAndCustomCardHardeningTest {

    @Test
    fun `selective backup capability flags and SETTINGS_ONLY bgImageUri stripping prevent local data loss`() {
        val page = PageConfig(id = "p1", name = "首页")
        val state = GlobalMinusOneState(
            pages = listOf(page),
            themeConfig = ThemeConfig(bgImageUri = "file:///data/user/0/pkg/files/bg.png")
        )

        val selectedSummary = buildBackupSourceSummary(state, BackupExportMode.SELECTED_PAGES)
        assertEquals(false, selectedSummary.includesBrowserData)
        assertEquals(false, selectedSummary.includesProfiles)

        val settingsSummary = buildBackupSourceSummary(state, BackupExportMode.SETTINGS_ONLY)
        assertEquals(false, settingsSummary.includesBrowserData)
        assertEquals(false, settingsSummary.includesProfiles)

        val fullSummary = buildBackupSourceSummary(state, BackupExportMode.FULL)
        assertEquals(true, fullSummary.includesBrowserData)
        assertEquals(true, fullSummary.includesProfiles)

        val selectedPayload = NativeBackupPayload(state = state, exportSummary = selectedSummary)
        assertFalse(selectedPayload.includesBrowserData())
        assertFalse(selectedPayload.includesProfiles())

        val rawSelection = BackupImportSelection(
            importBrowserData = true,
            importProfiles = true,
            restoreFullUserData = true,
            selectedPageIds = setOf("p1")
        )
        val sanitizedSelected = rawSelection.sanitizeForPayload(selectedPayload)
        assertFalse(sanitizedSelected.importBrowserData)
        assertFalse(sanitizedSelected.importProfiles)
        assertFalse(sanitizedSelected.restoreFullUserData)
        assertEquals(setOf("p1"), sanitizedSelected.selectedPageIds)

        val settingsPayload = NativeBackupPayload(state = state, exportSummary = settingsSummary)
        val sanitizedSettings = rawSelection.sanitizeForPayload(settingsPayload)
        assertFalse(sanitizedSettings.importBrowserData)
        assertFalse(sanitizedSettings.importProfiles)
        assertFalse(sanitizedSettings.restoreFullUserData)
        assertTrue(sanitizedSettings.selectedPageIds.isEmpty())

        val stripped = scopeStateForExport(state, BackupExportMode.SETTINGS_ONLY)
        assertEquals("", stripped.themeConfig.bgImageUri)
    }

    @Test
    fun `schemaVersion rejects future or malformed versions while keeping legacy migration`() {
        val baseJson = ConfigurationCodec.encode(GlobalMinusOneState(pages = listOf(PageConfig(id = "p1", name = "首页"))))
        val futureJson = baseJson.replace("\"schemaVersion\":2", "\"schemaVersion\":999")
        val negativeJson = baseJson.replace("\"schemaVersion\":2", "\"schemaVersion\":-1")
        val stringJson = baseJson.replace("\"schemaVersion\":2", "\"schemaVersion\":\"2\"")
        val legacyJson = baseJson.replace("\"schemaVersion\":2,", "")

        assertTrue(runCatching { ConfigurationCodec.decodeValidatedState(futureJson) }.isFailure)
        assertTrue(runCatching { ConfigurationCodec.decodeValidatedState(negativeJson) }.isFailure)
        assertTrue(runCatching { ConfigurationCodec.decodeValidatedState(stringJson) }.isFailure)
        assertTrue(
            runCatching {
                NativeBackupCodec.readCompatible(ByteArrayInputStream(futureJson.toByteArray(Charsets.UTF_8)), emptyMap(), emptyMap())
            }.isFailure
        )
        assertTrue(runCatching { NativeBackupCodec.validateState(GlobalMinusOneState(schemaVersion = 99)) }.isFailure)

        val decodedLegacy = ConfigurationCodec.decodeValidatedState(legacyJson)
        assertEquals(1, decodedLegacy.pages.size)
        val compatLegacy = NativeBackupCodec.readCompatible(
            ByteArrayInputStream(legacyJson.toByteArray(Charsets.UTF_8)),
            emptyMap(),
            emptyMap()
        )
        assertEquals(1, compatLegacy.payload.state.pages.size)
    }

    @Test
    fun `BackupRecoveryCleanup keeps newest 5 zips and aborts asset pruning when retained archive is corrupt`() {
        val tempRoot = Files.createTempDirectory("gmo_recovery_cleanup").toFile()
        try {
            val recoveryDir = File(tempRoot, "native-backup-recovery").apply { mkdirs() }
            val assetsRoot = File(tempRoot, "native-backup-assets").apply { mkdirs() }

            fun writeRecoveryZip(name: String, refDirName: String?, mtime: Long, corrupt: Boolean = false) {
                val zipFile = File(recoveryDir, name)
                if (corrupt) {
                    zipFile.writeBytes("not-a-zip".toByteArray())
                } else {
                    val page = PageConfig(
                        id = "p1",
                        name = "P1",
                        components = refDirName?.let {
                            listOf(
                                ComponentItem(
                                    id = "c1",
                                    type = ComponentType.CUSTOM_SHORTCUT,
                                    imageUri = "file://${File(assetsRoot, "$it/pic.png").absolutePath}"
                                )
                            )
                        }.orEmpty()
                    )
                    val payload = NativeBackupPayload(state = GlobalMinusOneState(pages = listOf(page)))
                    val cfgBytes = NativeBackupCodec.json.encodeToString(payload).toByteArray(Charsets.UTF_8)
                    val manifestBytes = NativeBackupCodec.json.encodeToString(
                        com.example.globalminusone.data.backup.BackupManifest.serializer(),
                        com.example.globalminusone.data.backup.BackupManifest(
                            hashes = mapOf("configuration.json" to NativeBackupCodec.sha256(cfgBytes))
                        )
                    ).toByteArray(Charsets.UTF_8)
                    ZipOutputStream(zipFile.outputStream()).use { zos ->
                        zos.putNextEntry(ZipEntry("manifest.json"))
                        zos.write(manifestBytes)
                        zos.closeEntry()
                        zos.putNextEntry(ZipEntry("configuration.json"))
                        zos.write(cfgBytes)
                        zos.closeEntry()
                    }
                }
                zipFile.setLastModified(mtime)
            }

            for (i in 1..7) {
                val dirRef = if (i == 7) "zip-ref-dir" else null
                writeRecoveryZip("before-0$i.zip", dirRef, 1_700_000_000_000L + i * 1000L)
            }

            val currentDir = File(assetsRoot, "current-dir").apply { mkdirs() }
            val zipRefDir = File(assetsRoot, "zip-ref-dir").apply { mkdirs() }
            val protectedDir = File(assetsRoot, "protected-dir").apply { mkdirs() }
            val orphanDir = File(assetsRoot, "orphan-dir").apply { mkdirs() }

            val currentState = GlobalMinusOneState(
                pages = listOf(PageConfig(id = "cur", name = "Cur")),
                themeConfig = ThemeConfig(bgImageUri = File(currentDir, "bg.png").absolutePath)
            )

            BackupRecoveryCleanup.pruneOldRecoveryArtifacts(
                filesDir = tempRoot,
                currentState = currentState,
                keepRecoveryCount = 5,
                protectedAssetDirs = setOf("protected-dir")
            )

            val remainingZips = recoveryDir.listFiles()?.map { it.name }?.sorted().orEmpty()
            assertEquals(listOf("before-03.zip", "before-04.zip", "before-05.zip", "before-06.zip", "before-07.zip"), remainingZips)
            assertTrue(currentDir.exists())
            assertTrue(zipRefDir.exists())
            assertTrue(protectedDir.exists())
            assertFalse(orphanDir.exists())

            // Recreate orphan dir and corrupt one retained zip -> fail-safe must preserve orphanDir.
            orphanDir.mkdirs()
            writeRecoveryZip("before-06.zip", null, 1_700_000_006_000L, corrupt = true)
            BackupRecoveryCleanup.pruneOldRecoveryArtifacts(tempRoot, currentState, keepRecoveryCount = 5)
            assertTrue(orphanDir.exists())
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `WebDAV endpoint change weak ETag conflict digest sensitivity and retry classification work`() {
        assertTrue(
            isWebDavEndpointOrAccountChanged(
                "https://dav.example.com/dav", "a.enc", "alice",
                "https://dav.example.com/dav/", "/a.enc", "bob"
            )
        )
        assertFalse(
            isWebDavEndpointOrAccountChanged(
                "HTTPS://DAV.example.com/dav/", "/a.enc", "alice",
                "https://dav.example.com/dav", "a.enc", " alice "
            )
        )

        assertTrue(isStrongWebDavEtag("\"etag-123\""))
        assertFalse(isStrongWebDavEtag("W/\"etag-123\""))
        assertFalse(isStrongWebDavEtag("w/\"etag-123\""))
        assertFalse(isStrongWebDavEtag(""))

        val weakProbe = RemoteProbe(exists = true, validator = "W/\"1\"", etag = "W/\"1\"", uncertain = false)
        val conflict = detectWebDavPreUploadConflict(localValidator = "W/\"1\"", probe = weakProbe)
        assertTrue(conflict is WebDavUploadOutcome.Conflict)

        val strongMatchProbe = RemoteProbe(exists = true, validator = "\"s1\"", etag = "\"s1\"", uncertain = false)
        assertNull(detectWebDavPreUploadConflict(localValidator = "\"s1\"", probe = strongMatchProbe))

        val baseState = GlobalMinusOneState(pages = listOf(PageConfig(id = "p1", name = "首页")))
        val snap1 = DecodedNativeBackup(
            payload = NativeBackupPayload(
                state = baseState,
                customCardStates = mapOf("c1" to CustomCardBackupState(enabled = true, storage = mapOf("k" to "v1")))
            ),
            assets = emptyMap(),
            customCardArchives = emptyMap()
        )
        val snap2 = snap1.copy(
            payload = snap1.payload.copy(
                customCardStates = mapOf("c1" to CustomCardBackupState(enabled = true, storage = mapOf("k" to "v2")))
            )
        )
        assertNotEquals(
            WebDavAutoSyncCoordinator.computeSnapshotSyncDigest(snap1),
            WebDavAutoSyncCoordinator.computeSnapshotSyncDigest(snap2)
        )

        assertTrue(WebDavAutoSyncCoordinator.isRetryableAutoSyncFailure(IOException("timeout")))
        assertFalse(WebDavAutoSyncCoordinator.isRetryableAutoSyncFailure(IllegalStateException("HTTP 401 unauthorized")))
        assertFalse(WebDavAutoSyncCoordinator.isRetryableAutoSyncFailure(IllegalArgumentException("bad config")))
    }

    @Test
    fun `agent stage descriptions mutability and deleteTodo post-state checks work cleanly`() {
        assertNull(SelfAgentLayoutExtraExecutors.describeExtraLayoutStageOp("open_browser", 0, buildJsonObject {}))
        val browserDesc = SelfAgentLayoutExtraExecutors.describeBrowserFeatureOp(
            buildJsonObject { put("url", "https://example.com/docs") }
        )
        assertTrue(browserDesc.contains("https://example.com/docs"))
        assertTrue(SelfAgentLayoutExtraExecutors.describeWebDavUploadStageOp(null).contains("不可由本地一键撤销"))

        val uploadAction = PendingAgentAction(
            actionId = "a1",
            toolName = AgentToolRegistry.TOOL_INVOKE_FEATURE,
            title = "上传",
            summary = "WebDAV",
            tier = AgentSafetyTier.HIGH_RISK_CONFIRM,
            argumentsJson = "{}"
        )
        assertFalse(
            SelfAgentLayoutExtraExecutors.isLocalMutableAgentAction(
                uploadAction,
                buildJsonObject { put("feature", "webdav_upload") }
            )
        )
        assertFalse(
            SelfAgentLayoutExtraExecutors.isLocalMutableAgentAction(
                uploadAction,
                buildJsonObject { put("feature", "open_browser") }
            )
        )
        assertTrue(
            SelfAgentLayoutExtraExecutors.isLocalMutableAgentAction(
                uploadAction,
                buildJsonObject { put("feature", "switch_page") }
            )
        )
        val layoutAction = uploadAction.copy(toolName = AgentToolRegistry.TOOL_UPDATE_LAYOUT)
        assertTrue(SelfAgentLayoutExtraExecutors.isLocalMutableAgentAction(layoutAction, buildJsonObject {}))

        val repo = MinusOneRepository(MemoryPreferences())
        repo.addTodo("测试待办")
        val targetId = repo.state.value.todos.first().id
        val msg = SelfAgentLayoutExtraExecutors.execDeleteTodo(repo, buildJsonObject { put("todoId", targetId) })
        assertTrue(msg.contains("已删除待办"))
        assertTrue(repo.state.value.todos.none { it.id == targetId })
    }

    @Test
    fun `AI stream_options per-model isolation case-preserving URL key and non-reasoning prompt gating work`() {
        AiClientCompatPolicy.resetForTests()
        try {
            assertEquals(
                "https://api.example.com/v1/CasePath",
                AiClientCompatPolicy.normalizeEndpointKey("https://API.Example.com/v1/CasePath/")
            )
            AiClientCompatPolicy.markStreamOptionsUnsupported("https://api.example.com/v1", "model-a")
            assertFalse(AiClientCompatPolicy.shouldSendStreamOptions("https://api.example.com/v1", "model-a"))
            assertTrue(AiClientCompatPolicy.shouldSendStreamOptions("https://api.example.com/v1", "model-b"))

            val msgs = listOf(
                AiChatMessage(
                    role = "assistant",
                    text = "ok",
                    reasoningContent = "chain ".repeat(400)
                )
            )
            val gptUsage = AiUsageParser.estimateUsageForRequest(msgs, reasoning = "", answer = "", model = "gpt-4o")
            val r1Usage = AiUsageParser.estimateUsageForRequest(msgs, reasoning = "", answer = "", model = "deepseek-reasoner")
            assertTrue(gptUsage.promptTokens < r1Usage.promptTokens)
        } finally {
            AiClientCompatPolicy.resetForTests()
        }
    }

    @Test
    fun `custom card preview effectiveManifest image quota countdown precision redirect strip and bridge stash false`() = runBlocking {
        val loaded = LoadedCustomCard(
            record = CustomCardInstallRecord(
                manifest = CustomCardManifest(
                    id = "user.demo",
                    name = "Demo",
                    runtime = CustomCardRuntime.DECLARATIVE,
                    entry = "card.json",
                    permissions = listOf("network", "storage"),
                    allowedDomains = listOf("api.example.com")
                ),
                meta = CustomCardInstallMeta(revokedPermissions = listOf("network"))
            ),
            spec = DeclarativeCardSpec(body = listOf(DeclarativeNode(type = "text", text = "hi")))
        )
        val staged = stageLoadedCardForPreview(loaded)
        assertEquals(listOf("storage"), staged.manifest.permissions)
        assertTrue(staged.manifest.allowedDomains.isEmpty())

        CustomCardImageLoader.resetRateLimitsForTest()
        try {
            repeat(12) { assertTrue(CustomCardImageLoader.tryAcquireCardImageQuota("card-a", 10_000L)) }
            assertFalse(CustomCardImageLoader.tryAcquireCardImageQuota("card-a", 10_500L))
            assertTrue(CustomCardImageLoader.tryAcquireCardImageQuota("card-b", 10_500L))
            assertTrue(CustomCardImageLoader.tryAcquireCardImageQuota("card-a", 70_001L))
        } finally {
            CustomCardImageLoader.resetRateLimitsForTest()
        }

        assertEquals("00:01", resolveCountdownOrTimerText("countdown", 2_000_000_500L, 2_000_000_000L))
        assertEquals("已结束", resolveCountdownOrTimerText("countdown", 2_000_000_000L, 2_000_000_000L))
        assertEquals("00:05", resolveCountdownOrTimerText(" timer ", 2_000_000_000L, 2_000_005_000L))

        val manifest = CustomCardManifest(
            id = "user.net",
            name = "Net",
            runtime = CustomCardRuntime.DECLARATIVE,
            entry = "card.json",
            permissions = listOf("network"),
            allowedDomains = listOf("a.example.com", "b.example.com")
        )
        val (nextUrl, nextSource) = CustomCardNetworkSecurity.resolveRedirectStep(
            currentUrl = URL("https://a.example.com/post"),
            responseCode = 307,
            location = "https://b.example.com/target",
            source = DeclarativeHttpSource(
                url = "https://a.example.com/post",
                method = "POST",
                body = "{\"k\":1}",
                headers = mapOf("Authorization" to "Bearer s", "Cookie" to "c=1", "Accept" to "application/json")
            ),
            manifest = manifest
        )
        assertEquals("https://b.example.com/target", nextUrl.toString())
        assertEquals("GET", nextSource.method)
        assertEquals("", nextSource.body)
        assertEquals(mapOf("Accept" to "application/json"), nextSource.headers)

        val callbacks = object : WebCardHostCallbacks {
            override fun readActivePackage() = ""
            override fun readThemeJson() = JsonObject(emptyMap())
            override fun showToast(message: String) {}
            override fun copyText(text: String) {}
            override fun readClipboard() = ""
            override fun writeStash(text: String): Boolean = false
            override fun openUri(url: String) = false
            override fun requestExpandPod() {}
        }
        val stashResult = CustomCardWebBridgeHandler.dispatch(
            method = "stash",
            payloadJson = """{"text":"hello"}""",
            manifest = manifest.copy(runtime = CustomCardRuntime.WEBVIEW, permissions = listOf("stash.write")),
            props = emptyMap(),
            store = null,
            callbacks = callbacks
        ).getOrThrow()
        assertEquals(false, stashResult.jsonPrimitive.booleanOrNull)
    }

    @Test
    fun `stash copy status prevents premature burn-after-read and sensitive guard expires at 2 minutes`() {
        var fullCount = 0
        var truncatedCount = 0
        var failedCount = 0

        val status1 = dispatchStashTextCopyStatus(
            copyAction = { ClipboardCopyStatus.PARTIAL_TRUNCATED },
            onFull = { fullCount++ },
            onTruncated = { truncatedCount++ },
            onFailed = { failedCount++ }
        )
        assertEquals(ClipboardCopyStatus.PARTIAL_TRUNCATED, status1)
        assertEquals(0, fullCount)
        assertEquals(1, truncatedCount)
        assertEquals(0, failedCount)

        val status2 = dispatchStashTextCopyStatus(
            copyAction = { ClipboardCopyStatus.FAILED },
            onFull = { fullCount++ },
            onTruncated = { truncatedCount++ },
            onFailed = { failedCount++ }
        )
        assertEquals(ClipboardCopyStatus.FAILED, status2)
        assertEquals(0, fullCount)
        assertEquals(1, failedCount)

        val status3 = dispatchStashTextCopyStatus(
            copyAction = { ClipboardCopyStatus.FULL },
            onFull = { fullCount++ },
            onTruncated = { truncatedCount++ },
            onFailed = { failedCount++ }
        )
        assertEquals(ClipboardCopyStatus.FULL, status3)
        assertEquals(1, fullCount)

        clearSensitiveClipboardGuardForTest()
        try {
            recordSensitiveClipboardText("otp-998877", nowMs = 1_000L)
            assertTrue(isLocallyRecordedSensitiveText("otp-998877", nowMs = 60_000L))
            assertFalse(isLocallyRecordedSensitiveText("otp-998877", nowMs = 121_001L))
        } finally {
            clearSensitiveClipboardGuardForTest()
        }
    }

    @Test
    fun `ScenarioAdjustmentTracker preserves saved snapshot when partial restore write fails`() {
        val tracker = ScenarioAdjustmentTracker()
        var currentVol = 70
        var currentBri = 80
        var restoreVolAttempts = 0
        var restoreBriAttempts = 0

        tracker.apply(
            pkg = "com.video",
            volumeTarget = 20,
            brightnessTarget = 30,
            readVolume = { currentVol },
            writeVolume = { currentVol = it; true },
            readBrightness = { currentBri },
            writeBrightness = { currentBri = it; true }
        )
        assertEquals(20 to 30, currentVol to currentBri)

        tracker.apply(
            pkg = "com.other",
            volumeTarget = -1,
            brightnessTarget = -1,
            readVolume = { currentVol },
            writeVolume = { restoreVolAttempts++; false },
            readBrightness = { currentBri },
            writeBrightness = { restoreBriAttempts++; currentBri = it; true }
        )
        assertEquals(1, restoreVolAttempts)
        assertEquals(1, restoreBriAttempts)
        assertEquals(80, currentBri)

        tracker.restoreAll(
            writeVolume = { restoreVolAttempts++; currentVol = it; true },
            writeBrightness = { restoreBriAttempts++; currentBri = it; true }
        )
        assertEquals(2, restoreVolAttempts)
        assertEquals(1, restoreBriAttempts)
        assertEquals(70 to 80, currentVol to currentBri)
        assertNull(tracker.activePackage)
    }
}
