package com.example.globalminusone.data

import android.content.SharedPreferences
import com.example.globalminusone.data.agent.AppSettingsDictionary
import com.example.globalminusone.data.operations.SubPanelTemplate
import com.example.globalminusone.data.state.PanelEditSessionStore
import com.example.globalminusone.data.storage.ConfigurationCodec
import com.example.globalminusone.data.storage.ConfigurationStateValidator
import com.example.globalminusone.data.storage.StatePersistenceCoordinator
import com.example.globalminusone.system.agent.SelfAgentMutationExecutors
import com.example.globalminusone.testsupport.MemoryPreferences
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files

/**
 * Behavioral regression tests for Phase 4 Step 4.2:
 * - Single-source `blacklistPackages` unification & legacy mirror sync;
 * - `ConfigurationCodec` & `ConfigurationStateValidator` hardening;
 * - Three-domain state separation (`runtimeState`, `editSession.editSlice`, `persistence` revision guard).
 */
class StateManagementAndCodecHardeningTest {

    @Test
    fun blacklistPackages_isSingleSourceOnAdvancedAndMirrorsToLegacyTrigger() {
        val triggerKeys = AppSettingsDictionary.entriesForSection("trigger").map { it.key }.toSet()
        val advancedKeys = AppSettingsDictionary.entriesForSection("advanced").map { it.key }.toSet()
        assertTrue("advanced.blacklistPackages must be exposed", "blacklistPackages" in advancedKeys)
        assertFalse("trigger.blacklistPackages must not be exposed as a dead second track", "blacklistPackages" in triggerKeys)

        val validAdvPatch = buildJsonObject {
            put("section", "advanced")
            put("patch", buildJsonObject {
                put("blacklistPackages", JsonArray(listOf(JsonPrimitive("com.game.one"))))
            })
        }
        assertNull(SelfAgentMutationExecutors.validateSettingsArgs(validAdvPatch))

        val deadTriggerPatch = buildJsonObject {
            put("section", "trigger")
            put("patch", buildJsonObject {
                put("blacklistPackages", JsonArray(listOf(JsonPrimitive("com.game.one"))))
            })
        }
        assertNotNull("Writing dead trigger.blacklistPackages must be rejected", SelfAgentMutationExecutors.validateSettingsArgs(deadTriggerPatch))

        val repo = MinusOneRepository(MemoryPreferences())
        assertTrue(
            repo.updateAdvancedConfig {
                it.copy(blacklistPackages = setOf("  com.zeta.game  ", "com.alpha.game", "", "   "))
            }
        )
        assertEquals(setOf("com.alpha.game", "com.zeta.game"), repo.state.value.advancedConfig.blacklistPackages)
        assertEquals(listOf("com.alpha.game", "com.zeta.game"), repo.state.value.triggerConfig.blacklistPackages)

        // Modifying blacklistPackages during an active panel edit does not dirty the edit baseline and survives discard.
        assertTrue(repo.editSession.beginEdit())
        assertFalse(repo.editSession.hasDraftChanges())
        assertTrue(
            repo.updateAdvancedConfig {
                it.copy(blacklistPackages = setOf("com.beta.game"))
            }
        )
        assertFalse(repo.editSession.hasDraftChanges())
        assertTrue(repo.editSession.discardEdit())
        assertEquals(setOf("com.beta.game"), repo.state.value.advancedConfig.blacklistPackages)
        assertEquals(listOf("com.beta.game"), repo.state.value.triggerConfig.blacklistPackages)
    }

