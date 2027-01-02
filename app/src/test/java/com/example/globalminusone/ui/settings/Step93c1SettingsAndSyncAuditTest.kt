package com.example.globalminusone.ui.settings

import com.example.globalminusone.data.ConfigProfile
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.data.PanelGeometryOverride
import com.example.globalminusone.data.ScenarioModeItem
import com.example.globalminusone.data.ThemeConfig
import com.example.globalminusone.data.backup.BackupCrossFormFactorMode
import com.example.globalminusone.data.backup.BackupExportMode
import com.example.globalminusone.data.backup.BackupImportSelection
import com.example.globalminusone.data.backup.BackupSourceSummary
import com.example.globalminusone.data.backup.CloudAuthWriteOutcome
import com.example.globalminusone.data.backup.GitHubAuthStore
import com.example.globalminusone.data.backup.GoogleDriveAuthStore
import com.example.globalminusone.data.backup.GoogleDriveSyncConfig
import com.example.globalminusone.data.backup.GoogleOAuthCallbackEvent
import com.example.globalminusone.data.backup.GoogleOAuthTokenResponse
import com.example.globalminusone.data.backup.NativeBackupPayload
import com.example.globalminusone.data.backup.PageImportMode
import com.example.globalminusone.data.backup.finishGitHubDeviceLoginWithHooks
import com.example.globalminusone.data.backup.mergeSelectedBackupState
import com.example.globalminusone.data.backup.sanitizeForPayload
import com.example.globalminusone.data.policy.ScenarioSystemCondition
import com.example.globalminusone.data.policy.ScenarioTriggerProtection
import com.example.globalminusone.system.InstalledAppInfo
import com.example.globalminusone.ui.shared.ConfirmActionSingleFireGuard
import com.example.globalminusone.ui.shared.GmoConfirmSpec
import com.example.globalminusone.ui.shared.confirmGuardIdentityOf
import com.example.globalminusone.ui.shared.isDialogDismissAllowed
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class Step93c1SettingsAndSyncAuditTest {

    // ---- P0-1: Scenario app catalog deduplication & unique LazyColumn keys ----

    @Test
    fun scenarioAppCatalogDeduplicatesWorkProfileAndBlankEntriesAndBuildsUniqueLazyKeys() {
        val dirtyApps = listOf(
            InstalledAppInfo(packageName = "  ", label = "Ghost", icon = null),
            InstalledAppInfo(packageName = "com.tencent.mm", label = "", icon = null),
            InstalledAppInfo(packageName = "com.tencent.mm", label = "微信", icon = null),
            InstalledAppInfo(packageName = "com.tencent.mm", label = "微信 (工作资料)", icon = null),
            InstalledAppInfo(packageName = "com.eg.android.AlipayGphone", label = "支付宝", icon = null)
        )

        val normalized = normalizeScenarioAppCatalog(dirtyApps)
        assertEquals(2, normalized.size)
        assertEquals(setOf("com.tencent.mm", "com.eg.android.AlipayGphone"), normalized.map { it.packageName }.toSet())
        // Blank first label upgraded to first non-blank label instead of staying raw package name
        assertEquals("微信", normalized.first { it.packageName == "com.tencent.mm" }.label)

        // Even if raw un-deduplicated duplicates reach LazyColumn key builder, keys remain strictly unique
        val rawDuplicates = listOf(
            InstalledAppInfo("com.dup.app", "App Main", null),
            InstalledAppInfo("com.dup.app", "App Work", null),
            InstalledAppInfo("com.dup.app", "App Clone", null)
        )
        val keys = buildScenarioAppLazyKeys(rawDuplicates)
        assertEquals(3, keys.toSet().size)
        assertEquals(listOf("com.dup.app", "com.dup.app#1", "com.dup.app#2"), keys)
    }

    // ---- P0-2: OCR model switch/download/import transaction order & honest status ----

    @Test
    fun ocrModelPackSelectionPersistsBeforeShutdownAndNeverShutsDownOnFailure() {
        val events = mutableListOf<String>()
        val failed = applyOcrModelPackSelection(
            packId = "en_v5",
            persistPack = { id ->
                events += "persist:$id"
                false
            },
            shutdownEngine = { events += "shutdown" }
        )
        assertFalse(failed)
        assertEquals(listOf("persist:en_v5"), events)

        events.clear()
        val succeeded = applyOcrModelPackSelection(
            packId = "ch_v5",
            persistPack = { id ->
                events += "persist:$id"
                true
            },
            shutdownEngine = { events += "shutdown" }
        )
        assertTrue(succeeded)
        assertEquals(listOf("persist:ch_v5", "shutdown"), events)

        val switchFail = resolveOcrPackSwitchOutcome("中文 v5", saved = false, actionVerb = "切换")
        assertFalse(switchFail.succeeded)
        assertTrue(switchFail.message.contains("失败"))

        val downloadFail = resolveOcrPackSwitchOutcome("中文 v5", saved = false, actionVerb = "下载")
        assertFalse(downloadFail.succeeded)
        assertTrue(downloadFail.message.contains("失败"))
        assertFalse(downloadFail.message.contains("已下载并启用"))

        val importFail = resolveOcrPackSwitchOutcome("自定义模型", saved = false, actionVerb = "导入")
        assertFalse(importFail.succeeded)
        assertTrue(importFail.message.contains("失败"))
        assertFalse(importFail.message.contains("已导入并启用"))
    }

    // ---- P0-3: GitHub DeviceFlow & Google Drive OAuth disconnect race + clearTokens check ----

    @Test
    fun githubDeviceLoginDropsStaleTokenWhenUserDisconnectsMidFlight() = runTest {
        val epochBefore = GitHubAuthStore.invalidateAuthEpoch()
        val fetchGate = CompletableDeferred<Result<String>>()
        var saveCalls = 0

        val loginDeferred = async {
            finishGitHubDeviceLoginWithHooks(
                accessToken = "stale_token_value",
                expectedEpoch = epochBefore,
                currentEpoch = { GitHubAuthStore.currentAuthEpoch() },
                isStillCurrent = { true },
                fetchLogin = { fetchGate.await() },
                saveAuth = { _, _, _ ->
                    saveCalls++
                    CloudAuthWriteOutcome.SAVED
                }
            )
        }
        advanceUntilIdle()

        // User clicks Disconnect while fetchAuthenticatedLogin is still in flight
        GitHubAuthStore.invalidateAuthEpoch()
        fetchGate.complete(Result.success("octocat"))

        val msg = loginDeferred.await()
        assertEquals(0, saveCalls)
        assertTrue("Expected cancelled/dropped message, got: $msg", msg.contains("已取消") || msg.contains("未写入"))

        // Even if race happens right after fetchLogin check, atomic STALE_EPOCH from store blocks write
        val epoch2 = GitHubAuthStore.currentAuthEpoch()
        val atomicDropMsg = finishGitHubDeviceLoginWithHooks(
            accessToken = "stale_token_value_2",
            expectedEpoch = epoch2,
            currentEpoch = { epoch2 },
            isStillCurrent = { true },
            fetchLogin = { Result.success("octocat") },
            saveAuth = { _, _, _ -> CloudAuthWriteOutcome.STALE_EPOCH }
        )
        assertTrue(atomicDropMsg.contains("已取消") || atomicDropMsg.contains("未写入"))
    }

    @Test
    fun googleDriveOAuthDropsStaleTokenWhenUserDisconnectsMidFlightAndReportsClearFailure() = runTest {
        GoogleDriveAuthStore.resetPendingSessionForTest()
        val startMs = 20_000L
        val authUrl = GoogleDriveAuthStore.beginAuthorization("cid.apps.googleusercontent.com", startMs).getOrThrow()
        val state = authUrl.substringAfter("state=").substringBefore("&")

        assertTrue(
            GoogleDriveAuthStore.deliverCallbackParameters(
                scheme = GoogleDriveAuthStore.REDIRECT_SCHEME,
                host = GoogleDriveAuthStore.REDIRECT_HOST,
                path = GoogleDriveAuthStore.REDIRECT_PATH,
                code = "auth-code-1",
                state = state,
                error = null,
                errorDescription = null,
                nowMs = startMs + 1_000L
            )
        )
        val callback = GoogleDriveAuthStore.callbackEvent.value as GoogleOAuthCallbackEvent.CodeReceived
        assertEquals(GoogleDriveAuthStore.currentAuthEpoch(), callback.authEpoch)

        val exchangeGate = CompletableDeferred<Result<GoogleOAuthTokenResponse>>()
        var saveCalls = 0
        val exchangeJob = async {
            commitGoogleOAuthTokenExchange(
                event = callback,
                currentEpoch = { GoogleDriveAuthStore.currentAuthEpoch() },
                loadConfig = { GoogleDriveSyncConfig(clientId = "cid.apps.googleusercontent.com") },
                exchangeCode = { _, _ -> exchangeGate.await() },
                saveTokens = { _, _, _, _ ->
                    saveCalls++
                    CloudAuthWriteOutcome.SAVED
                }
            )
        }
        advanceUntilIdle()

        // User clicks Disconnect while token exchange is in flight
        GoogleDriveAuthStore.invalidateAuthEpoch()
        exchangeGate.complete(Result.success(GoogleOAuthTokenResponse("acc-1", 3600L, "ref-1")))

        val (ok, msg) = exchangeJob.await()
        assertFalse(ok)
        assertEquals(0, saveCalls)
        assertTrue("Expected stale drop message, got: $msg", msg.contains("已断开") || msg.contains("未写入"))

        // Verify disconnect outcome surfaces clearTokens == false honestly
        val failedDisconnect = resolveGoogleDriveDisconnectOutcome(cleared = false)
        assertFalse(failedDisconnect.cleared)
        assertTrue(failedDisconnect.message.contains("失败"))

        val okDisconnect = resolveGoogleDriveDisconnectOutcome(cleared = true)
        assertTrue(okDisconnect.cleared)
        assertTrue(okDisconnect.message.contains("已清除"))
    }

    // ---- P0-4: Backup full-replace confirmation state clearing & single-fire ordering ----

    @Test
    fun backupFullReplaceConfirmClearsPendingBeforeConfirmAndFiresOncePerNonce() {
        val selection = BackupImportSelection(
            selectedPageIds = setOf("p1"),
            pageImportMode = PageImportMode.REPLACE_ALL
        )
        var pending: BackupImportSelection? = selection
        val confirmed = mutableListOf<BackupImportSelection>()
        val spec1 = GmoConfirmSpec(
            title = "确认全量替换当前页面与配置？",
            message = "msg",
            confirmLabel = "确认替换导入",
            destructive = true,
            instanceKey = 1L,
            onConfirm = {
                pending = null
                confirmed += selection
            }
        )
        val guard = ConfirmActionSingleFireGuard()
        assertFalse(isDialogDismissAllowed(busy = false, dismissOnClickOutside = !spec1.destructive))

        // WorkspaceConfirmDialog invokes onDismiss before onConfirm; captured selection still fires once cleanly.
        assertTrue(guard.tryFire(busy = false, onDismiss = { pending = null }, onConfirm = spec1.onConfirm))
        assertNull("Pending selection must be cleared on confirm", pending)
        assertEquals(listOf(selection), confirmed)

        // Rapid second tap on the same dialog instance must be ignored completely.
        assertFalse(guard.tryFire(busy = false, onDismiss = { pending = null }, onConfirm = spec1.onConfirm))
        assertEquals(1, confirmed.size)

        // Reopening with incremented fullReplaceConfirmNonce yields a new guard identity.
        val spec2 = spec1.copy(instanceKey = 2L)
        assertNotEquals(confirmGuardIdentityOf(spec1), confirmGuardIdentityOf(spec2))
    }

    // ---- P1-5: Write failure feedback & lexicon deletion transaction consistency ----

    @Test
    fun settingsWriteFailureMessageAndLexiconDeletionPreventDeadLexiconReference() = runTest {
        assertEquals("保存失败：磁盘已满", resolveSettingsWriteFailureMessage("磁盘已满", layoutLocked = true))
        assertTrue(resolveSettingsWriteFailureMessage(null, layoutLocked = true).contains("锁定"))
        assertEquals("自定义错误", resolveSettingsWriteFailureMessage(null, layoutLocked = false, defaultMessage = "自定义错误"))

        // Active lexicon: if clearing config fails, disk files must NOT be deleted (no dead ID!)
        var diskDeleteCalled = false
        val clearFailOutcome = deleteLexiconWithConfigConsistency(
            targetName = "日语词库",
            isCurrentlyActive = true,
            clearActiveConfig = { false },
            restoreActiveConfig = { true },
            deleteFilesOnDisk = {
                diskDeleteCalled = true
                Result.success(Unit)
            }
        )
        assertTrue(clearFailOutcome is LexiconDeleteOutcome.ConfigClearFailed)
        assertFalse("Disk file must not be deleted when config unbind fails", diskDeleteCalled)

        // Active lexicon: if disk delete fails after clearing config, config MUST be rolled back
        var restored = false
        val diskFailOutcome = deleteLexiconWithConfigConsistency(
            targetName = "日语词库",
            isCurrentlyActive = true,
            clearActiveConfig = { true },
            restoreActiveConfig = {
                restored = true
                true
            },
            deleteFilesOnDisk = { Result.failure(IllegalStateException("IO error")) }
        )
        assertTrue(diskFailOutcome is LexiconDeleteOutcome.FileDeleteFailed)
        assertTrue("Active lexicon config binding must be restored on disk delete failure", restored)
    }

    // ---- P1-6: Endpoint atomic secret+config rollback, Bilibili preset protection, deep-link index ----

    @Test
    fun endpointSaveRollsBackAndProtectsBilibiliPresetAndComputesDynamicScrollIndex() = runTest {
        // 1. Secret write fails -> config must NOT be mutated
        var configPersisted = false
        val secretFail = commitEndpointAndSecretTransaction(
            nextSecret = "new-key",
            readPreviousSecret = { "old-key" },
            writeSecret = { false },
            persistConfig = {
                configPersisted = true
                true
            }
        )
        assertTrue(secretFail is EndpointSaveOutcome.SecretWriteFailed)
        assertFalse("Config must remain untouched when secret write fails", configPersisted)

        // 2. Secret write succeeds, config write fails -> secret MUST roll back to previousSecret
        val writtenSecrets = mutableListOf<String>()
        val configFail = commitEndpointAndSecretTransaction(
            nextSecret = "new-key",
            readPreviousSecret = { "old-key" },
            writeSecret = { s ->
                writtenSecrets += s
                true
            },
            persistConfig = { false }
        )
        assertTrue(configFail is EndpointSaveOutcome.ConfigWriteFailed && configFail.secretRolledBack)
        assertEquals(listOf("new-key", "old-key"), writtenSecrets)

        // 3. Untouched secret returns null -> keystore not touched at all
        assertNull(resolveEndpointNextKey(initialKey = "existing", keyEdited = false, apiKey = "existing"))
        assertEquals("edited", resolveEndpointNextKey(initialKey = "existing", keyEdited = true, apiKey = " edited "))

        // 4. Bilibili preset protection against silent overwrite (both existing key and not-yet-loaded key)
        assertEquals(
            EndpointPresetAction.CONFIRM_OVERWRITE_EXISTING_KEY,
            evaluateEndpointPresetAction(
                presetUrl = "https://index-translate.bilibili.com/v1",
                initialKey = "sk-real-secret",
                currentKey = "sk-real-secret",
                keyReady = true
            )
        )
        assertEquals(
            EndpointPresetAction.CONFIRM_OVERWRITE_EXISTING_KEY,
            evaluateEndpointPresetAction(
                presetUrl = "https://index-translate.bilibili.com/v1",
                initialKey = "",
                currentKey = "",
                keyReady = false
            )
        )
        assertEquals(
            EndpointPresetAction.APPLY_WITH_BILIBILI_KEY,
            evaluateEndpointPresetAction(
                presetUrl = "https://index-translate.bilibili.com/v1",
                initialKey = "",
                currentKey = "",
                keyReady = true
            )
        )
        assertEquals(
            EndpointPresetAction.APPLY_URL_MODEL_ONLY,
            evaluateEndpointPresetAction(
                presetUrl = "https://api.deepseek.com/v1",
                initialKey = "sk-real-secret",
                currentKey = "sk-real-secret",
                keyReady = true
            )
        )

        // 5. Dynamic deep-link scroll index tracks expanded preceding groups & conditional items
        assertEquals(1, resolveScreenAssistantScrollIndex("OCR"))
        assertEquals(2, resolveScreenAssistantScrollIndex("TRANSLATE"))
        assertEquals(10, resolveScreenAssistantScrollIndex("TRANSLATE", expandedGroups = setOf("OCR")))
        assertEquals(
            18,
            resolveScreenAssistantScrollIndex(
                group = "ATTACHMENTS",
                expandedGroups = setOf("OCR", "TRANSLATE"),
                showCustomLibre = true,
                showBilibiliInfo = false
            )
        )
        assertEquals(
            27,
            resolveScreenAssistantScrollIndex(
                group = "BREENO",
                expandedGroups = setOf("OCR", "TRANSLATE", "ATTACHMENTS"),
                showCustomLibre = true,
                showBilibiliInfo = true,
                lexiconCount = 5
            )
        )
    }

    // ---- P1-7: Cross-form-factor geometry flag & full import custom card storage exclusion ----

    @Test
    fun backupCrossFormFactorDoesNotForceRawGeometryAndFullImportCanExcludeCustomCardStorage() {
        // Cross-form-factor hides the geometry radio: SMART_ADAPT & CONTENT_ONLY must NOT pass raw applySourceGeometry=true
        assertFalse(
            resolveEffectiveBackupGeometryFlag(
                showCrossFormFactorCard = true,
                crossMode = BackupCrossFormFactorMode.SMART_ADAPT,
                applySourceGeometry = true,
                importThemeAndPanel = true
            )
        )
        assertFalse(
            resolveEffectiveBackupGeometryFlag(
                showCrossFormFactorCard = true,
                crossMode = BackupCrossFormFactorMode.CONTENT_ONLY_KEEP_HOST_LAYOUT,
                applySourceGeometry = true,
                importThemeAndPanel = true
            )
        )
        assertFalse(
            resolveEffectiveBackupGeometryFlag(
                showCrossFormFactorCard = true,
                crossMode = BackupCrossFormFactorMode.EXACT_CLONE,
                applySourceGeometry = true,
                importThemeAndPanel = false
            )
        )
        assertTrue(
            resolveEffectiveBackupGeometryFlag(
                showCrossFormFactorCard = true,
                crossMode = BackupCrossFormFactorMode.EXACT_CLONE,
                applySourceGeometry = false,
                importThemeAndPanel = true
            )
        )
        // Same-form-factor respects explicit applySourceGeometry flag
        assertTrue(
            resolveEffectiveBackupGeometryFlag(
                showCrossFormFactorCard = false,
                crossMode = BackupCrossFormFactorMode.EXACT_CLONE,
                applySourceGeometry = true,
                importThemeAndPanel = true
            )
        )

        // Full import selection with includeCustomCardStorage = false survives payload sanitization
        val payload = NativeBackupPayload(
            state = GlobalMinusOneState(pages = listOf(PageConfig(id = "p1", name = "首页"))),
            exportSummary = BackupSourceSummary(exportMode = BackupExportMode.FULL.name)
        )
        val fullWithoutCardStorage = BackupImportSelection(
            importCustomCards = true,
            includeCustomCardStorage = false,
            selectedPageIds = setOf("p1"),
            pageImportMode = PageImportMode.REPLACE_ALL,
            restoreFullUserData = true
        ).sanitizeForPayload(payload)
        assertTrue(fullWithoutCardStorage.importCustomCards)
        assertFalse(fullWithoutCardStorage.includeCustomCardStorage)
    }

    // ---- P1-8: Sync empty passphrase produces inline validation error ----

    @Test
    fun syncConfigValidationReportsExplicitErrorsForEmptyPassphrase() {
        val gh = validateGitHubConfigInput("my-repo", "snapshots/a.gmo.enc", "")
        assertFalse(gh.canSave)
        assertNotNull(gh.passphraseError)

        val gd = validateGoogleDriveConfigInput("", "built-in-cid", "", requirePassphrase = true)
        assertFalse(gd.canSave)
        assertNotNull(gd.passphraseError)

        val wd = validateWebDavConfigInput("https://dav.example.com/dav", "a/b.gmo.enc", "")
        assertFalse(wd.canSave)
        assertNotNull(wd.passphraseError)
    }

    // ---- P1-9: Scenario unsaved draft, 2-rule collision warning, live profile, OCR task slot ----

    @Test
    fun scenarioDraftDirtyCheckTwoRuleCollisionMessageLiveProfileAndOcrTaskSlotRejection() = runTest {
        val baseDraft = ScenarioRuleDraft(
            selectedApp = InstalledAppInfo("com.a", "应用A", null),
            volume = 50f,
            brightness = 60f,
            systemCondition = ScenarioSystemCondition.ANY
        )
        // Typing a search query alone does not make the draft dirty
        assertFalse(hasScenarioDraftUnsavedChanges(baseDraft, baseDraft.copy(query = "wechat")))
        // Changing volume or protection marks the draft dirty
        assertTrue(hasScenarioDraftUnsavedChanges(baseDraft, baseDraft.copy(volume = 75f)))
        assertTrue(
            hasScenarioDraftUnsavedChanges(
                baseDraft,
                baseDraft.copy(triggerProtection = ScenarioTriggerProtection.SECOND_SLIDE)
            )
        )

        // Editing rule A to collide with existing rule B warns about BOTH rules being merged/removed
        val ruleA = ScenarioModeItem(packageName = "com.a", appLabel = "应用A", systemCondition = ScenarioSystemCondition.ANY)
        val ruleB = ScenarioModeItem(packageName = "com.b", appLabel = "应用B", systemCondition = ScenarioSystemCondition.CHARGING)
        val collisionMsg = buildScenarioCollisionConfirmMessage(
            existing = listOf(ruleA, ruleB),
            replacement = ruleB.copy(volumePercent = 80),
            editingOriginalKey = "com.a" to ScenarioSystemCondition.ANY
        )
        assertNotNull(collisionMsg)
        assertTrue("Must mention original rule A", collisionMsg!!.contains("应用A"))
        assertTrue("Must mention target rule B", collisionMsg.contains("应用B"))
        assertTrue("Must warn about removing original & merging", collisionMsg.contains("移除原规则") && collisionMsg.contains("合并"))

        // Self-edit without colliding another rule returns null
        assertNull(
            buildScenarioCollisionConfirmMessage(
                existing = listOf(ruleA, ruleB),
                replacement = ruleA.copy(volumePercent = 90),
                editingOriginalKey = "com.a" to ScenarioSystemCondition.ANY
            )
        )

        // Live profile lookup returns null when deleted (never falls back to stale object)
        val liveList = listOf(ConfigProfile(id = "default", name = "默认"))
        assertNotNull(resolveLiveSelectedProfile(liveList, "default"))
        assertNull(resolveLiveSelectedProfile(liveList, "deleted-profile-id"))
        assertNull(resolveLiveSelectedProfile(liveList, null))

        // OCR task slot rejects concurrent launch and tracks statusIsError accurately
        val gate = CompletableDeferred<Unit>()
        val slot = OcrTaskSlotCoordinator(this)
        val firstLaunched = slot.launchWithOutcome {
            gate.await()
            true to "保存启用配置失败"
        }
        assertTrue(firstLaunched)
        assertTrue(slot.isBusy)
        val secondLaunched = slot.launchWithOutcome { false to "should not run" }
        assertFalse("Concurrent second OCR task must be rejected", secondLaunched)

        gate.complete(Unit)
        advanceUntilIdle()
        assertFalse(slot.isBusy)
        assertTrue(slot.statusIsError)
        assertEquals("保存启用配置失败", slot.statusText)
    }

    // ---- Step 9.3c-1-fix P1-1: Same-form-factor custom import unchecking theme preserves host geometry ----

    @Test
    fun sameFormFactorBackupUncheckingThemePreservesHostPanelGeometry() {
        val hostTheme = ThemeConfig(
            panelWidthPercent = 72,
            panelHeightPercent = 94,
            panelHorizontalOffsetPercent = 8,
            panelVerticalPositionPercent = 55,
            edgeMarginPercent = 4,
            coverStatusBar = true,
            ignoreLargeScreenWidthCap = false,
            landscapeGeometryOverride = PanelGeometryOverride(50, 88, 6, 48, 3)
        )
        val backupTheme = ThemeConfig(
            panelWidthPercent = 42,
            panelHeightPercent = 76,
            panelHorizontalOffsetPercent = 24,
            panelVerticalPositionPercent = 30,
            edgeMarginPercent = 12,
            coverStatusBar = false,
            ignoreLargeScreenWidthCap = true,
            landscapeGeometryOverride = PanelGeometryOverride(64, 70, 15, 62, 10)
        )
        val host = GlobalMinusOneState(
            themeConfig = hostTheme,
            pages = listOf(PageConfig(id = "host-p1", name = "本机页"))
        )
        val incoming = GlobalMinusOneState(
            themeConfig = backupTheme,
            pages = listOf(PageConfig(id = "in-p1", name = "备份页"))
        )

        // Same-form-factor with default applySourceGeometry=true, custom mode unchecking theme -> MUST NOT overwrite host geometry
        val effectiveFlag = resolveEffectiveBackupGeometryFlag(
            showCrossFormFactorCard = false,
            crossMode = BackupCrossFormFactorMode.EXACT_CLONE,
            applySourceGeometry = true,
            importThemeAndPanel = false
        )
        assertFalse("Unchecking theme on same-form-factor must disable implicit source geometry override", effectiveFlag)

        val merged = mergeSelectedBackupState(
            current = host,
            incoming = incoming,
            selection = BackupImportSelection(
                importThemeAndPanel = false,
                importTriggersAndBall = false,
                selectedPageIds = setOf("in-p1"),
                pageImportMode = PageImportMode.APPEND,
                applySourcePanelGeometry = effectiveFlag,
                restoreFullUserData = false
            )
        )
        assertEquals(hostTheme.panelWidthPercent, merged.themeConfig.panelWidthPercent)
        assertEquals(hostTheme.panelHeightPercent, merged.themeConfig.panelHeightPercent)
        assertEquals(hostTheme.panelHorizontalOffsetPercent, merged.themeConfig.panelHorizontalOffsetPercent)
        assertEquals(hostTheme.panelVerticalPositionPercent, merged.themeConfig.panelVerticalPositionPercent)
        assertEquals(hostTheme.edgeMarginPercent, merged.themeConfig.edgeMarginPercent)
        assertEquals(hostTheme.coverStatusBar, merged.themeConfig.coverStatusBar)
        assertEquals(hostTheme.ignoreLargeScreenWidthCap, merged.themeConfig.ignoreLargeScreenWidthCap)
        assertEquals(hostTheme.landscapeGeometryOverride, merged.themeConfig.landscapeGeometryOverride)

        // Explicit user override via visible compatibility radio still works when opted in
        assertTrue(
            resolveEffectiveBackupGeometryFlag(
                showCrossFormFactorCard = false,
                crossMode = BackupCrossFormFactorMode.EXACT_CLONE,
                applySourceGeometry = true,
                importThemeAndPanel = false,
                allowExplicitGeometryWithoutTheme = true
            )
        )
        assertFalse(
            resolveEffectiveBackupGeometryFlag(
                showCrossFormFactorCard = false,
                crossMode = BackupCrossFormFactorMode.EXACT_CLONE,
                applySourceGeometry = false,
                importThemeAndPanel = false,
                allowExplicitGeometryWithoutTheme = true
            )
        )
    }

    // ---- Step 9.3c-1-fix P1-2: OCR unified busy rejection, cancellation reset, and reload generation gate ----

    @Test
    fun ocrTaskSlotReportsBusyOnUnifiedLaunchesResetsOnCancelAndDropsStaleInventoryReload() = runTest {
        val gate = CompletableDeferred<Unit>()
        val slot = OcrTaskSlotCoordinator(this)

        assertTrue(
            slot.launchOrReportBusy { reportProgress ->
                reportProgress(0.4f, "下载中 40%")
                gate.await()
                "完成"
            }
        )
        runCurrent()
        assertTrue(slot.isBusy)
        assertEquals(0.4f, slot.downloadProgress)
        assertEquals("下载中 40%", slot.progressText)

        // Second launch via launchOrReportBusy must reject and surface explicit busy error
        assertFalse(slot.launchOrReportBusy { "不应执行" })
        assertTrue(slot.statusIsError)
        assertEquals(OcrTaskSlotCoordinator.BUSY_REJECTION_MESSAGE, slot.statusText)

        // Second launch via launchWithOutcomeOrReportBusy must also reject with busy error
        slot.reportStatus("", isError = false)
        assertFalse(slot.launchWithOutcomeOrReportBusy { false to "不应执行" })
        assertTrue(slot.statusIsError)
        assertEquals(OcrTaskSlotCoordinator.BUSY_REJECTION_MESSAGE, slot.statusText)

        // Cancelling active task resets busy, progress, and sets non-error cancelled status
        slot.cancel()
        advanceUntilIdle()
        assertFalse(slot.isBusy)
        assertFalse(slot.statusIsError)
        assertEquals("操作已取消", slot.statusText)
        assertNull(slot.downloadProgress)
        assertEquals("", slot.progressText)

        // Cancelling before coroutine dispatch also cleanly resets busy & status
        val unstartedGate = CompletableDeferred<Unit>()
        assertTrue(slot.launchOrReportBusy { unstartedGate.await(); "不会完成" })
        slot.cancel()
        assertFalse(slot.isBusy)
        assertFalse(slot.statusIsError)
        assertEquals("操作已取消", slot.statusText)

        // Reload generation gate drops stale slow snapshots when a newer reload supersedes them
        val reloadGate = OcrInventoryReloadGate()
        val slowToken = reloadGate.beginReload()
        val fastToken = reloadGate.beginReload()
        assertTrue(reloadGate.shouldApply(fastToken))
        assertFalse("Stale reload snapshot must not overwrite newer inventory", reloadGate.shouldApply(slowToken))
    }

    // ---- Step 9.3c-1-fix P1-3: Config profile form re-entry guard & destructive delete protection ----

    @Test
    fun configProfileFormReentryGuardAndDestructiveDeleteConfirmPreventDoubleFireAndAllowRetry() {
        val formGuard = FormSubmitReentryGuard()
        var submitCount = 0

        // Validation / persistence failure unlocks so the user can retry
        assertFalse(formGuard.runSubmit { submitCount++; false })
        assertFalse(formGuard.isLocked)
        assertEquals(1, submitCount)

        // Exception inside submit unlocks cleanly and rethrows
        var caught = false
        try {
            formGuard.runSubmit { throw IllegalStateException("disk full") }
        } catch (_: IllegalStateException) {
            caught = true
        }
        assertTrue(caught)
        assertFalse(formGuard.isLocked)

        // Successful submit locks out rapid double-taps while the dialog dismisses
        assertTrue(formGuard.runSubmit { submitCount++; true })
        assertTrue(formGuard.isLocked)
        assertFalse("Second tap during dismiss must be blocked", formGuard.runSubmit { submitCount++; true })
        assertEquals(2, submitCount)

        // Destructive delete confirm via WorkspaceConfirmDialog blocks outside tap & prevents duplicate delete call
        var deleteCalls = 0
        var deleteDialogOpen = true
        var lastFeedback: ProfileDeleteFeedback? = null
        val deleteSpec = GmoConfirmSpec(
            title = "删除配置方案？",
            message = "确认永久删除配置方案「极简」吗？删除后无法撤销。",
            confirmLabel = "确认删除",
            destructive = true,
            instanceKey = 1L,
            onConfirm = {
                deleteCalls++
                // Simulates repository returning true on first call and false if called again after removal
                val deleted = deleteCalls == 1
                lastFeedback = resolveProfileDeleteFeedback(deleted, "极简", persistenceError = null)
            }
        )
        assertFalse(isDialogDismissAllowed(busy = false, dismissOnClickOutside = !deleteSpec.destructive))
        val confirmGuard = ConfirmActionSingleFireGuard()
        assertTrue(confirmGuard.tryFire(busy = false, onDismiss = { deleteDialogOpen = false }, onConfirm = deleteSpec.onConfirm))
        assertFalse(confirmGuard.tryFire(busy = false, onDismiss = { deleteDialogOpen = false }, onConfirm = deleteSpec.onConfirm))
        assertFalse(deleteDialogOpen)
        assertEquals(1, deleteCalls)
        assertTrue(requireNotNull(lastFeedback).dismissDetailDialog)
        assertNotEquals(
            confirmGuardIdentityOf(deleteSpec),
            confirmGuardIdentityOf(deleteSpec.copy(instanceKey = 2L))
        )
    }
}
