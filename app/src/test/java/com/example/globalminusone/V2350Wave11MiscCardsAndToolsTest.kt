package com.example.globalminusone

import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.FileBrowserBookmark
import com.example.globalminusone.data.PageLayoutType
import com.example.globalminusone.data.TriggerWay
import com.example.globalminusone.service.overlay.isOverlayNotificationAllowed
import com.example.globalminusone.system.file.BrowserEntry
import com.example.globalminusone.system.file.BrowserLocation
import com.example.globalminusone.system.file.DuplicateFileGroup
import com.example.globalminusone.system.file.FileCategory
import com.example.globalminusone.system.file.FileCategoryUsage
import com.example.globalminusone.system.file.FileRenameRemapper
import com.example.globalminusone.system.file.FileScanResult
import com.example.globalminusone.system.file.withRenamed
import com.example.globalminusone.system.media.ActiveMediaTrack
import com.example.globalminusone.system.media.ArtworkEncodeCoordinator
import com.example.globalminusone.system.media.MediaTrackIdentity
import com.example.globalminusone.system.media.applyEncodedArtworkIfMatching
import com.example.globalminusone.ui.panel.cards.buildCardOptionsSheetModel
import com.example.globalminusone.ui.panel.cards.shouldDetachWidgetHostFromPreviousParent
import com.example.globalminusone.ui.panel.cards.shouldReleaseWidgetHostCallbacks
import com.example.globalminusone.ui.panel.editor.ComponentEditDraft
import com.example.globalminusone.ui.panel.file.TransferClipboard
import com.example.globalminusone.ui.panel.file.remainingTransferClipboard
import com.example.globalminusone.ui.settings.MainWorkspaceTab
import com.example.globalminusone.ui.settings.OverviewPermissionStatus
import com.example.globalminusone.ui.settings.SettingsSearchIndex
import com.example.globalminusone.ui.settings.ToolsSegment
import com.example.globalminusone.ui.settings.WorkspaceRouteController
import com.example.globalminusone.ui.settings.resolveGestureScrollIndex
import com.example.globalminusone.ui.settings.resolveWorkspaceDestination
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.Executor

class V2350Wave11MiscCardsAndToolsTest {

    private fun readSource(relativeFromAppRoot: String): String {
        val candidates = listOf(File(relativeFromAppRoot), File("app", relativeFromAppRoot))
        val target = candidates.firstOrNull { it.isFile }
            ?: error("Source file not found from ${File(".").absolutePath}: $relativeFromAppRoot")
        return target.readText()
    }

    @Test
    fun `a106 and a114 horizontal chip rows claim panel scroll gestures`() {
        val qrSrc = readSource("src/main/java/com/example/globalminusone/ui/panel/tools/ClipboardQrCard.kt")
        assertTrue(qrSrc.contains("shouldEnableChildHorizontalScroll"))
        assertTrue(qrSrc.contains("ownPanelScrollGestures(scrollEnabled, axis = PanelGestureAxis.Horizontal)"))

        val timerSrc = readSource("src/main/java/com/example/globalminusone/ui/panel/tools/CountdownTimerCard.kt")
        assertTrue(timerSrc.contains("shouldEnableChildHorizontalScroll"))
        assertTrue(timerSrc.contains("ownPanelScrollGestures(scrollEnabled, axis = PanelGestureAxis.Horizontal)"))

        val gridSrc = readSource("src/main/java/com/example/globalminusone/ui/panel/layout/GridLayoutPage.kt")
        assertTrue(gridSrc.contains("ownPanelScrollGestures(posScrollEnabled, axis = PanelGestureAxis.Horizontal)"))
        assertTrue(gridSrc.contains("ownPanelScrollGestures(spanScrollEnabled, axis = PanelGestureAxis.Horizontal)"))
    }