    @Test
    fun codecHardening_handlesUnknownEnumsExplicitNullsSubPanelTreesAndBounds() {
        val resilientJson = """
            {
              "schemaVersion": 2,
              "noteText": null,
              "themeConfig": {
                "pageTransition": "FUTURE_WARP_3D"
              },
              "triggerConfig": {
                "autoStartOnBoot": false,
                "blacklistPackages": ["com.stale.only"]
              },
              "advancedConfig": {
                "autoStartOnBoot": true,
                "heightUnitDp": 999,
                "blacklistPackages": [" com.keep.app ", ""],
                "scenarioModes": [
                  {
                    "packageName": "com.video.app",
                    "appLabel": "视频",
                    "volumePercent": 180,
                    "brightnessPercent": -42
                  }
                ]
              },
              "fileBrowserConfig": {
                "roots": [
                  {"uri": "  content://tree/docs  ", "title": "文档"}
                ]
              },
              "pages": [
                {"id": "p1", "name": "主页", "components": []}
              ]
            }
        """.trimIndent()

        val decoded = ConfigurationCodec.decodeValidatedState(resilientJson)
        assertEquals(PageTransition.TRANSLATION, decoded.themeConfig.pageTransition)
        assertTrue(decoded.noteText.isNotEmpty())
        assertFalse("autoStartOnBoot must mirror canonical TriggerConfig", decoded.advancedConfig.autoStartOnBoot)
        assertFalse(decoded.triggerConfig.autoStartOnBoot)
        assertEquals(48, decoded.advancedConfig.heightUnitDp)
        assertEquals(100, decoded.advancedConfig.scenarioModes.single().volumePercent)
        assertEquals(-1, decoded.advancedConfig.scenarioModes.single().brightnessPercent)
        assertEquals(setOf("com.keep.app"), decoded.advancedConfig.blacklistPackages)
        assertEquals(listOf("com.keep.app"), decoded.triggerConfig.blacklistPackages)
        assertEquals("content://tree/docs", decoded.fileBrowserConfig.roots.single().uri)

        // Whitespace-padded duplicate root URIs must be rejected after trimming.
        val dupRootState = decoded.copy(
            fileBrowserConfig = FileBrowserConfig(
                roots = listOf(
                    FileBrowserRoot("content://tree/same", "A"),
                    FileBrowserRoot("  content://tree/same  ", "B")
                )
            )
        )
        assertThrows(IllegalArgumentException::class.java) {
            ConfigurationCodec.decodeValidatedState(ConfigurationCodec.encode(dupRootState))
        }

        // Invalid component tree inside subPanelLibrary must be rejected on decode.
        val badChild = ComponentItem(id = "leaf", type = ComponentType.TEXT_LABEL)
        val invalidTemplate = SubPanelTemplate(
            id = "tpl_bad",
            name = "坏模板",
            pages = listOf(
                PageConfig(
                    id = "tpl_p",
                    name = "坏页",
                    components = listOf(
                        ComponentItem(
                            id = "non_container",
                            type = ComponentType.APP_ICON,
                            containerComponents = listOf(badChild)
                        )
                    )
                )
            )
        )
        val badLibraryState = decoded.copy(subPanelLibrary = listOf(invalidTemplate))
        val err = assertThrows(IllegalArgumentException::class.java) {
            ConfigurationCodec.decodeValidatedState(ConfigurationCodec.encode(badLibraryState))
        }
        assertEquals("仅容器可包含子卡片", err.message)
    }

    @Test
    fun inactiveLegacyProfileMigration_upgradesInPlaceWithoutDefaultBloatAndIsolatesDeepNesting() {
        val compactLegacyProfile = """{"pages":[{"id":"snap_p1","name":"精简旧页","gridRowGapDp":-1,"components":[{"id":"box1","type":"CONTAINER_BOX","containerRowGapDp":-1}]}]}"""
        val deepCorruptProfile = "[".repeat(200)
        val outer = GlobalMinusOneState(
            schemaVersion = CURRENT_STATE_SCHEMA_VERSION,
            pages = listOf(PageConfig(id = "main_p1", name = "主页")),
            profiles = listOf(
                ConfigProfile(id = "legacy_compact", name = "精简旧方案", stateJson = compactLegacyProfile),
                ConfigProfile(id = "corrupt_deep", name = "坏方案", stateJson = deepCorruptProfile)
            )
        )

        val decoded = ConfigurationCodec.decodeValidatedState(ConfigurationCodec.encode(outer))
        val migratedCompactRaw = decoded.profiles.first { it.id == "legacy_compact" }.stateJson
        val migratedObj: JsonObject = ConfigurationCodec.json.parseToJsonElement(migratedCompactRaw).jsonObject

        // Upgraded in place: schemaVersion stamped & legacy -1 migrated, with zero bloated default sections written back.
        assertEquals(setOf("schemaVersion", "pages"), migratedObj.keys)
        assertFalse("Must not bloat compact profile with default themeConfig", "themeConfig" in migratedObj)
        assertFalse("Must not bloat compact profile with default triggerConfig", "triggerConfig" in migratedObj)

        val decodedSnap = ConfigurationCodec.decodeValidatedState(migratedCompactRaw)
        assertEquals(CURRENT_STATE_SCHEMA_VERSION, decodedSnap.schemaVersion)
        assertEquals(ROW_GAP_INHERIT, decodedSnap.pages.single().gridRowGapDp)
        assertEquals(ROW_GAP_INHERIT, decodedSnap.pages.single().components.single().containerRowGapDp)

        // Deeply nested corrupt inactive profile is isolated during cold decode, but rejected by full import validation.
        assertEquals(deepCorruptProfile, decoded.profiles.first { it.id == "corrupt_deep" }.stateJson)
        assertThrows(IllegalArgumentException::class.java) {
            ConfigurationStateValidator.validateFullState(decoded)
        }
    }

