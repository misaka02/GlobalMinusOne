package com.example.globalminusone.ui.settings

import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.backup.WebDavSyncConfig
import com.example.globalminusone.data.state.RestoreGuardSlice
import com.example.globalminusone.service.capture.ScreenAssistantOverlay
import com.example.globalminusone.testsupport.MemoryPreferences
import com.example.globalminusone.ui.shared.resolveScrollableDialogChromeThresholdDp
import com.example.globalminusone.ui.shared.resolveWorkspaceDialogMaxHeightDp
import com.example.globalminusone.ui.shared.shouldUseScrollableDialogChrome
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsDialogAndFeedbackRegressionTest {

    @Test
    fun workspaceDialogMaxHeightAdaptsToPortraitLandscapeSplitScreenAndInvalidHeights() {
        assertEquals(800f * 0.84f, resolveWorkspaceDialogMaxHeightDp(800f), 0.01f)
        // Landscape phone (360dp height) must stay capped at 84% (302.4dp) rather than inflating to 320dp.
        assertEquals(360f * 0.84f, resolveWorkspaceDialogMaxHeightDp(360f), 0.01f)
        // Short split-screen height must never exceed window height.
        val tinyHeight = resolveWorkspaceDialogMaxHeightDp(150f)
        assertTrue(tinyHeight in 1f..150f)
        // Non-finite or non-positive heights safely fall back.
        assertEquals(640f * 0.84f, resolveWorkspaceDialogMaxHeightDp(0f), 0.01f)
        assertEquals(640f * 0.84f, resolveWorkspaceDialogMaxHeightDp(-40f), 0.01f)
        assertEquals(640f * 0.84f, resolveWorkspaceDialogMaxHeightDp(Float.NaN), 0.01f)

        // Post-insets available height (e.g. landscape/small screen with IME open) caps dialog height
        // inside the remaining viewport instead of letting imePadding collapse inner content.
        assertEquals(420f, resolveWorkspaceDialogMaxHeightDp(screenHeightDp = 800f, availableHeightDp = 420f), 0.01f)
        assertEquals(800f * 0.84f, resolveWorkspaceDialogMaxHeightDp(screenHeightDp = 800f, availableHeightDp = 760f), 0.01f)
        val landscapeImeHeight = resolveWorkspaceDialogMaxHeightDp(screenHeightDp = 360f, availableHeightDp = 140f)
        assertEquals(140f, landscapeImeHeight, 0.01f)
        assertTrue(shouldUseScrollableDialogChrome(landscapeImeHeight))
        assertFalse(shouldUseScrollableDialogChrome(420f))
        assertEquals(360f * 0.84f, resolveWorkspaceDialogMaxHeightDp(screenHeightDp = 360f, availableHeightDp = Float.NaN), 0.01f)
    }

    @Test
    fun scrollableDialogChromeThresholdScalesWithFontScaleAndCoversFalseBoundaries() {
        assertEquals(180f, resolveScrollableDialogChromeThresholdDp(1.0f), 0.01f)
        assertEquals(180f, resolveScrollableDialogChromeThresholdDp(0.85f), 0.01f)
        assertEquals(180f, resolveScrollableDialogChromeThresholdDp(Float.NaN), 0.01f)
        assertEquals(315f, resolveScrollableDialogChromeThresholdDp(2.0f), 0.01f)

        // 1.0x fontScale true and false boundaries
        assertTrue(shouldUseScrollableDialogChrome(dialogHeightDp = 179.9f, fontScale = 1.0f))
        assertFalse(shouldUseScrollableDialogChrome(dialogHeightDp = 180f, fontScale = 1.0f))
        assertFalse(shouldUseScrollableDialogChrome(dialogHeightDp = 240f, fontScale = 1.0f))
        assertFalse(shouldUseScrollableDialogChrome(dialogHeightDp = 672f, fontScale = 1.0f))

        // 2.0x fontScale switches to whole-card scroll on short/landscape viewports while staying false on tall viewports
        assertTrue(shouldUseScrollableDialogChrome(dialogHeightDp = 240f, fontScale = 2.0f))
        assertTrue(shouldUseScrollableDialogChrome(dialogHeightDp = 302.4f, fontScale = 2.0f))
        assertTrue(shouldUseScrollableDialogChrome(dialogHeightDp = 314.9f, fontScale = 2.0f))
        assertFalse(shouldUseScrollableDialogChrome(dialogHeightDp = 315f, fontScale = 2.0f))
        assertFalse(shouldUseScrollableDialogChrome(dialogHeightDp = 672f, fontScale = 2.0f))

        // Font scales above 2.5x clamp to the 2.5x ceiling (382.5dp) without unbounded threshold growth
        assertEquals(382.5f, resolveScrollableDialogChromeThresholdDp(2.5f), 0.01f)
        assertEquals(382.5f, resolveScrollableDialogChromeThresholdDp(3.2f), 0.01f)
        assertTrue(shouldUseScrollableDialogChrome(dialogHeightDp = 382.4f, fontScale = 3.2f))
        assertFalse(shouldUseScrollableDialogChrome(dialogHeightDp = 382.5f, fontScale = 3.2f))

        // Non-positive and non-finite dialog heights always return false
        assertFalse(shouldUseScrollableDialogChrome(dialogHeightDp = 0f, fontScale = 1.0f))
        assertFalse(shouldUseScrollableDialogChrome(dialogHeightDp = -12f, fontScale = 2.0f))
        assertFalse(shouldUseScrollableDialogChrome(dialogHeightDp = Float.NaN, fontScale = 2.0f))
        assertFalse(shouldUseScrollableDialogChrome(dialogHeightDp = Float.POSITIVE_INFINITY, fontScale = 2.0f))
    }

    @Test
    fun cloudSnapshotRestoreActionCatchesIoAndSecurityExceptionsAndPropagatesCancellation() = runBlocking {
        var cleared = 0
        val okMsg = executeCloudSnapshotRestoreAction("GitHub", { cleared++ }) { Unit }
        assertEquals(1, cleared)
        assertTrue(okMsg.contains("GitHub"))

        val ioMsg = executeCloudSnapshotRestoreAction("Google Drive", { cleared++ }) {
            throw IOException("磁盘空间不足")
        }
        assertEquals(1, cleared)
        assertEquals("磁盘空间不足", ioMsg)

        val secMsg = executeCloudSnapshotRestoreAction("GitHub", { cleared++ }) {
            throw SecurityException("")
        }
        assertEquals(1, cleared)
        assertTrue(secMsg.contains("GitHub") && secMsg.contains("失败"))

        var cancelledCaught = false
        try {
            executeCloudSnapshotRestoreAction("GitHub", { cleared++ }) {
                throw CancellationException("user cancelled")
            }
        } catch (_: CancellationException) {
            cancelledCaught = true
        }
        assertTrue("CancellationException must not be swallowed", cancelledCaught)
        assertEquals(1, cleared)
    }

    @Test
    fun cloudBusyGateSerializesExclusiveCallbacksAndDropsOverlappingClicks() = runBlocking {
        val gate = CloudBusyGate()
        val events = mutableListOf<String>()
        var busy = false
        val firstRelease = CompletableDeferred<Unit>()
        val firstEntered = CompletableDeferred<Unit>()
        val exclusiveEntered = CompletableDeferred<Unit>()
        val exclusiveRelease = CompletableDeferred<Unit>()

        val firstStarted = gate.tryLaunch(this, canStart = true, onBusyChanged = { busy = it }) {
            events += "first-start"
            firstEntered.complete(Unit)
            firstRelease.await()
            events += "first-end"
        }
        assertTrue(firstStarted)
        firstEntered.await()
        assertTrue(busy)

        // Interactive click while busy is dropped cleanly without overlapping.
        assertFalse(gate.tryLaunch(this, canStart = true, onBusyChanged = { busy = it }) {
            events += "dropped"
        })

        // Exclusive callback (e.g. Google Drive OAuth callback) waits for in-flight work instead of overlapping.
        val exclusiveJob = launch {
            gate.runExclusive(onBusyChanged = { busy = it }) {
                events += "exclusive-start"
                exclusiveEntered.complete(Unit)
                exclusiveRelease.await()
                events += "exclusive-end"
            }
        }
        yield()
        assertEquals(listOf("first-start"), events)

        firstRelease.complete(Unit)
        exclusiveEntered.await()
        assertTrue(busy)
        assertEquals(listOf("first-start", "first-end", "exclusive-start"), events)

        // While exclusive callback holds the gate, interactive clicks remain blocked.
        assertFalse(gate.tryLaunch(this, canStart = true, onBusyChanged = { busy = it }) {
            events += "dropped-during-exclusive"
        })

        exclusiveRelease.complete(Unit)
        exclusiveJob.join()
        assertFalse(busy)
        assertEquals(listOf("first-start", "first-end", "exclusive-start", "exclusive-end"), events)

        // Even if a launched task throws, busy resets to false and mutex unlocks cleanly.
        var caughtFailure: Throwable? = null
        val failScope = CoroutineScope(
            SupervisorJob() + Dispatchers.Unconfined + CoroutineExceptionHandler { _, err -> caughtFailure = err }
        )
        var afterFailureBusy = false
        val failedLaunch = gate.tryLaunch(failScope, canStart = true, onBusyChanged = { afterFailureBusy = it }) {
            throw IllegalStateException("boom")
        }
        assertTrue(failedLaunch)
        assertTrue(caughtFailure is IllegalStateException)
        assertFalse(afterFailureBusy)
        assertTrue(gate.tryLaunch(this, canStart = true, onBusyChanged = { afterFailureBusy = it }) { Unit })
    }

    @Test
    fun screenAssistantConsentButtonsStackAtLargeFontOrNarrowWidthAndNullInsetsFailSafely() {
        assertFalse(ScreenAssistantOverlay.shouldStackConsentButtonsVertically(fontScale = 1.0f, screenWidthDp = 411f))
        assertFalse(ScreenAssistantOverlay.shouldStackConsentButtonsVertically(fontScale = 1.25f, screenWidthDp = 360f))
        assertTrue(ScreenAssistantOverlay.shouldStackConsentButtonsVertically(fontScale = 1.35f, screenWidthDp = 411f))
        assertTrue(ScreenAssistantOverlay.shouldStackConsentButtonsVertically(fontScale = 2.0f, screenWidthDp = 411f))
        assertTrue(ScreenAssistantOverlay.shouldStackConsentButtonsVertically(fontScale = 1.0f, screenWidthDp = 320f))
        assertFalse(ScreenAssistantOverlay.shouldStackConsentButtonsVertically(fontScale = Float.NaN, screenWidthDp = Float.NaN))
        assertNull(ScreenAssistantOverlay.resolveOverlaySafeInsetsRect(null))
    }

    @Test
    fun mirrorPrefixSaveOutcomeReportsDirectCustomAndFailureFeedback() {
        val cleared = resolveMirrorPrefixSaveOutcome { "" }
        assertTrue(cleared.saved)
        assertTrue(cleared.message.contains("直连"))

        val configured = resolveMirrorPrefixSaveOutcome { "https://mirror.example.com" }
        assertTrue(configured.saved)
        assertTrue(configured.message.contains("https://mirror.example.com"))

        val explicitFailure = resolveMirrorPrefixSaveOutcome {
            throw IllegalArgumentException("仅支持 https:// 开头的镜像前缀")
        }
        assertFalse(explicitFailure.saved)
        assertEquals("仅支持 https:// 开头的镜像前缀", explicitFailure.message)

        val blankFailure = resolveMirrorPrefixSaveOutcome {
            throw IllegalStateException("")
        }
        assertFalse(blankFailure.saved)
        assertEquals("镜像格式无效", blankFailure.message)
    }

    @Test
    fun customCardBusyDismissGuardAndPermissionErrorFormatting() {
        assertFalse(canDismissBusyDialog(busy = true))
        assertTrue(canDismissBusyDialog(busy = false))

        val fallbackMsg = formatCustomCardPermissionError("card.weather")
        assertTrue(fallbackMsg.contains("card.weather"))
        assertTrue(fallbackMsg.contains("失败"))

        val detailedMsg = formatCustomCardPermissionError("card.weather", "磁盘只读")
        assertTrue(detailedMsg.contains("磁盘只读"))
    }

    @Test
    fun profileDeleteFeedbackReflectsActualRepositoryResultAndFailureReason() {
        val repo = MinusOneRepository(MemoryPreferences())
        val activeId = repo.state.value.activeProfileId
        assertFalse("Active profile must not be deletable", repo.deleteConfigProfile(activeId))
        val rejectedFeedback = resolveProfileDeleteFeedback(
            deleted = false,
            profileName = "默认方案",
            persistenceError = null
        )
        assertFalse(rejectedFeedback.dismissDetailDialog)
        assertTrue(rejectedFeedback.message.contains("无法删除"))
        assertTrue(rejectedFeedback.message.contains("默认方案"))

        val diskFailure = resolveProfileDeleteFeedback(
            deleted = false,
            profileName = "工作模式",
            persistenceError = "存储空间不足，写入失败"
        )
        assertFalse(diskFailure.dismissDetailDialog)
        assertEquals("存储空间不足，写入失败", diskFailure.message)

        repo.createConfigProfile(name = "临时方案")
        val created = repo.state.value.profiles.first { it.name == "临时方案" }
        // Newly created profile becomes active and cannot be deleted until switched away.
        assertFalse(repo.deleteConfigProfile(created.id))
        assertTrue(repo.applyConfigProfile(activeId))
        assertTrue(repo.deleteConfigProfile(created.id))
        val successFeedback = resolveProfileDeleteFeedback(
            deleted = true,
            profileName = created.name,
            persistenceError = null
        )
        assertTrue(successFeedback.dismissDetailDialog)
        assertTrue(successFeedback.message.contains("已删除配置方案"))
        assertTrue(successFeedback.message.contains("临时方案"))
    }

    @Test
    fun webDavStatusLineHighlightsMissingSixCharPassphraseAndSyncMetadata() {
        val emptyLine = resolveWebDavStatusLine(WebDavSyncConfig())
        assertTrue(emptyLine.contains("未配置服务器"))
        assertFalse(emptyLine.contains("6 位"))

        val shortPassLine = resolveWebDavStatusLine(
            WebDavSyncConfig(
                serverUrl = "https://dav.example.com/dav",
                encryptionPassphrase = "12345"
            )
        )
        assertTrue(shortPassLine.contains("https://dav.example.com/dav"))
        assertTrue(shortPassLine.contains("待设置至少 6 位加密口令"))

        val readyLine = resolveWebDavStatusLine(
            WebDavSyncConfig(
                serverUrl = "https://dav.example.com/dav",
                encryptionPassphrase = "secret-passphrase",
                lastSyncSummary = "刚刚同步",
                conflictPending = true
            )
        )
        assertFalse(readyLine.contains("待设置至少 6 位加密口令"))
        assertTrue(readyLine.contains("刚刚同步"))
        assertTrue(readyLine.contains("远端冲突待处理"))
    }

    @Test
    fun cloudRestoreBlockedReasonExplainsLockAndEditModeStates() {
        assertNull(resolveCloudRestoreBlockedReason(RestoreGuardSlice(editMode = false, layoutLocked = false)))

        val lockOnly = resolveCloudRestoreBlockedReason(RestoreGuardSlice(editMode = false, layoutLocked = true))
        assertNotNull(lockOnly)
        assertTrue(lockOnly!!.contains("解锁布局"))

        val editOnly = resolveCloudRestoreBlockedReason(RestoreGuardSlice(editMode = true, layoutLocked = false))
        assertNotNull(editOnly)
        assertTrue(editOnly!!.contains("编辑"))

        val both = resolveCloudRestoreBlockedReason(RestoreGuardSlice(editMode = true, layoutLocked = true))
        assertNotNull(both)
        assertTrue(both!!.contains("编辑") && both.contains("解锁布局"))
    }

    @Test
    fun backupRestoreDialogCopyMatchesSettingsOnlySelectedPagesAndFullBackups() {
        val settingsOnlyFull = resolveBackupRestoreDialogCopy(
            isSettingsOnly = true,
            isFullBackup = false,
            fullReplace = true
        )
        assertFalse(settingsOnlyFull.subtitle.contains("一键完整导入"))
        assertFalse(settingsOnlyFull.fullModeChipLabel.contains("一键完整导入"))
        assertFalse(settingsOnlyFull.confirmButtonLabel.contains("一键替换"))
        assertTrue(settingsOnlyFull.confirmButtonLabel.contains("设置"))

        val settingsOnlyCustom = resolveBackupRestoreDialogCopy(
            isSettingsOnly = true,
            isFullBackup = false,
            fullReplace = false
        )
        assertFalse(settingsOnlyCustom.confirmButtonLabel.contains("一键替换"))
        assertTrue(settingsOnlyCustom.confirmButtonLabel.contains("设置"))

        val selectedPagesFull = resolveBackupRestoreDialogCopy(
            isSettingsOnly = false,
            isFullBackup = false,
            fullReplace = true
        )
        assertFalse(selectedPagesFull.confirmButtonLabel.contains("一键替换"))
        assertTrue(selectedPagesFull.subtitle.contains("选页备份"))

        val fullReplaceCopy = resolveBackupRestoreDialogCopy(
            isSettingsOnly = false,
            isFullBackup = true,
            fullReplace = true
        )
        assertEquals("一键完整导入", fullReplaceCopy.fullModeChipLabel)
        assertEquals("一键替换", fullReplaceCopy.confirmButtonLabel)

        val fullCustomCopy = resolveBackupRestoreDialogCopy(
            isSettingsOnly = false,
            isFullBackup = true,
            fullReplace = false
        )
        assertEquals("导入所选项", fullCustomCopy.confirmButtonLabel)
    }
}