    @Test
    fun `a113 and r16_04 initialScreen applies once and never resets tab or relaunches import on recreate`() {
        val ctrl = WorkspaceRouteController(resolveWorkspaceDestination("MAIN"), null)
        assertTrue(ctrl.applyInitialScreenIfNeeded("CUSTOM_CARDS_IMPORT", hasNavigationRequest = false))
        assertEquals(MainWorkspaceTab.TOOLS, ctrl.activeTab)
        assertEquals(ToolsSegment.EXTEND, ctrl.toolsSegment)
        assertEquals(1L, ctrl.autoLaunchCustomCardImportToken)

        ctrl.consumeCustomCardImportToken()
        ctrl.activeTab = MainWorkspaceTab.APPEARANCE
        assertFalse(ctrl.applyInitialScreenIfNeeded("CUSTOM_CARDS_IMPORT", hasNavigationRequest = false))
        assertEquals(MainWorkspaceTab.APPEARANCE, ctrl.activeTab)
        assertEquals(0L, ctrl.autoLaunchCustomCardImportToken)

        // When navigationRequest ran first, clearing it must not replay initialScreen.
        val navCtrl = WorkspaceRouteController(resolveWorkspaceDestination("MAIN"), null)
        navCtrl.applyRoute("THEME")
        navCtrl.markInitialScreenConsumed("CONFIG_IMPORT_PAGE")
        assertFalse(navCtrl.applyInitialScreenIfNeeded("CONFIG_IMPORT_PAGE", hasNavigationRequest = false))
        assertEquals(MainWorkspaceTab.APPEARANCE, navCtrl.activeTab)
        assertEquals(0L, navCtrl.autoLaunchImportToken)
    }

    @Test
    fun `a122 folder edit action toggles editing false when finishing folder organization`() {
        val folderEditingSrc = readSource("src/main/java/com/example/globalminusone/ui/panel/container/FolderEditing.kt")
        assertTrue(folderEditingSrc.contains("fun setFolderEditing(folderId: String, editing: Boolean)"))

        val folderCardSrc = readSource("src/main/java/com/example/globalminusone/ui/panel/container/FolderContainerCard.kt")
        assertTrue(folderCardSrc.contains("registerFolderEditSetter(item.id) { editingInside = it }"))

        val nestedSrc = readSource("src/main/java/com/example/globalminusone/ui/panel/container/NestedContainerComponents.kt")
        assertTrue(nestedSrc.contains("val nextEditing = !editing"))
        assertTrue(nestedSrc.contains("folderReturn?.setFolderEditing(container.id, false)"))
        assertTrue(nestedSrc.contains("if (nextEditing) target.id else null"))
    }

    @Test
    fun `a124 brightness missing-permission prompt disables actions in edit mode`() {
        val sliderSrc = readSource("src/main/java/com/example/globalminusone/ui/panel/cards/SystemSliderCards.kt")
        assertTrue(sliderSrc.contains("val actionable = !isEditMode && (!actual.permitted || (actual.automatic && actual.percent != null))"))
        assertTrue(sliderSrc.contains("if (isEditMode) return"))
    }

    @Test
    fun `a126 app drawer and recent apps respect autoCloseOnWidgetClick while keeping usage permission close`() {
        val panelCardsSrc = readSource("src/main/java/com/example/globalminusone/ui/panel/cards/PanelCards.kt")
        assertTrue(panelCardsSrc.contains("autoCloseOnWidgetClick = state.advancedConfig.autoCloseOnWidgetClick"))
        assertTrue(panelCardsSrc.contains("onAppLaunchClose = {"))
        assertTrue(panelCardsSrc.contains("if (autoCloseOnWidgetClick) onRequestClose()"))

        val usageSrc = readSource("src/main/java/com/example/globalminusone/ui/panel/cards/UsageDataComponents.kt")
        assertTrue(usageSrc.contains("UsagePermissionPrompt(isEditMode, onRequestClose = onRequestClose)"))
        assertTrue(usageSrc.contains("AppAndIntentLauncher.launchApp(context, app.packageName); onAppLaunchClose()"))
    }