    @Test
    fun threeDomainSeparation_runtimeStateEditSliceAndRevisionGuardedAsyncError() {
        val dir = Files.createTempDirectory(File("build/tmp").apply { mkdirs() }.toPath(), "step42-tx-").toFile()
        try {
            val stateFile = File(dir, "state_v5.json")
            val repo = MinusOneRepository(MemoryPreferences(), stateFile = stateFile)
            val initialRev = repo.currentStateSnapshot().first

            // Domain 3: runtime telemetry & measured metrics flow directly through runtimeState without touching stateRevision.
            repo.setOverlayServiceRunning(true)
            repo.setPanelExpanded(true)
            repo.setPanelExpanded(false)
            repo.updateForegroundPackage("com.example.reader")
            repo.updatePanelLayoutMetrics(widthDp = 360f, fontScale = 1.15f)

            assertTrue(repo.runtimeState.isOverlayServiceRunning.value)
            assertFalse(repo.runtimeState.isPanelExpanded.value)
            assertEquals(1L, repo.runtimeState.panelCloseGeneration.value)
            assertEquals("com.example.reader", repo.runtimeState.currentForegroundPackage.value)
            assertEquals(360f, repo.currentMeasuredPanelLayoutMetrics().widthDp, 0.01f)
            assertEquals(1.15f, repo.currentMeasuredPanelLayoutMetrics().fontScale, 0.01f)
            assertEquals(initialRev, repo.currentStateSnapshot().first)

            // Domain 2: editSession.editSlice tracks editMode, selection, and draft dirtiness atomically.
            assertFalse(repo.editSession.editSlice.value.editMode)
            assertTrue(repo.editSession.beginEdit())
            assertTrue(repo.editSession.editSlice.value.editMode)
            assertFalse(repo.editSession.editSlice.value.hasDraftChanges)

            repo.editSession.selectComponent("card_x")
            assertEquals("card_x", repo.editSession.editSlice.value.selectedComponentId)
            assertFalse(repo.editSession.editSlice.value.hasDraftChanges)

            assertTrue(repo.updatePageConfig(0) { it.copy(name = "草稿标题") })
            assertTrue(repo.editSession.editSlice.value.hasDraftChanges)
            assertTrue(repo.editSession.discardEdit())
            assertFalse(repo.editSession.editSlice.value.editMode)
            assertNull(repo.editSession.editSlice.value.selectedComponentId)
            assertFalse(repo.editSession.editSlice.value.hasDraftChanges)

            // Domain 1: stale async write failure from an older revision must not clobber a newer committed revision.
            assertTrue(repo.updateNoteText("v1"))
            assertTrue(repo.flushPendingPersistence())
            assertTrue(repo.updateNoteText("v2"))
            assertTrue(repo.flushPendingPersistence())
            val committedRev = repo.persistedDiskRevision.value
            assertTrue(committedRev >= 2L)
            assertNull(repo.persistenceError.value)

            repo.persistence.reportAsyncPersistenceFailure(committedRev - 1L, IOException("stale rev error"))
            assertNull("Stale revision failure must be ignored", repo.persistenceError.value)
            assertFalse(repo.persistence.needsRetry)

            repo.persistence.reportAsyncPersistenceFailure(committedRev + 1L, IOException("fresh rev error"))
            assertNotNull("Newer revision failure must surface persistence error", repo.persistenceError.value)
            assertTrue(repo.persistence.needsRetry)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun asyncEnqueueDoesNotClearPersistenceErrorUntilMatchingOrNewerRevisionCommits() {
        val dir = Files.createTempDirectory(File("build/tmp").apply { mkdirs() }.toPath(), "step42-async-err-").toFile()
        try {
            val stateFile = File(dir, "state_v5.json")
            val coordinator = StatePersistenceCoordinator(
                prefs = MemoryPreferences(),
                stateFile = stateFile,
                debounceMs = 60_000L
            )
            lateinit var editSession: PanelEditSessionStore
            editSession = PanelEditSessionStore(
                readState = { coordinator.state.value },
                withTxLock = { block -> coordinator.withTransactionLock(block) },
                withTxLockResult = { block -> coordinator.withTransactionLock(block) },
                updateState = { resolve, sync, transform ->
                    coordinator.updateState(resolve, sync, editSession, transform)
                },
                needsSyncFlushOnDiscard = { coordinator.needsRetry },
                onEditFinished = {}
            )

            assertTrue(coordinator.updateState(flushSync = true, editSession = editSession) { it.copy(noteText = "v1") })
            val committedRev = coordinator.persistedDiskRevision.value
            assertTrue(committedRev >= 1L)
            assertNull(coordinator.persistenceError.value)
            assertFalse(coordinator.needsRetry)

            // Boundary: failure callback for committedRev == lastCommittedSuccessRevision must be ignored.
            coordinator.reportAsyncPersistenceFailure(committedRev, IOException("late failure on committed rev"))
            assertNull(coordinator.persistenceError.value)
            assertFalse(coordinator.needsRetry)

            // Fail a future revision (committedRev + 2) so the first queued write commits at committedRev + 1 (< failedRevision)
            // and the second commits at committedRev + 2 (== failedRevision).
            val failedRevision = committedRev + 2L
            val injectedError = IOException("disk full on rev $failedRevision")
            coordinator.reportAsyncPersistenceFailure(failedRevision, injectedError)
            assertNotNull(coordinator.persistenceError.value)
            assertTrue(coordinator.needsRetry)
            assertSame(injectedError, coordinator.lastPersistenceFailure)

            // Async enqueue (flushSync = false) must NOT clear error or needsRetry before actual disk commit.
            assertTrue(coordinator.updateState(flushSync = false, editSession = editSession) { it.copy(noteText = "v2-queued") })
            assertEquals(committedRev, coordinator.persistedDiskRevision.value)
            assertNotNull("Async enqueue must keep persistenceError until disk commit", coordinator.persistenceError.value)
            assertTrue("Async enqueue must keep needsRetry until disk commit", coordinator.needsRetry)
            assertSame(injectedError, coordinator.lastPersistenceFailure)

            // Flushing committedRev + 1 (< failedRevision) must still keep error & needsRetry active.
            assertTrue(coordinator.flushPendingPersistence())
            assertEquals(committedRev + 1L, coordinator.persistedDiskRevision.value)
            assertNotNull("Commit below failedRevision must not clear persistenceError", coordinator.persistenceError.value)
            assertTrue("Commit below failedRevision must not clear needsRetry", coordinator.needsRetry)

            // Queue next revision (committedRev + 2 == failedRevision): still uncleared while queued...
            assertTrue(coordinator.updateState(flushSync = false, editSession = editSession) { it.copy(noteText = "v3-queued") })
            assertNotNull(coordinator.persistenceError.value)
            assertTrue(coordinator.needsRetry)

            // ...and clears strictly when committedRev == failedRevision actually lands on disk.
            assertTrue(coordinator.flushPendingPersistence())
            assertEquals(failedRevision, coordinator.persistedDiskRevision.value)
            assertNull("Commit reaching failedRevision must clear persistenceError", coordinator.persistenceError.value)
            assertFalse("Commit reaching failedRevision must clear needsRetry", coordinator.needsRetry)
            assertNull(coordinator.lastPersistenceFailure)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun commitImportedState_guardsFutureSchemaReadOnlyAndPropagatesRealExceptions() {
        // 1. Future schema read-only must fail fast before any backup/commit/restoreRaw write.
        val futureRaw = ConfigurationCodec.encode(GlobalMinusOneState(schemaVersion = 999))
        val futureDisk = MemoryPreferences(mapOf("state_json_v5" to futureRaw))
        var writeAttempts = 0
        val countingPrefs = object : SharedPreferences by futureDisk {
            override fun edit(): SharedPreferences.Editor {
                val delegate = futureDisk.edit()
                return object : SharedPreferences.Editor by delegate {
                    override fun putString(key: String?, value: String?): SharedPreferences.Editor {
                        writeAttempts++
                        delegate.putString(key, value)
                        return this
                    }
                    override fun commit(): Boolean {
                        writeAttempts++
                        return delegate.commit()
                    }
                }
            }
        }
        val readOnlyRepo = MinusOneRepository(countingPrefs)
        assertEquals(999, readOnlyRepo.futureSchemaNoticeVersion.value)
        writeAttempts = 0

        val readOnlyErr = assertThrows(IllegalStateException::class.java) {
            readOnlyRepo.appendImportedPages(listOf(PageConfig(id = "extra", name = "新页")))
        }
        assertTrue(readOnlyErr.message.orEmpty().contains("v999"))
        assertEquals("Future schema read-only must not trigger backup or restoreRaw writes", 0, writeAttempts)
        assertEquals(futureRaw, futureDisk.getString("state_json_v5", null))

        // 2. commitState throwing a real exception must be reported directly (never swallowed) when rollback succeeds.
        val original = GlobalMinusOneState(pages = listOf(PageConfig(id = "orig", name = "原始页")))
        val commitThrowDisk = MemoryPreferences(mapOf("state_json_v5" to ConfigurationCodec.encode(original)))
        val realCommitEx = SecurityException("commit denied by test store")
        var commitCount = 0
        val commitThrowPrefs = object : SharedPreferences by commitThrowDisk {
            override fun edit(): SharedPreferences.Editor {
                val delegate = commitThrowDisk.edit()
                return object : SharedPreferences.Editor by delegate {
                    override fun putString(key: String?, value: String?): SharedPreferences.Editor {
                        delegate.putString(key, value)
                        return this
                    }
                    override fun commit(): Boolean {
                        commitCount++
                        if (commitCount == 1) throw realCommitEx
                        return delegate.commit()
                    }
                }
            }
        }
        val commitThrowRepo = MinusOneRepository(commitThrowPrefs)
        assertFalse(commitThrowRepo.appendImportedPages(listOf(PageConfig(id = "p2", name = "导入页"))))
        assertSame("Real commit exception must be recorded as lastPersistenceFailure", realCommitEx, commitThrowRepo.lastPersistenceFailure)
        assertNotNull(commitThrowRepo.persistenceError.value)
        assertTrue(commitThrowRepo.persistence.needsRetry)
        assertEquals(listOf("orig"), commitThrowRepo.state.value.pages.map { it.id })

        // 3. When both commitState and restoreRaw throw, rollback error preserves primary cause and suppressed rollback error.
        val bothThrowDisk = MemoryPreferences(mapOf("state_json_v5" to ConfigurationCodec.encode(original)))
        val rollbackEx = IllegalArgumentException("restoreRaw io fault")
        var bothCommitCount = 0
        val bothThrowPrefs = object : SharedPreferences by bothThrowDisk {
            override fun edit(): SharedPreferences.Editor {
                val delegate = bothThrowDisk.edit()
                return object : SharedPreferences.Editor by delegate {
                    override fun putString(key: String?, value: String?): SharedPreferences.Editor {
                        delegate.putString(key, value)
                        return this
                    }
                    override fun commit(): Boolean {
                        bothCommitCount++
                        if (bothCommitCount == 1) throw realCommitEx
                        throw rollbackEx
                    }
                }
            }
        }
        val bothThrowRepo = MinusOneRepository(bothThrowPrefs)
        val bothErr = assertThrows(IllegalStateException::class.java) {
            bothThrowRepo.appendImportedPages(listOf(PageConfig(id = "p3", name = "导入页")))
        }
        assertTrue(bothErr.message.orEmpty().contains("写入失败且回滚失败"))
        assertSame(realCommitEx, bothErr.cause)
        assertTrue(bothErr.suppressed.any { it === rollbackEx })

        // 4. When commitState returns false without throwing and restoreRaw throws, restoreRaw's exception is the cause.
        val restoreOnlyDisk = MemoryPreferences(mapOf("state_json_v5" to ConfigurationCodec.encode(original)))
        var restoreOnlyCount = 0
        val restoreOnlyPrefs = object : SharedPreferences by restoreOnlyDisk {
            override fun edit(): SharedPreferences.Editor {
                val delegate = restoreOnlyDisk.edit()
                return object : SharedPreferences.Editor by delegate {
                    override fun putString(key: String?, value: String?): SharedPreferences.Editor {
                        delegate.putString(key, value)
                        return this
                    }
                    override fun commit(): Boolean {
                        restoreOnlyCount++
                        if (restoreOnlyCount == 1) return false
                        throw rollbackEx
                    }
                }
            }
        }
        val restoreOnlyRepo = MinusOneRepository(restoreOnlyPrefs)
        val restoreOnlyErr = assertThrows(IllegalStateException::class.java) {
            restoreOnlyRepo.appendImportedPages(listOf(PageConfig(id = "p4", name = "导入页")))
        }
        assertSame(rollbackEx, restoreOnlyErr.cause)
    }
}