    @Test
    fun `a127 folder options sheet hides compact bubble action while container box keeps it`() {
        val folder = ComponentItem(id = "f1", type = ComponentType.FOLDER, title = "文件夹")
        val box = ComponentItem(id = "b1", type = ComponentType.CONTAINER_BOX, title = "容器")

        val folderModel = buildCardOptionsSheetModel(
            item = folder,
            pageIndex = 0,
            pageLayoutType = PageLayoutType.GRID,
            inFolderEdit = false,
            layoutLocked = false,
            layoutActions = null,
            canAddChild = true,
            canAddAbove = true,
            onDismiss = {},
            onAddChild = {},
            onAddAbove = {},
            onOpenProperties = {},
            onRequestDestructive = {}
        )
        assertFalse(folderModel.secondaryActions.any { it.label.contains("紧凑") || it.label.contains("平铺") })

        val boxModel = buildCardOptionsSheetModel(
            item = box,
            pageIndex = 0,
            pageLayoutType = PageLayoutType.GRID,
            inFolderEdit = false,
            layoutLocked = false,
            layoutActions = null,
            canAddChild = true,
            canAddAbove = true,
            onDismiss = {},
            onAddChild = {},
            onAddAbove = {},
            onOpenProperties = {},
            onRequestDestructive = {}
        )
        assertTrue(boxModel.secondaryActions.any { it.label == "切换为紧凑气泡" })
    }

    @Test
    fun `a128 icon click behavior search entry describes desktop launcher icon accurately`() {
        val entry = SettingsSearchIndex.entries.first { it.id == "adv_icon_click_behavior" }
        assertTrue(entry.title.contains("桌面图标点击行为"))
        assertFalse(entry.subtitle.contains("打开应用后"))
        assertTrue(SettingsSearchIndex.search("桌面图标").any { it.id == "adv_icon_click_behavior" })
    }

    @Test
    fun `a129 gesture scroll indices account for TriggerEdgeLivePreview slot`() {
        assertEquals(2, resolveGestureScrollIndex("触发", TriggerWay.SLIDE))
        assertEquals(2, resolveGestureScrollIndex("位置", TriggerWay.SECOND_SLIDE))
        assertEquals(3, resolveGestureScrollIndex("区域", TriggerWay.SLIDE))
        assertEquals(4, resolveGestureScrollIndex("反馈与避让", TriggerWay.SLIDE))
        assertEquals(5, resolveGestureScrollIndex("手势条动作", TriggerWay.SLIDE))
        assertEquals(6, resolveGestureScrollIndex("悬浮球", TriggerWay.SLIDE))

        assertEquals(4, resolveGestureScrollIndex("反馈与避让", TriggerWay.SIDE_PULLDOWN))
        assertNull(resolveGestureScrollIndex("手势条动作", TriggerWay.SIDE_PULLDOWN))
        assertEquals(5, resolveGestureScrollIndex("悬浮球", TriggerWay.SIDE_PULLDOWN))

        assertEquals(2, resolveGestureScrollIndex("悬浮球", TriggerWay.NONE))
        assertNull(resolveGestureScrollIndex("触发", TriggerWay.NONE))
        assertNull(resolveGestureScrollIndex("触发", TriggerWay.SUSPENSION_BALL))
    }

    @Test
    fun `r12_04 widget binding verification rejects missing or mismatched providers`() {
        assertTrue(WidgetBindingPolicy.isVerifiedBoundProvider("pkg.a", "pkg.a.Clock", "pkg.a", "pkg.a.Clock"))
        assertTrue(WidgetBindingPolicy.isVerifiedBoundProvider(null, null, "pkg.a", "pkg.a.Clock"))
        assertFalse(WidgetBindingPolicy.isVerifiedBoundProvider("pkg.a", "pkg.a.Clock", null, "pkg.a.Clock"))
        assertFalse(WidgetBindingPolicy.isVerifiedBoundProvider("pkg.a", "pkg.a.Clock", "pkg.a", ""))
        assertFalse(WidgetBindingPolicy.isVerifiedBoundProvider("pkg.a", "pkg.a.Clock", "pkg.b", "pkg.b.Clock"))

        val pickerSrc = readSource("src/main/java/com/example/globalminusone/WidgetPickerActivity.kt")
        assertTrue(pickerSrc.contains("resolveVerifiedBoundProvider"))
    }

    @Test
    fun `r12_05 widget host detach and release ownership respect handoff containers`() {
        val oldContainer = Any()
        val newContainer = Any()

        assertTrue(shouldDetachWidgetHostFromPreviousParent(oldContainer, newContainer))
        assertFalse(shouldDetachWidgetHostFromPreviousParent(oldContainer, oldContainer))
        assertFalse(shouldDetachWidgetHostFromPreviousParent(null, newContainer))

        // Once attached to newContainer, oldContainer's delayed onRelease must NOT clear callbacks.
        assertFalse(shouldReleaseWidgetHostCallbacks(currentParent = newContainer, releasingContainer = oldContainer))
        assertTrue(shouldReleaseWidgetHostCallbacks(currentParent = newContainer, releasingContainer = newContainer))
        assertTrue(shouldReleaseWidgetHostCallbacks(currentParent = null, releasingContainer = oldContainer))

        val widgetCardSrc = readSource("src/main/java/com/example/globalminusone/ui/panel/cards/MediaAndWidgetCards.kt")
        assertTrue(widgetCardSrc.contains("retryToken++"))
        assertTrue(widgetCardSrc.contains("clearHostCallbacks(container)"))
    }

    @Test
    fun `r14_05 single-pane clipboard retains failed or cancelled items and clears only completed`() {
        val e1 = BrowserEntry(BrowserLocation("a.txt", path = "/tmp/a.txt"), "a.txt", false, "text/plain", 1L, 1L)
        val e2 = BrowserEntry(BrowserLocation("b.txt", path = "/tmp/b.txt"), "b.txt", false, "text/plain", 2L, 1L)
        val e3 = BrowserEntry(BrowserLocation("c.txt", path = "/tmp/c.txt"), "c.txt", false, "text/plain", 3L, 1L)
        val clip = TransferClipboard(listOf(e1, e2, e3), BrowserLocation("src", path = "/tmp"), move = true)

        val partial = remainingTransferClipboard(clip, setOf(e1.location.key, e3.location.key))
        assertNotNull(partial)
        assertEquals(listOf(e2.location.key), partial!!.entries.map { it.location.key })
        assertNull(remainingTransferClipboard(clip, setOf(e1.location.key, e2.location.key, e3.location.key)))

        val panelSrc = readSource("src/main/java/com/example/globalminusone/ui/panel/file/FileManagementPanel.kt")
        assertTrue(panelSrc.contains("executePanelClipboardPaste(clip, current, manager)"))
        val workspaceSrc = readSource("src/main/java/com/example/globalminusone/ui/panel/file/FileWorkspace.kt")
        assertTrue(workspaceSrc.contains("onDone(remainingTransferClipboard(clip, completed)"))
    }

    @Test
    fun `r14_06 directory rename remaps descendant bookmarks and analyzer caches without touching siblings`() {
        val oldDir = BrowserEntry(BrowserLocation("Docs", path = "/sdcard/Docs"), "Docs", true, "inode/directory", null, null)
        val newDirLoc = BrowserLocation("Archive", path = "/sdcard/Archive")
        val updatedDir = oldDir.copy(location = newDirLoc, name = "Archive")

        val descendantFile = BrowserEntry(
            BrowserLocation("report.pdf", path = "/sdcard/Docs/sub/report.pdf"),
            "report.pdf", false, "application/pdf", 1024L, 100L,
            parentLocation = BrowserLocation("sub", path = "/sdcard/Docs/sub")
        )
        val siblingFile = BrowserEntry(
            BrowserLocation("other.pdf", path = "/sdcard/Docs2/other.pdf"),
            "other.pdf", false, "application/pdf", 1024L, 100L,
            parentLocation = BrowserLocation("Docs2", path = "/sdcard/Docs2")
        )

        val bookmarks = listOf(
            FileBrowserBookmark("Docs", path = "/sdcard/Docs", directory = true),
            FileBrowserBookmark("Sub", path = "/sdcard/Docs/sub", directory = true),
            FileBrowserBookmark("report.pdf", path = "/sdcard/Docs/sub/report.pdf", directory = false, mimeType = "application/pdf"),
            FileBrowserBookmark("Docs2", path = "/sdcard/Docs2", directory = true),
            FileBrowserBookmark(
                "SafChild",
                rootUri = "content://tree/root",
                documentId = "primary:Docs/sub/note.txt",
                directory = false
            )
        )
        val mappedBookmarks = FileRenameRemapper.remapBookmarksAfterRename(bookmarks, oldDir, newDirLoc)
        assertEquals("/sdcard/Archive", mappedBookmarks[0].path)
        assertEquals("/sdcard/Archive/sub", mappedBookmarks[1].path)
        assertEquals("/sdcard/Archive/sub/report.pdf", mappedBookmarks[2].path)
        assertEquals("/sdcard/Docs2", mappedBookmarks[3].path)
        assertEquals("primary:Docs/sub/note.txt", mappedBookmarks[4].documentId)

        // SAF directory rename updates exact renamed bookmark via provider result but never synthesizes opaque descendant IDs.
        val safOldDir = BrowserEntry(
            BrowserLocation("Docs", rootUri = "content://tree/root", documentId = "primary:Docs"),
            "Docs", true, "inode/directory", null, null
        )
        val safNewDir = BrowserLocation("Archive", rootUri = "content://tree/root", documentId = "primary:Archive")
        val safBookmarks = bookmarks + FileBrowserBookmark(
            "DocsRoot",
            rootUri = "content://tree/root",
            documentId = "primary:Docs",
            directory = true
        )
        val safMapped = FileRenameRemapper.remapBookmarksAfterRename(safBookmarks, safOldDir, safNewDir)
        assertEquals("primary:Docs/sub/note.txt", safMapped[4].documentId)
        assertEquals("primary:Archive", safMapped[5].documentId)
        assertFalse(FileRenameRemapper.canRemapDirectoryCacheInPlace(safOldDir, safNewDir))
        assertTrue(FileRenameRemapper.canRemapDirectoryCacheInPlace(oldDir, newDirLoc))

        val scan = FileScanResult(
            groups = mapOf(FileCategory.DOCUMENT to FileCategoryUsage(2L, 2048L, 0L)),
            directories = 3L,
            completedAt = 1L,
            largeFiles = listOf(descendantFile, siblingFile),
            apkFiles = emptyList(),
            emptyDirectories = listOf(BrowserLocation("empty", path = "/sdcard/Docs/empty")),
            categoryFiles = mapOf(FileCategory.DOCUMENT to listOf(descendantFile, siblingFile))
        )
        val mappedScan = scan.withRenamed(oldDir, updatedDir)
        assertEquals("/sdcard/Archive/sub/report.pdf", mappedScan.largeFiles[0].location.path)
        assertEquals("/sdcard/Archive/sub", mappedScan.largeFiles[0].parentLocation?.path)
        assertEquals("/sdcard/Docs2/other.pdf", mappedScan.largeFiles[1].location.path)
        assertEquals("/sdcard/Archive/empty", mappedScan.emptyDirectories.single().path)

        val dupGroups = listOf(DuplicateFileGroup(1024L, "hash-1", listOf(descendantFile, siblingFile)))
        val mappedDup = dupGroups.withRenamed(oldDir, updatedDir)
        assertTrue(mappedDup.single().entries.any { it.location.path == "/sdcard/Archive/sub/report.pdf" })
        assertTrue(mappedDup.single().entries.any { it.location.path == "/sdcard/Docs2/other.pdf" })
    }

    @Test
    fun `r19_02 component edit draft applies and reverts only touched fields`() {
        val original = ComponentItem(
            id = "note-1",
            type = ComponentType.NOTE_CARD,
            title = "旧标题",
            textContent = "初始正文",
            cornerRadiusDp = 12,
            marginBottomDp = 4,
            containerRowGapDp = -1
        )
        val draft = ComponentEditDraft(original)
        draft.titleText = "新标题"

        val externallyModified = original.copy(
            textContent = "后台新增内容",
            cornerRadiusDp = 24,
            marginBottomDp = 16
        )
        val merged = draft.applyTo(externallyModified)
        assertEquals("新标题", merged.title)
        assertEquals("后台新增内容", merged.textContent)
        assertEquals(24, merged.cornerRadiusDp)
        assertEquals(16, merged.marginBottomDp)
        assertEquals(-1, merged.containerRowGapDp)

        val reverted = draft.revertOn(merged)
        assertEquals("旧标题", reverted.title)
        assertEquals("后台新增内容", reverted.textContent)
        assertEquals(24, reverted.cornerRadiusDp)
        assertEquals(16, reverted.marginBottomDp)
    }

    @Test
    fun `r22_02 overlay notification permission checks api 33 runtime grant and system toggle`() {
        assertTrue(isOverlayNotificationAllowed(sdkInt = 31, postNotificationsGranted = false, notificationsEnabled = true))
        assertFalse(isOverlayNotificationAllowed(sdkInt = 31, postNotificationsGranted = true, notificationsEnabled = false))
        assertFalse(isOverlayNotificationAllowed(sdkInt = 33, postNotificationsGranted = false, notificationsEnabled = true))
        assertFalse(isOverlayNotificationAllowed(sdkInt = 36, postNotificationsGranted = true, notificationsEnabled = false))
        assertTrue(isOverlayNotificationAllowed(sdkInt = 36, postNotificationsGranted = true, notificationsEnabled = true))

        val status = OverviewPermissionStatus(
            canDrawOverlays = true,
            isAccessibilityEnabled = true,
            isAccessibilityEnabledInSettings = true,
            isStorageGranted = true,
            canWriteSettings = true,
            isUsageAccessGranted = true,
            isBatteryOptIgnored = true,
            isNotificationGranted = false
        )
        assertEquals(4, status.optionalReadyCount)

        val permSrc = readSource("src/main/java/com/example/globalminusone/ui/settings/SettingsPermissionsCard.kt")
        assertTrue(permSrc.contains("RequestPermission"))
        assertTrue(permSrc.contains("handleNotificationPermissionClick"))
    }

    @Test
    fun `r8_15 artwork encode binds track identity and rejects stale track swaps`() {
        val bytesA = byteArrayOf(1, 2, 3)
        val bytesB = byteArrayOf(4, 5, 6)
        val trackA = ActiveMediaTrack("Song A", "Artist A", "pkg.a", true, 5_000L, 180_000L, artBytes = null)
        val trackB = ActiveMediaTrack("Song B", "Artist B", "pkg.b", true, 12_000L, 200_000L, artBytes = null)

        // Late artwork for A must NOT land on B.
        val afterSwitch = applyEncodedArtworkIfMatching(
            current = trackB,
            expectedTrack = MediaTrackIdentity("pkg.a", "Song A", "Artist A"),
            isCurrentSeq = true,
            encoded = bytesA
        )
        assertSame(trackB, afterSwitch)

        // Matching current track preserves updated playback position while merging artwork.
        val updatedPosA = trackA.copy(positionMs = 9_500L)
        val mergedA = applyEncodedArtworkIfMatching(
            current = updatedPosA,
            expectedTrack = MediaTrackIdentity("pkg.a", "Song A", "Artist A"),
            isCurrentSeq = true,
            encoded = bytesA
        )
        assertEquals(9_500L, mergedA!!.positionMs)
        assertTrue(bytesA.contentEquals(mergedA.artBytes))

        // Invalidated sequence is rejected even when track metadata matches.
        assertSame(
            updatedPosA,
            applyEncodedArtworkIfMatching(
                current = updatedPosA,
                expectedTrack = MediaTrackIdentity("pkg.a", "Song A", "Artist A"),
                isCurrentSeq = false,
                encoded = bytesB
            )
        )

        // Coordinator delivers encoded payload tied to surviving work.
        val delivered = ArrayList<Pair<String, String>>()
        val queued = ArrayDeque<Runnable>()
        val coord = ArtworkEncodeCoordinator<MediaTrackIdentity>(
            worker = Executor { queued.addLast(it) },
            encode = { id -> id.title.encodeToByteArray() },
            onEncodedWithPayload = { key, _, payload, _ -> delivered += key to payload.title }
        )
        coord.enqueue("k1", MediaTrackIdentity("pkg.a", "Song A", "Artist A"))
        coord.enqueue("k2", MediaTrackIdentity("pkg.b", "Song B", "Artist B"))
        queued.removeFirst().run()
        assertEquals(listOf("k2" to "Song B"), delivered)
    }
}
