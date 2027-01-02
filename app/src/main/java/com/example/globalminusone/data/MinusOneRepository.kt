package com.example.globalminusone.data

import android.content.Context
import android.content.SharedPreferences
import com.example.globalminusone.data.operations.ComponentGridOperations
import com.example.globalminusone.data.operations.ComponentInsertionOperations
import com.example.globalminusone.data.operations.ComponentPlacementOperations
import com.example.globalminusone.data.operations.ComponentRemovalOperations
import com.example.globalminusone.data.operations.ComponentTransferOperations
import com.example.globalminusone.data.operations.ComponentUpdateOperations
import com.example.globalminusone.data.operations.ConfigProfileOperations
import com.example.globalminusone.data.operations.PageOperations
import com.example.globalminusone.data.operations.PickedCardOperations
import com.example.globalminusone.data.operations.RepositoryStateOperations
import com.example.globalminusone.data.operations.SubPanelConfig
import com.example.globalminusone.data.operations.SubPanelLibraryOperations
import com.example.globalminusone.data.operations.SubPanelOperations
import com.example.globalminusone.data.operations.SubPanelTemplate
import com.example.globalminusone.data.operations.UserContentOperations
import com.example.globalminusone.data.operations.componentPath
import com.example.globalminusone.data.operations.findComponent
import com.example.globalminusone.data.operations.transformComponent
import com.example.globalminusone.data.operations.validateComponentTrees
import com.example.globalminusone.data.policy.KeyboardCandidateOrderMode
import com.example.globalminusone.data.policy.KeyboardCardLayout
import com.example.globalminusone.data.policy.MeasuredPanelLayoutMetrics
import com.example.globalminusone.data.policy.PagePresetOption
import com.example.globalminusone.data.policy.applySuspensionBallConfigUpdate
import com.example.globalminusone.data.policy.applyTriggerConfigUpdate
import com.example.globalminusone.data.policy.buildPagePresetConfig
import com.example.globalminusone.data.policy.componentDisplayRows
import com.example.globalminusone.data.policy.containerPopupWidthDp
import com.example.globalminusone.data.policy.fitPageGridColumns
import com.example.globalminusone.data.policy.nextComponentPlacementY
import com.example.globalminusone.data.policy.normalizedPanelGeometry
import com.example.globalminusone.data.policy.prepareFileShortcutCard
import com.example.globalminusone.data.policy.prepareStatisticsCard
import com.example.globalminusone.data.state.LinearReorderOutcome
import com.example.globalminusone.data.state.LinearReorderSession
import com.example.globalminusone.data.state.OverlayRuntimeStateStore
import com.example.globalminusone.data.state.PanelEditSessionContract
import com.example.globalminusone.data.state.PanelEditSessionStore
import com.example.globalminusone.data.storage.AppPrefs
import com.example.globalminusone.data.storage.ConfigurationCodec
import com.example.globalminusone.data.storage.ConfigurationStateValidator
import com.example.globalminusone.data.storage.StatePersistenceCoordinator
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.util.UUID

enum class CompactGridResult { APPLIED, NO_CHANGE, REJECTED }

/**
 * Facade coordinating three cleanly separated state domains:
 * 1. Persisted configuration & atomic transactions ([StatePersistenceCoordinator]);
 * 2. Transient panel editing drafts & reorder sessions ([PanelEditSessionStore]);
 * 3. Runtime overlay telemetry & measured layout metrics ([OverlayRuntimeStateStore]).
 */
class MinusOneRepository internal constructor(prefs: SharedPreferences, stateFile: File? = null) {
    @Volatile private var onStatePersistedHook: (() -> Unit)? = null
    @Volatile private var onPanelEditFinishedHook: (() -> Unit)? = null

    internal val persistence = StatePersistenceCoordinator(
        prefs = prefs,
        stateFile = stateFile,
        onStatePersisted = { onStatePersistedHook?.invoke() }
    )

    val runtimeState: OverlayRuntimeStateStore = OverlayRuntimeStateStore(
        initialWidthPercent = persistence.state.value.themeConfig.panelWidthPercent
    )

    private val editSessionStore: PanelEditSessionStore = PanelEditSessionStore(
        readState = { persistence.state.value },
        withTxLock = { block -> persistence.withTransactionLock(block) },
        withTxLockResult = { block -> persistence.withTransactionLock(block) },
        updateState = { resolveEdit, flushSync, transform ->
            persistence.updateState(resolveEdit, flushSync, editSessionStore, transform)
        },
        needsSyncFlushOnDiscard = { persistence.needsRetry },
        onEditFinished = { onPanelEditFinishedHook?.invoke() }
    )

    val editSession: PanelEditSessionContract get() = editSessionStore

    private constructor(context: Context) : this(
        AppPrefs.open(context, AppPrefs.MAIN_STATE),
        File(context.applicationContext.filesDir, STATE_FILE_NAME)
    ) {
        val appContext = context.applicationContext
        val metrics = appContext.resources.displayMetrics
        val panelPct = state.value.themeConfig.panelWidthPercent.coerceAtLeast(1)
        val initialWidthDp = metrics.widthPixels / metrics.density * panelPct / 100f
        runtimeState.updatePanelLayoutMetrics(initialWidthDp, appContext.resources.configuration.fontScale, panelPct)
        onStatePersistedHook = { onStatePersistedGlobalHook?.invoke(appContext) }
        onPanelEditFinishedHook = { onPanelEditFinishedGlobalHook?.invoke(appContext) }
    }

    // --- Domain 1: Persisted State & Transaction Signals ---

    val state: StateFlow<GlobalMinusOneState> get() = persistence.state
    val persistedDiskRevision: StateFlow<Long> get() = persistence.persistedDiskRevision
    val corruptStateRecoveredNotice: StateFlow<Boolean> get() = persistence.corruptStateRecoveredNotice
    val futureSchemaNoticeVersion: StateFlow<Int?> get() = persistence.futureSchemaNoticeVersion
    val configurationRestoreGeneration: StateFlow<Long> get() = persistence.configurationRestoreGeneration
    val persistenceError: StateFlow<String?> get() = persistence.persistenceError
    internal val lastPersistenceFailure: Throwable? get() = persistence.lastPersistenceFailure
    val isStartupConfigDegraded: Boolean get() = persistence.isStartupConfigDegraded

    fun acknowledgeCorruptStateNotice() = persistence.acknowledgeCorruptStateNotice()
    fun acknowledgeFutureSchemaNotice() = persistence.acknowledgeFutureSchemaNotice()
    fun acknowledgePersistenceError() = persistence.acknowledgePersistenceError()
    fun retainedWidgetIdsForHost(): Set<Int> = persistence.retainedWidgetIdsForHost(editSessionStore)
    fun committedDiskWidgetIds(): Set<Int> = persistence.committedDiskWidgetIds()
    fun currentPersistenceRevision(): Long = persistence.currentPersistenceRevision()
    fun ensureCorruptStateBackup(): CorruptStateBackup? = persistence.ensureCorruptStateBackup()
    fun currentStateSnapshot(): Pair<Long, GlobalMinusOneState> = persistence.currentStateSnapshot()
    fun flushPendingPersistence(): Boolean = persistence.flushPendingPersistence()
    fun flushPendingPersistenceAsync(): Long = persistence.flushPendingPersistenceAsync()

    // --- Image Access Revision Signals (Non-Persisted) ---

    private val _imageAccessGeneration = MutableStateFlow(0L)
    val imageAccessGeneration: StateFlow<Long> = _imageAccessGeneration.asStateFlow()
    private val _imageAccessRevisions = MutableStateFlow<Map<String, Long>>(emptyMap())
    val imageAccessRevisions: StateFlow<Map<String, Long>> = _imageAccessRevisions.asStateFlow()

    fun notifyImageAccessChanged(uri: String? = null) {
        val key = uri?.trim().orEmpty()
        if (key.isNotEmpty()) {
            _imageAccessRevisions.update { revisions ->
                revisions + (key to ((revisions[key] ?: 0L) + 1L))
            }
        }
        _imageAccessGeneration.update { it + 1L }
    }

    // --- Domain 3: Runtime Overlay Telemetry & Layout Metrics (Delegated to runtimeState) ---

    val overlayLayerStatus: StateFlow<OverlayLayerStatus> get() = runtimeState.overlayLayerStatus
    val currentForegroundPackage: StateFlow<String> get() = runtimeState.currentForegroundPackage
    val isOverlayServiceRunning: StateFlow<Boolean> get() = runtimeState.isOverlayServiceRunning
    val isPanelExpanded: StateFlow<Boolean> get() = runtimeState.isPanelExpanded
    val panelCloseGeneration: StateFlow<Long> get() = runtimeState.panelCloseGeneration

    fun setOverlayServiceRunning(running: Boolean) = runtimeState.setOverlayServiceRunning(running)
    fun setPanelExpanded(expanded: Boolean) = runtimeState.setPanelExpanded(expanded)
    fun updateForegroundPackage(packageName: String) = runtimeState.updateForegroundPackage(packageName)
    fun updateOverlayLayerStatus(status: OverlayLayerStatus) = runtimeState.updateOverlayLayerStatus(status)

    fun updatePanelLayoutMetrics(widthDp: Float, fontScale: Float) {
        runtimeState.updatePanelLayoutMetrics(widthDp, fontScale, state.value.themeConfig.panelWidthPercent)
    }

    fun currentMeasuredPanelLayoutMetrics(): MeasuredPanelLayoutMetrics =
        runtimeState.currentMeasuredPanelLayoutMetrics()

    fun estimatedPageGridWidthDp(): Float =
        runtimeState.estimatedPageGridWidthDp(state.value.themeConfig.panelWidthPercent)

    private fun measuredMetrics(): MeasuredPanelLayoutMetrics = runtimeState.currentMeasuredPanelLayoutMetrics()

    private fun nextPlacementY(state: GlobalMinusOneState, page: PageConfig, containerId: String? = null): Int {
        val metrics = measuredMetrics()
        return nextComponentPlacementY(
            page, containerId, state.advancedConfig.gridColumns, metrics.widthDp,
            state.advancedConfig.heightUnitDp, metrics.fontScale
        )
    }

    private fun insertionRows(state: GlobalMinusOneState, item: ComponentItem): Int {
        val metrics = measuredMetrics()
        val sx = metrics.widthDp / state.advancedConfig.gridColumns
        val sy = state.advancedConfig.heightUnitDp.takeIf { it > 0 }?.toFloat() ?: sx
        return componentDisplayRows(
            item, item.w * sx, sy, state.advancedConfig.gridColumns,
            state.advancedConfig.heightUnitDp, metrics.fontScale
        ).coerceAtLeast(1) + 1
    }

    // --- Transaction Helpers ---

    private fun updateState(
        resolvePanelEdit: Boolean = false,
        flushSync: Boolean = false,
        transform: (GlobalMinusOneState) -> GlobalMinusOneState
    ): Boolean = persistence.updateState(resolvePanelEdit, flushSync, editSessionStore, transform)

    private inline fun mutateBool(crossinline transform: (GlobalMinusOneState) -> GlobalMinusOneState?): Boolean {
        var applied = false
        val accepted = updateState { current -> transform(current)?.also { applied = true } ?: current }
        return accepted && applied
    }

    private inline fun <T> mutateWith(crossinline transform: (GlobalMinusOneState) -> Pair<GlobalMinusOneState, T>?): T? {
        var out: T? = null
        val accepted = updateState { current ->
            val res = transform(current) ?: return@updateState current
            out = res.second
            res.first
        }
        return if (accepted) out else null
    }

    internal fun mutateStateBool(transform: (GlobalMinusOneState) -> GlobalMinusOneState?): Boolean =
        mutateBool { transform(it) }

    internal fun <T> mutateStateWith(transform: (GlobalMinusOneState) -> Pair<GlobalMinusOneState, T>?): T? =
        mutateWith { transform(it) }

    // --- Domain 2: Panel Editing Session (Delegated to editSessionStore) ---

    fun setEditMode(enabled: Boolean): Boolean = editSessionStore.setEditMode(enabled)
    fun hasPanelEditChanges(): Boolean = editSessionStore.hasDraftChanges()
    fun finishPanelEdit(save: Boolean): Boolean = editSessionStore.finishEdit(save)
    fun undoPanelEdit(): Boolean = editSessionStore.undoEdit()
    fun redoPanelEdit(): Boolean = editSessionStore.redoEdit()
    fun selectComponent(componentId: String?) = editSessionStore.selectComponent(componentId)

    internal fun beginLinearReorder(pageId: String): LinearReorderSession? =
        editSessionStore.beginLinearReorder(pageId)

    internal fun commitLinearReorderDetailed(session: LinearReorderSession, order: List<String>?): LinearReorderOutcome =
        editSessionStore.commitLinearReorderDetailed(session, order)

    // --- 页面与子面板管理 ---

    fun setCurrentPageIndex(index: Int) {
        updateState { current ->
            val clamped = index.coerceIn(0, (current.pages.size - 1).coerceAtLeast(0))
            current.copy(currentPageIndex = clamped, selectedComponentId = null)
        }
    }

    fun addPage(layoutType: PageLayoutType, name: String = "", subPanelId: String = ""): Int {
        var newIndex = -1
        val accepted = updateState { current ->
            if (current.advancedConfig.layoutLocked) return@updateState current
            if (subPanelId.isNotEmpty() && current.subPanels.none { it.id == subPanelId }) return@updateState current
            val ownedCount = current.pages.count { it.subPanelId == subPanelId }
            val newPage = PageOperations.createPage(layoutType, name, ownedCount + 1, subPanelId) { UUID.randomUUID().toString() }
            val updatedPages = current.pages + newPage
            newIndex = updatedPages.size - 1
            current.copy(pages = updatedPages, currentPageIndex = newIndex, selectedComponentId = null)
        }
        return if (accepted) newIndex else -1
    }

    fun addPagePreset(preset: PagePresetOption, name: String = "", subPanelId: String = ""): Int {
        if (!preset.isPreset) return addPage(preset.layoutType, name, subPanelId = subPanelId)
        var newIndex = -1
        val accepted = updateState { current ->
            if (current.advancedConfig.layoutLocked) return@updateState current
            if (subPanelId.isNotEmpty() && current.subPanels.none { it.id == subPanelId }) return@updateState current
            val cleanName = name.trim()
            val built = buildPagePresetConfig(
                preset = preset,
                customName = cleanName.ifEmpty { "${preset.title} ${current.pages.size + 1}" },
                estimatedGridWidthDp = estimatedPageGridWidthDp()
            ).copy(subPanelId = subPanelId)
            val updatedPages = current.pages + built
            newIndex = updatedPages.size - 1
            current.copy(pages = updatedPages, currentPageIndex = newIndex, selectedComponentId = null)
        }
        return if (accepted) newIndex else -1
    }

    fun deletePage(pageIndex: Int): Boolean = mutateBool { current ->
        if (current.advancedConfig.layoutLocked) return@mutateBool null
        val deletedId = current.pages.getOrNull(pageIndex)?.id ?: return@mutateBool null
        PageOperations.delete(current.pages, current.currentPageIndex, pageIndex)?.let { change ->
            applyDeletedPageReferences(current, deletedId, change.pages, change.activeIndex)
        }
    }

    internal fun deletePageById(pageId: String, expectedSubPanelId: String? = null): Boolean = mutateBool { current ->
        if (current.advancedConfig.layoutLocked || pageId.isBlank()) return@mutateBool null
        val idx = current.pages.indexOfFirst { it.id == pageId }
        if (idx < 0) return@mutateBool null
        if (expectedSubPanelId != null && current.pages[idx].subPanelId != expectedSubPanelId) return@mutateBool null
        PageOperations.delete(current.pages, current.currentPageIndex, idx)?.let { change ->
            applyDeletedPageReferences(current, pageId, change.pages, change.activeIndex)
        }
    }

    private fun applyDeletedPageReferences(
        current: GlobalMinusOneState,
        deletedPageId: String,
        updatedPages: List<PageConfig>,
        activeIndex: Int
    ): GlobalMinusOneState = pruneRemovedPageReferences(
        current = current.copy(
            pages = updatedPages,
            currentPageIndex = activeIndex,
            selectedComponentId = null
        ),
        removedPageIds = setOf(deletedPageId)
    )

    private fun pruneRemovedPageReferences(
        current: GlobalMinusOneState,
        removedPageIds: Set<String>
    ): GlobalMinusOneState {
        if (removedPageIds.isEmpty()) return current
        val cleanedAdv = if (current.advancedConfig.lockedOpenPageId in removedPageIds) {
            current.advancedConfig.copy(lockedOpenPageId = "")
        } else current.advancedConfig
        return current.copy(
            subPanels = pruneRemovedPageIdsFromSubPanels(current.subPanels, removedPageIds),
            triggerSpots = pruneRemovedPageIdsFromTriggerSpots(current.triggerSpots, removedPageIds),
            advancedConfig = cleanedAdv
        )
    }

    private fun pruneRemovedPageIdsFromSubPanels(
        subPanels: List<SubPanelConfig>,
        removedPageIds: Set<String>
    ): List<SubPanelConfig> = subPanels.map { sp ->
        val clearLocked = sp.lockedOpenPageId in removedPageIds
        val clearLast = sp.lastPageId in removedPageIds
        if (!clearLocked && !clearLast) sp
        else sp.copy(
            lockedOpenPageId = if (clearLocked) "" else sp.lockedOpenPageId,
            lastPageId = if (clearLast) "" else sp.lastPageId
        )
    }

    private fun pruneRemovedPageIdsFromTriggerSpots(
        spots: List<com.example.globalminusone.data.policy.TriggerSpotConfig>,
        removedPageIds: Set<String>
    ): List<com.example.globalminusone.data.policy.TriggerSpotConfig> =
        if (spots.none { it.initialPageId in removedPageIds }) spots
        else spots.map { spot -> if (spot.initialPageId in removedPageIds) spot.copy(initialPageId = "") else spot }

    fun swapPageLeft(pageIndex: Int): Boolean = mutateBool { current ->
        if (current.advancedConfig.layoutLocked) null
        else PageOperations.swapLeft(current.pages, pageIndex)?.let { current.copy(pages = it.pages, currentPageIndex = it.activeIndex) }
    }

    fun swapPageRight(pageIndex: Int): Boolean = mutateBool { current ->
        if (current.advancedConfig.layoutLocked) null
        else PageOperations.swapRight(current.pages, pageIndex)?.let { current.copy(pages = it.pages, currentPageIndex = it.activeIndex) }
    }

    fun movePage(fromIndex: Int, toIndex: Int): Boolean = mutateBool { current ->
        if (current.advancedConfig.layoutLocked) null
        else PageOperations.movePage(current.pages, fromIndex, toIndex)
            ?.let { current.copy(pages = it.pages, currentPageIndex = it.activeIndex) }
    }

    fun updatePageConfig(pageIndex: Int, transform: (PageConfig) -> PageConfig): Boolean = mutateBool { current ->
        if (current.advancedConfig.layoutLocked) null
        else PageOperations.update(current.pages, pageIndex, transform)?.let { current.copy(pages = it) }
    }

    fun updatePageGridStyle(
        pageIndex: Int,
        itemSizeDp: Int? = null,
        itemGapDp: Int? = null,
        columnCount: Int? = null,
        iconSizeDp: Int? = null,
        rowGapDp: Int? = null,
        rowCount: Int? = null,
        autoRows: Boolean? = null
    ): Boolean = updatePageConfig(pageIndex) { page ->
        PageOperations.gridStyle(page, itemSizeDp, itemGapDp, columnCount, iconSizeDp, rowGapDp, rowCount, autoRows)
    }

    fun createSubPanel(name: String, inheritGeometry: Boolean = true, defaultLayout: PageLayoutType = PageLayoutType.GRID): SubPanelConfig? =
        mutateWith { SubPanelOperations.create(it, name, inheritGeometry, defaultLayout) { UUID.randomUUID().toString() } }

    fun updateSubPanel(subPanelId: String, transform: (SubPanelConfig) -> SubPanelConfig): Boolean =
        mutateBool { SubPanelOperations.update(it, subPanelId, transform) }

    /** Reverts a sub-panel to [snapshot] while pruning references to any pages deleted in the meantime. */
    internal fun revertSubPanelSnapshot(subPanelId: String, snapshot: SubPanelConfig): Boolean =
        mutateBool { current ->
            val reconciled = reconcileSubPanelPageRefs(snapshot.copy(id = subPanelId), current.pages)
            SubPanelOperations.update(current, subPanelId) { reconciled }
        }

    /**
     * Atomically reverts [SubPanelConfig], all pages owned by [subPanelId] (including rolling back
     * added pages even when the snapshot has 0 pages), and an optional global [ThemeConfig] update
     * while pruning cross-scope dangling references to any removed pages.
     */
    internal fun revertSubPanelWithPagesSnapshot(
        subPanelId: String,
        snapshot: SubPanelConfig,
        ownedPagesSnapshot: List<PageConfig>,
        themeTransform: ((ThemeConfig) -> ThemeConfig)? = null
    ): Boolean = mutateBool { current ->
        if (current.advancedConfig.layoutLocked || current.subPanels.none { it.id == subPanelId }) {
            return@mutateBool null
        }
        val mergedPages = mergeRevertedSubPanelPages(current.pages, subPanelId, ownedPagesSnapshot)
            ?: return@mutateBool null
        val removedPageIds = current.pages.mapTo(HashSet()) { it.id } - mergedPages.mapTo(HashSet()) { it.id }
        val reconciled = reconcileSubPanelPageRefs(snapshot.copy(id = subPanelId), mergedPages)
        val activeId = current.pages.getOrNull(current.currentPageIndex)?.id
        val nextPageIndex = resolveRestoredSubPanelPageIndex(mergedPages, subPanelId, activeId)
        val nextSelectedId = current.selectedComponentId?.takeIf { sel ->
            mergedPages.any { it.components.findComponent(sel) != null }
        }
        val withPages = pruneRemovedPageReferences(
            current = current.copy(
                pages = mergedPages,
                currentPageIndex = nextPageIndex,
                selectedComponentId = nextSelectedId
            ),
            removedPageIds = removedPageIds
        )
        val withSubPanel = SubPanelOperations.update(withPages, subPanelId) { reconciled } ?: return@mutateBool null
        if (themeTransform != null) applyThemeConfigState(withSubPanel, themeTransform) else withSubPanel
    }

    /** Atomically reverts [SubPanelConfig] and an optional global [ThemeConfig] update. */
    internal fun revertSubPanelSnapshotWithTheme(
        subPanelId: String,
        snapshot: SubPanelConfig,
        themeTransform: ((ThemeConfig) -> ThemeConfig)? = null
    ): Boolean = mutateBool { current ->
        val reconciled = reconcileSubPanelPageRefs(snapshot.copy(id = subPanelId), current.pages)
        val withSubPanel = SubPanelOperations.update(current, subPanelId) { reconciled } ?: return@mutateBool null
        if (themeTransform != null) applyThemeConfigState(withSubPanel, themeTransform) else withSubPanel
    }

    private fun mergeRevertedSubPanelPages(
        currentPages: List<PageConfig>,
        subPanelId: String,
        ownedPagesSnapshot: List<PageConfig>
    ): List<PageConfig>? {
        if (ownedPagesSnapshot.any { it.subPanelId != subPanelId || it.id.isBlank() }) {
            return null
        }
        val firstOwnedIdx = currentPages.indexOfFirst { it.subPanelId == subPanelId }
        val otherPages = currentPages.filter { it.subPanelId != subPanelId }
        val insertAt = if (firstOwnedIdx >= 0) {
            currentPages.take(firstOwnedIdx).count { it.subPanelId != subPanelId }
        } else {
            otherPages.size
        }
        val merged = buildList(otherPages.size + ownedPagesSnapshot.size) {
            addAll(otherPages.subList(0, insertAt))
            addAll(ownedPagesSnapshot)
            addAll(otherPages.subList(insertAt, otherPages.size))
        }
        if (merged.isEmpty()) return null
        val uniqueIds = merged.map { it.id }.distinct().size == merged.size
        return merged.takeIf { uniqueIds && runCatching { validateComponentTrees(it) }.isSuccess }
    }

    private fun resolveRestoredSubPanelPageIndex(
        mergedPages: List<PageConfig>,
        subPanelId: String,
        activePageId: String?
    ): Int {
        val byActive = activePageId?.let { id -> mergedPages.indexOfFirst { it.id == id } }?.takeIf { it >= 0 }
        val bySubPanel = mergedPages.indexOfFirst { it.subPanelId == subPanelId }.takeIf { it >= 0 }
        return (byActive ?: bySubPanel ?: 0).coerceIn(0, (mergedPages.size - 1).coerceAtLeast(0))
    }

    fun deleteSubPanel(subPanelId: String): Boolean =
        mutateBool { SubPanelOperations.delete(it, subPanelId) }

    fun saveSubPanelToLibrary(subPanelId: String, templateName: String? = null): SubPanelTemplate? =
        mutateWith {
            SubPanelLibraryOperations.saveSubPanelToLibrary(it, subPanelId, templateName, System.currentTimeMillis()) {
                UUID.randomUUID().toString()
            }
        }

    fun createSubPanelFromLibrary(templateId: String, customName: String? = null): SubPanelConfig? =
        mutateWith { SubPanelLibraryOperations.instantiateFromLibrary(it, templateId, customName) { UUID.randomUUID().toString() } }

    fun renameSubPanelTemplate(templateId: String, newName: String): Boolean =
        mutateBool { SubPanelLibraryOperations.renameTemplate(it, templateId, newName) }

    fun deleteSubPanelTemplate(templateId: String): Boolean =
        mutateBool { SubPanelLibraryOperations.deleteTemplate(it, templateId) }

    fun setPageLayoutType(pageIndex: Int, newType: PageLayoutType) {
        persistence.withTransactionLock {
            val pageId = state.value.pages.getOrNull(pageIndex)?.id ?: return@withTransactionLock
            trySetPageLayoutType(pageId, newType)
        }
    }

    private fun fitPageGridColumnCountAtIndex(pageIndex: Int, columns: Int, availableWidthDp: Float): Boolean {
        if (columns == 0) return updatePageGridStyle(pageIndex, columnCount = 0)
        val fitted = fitPageGridColumns(availableWidthDp, columns)
        return updatePageGridStyle(pageIndex, fitted.itemSizeDp, fitted.itemGapDp, fitted.columnCount, fitted.iconSizeDp)
    }

    private fun setPageLayoutTypeAtIndex(pageIndex: Int, newType: PageLayoutType): Boolean = updateState { current ->
        if (current.advancedConfig.layoutLocked || pageIndex !in current.pages.indices) return@updateState current
        val targetPage = current.pages[pageIndex]
        if (targetPage.layoutType == newType) return@updateState current
        val updatedPages = current.pages.toMutableList()
        updatedPages[pageIndex] = PageOperations.convertLayout(targetPage, newType, current.advancedConfig.gridColumns)
        current.copy(pages = updatedPages)
    }

    // --- 组件管理 ---

    /** Called only by the add picker (and explicit reset), not by loading/import/move. */
    fun prepareNewComponent(pageIndex: Int, item: ComponentItem, containerId: String? = null): ComponentItem {
        if (item.type.category != ComponentCategory.STATISTICS && item.type != ComponentType.FILE_SHORTCUT) return item
        val current = state.value
        val page = current.pages.getOrNull(pageIndex) ?: return item
        val metrics = measuredMetrics()
        val columns = current.advancedConfig.gridColumns
        var width = estimatedPageGridWidthDp()
        if (page.layoutType == PageLayoutType.LINEAR) width = (width - 24f).coerceAtLeast(1f)
        if (containerId != null) {
            val path = page.components.componentPath(containerId) ?: return item
            var siblings = page.components
            for (id in path) {
                val parent = siblings.firstOrNull { it.id == id } ?: return item
                width = if (parent.type == ComponentType.FOLDER) {
                    val preview = if (id == containerId) parent.copy(containerComponents = parent.containerComponents + item) else parent
                    containerPopupWidthDp(preview, metrics.widthDp * 100f /
                        current.themeConfig.panelWidthPercent.coerceAtLeast(1)) - 24f
                } else parent.w.coerceIn(1, columns) * width / columns -
                    parent.marginLeftDp - parent.marginRightDp -
                    parent.paddingLeftDp.coerceAtLeast(8) - parent.paddingRightDp.coerceAtLeast(8)
                width = width.coerceAtLeast(1f)
                siblings = parent.containerComponents
            }
        }
        return if (item.type == ComponentType.FILE_SHORTCUT) {
            prepareFileShortcutCard(item, columns, width, current.advancedConfig.heightUnitDp, metrics.fontScale)
        } else {
            prepareStatisticsCard(
                item, columns, width, current.advancedConfig.heightUnitDp, metrics.fontScale,
                containerId == null && page.layoutType == PageLayoutType.LINEAR
            )
        }
    }

    fun addComponentToPage(pageIndex: Int, item: ComponentItem) {
        updateState { current ->
            if (current.advancedConfig.layoutLocked || pageIndex !in current.pages.indices) return@updateState current
            val targetPage = current.pages[pageIndex]
            val resolvedItem = ComponentPlacementOperations.inPage(targetPage, item, current.advancedConfig.gridColumns) {
                nextPlacementY(current, targetPage)
            }
            val updatedPages = replacePageComponentsValidated(current.pages, pageIndex, targetPage.components + resolvedItem)
                ?: return@updateState current
            current.copy(pages = updatedPages, selectedComponentId = resolvedItem.id)
        }
    }

    fun addComponentToContainer(pageIndex: Int, containerId: String, item: ComponentItem): Boolean = mutateBool { current ->
        if (current.advancedConfig.layoutLocked || pageIndex !in current.pages.indices) return@mutateBool null
        val page = current.pages[pageIndex]
        val container = page.components.findComponent(containerId)?.takeIf { it.type.isContainerType() }
            ?: return@mutateBool null
        val child = ComponentPlacementOperations.inContainer(item, current.advancedConfig.gridColumns) {
            nextPlacementY(current, page, container.id)
        }
        val components = page.components.transformComponent(containerId) { it.copy(containerComponents = it.containerComponents + child) }
        val pages = replacePageComponentsValidated(current.pages, pageIndex, components) ?: return@mutateBool null
        current.copy(pages = pages, selectedComponentId = child.id)
    }

    fun placeMenuComponent(
        pageId: String,
        containerId: String?,
        item: ComponentItem,
        beforeId: String? = null,
        targetGridCell: Pair<Int, Int>? = null
    ): Boolean = mutateBool { current ->
        if (current.advancedConfig.layoutLocked) return@mutateBool null
        val index = current.pages.indexOfFirst { it.id == pageId }
        if (index < 0) return@mutateBool null
        val page = current.pages[index]
        val candidate = ComponentInsertionOperations.placeMenu(
            page = page, containerId = containerId, item = item, beforeId = beforeId,
            columns = current.advancedConfig.gridColumns,
            nextY = { nextPlacementY(current, page, containerId) },
            rows = { placed -> insertionRows(current, placed) },
            targetGridCell = targetGridCell,
            availableWidthDp = estimatedPageGridWidthDp(),
            fontScale = measuredMetrics().fontScale,
            heightUnitDp = current.advancedConfig.heightUnitDp
        ) ?: return@mutateBool null
        val pages = replacePageComponentsValidated(current.pages, index, candidate.components) ?: return@mutateBool null
        current.copy(pages = pages, selectedComponentId = candidate.placedId)
    }

    /** Icon pickers recheck lock and stable page/component identity when returning asynchronously. */
    fun saveComponentIcon(pageId: String, componentId: String, uri: String): Boolean {
        if (!validIconUri(uri)) return false
        val saved = mutateBool { current ->
            if (current.advancedConfig.layoutLocked) return@mutateBool null
            val index = current.pages.indexOfFirst { it.id == pageId }
            if (index < 0 || current.pages[index].components.findComponent(componentId) == null) return@mutateBool null
            val page = current.pages[index]
            val pages = current.pages.toMutableList().apply {
                this[index] = page.copy(components = page.components.transformComponent(componentId) { it.copy(iconUri = uri) })
            }
            current.copy(pages = pages)
        }
        if (saved) notifyImageAccessChanged(uri)
        return saved
    }

    fun updateAppAppearance(packageName: String, displayName: String? = null, iconUri: String? = null): Boolean {
        if (packageName.isBlank() || iconUri != null && iconUri.isNotEmpty() && !validIconUri(iconUri)) return false
        return mutateBool { current ->
            if (current.advancedConfig.layoutLocked) return@mutateBool null
            val old = current.appAppearanceOverrides[packageName] ?: AppAppearanceOverride()
            val edited = old.copy(displayName = displayName?.trim()?.take(100) ?: old.displayName, iconUri = iconUri ?: old.iconUri)
            val values = current.appAppearanceOverrides.toMutableMap()
            if (edited == AppAppearanceOverride()) values.remove(packageName) else values[packageName] = edited
            current.copy(appAppearanceOverrides = values)
        }
    }

    fun saveAppIcon(packageName: String, uri: String): Boolean =
        (validIconUri(uri) && updateAppAppearance(packageName, iconUri = uri)).also { if (it) notifyImageAccessChanged(uri) }

    private fun validIconUri(uri: String): Boolean = runCatching {
        java.net.URI(uri).let { it.scheme == "content" && !it.authority.isNullOrBlank() }
    }.getOrDefault(false)

    /** Atomic move/copy: never falls back to a top-level destination after a container disappears. */
    fun transferComponent(
        sourcePageId: String,
        componentId: String,
        targetPageId: String,
        targetContainerId: String? = null,
        copy: Boolean = false
    ): Boolean = mutateBool { current ->
        if (current.advancedConfig.layoutLocked) return@mutateBool null
        val sourceIndex = current.pages.indexOfFirst { it.id == sourcePageId }
        val targetIndex = current.pages.indexOfFirst { it.id == targetPageId }
        if (sourceIndex < 0 || targetIndex < 0) return@mutateBool null
        val result = ComponentTransferOperations.transfer(
            originalPages = current.pages, sourceIndex = sourceIndex, targetIndex = targetIndex,
            componentId = componentId, targetContainerId = targetContainerId, copy = copy,
            columns = current.advancedConfig.gridColumns,
            nextY = { target, containerId -> nextPlacementY(current, target, containerId) }
        ) ?: return@mutateBool null
        if (runCatching { validateComponentTrees(result.pages) }.isFailure) return@mutateBool null
        current.copy(pages = result.pages, selectedComponentId = result.placedId)
    }

    fun saveFileShortcut(pageId: String, componentId: String?, title: String, uri: String, containerId: String? = null, beforeId: String? = null, targetGridCell: Pair<Int, Int>? = null): Boolean =
        savePickedCard(pageId, componentId, title, uri, ComponentType.FILE_SHORTCUT, containerId, beforeId, targetGridCell = targetGridCell)

    fun saveImageCard(pageId: String, componentId: String?, title: String, uri: String, containerId: String? = null, beforeId: String? = null, targetGridCell: Pair<Int, Int>? = null): Boolean =
        savePickedCard(pageId, componentId, title, uri, ComponentType.SINGLE_IMAGE, containerId, beforeId, targetGridCell = targetGridCell)
            .also { if (it) notifyImageAccessChanged(uri) }

    fun savePhotoCube(pageId: String, componentId: String?, uris: List<String>, containerId: String? = null, beforeId: String? = null, targetGridCell: Pair<Int, Int>? = null): Boolean {
        val images = uris.distinct().take(100)
        if (images.isEmpty() || images.any { !PickedCardOperations.validContentUri(it) }) return false
        return savePickedCard(pageId, componentId, "图片魔方", images.first(), ComponentType.PHOTO_CUBE, containerId, beforeId, images, targetGridCell)
            .also { saved -> if (saved) images.forEach(::notifyImageAccessChanged) }
    }

    /** Recheck the destination when the system picker returns, rather than trusting old indices. */
    private fun savePickedCard(
        pageId: String,
        componentId: String?,
        title: String,
        uri: String,
        type: ComponentType,
        containerId: String?,
        beforeId: String?,
        uris: List<String> = emptyList(),
        targetGridCell: Pair<Int, Int>? = null
    ): Boolean {
        if (!PickedCardOperations.validContentUri(uri)) return false
        return mutateBool { current ->
            if (current.advancedConfig.layoutLocked) return@mutateBool null
            val pageIndex = current.pages.indexOfFirst { it.id == pageId }
            if (pageIndex < 0) return@mutateBool null
            val page = current.pages[pageIndex]
            val target = PickedCardOperations.resolveTarget(page, componentId, containerId, type) ?: return@mutateBool null
            val columns = current.advancedConfig.gridColumns
            val picked = PickedCardOperations.build(
                page = page, target = target, type = type, title = title, uri = uri, uris = uris, columns = columns,
                nextY = { targetContainerId -> nextPlacementY(current, page, targetContainerId) },
                prepareNewFile = { base -> prepareNewComponent(pageIndex, base, containerId) }
            )
            val components = if (target.existing != null) {
                page.components.transformComponent(target.existing.id) { picked }
            } else {
                ComponentInsertionOperations.insert(
                    page, target.container, picked, beforeId, columns, insertionRows(current, picked),
                    targetGridCell, estimatedPageGridWidthDp(), measuredMetrics().fontScale, current.advancedConfig.heightUnitDp
                ) ?: return@mutateBool null
            }
            val pages = replacePageComponentsValidated(current.pages, pageIndex, components) ?: return@mutateBool null
            current.copy(pages = pages, currentPageIndex = pageIndex, selectedComponentId = picked.id)
        }
    }

    private fun acceptLayoutMutation(
        pageId: String,
        componentId: String? = null,
        write: (Int) -> Boolean
    ): LayoutMutationResult = persistence.withTransactionLock {
        val current = state.value
        if (current.advancedConfig.layoutLocked) return@withTransactionLock LayoutMutationResult.TARGET_CHANGED
        val index = current.pages.indexOfFirst { it.id == pageId }
        if (index < 0 || componentId != null && current.pages[index].components.findComponent(componentId) == null) {
            return@withTransactionLock LayoutMutationResult.TARGET_CHANGED
        }
        if (write(index)) LayoutMutationResult.APPLIED else LayoutMutationResult.WRITE_REJECTED
    }

    internal fun tryRemoveComponent(pageId: String, id: String): LayoutMutationResult =
        acceptLayoutMutation(pageId, id) { removeComponent(it, id) }

    internal fun tryResetComponentStyle(pageId: String, id: String): LayoutMutationResult =
        acceptLayoutMutation(pageId, id) { resetComponentStyleAtIndex(it, id) }

    internal fun trySetPageLayoutType(pageId: String, type: PageLayoutType): LayoutMutationResult =
        acceptLayoutMutation(pageId) { setPageLayoutTypeAtIndex(it, type) }

    internal fun tryTogglePageLayoutType(pageId: String): LayoutMutationResult =
        acceptLayoutMutation(pageId) { index ->
            val next = when (state.value.pages[index].layoutType) {
                PageLayoutType.LINEAR -> PageLayoutType.GRID
                PageLayoutType.GRID -> PageLayoutType.FREE
                PageLayoutType.FREE -> PageLayoutType.LINEAR
            }
            setPageLayoutTypeAtIndex(index, next)
        }

    internal fun tryFitPageGridColumnCount(pageId: String, columns: Int, width: Float): LayoutMutationResult =
        acceptLayoutMutation(pageId) { fitPageGridColumnCountAtIndex(it, columns, width) }

    internal fun tryUpdatePageGridStyle(
        pageId: String,
        itemSizeDp: Int? = null,
        itemGapDp: Int? = null,
        columnCount: Int? = null,
        iconSizeDp: Int? = null,
        rowGapDp: Int? = null,
        rowCount: Int? = null,
        autoRows: Boolean? = null
    ): LayoutMutationResult = acceptLayoutMutation(pageId) {
        updatePageGridStyle(it, itemSizeDp, itemGapDp, columnCount, iconSizeDp, rowGapDp, rowCount, autoRows)
    }

    internal fun tryCompactPageGridPlacements(
        pageId: String,
        availableWidthDp: Float = estimatedPageGridWidthDp(),
        fontScale: Float = measuredMetrics().fontScale
    ): LayoutMutationResult = acceptLayoutMutation(pageId) {
        compactPageGridPlacements(it, availableWidthDp, fontScale)
    }

    internal fun tryRemoveDraggedComponent(
        pageId: String,
        componentId: String,
        allowWhenNotEditing: Boolean
    ): DragTrashRemoveResult = persistence.withTransactionLock {
        val current = state.value
        if (current.advancedConfig.layoutLocked) return@withTransactionLock DragTrashRemoveResult.LAYOUT_LOCKED
        if (!current.editMode && !allowWhenNotEditing) return@withTransactionLock DragTrashRemoveResult.NOT_IN_EDIT_MODE
        when (tryRemoveComponent(pageId, componentId)) {
            LayoutMutationResult.APPLIED -> DragTrashRemoveResult.APPLIED
            LayoutMutationResult.TARGET_CHANGED -> DragTrashRemoveResult.TARGET_MISSING
            LayoutMutationResult.WRITE_REJECTED -> DragTrashRemoveResult.WRITE_REJECTED
        }
    }

    internal fun tryUpdateComponent(pageId: String, id: String, transform: (ComponentItem) -> ComponentItem): LayoutMutationResult =
        acceptLayoutMutation(pageId, id) { updateComponent(it, id, transform) }

    fun updateComponent(pageIndex: Int, componentId: String, transform: (ComponentItem) -> ComponentItem): Boolean = mutateBool { current ->
        if (current.advancedConfig.layoutLocked || pageIndex !in current.pages.indices) return@mutateBool null
        val targetPage = current.pages[pageIndex]
        if (targetPage.components.findComponent(componentId) == null) return@mutateBool null
        val updatedComponents = runCatching {
            ComponentUpdateOperations.transform(targetPage.components, componentId, current.advancedConfig.gridColumns, transform)
        }.getOrElse { return@mutateBool null }
        val updatedPages = replacePageComponentsValidated(current.pages, pageIndex, updatedComponents) ?: return@mutateBool null
        current.copy(
            pages = updatedPages,
            selectedComponentId = current.selectedComponentId?.takeIf { id -> updatedPages.any { it.components.findComponent(id) != null } }
        )
    }

    fun removeComponent(pageIndex: Int, componentId: String): Boolean = mutateBool { current ->
        if (current.advancedConfig.layoutLocked || pageIndex !in current.pages.indices) return@mutateBool null
        val targetPage = current.pages[pageIndex]
        if (targetPage.components.findComponent(componentId) == null) return@mutateBool null
        val updatedComponents = ComponentRemovalOperations.remove(
            items = targetPage.components,
            targetId = componentId,
            isGridScope = targetPage.layoutType == PageLayoutType.GRID,
            pageConfig = targetPage,
            gridColumns = current.advancedConfig.gridColumns,
            heightUnitDp = current.advancedConfig.heightUnitDp,
            fontScale = { measuredMetrics().fontScale },
            pageGridWidthDp = estimatedPageGridWidthDp()
        )
        val updatedPages = current.pages.toMutableList()
        updatedPages[pageIndex] = targetPage.copy(components = updatedComponents)
        current.copy(
            pages = updatedPages,
            selectedComponentId = current.selectedComponentId?.takeIf { id -> updatedPages.any { it.components.findComponent(id) != null } }
        )
    }

    fun moveComponentOrderInLinearPage(pageIndex: Int, componentId: String, moveUp: Boolean): Boolean = mutateBool { current ->
        if (current.advancedConfig.layoutLocked || pageIndex !in current.pages.indices) return@mutateBool null
        val targetPage = current.pages[pageIndex]
        if (targetPage.layoutType != PageLayoutType.LINEAR) return@mutateBool null
        val list = targetPage.components.toMutableList()
        val idx = list.indexOfFirst { it.id == componentId }
        val targetIdx = if (moveUp) idx - 1 else idx + 1
        if (idx == -1 || targetIdx !in list.indices) return@mutateBool null
        val temp = list[idx]
        list[idx] = list[targetIdx]
        list[targetIdx] = temp
        val updatedPages = current.pages.toMutableList().apply { this[pageIndex] = targetPage.copy(components = list) }
        current.copy(pages = updatedPages)
    }

    // --- 2D 网格定位与紧缩 ---

    private fun mutateGridPage(
        pageIndex: Int,
        transform: (GlobalMinusOneState, PageConfig) -> PageConfig
    ): Boolean = mutateBool { current ->
        if (current.advancedConfig.layoutLocked || pageIndex !in current.pages.indices) return@mutateBool null
        val page = current.pages[pageIndex]
        if (page.layoutType != PageLayoutType.GRID) return@mutateBool null
        val updatedPage = transform(current, page)
        val updatedPages = current.pages.toMutableList().apply { this[pageIndex] = updatedPage }
        current.copy(pages = updatedPages)
    }

    fun placeComponentInPageGrid(
        pageIndex: Int,
        movedId: String,
        targetCol: Int,
        targetRow: Int,
        availableWidthDp: Float = estimatedPageGridWidthDp(),
        fontScale: Float = measuredMetrics().fontScale
    ): Boolean = mutateGridPage(pageIndex) { current, page ->
        ComponentGridOperations.placeComponentInPageGrid(
            page, movedId, targetCol, targetRow, availableWidthDp, fontScale,
            current.advancedConfig.gridColumns, current.advancedConfig.heightUnitDp
        )
    }

    fun nudgeComponentInPageGrid(
        pageIndex: Int,
        movedId: String,
        deltaCol: Int,
        deltaRow: Int,
        availableWidthDp: Float = estimatedPageGridWidthDp(),
        fontScale: Float = measuredMetrics().fontScale
    ): Boolean = mutateGridPage(pageIndex) { current, page ->
        ComponentGridOperations.nudgeComponentInPageGrid(
            page, movedId, deltaCol, deltaRow, availableWidthDp, fontScale,
            current.advancedConfig.gridColumns, current.advancedConfig.heightUnitDp
        )
    }

    fun compactPageGridPlacements(
        pageIndex: Int,
        availableWidthDp: Float = estimatedPageGridWidthDp(),
        fontScale: Float = measuredMetrics().fontScale
    ): Boolean = mutateGridPage(pageIndex) { current, page ->
        ComponentGridOperations.compactPageGridPlacements(
            page, availableWidthDp, fontScale,
            current.advancedConfig.gridColumns, current.advancedConfig.heightUnitDp
        )
    }

    /**
     * Atomically restores a full [PageConfig] snapshot by page id under transaction lock when layout
     * is unlocked, validating scope ownership, page id uniqueness, and component tree integrity.
     */
    fun restorePageSnapshot(snapshot: PageConfig): Boolean = mutateBool { current ->
        val updatedPages = replaceValidatedPageSnapshot(current, snapshot) ?: return@mutateBool null
        current.copy(
            pages = updatedPages,
            selectedComponentId = current.selectedComponentId?.takeIf { id ->
                updatedPages.any { it.components.findComponent(id) != null }
            }
        )
    }

    /**
     * Atomically restores theme (global or sub-panel) and optional [PageConfig] snapshot in a single
     * transaction so partial writes cannot occur if either half is rejected.
     */
    internal fun restoreThemeAndPageSnapshot(
        subPanelId: String?,
        theme: ThemeConfig?,
        pageSnapshot: PageConfig?
    ): Boolean = mutateBool { current ->
        val withTheme = when {
            theme == null -> current
            subPanelId != null -> applySubPanelThemeUpdate(current, subPanelId) { theme } ?: return@mutateBool null
            else -> applyThemeConfigState(current) { theme }
        }
        if (pageSnapshot == null) {
            withTheme
        } else {
            val updatedPages = replaceValidatedPageSnapshot(withTheme, pageSnapshot) ?: return@mutateBool null
            withTheme.copy(
                pages = updatedPages,
                selectedComponentId = withTheme.selectedComponentId?.takeIf { id ->
                    updatedPages.any { it.components.findComponent(id) != null }
                }
            )
        }
    }

    private fun replaceValidatedPageSnapshot(
        current: GlobalMinusOneState,
        snapshot: PageConfig
    ): List<PageConfig>? {
        if (current.advancedConfig.layoutLocked || snapshot.id.isBlank()) return null
        val idx = current.pages.indexOfFirst { it.id == snapshot.id }
        if (idx < 0 || current.pages[idx].subPanelId != snapshot.subPanelId) return null
        if (snapshot.subPanelId.isNotEmpty() && current.subPanels.none { it.id == snapshot.subPanelId }) return null
        val updatedPages = current.pages.toMutableList().apply { this[idx] = snapshot }
        val uniqueIds = updatedPages.map { it.id }.distinct().size == updatedPages.size
        return updatedPages.takeIf { uniqueIds && runCatching { validateComponentTrees(it) }.isSuccess }
    }

    private fun mutateGridContainer(
        pageIndex: Int,
        containerId: String,
        transform: (GlobalMinusOneState, ComponentItem) -> ComponentItem
    ): Boolean = mutateBool { current ->
        if (current.advancedConfig.layoutLocked || pageIndex !in current.pages.indices) return@mutateBool null
        val targetPage = current.pages[pageIndex]
        val container = targetPage.components.findComponent(containerId) ?: return@mutateBool null
        if (!container.type.isContainerType() || container.containerLayout != ContainerLayoutType.GRID) {
            return@mutateBool null
        }
        val updatedComponents = runCatching {
            ComponentUpdateOperations.transform(targetPage.components, containerId, current.advancedConfig.gridColumns) {
                transform(current, it)
            }
        }.getOrElse { return@mutateBool null }
        val updatedPages = replacePageComponentsValidated(current.pages, pageIndex, updatedComponents) ?: return@mutateBool null
        current.copy(pages = updatedPages)
    }

    fun placeChildInContainerGrid(
        pageIndex: Int,
        containerId: String,
        movedId: String,
        targetCol: Int,
        targetRow: Int,
        widthDp: Float,
        stepYDp: Float,
        iconColumns: Int,
        fontScale: Float = measuredMetrics().fontScale
    ): Boolean = mutateGridContainer(pageIndex, containerId) { current, container ->
        ComponentGridOperations.placeChildInContainerGrid(
            container, movedId, targetCol, targetRow, widthDp, stepYDp, iconColumns, fontScale,
            current.advancedConfig.gridColumns, current.advancedConfig.heightUnitDp
        )
    }

    fun placeActionInContainerGrid(
        pageIndex: Int,
        containerId: String,
        movedId: String,
        targetCol: Int,
        targetRow: Int,
        iconColumns: Int
    ): Boolean = mutateGridContainer(pageIndex, containerId) { _, container ->
        ComponentGridOperations.placeActionInContainerGrid(container, movedId, targetCol, targetRow, iconColumns)
    }

    fun compactContainerGridPlacements(
        pageIndex: Int,
        containerId: String,
        widthDp: Float,
        stepYDp: Float,
        iconColumns: Int,
        fontScale: Float = measuredMetrics().fontScale
    ): Boolean = mutateGridContainer(pageIndex, containerId) { current, container ->
        ComponentGridOperations.compactContainerGridPlacements(
            container, widthDp, stepYDp, iconColumns, fontScale,
            current.advancedConfig.gridColumns, current.advancedConfig.heightUnitDp
        )
    }

    fun tryCompactContainerGridPlacements(
        pageIndex: Int,
        containerId: String,
        widthDp: Float,
        stepYDp: Float,
        iconColumns: Int,
        fontScale: Float = measuredMetrics().fontScale
    ): CompactGridResult = persistence.withTransactionLock {
        val current = state.value
        if (current.advancedConfig.layoutLocked || pageIndex !in current.pages.indices) {
            return@withTransactionLock CompactGridResult.REJECTED
        }
        val container = current.pages[pageIndex].components.findComponent(containerId)
            ?: return@withTransactionLock CompactGridResult.REJECTED
        if (!container.type.isContainerType() || container.containerLayout != ContainerLayoutType.GRID) {
            return@withTransactionLock CompactGridResult.REJECTED
        }
        val compacted = ComponentGridOperations.compactContainerGridPlacements(
            container, widthDp, stepYDp, iconColumns, fontScale,
            current.advancedConfig.gridColumns, current.advancedConfig.heightUnitDp
        )
        if (compacted == container) return@withTransactionLock CompactGridResult.NO_CHANGE
        val applied = mutateGridContainer(pageIndex, containerId) { _, _ -> compacted }
        if (applied) CompactGridResult.APPLIED else CompactGridResult.REJECTED
    }

    private fun resetComponentStyleAtIndex(pageIndex: Int, componentId: String): Boolean =
        updateComponent(pageIndex, componentId) { comp ->
            comp.copy(
                bgColorHex = null, bgAlphaPercent = -1, textColorHex = null, textAlphaPercent = -1,
                cornerRadiusDp = -1, rotationDeg = 0,
                paddingTopDp = 6, paddingBottomDp = 6, paddingLeftDp = 8, paddingRightDp = 8,
                marginTopDp = 2, marginBottomDp = 2, marginLeftDp = 2, marginRightDp = 2
            )
        }

    fun tryUpdateContainerAction(
        pageIndex: Int,
        containerId: String,
        actionId: String,
        transform: (QuickActionItem) -> QuickActionItem
    ): Boolean = persistence.withTransactionLock {
        val current = state.value
        val target = current.pages.getOrNull(pageIndex)?.components?.findComponent(containerId) ?: return@withTransactionLock false
        if (current.advancedConfig.layoutLocked || !target.type.isContainerType() || target.containerActions.none { it.id == actionId }) {
            return@withTransactionLock false
        }
        updateComponent(pageIndex, containerId) { container ->
            container.copy(containerActions = container.containerActions.map {
                if (it.id == actionId) transform(it).copy(id = it.id) else it
            })
        }
    }

    fun removeActionFromContainer(pageIndex: Int, containerId: String, actionId: String) {
        tryRemoveActionFromContainer(pageIndex, containerId, actionId)
    }

    fun tryRemoveActionFromContainer(pageIndex: Int, containerId: String, actionId: String): Boolean = persistence.withTransactionLock {
        val current = state.value
        val target = current.pages.getOrNull(pageIndex)?.components?.findComponent(containerId) ?: return@withTransactionLock false
        if (current.advancedConfig.layoutLocked || !target.type.isContainerType() || target.containerActions.none { it.id == actionId }) {
            return@withTransactionLock false
        }
        updateComponent(pageIndex, containerId) { comp ->
            if (!comp.type.isContainerType()) comp else comp.copy(containerActions = comp.containerActions.filterNot { it.id == actionId })
        }
    }

    fun clearContainerActions(pageIndex: Int, containerId: String) {
        tryClearContainerActions(pageIndex, containerId)
    }

    /** Clears only legacy [ComponentItem.containerActions], leaving [ComponentItem.containerComponents] intact. */
    fun tryClearContainerActions(pageIndex: Int, containerId: String): Boolean = persistence.withTransactionLock {
        val current = state.value
        val target = current.pages.getOrNull(pageIndex)?.components?.findComponent(containerId) ?: return@withTransactionLock false
        if (current.advancedConfig.layoutLocked || !target.type.isContainerType()) return@withTransactionLock false
        updateComponent(pageIndex, containerId) { comp ->
            if (!comp.type.isContainerType()) comp else comp.copy(containerActions = emptyList())
        }
    }

    /** Clears both child cards and legacy quick actions inside a container (used by "清空子项"). */
    fun tryClearContainerChildren(pageIndex: Int, containerId: String): Boolean = persistence.withTransactionLock {
        val current = state.value
        val target = current.pages.getOrNull(pageIndex)?.components?.findComponent(containerId) ?: return@withTransactionLock false
        if (current.advancedConfig.layoutLocked || !target.type.isContainerType()) return@withTransactionLock false
        updateComponent(pageIndex, containerId) { comp ->
            if (!comp.type.isContainerType()) comp else comp.copy(containerActions = emptyList(), containerComponents = emptyList())
        }
    }

    // --- 触发设置、悬浮球、主题与高级设置 ---

    fun updateTriggerConfig(transform: (TriggerConfig) -> TriggerConfig): Boolean =
        updateState { applyTriggerConfigUpdate(it, transform) }

    fun updateSuspensionBallConfig(transform: (SuspensionBallConfig) -> SuspensionBallConfig): Boolean =
        updateState { applySuspensionBallConfigUpdate(it, transform) }

    private fun applyThemeConfigState(
        current: GlobalMinusOneState,
        transform: (ThemeConfig) -> ThemeConfig
    ): GlobalMinusOneState {
        val theme = transform(current.themeConfig).normalizedPanelGeometry()
        return current.copy(
            themeConfig = theme,
            appearanceConfig = current.appearanceConfig.copy(
                panelWidthFraction = theme.panelWidthPercent / 100f,
                cardCornerRadiusDp = theme.cardCornerRadiusDp,
                cardSpacingDp = theme.cardSpacingDp,
                backgroundBlurRadius = theme.backgroundBlurRadius
            )
        )
    }

    fun updateThemeConfig(transform: (ThemeConfig) -> ThemeConfig): Boolean =
        updateState { current -> applyThemeConfigState(current, transform) }

    fun applyLightDarkPreset(
        darkMode: Boolean,
        cardAlpha: Int = if (darkMode) 88 else 95,
        panelAlpha: Int = 0
    ): Boolean =
        updateThemeConfig { current -> RepositoryStateOperations.lightDarkPresetTheme(current, darkMode, cardAlpha, panelAlpha) }

    /** Layout locking is changed only through setLayoutLocked, independently of other preferences. */
    fun updateAdvancedConfig(transform: (AdvancedConfig) -> AdvancedConfig): Boolean = updateState { current ->
        val updated = transform(current.advancedConfig)
        val normalizedBlacklist = updated.blacklistPackages.asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toSet()
        val mirroredBlacklist = normalizedBlacklist.sorted()
        val nextAdvanced = updated.copy(
            layoutLocked = current.advancedConfig.layoutLocked,
            gridColumns = if (current.advancedConfig.layoutLocked) current.advancedConfig.gridColumns else updated.gridColumns.coerceIn(8, 64),
            blacklistPackages = normalizedBlacklist
        )
        val nextTrigger = if (current.triggerConfig.blacklistPackages == mirroredBlacklist) {
            current.triggerConfig
        } else {
            current.triggerConfig.copy(blacklistPackages = mirroredBlacklist)
        }
        current.copy(advancedConfig = nextAdvanced, triggerConfig = nextTrigger)
    }

    fun setLayoutLocked(locked: Boolean): Boolean = persistence.withTransactionLock {
        if (locked && !prepareEditExitForLockLocked()) return@withTransactionLock false
        updateState { current ->
            current.copy(
                advancedConfig = current.advancedConfig.copy(layoutLocked = locked),
                editMode = !locked && current.editMode,
                selectedComponentId = current.selectedComponentId.takeUnless { locked }
            )
        }
    }

    private fun prepareEditExitForLockLocked(): Boolean {
        if (!state.value.editMode) return true
        return !hasPanelEditChanges() && finishPanelEdit(save = true)
    }

    fun updateComponentText(pageIndex: Int, componentId: String, text: String): Boolean = mutateBool { current ->
        if (pageIndex !in current.pages.indices) return@mutateBool null
        val targetPage = current.pages[pageIndex]
        if (targetPage.components.findComponent(componentId) == null) return@mutateBool null
        val pages = current.pages.toMutableList()
        pages[pageIndex] = targetPage.copy(
            components = targetPage.components.transformComponent(componentId) { it.copy(textContent = text) }
        )
        current.copy(pages = pages)
    }

    fun bindNoteCardMarkdownFile(pageId: String, componentId: String, fileTitle: String, uriString: String): Boolean = mutateBool { cur ->
        if (cur.advancedConfig.layoutLocked) return@mutateBool null
        val idx = cur.pages.indexOfFirst { it.id == pageId }.takeIf { it >= 0 } ?: return@mutateBool null
        var matched = false
        val upd = cur.pages[idx].components.transformComponent(componentId) {
            val keepUri = it.intentUri.takeUnless { u -> u.trim().startsWith("content://", ignoreCase = true) }.orEmpty()
            matched = true
            it.copy(markdownUri = uriString, intentUri = keepUri, subtitle = fileTitle)
        }
        if (!matched) null else cur.copy(pages = cur.pages.toMutableList().apply { this[idx] = this[idx].copy(components = upd) })
    }

    fun updateKeyboardLauncherLayout(componentId: String, layout: KeyboardCardLayout): Boolean =
        updateState { current -> RepositoryStateOperations.updateKeyboardLauncherLayoutState(current, componentId, layout) ?: current }

    fun updateKeyboardLauncherOrderMode(componentId: String, mode: KeyboardCandidateOrderMode): Boolean =
        updateState { current -> RepositoryStateOperations.updateKeyboardLauncherOrderModeState(current, componentId, mode) ?: current }

    fun updateFileBrowserConfig(transform: (FileBrowserConfig) -> FileBrowserConfig): Boolean =
        updateState { it.copy(fileBrowserConfig = transform(it.fileBrowserConfig)) }

    fun updateAppearanceConfig(transform: (AppearanceConfig) -> AppearanceConfig): Boolean = updateState { current ->
        val updated = transform(current.appearanceConfig)
        val rawFraction = updated.panelWidthFraction
        val widthPercent = if (rawFraction.isFinite()) {
            kotlin.math.round(rawFraction.toDouble() * 100.0).toInt()
        } else {
            current.themeConfig.panelWidthPercent
        }
        val theme = current.themeConfig.copy(
            panelWidthPercent = widthPercent,
            cardCornerRadiusDp = updated.cardCornerRadiusDp,
            cardSpacingDp = updated.cardSpacingDp,
            backgroundBlurRadius = updated.backgroundBlurRadius
        ).normalizedPanelGeometry()
        current.copy(
            appearanceConfig = updated.copy(panelWidthFraction = theme.panelWidthPercent / 100f),
            themeConfig = theme
        )
    }

    fun tempDisableTrigger(durationMs: Long = 60_000L): Boolean =
        updateTriggerConfig { it.copy(tempDisabledUntilMs = System.currentTimeMillis() + durationMs) }

    fun resumeTriggerNow(): Boolean =
        updateTriggerConfig { it.copy(tempDisabledUntilMs = 0L) }

    // --- 多配置方案、导入与备份恢复 ---

    fun createConfigProfile(name: String, author: String = "默认", description: String = ""): ConfigProfile =
        persistence.withTransactionLock {
            check(!state.value.editMode) { "请先保存或取消当前编辑，再创建方案" }
            val cleanName = name.trim()
            ConfigProfileOperations.validateProfileName(cleanName, state.value.profiles)?.let { errorMsg ->
                throw IllegalArgumentException(errorMsg)
            }
            try {
                val profile = ConfigProfileOperations.createSnapshot(
                    state.value, UUID.randomUUID().toString(), cleanName, author, description, System.currentTimeMillis()
                )
                val accepted = updateState { current -> ConfigProfileOperations.add(current, profile) }
                if (!accepted) throw IllegalStateException("配置方案未创建，请重试", lastPersistenceFailure)
                profile
            } catch (failure: Exception) {
                persistence.recordExternalFailure(failure)
                throw failure
            }
        }

    fun renameConfigProfile(profileId: String, newName: String): Boolean = mutateBool { current ->
        val renamed = ConfigProfileOperations.rename(
            current.profiles,
            profileId,
            newName,
            System.currentTimeMillis()
        ) ?: return@mutateBool null
        current.copy(profiles = renamed)
    }

    fun applyConfigProfile(profileId: String): Boolean {
        val snapshotState = state.value
        if (snapshotState.advancedConfig.layoutLocked || snapshotState.editMode) return false
        val profile = snapshotState.profiles.find { it.id == profileId } ?: return false
        return try {
            val parsed = ConfigProfileOperations.decodeSnapshot(profile)
            mutateBool { current ->
                if (current.advancedConfig.layoutLocked || current.editMode) null
                else ConfigProfileOperations.apply(current, profileId, parsed)
            }
        } catch (_: Exception) {
            false
        }
    }

    fun deleteConfigProfile(profileId: String): Boolean = mutateBool { current ->
        if (current.activeProfileId == profileId) null
        else current.copy(profiles = ConfigProfileOperations.delete(current.profiles, profileId))
    }

    fun exportConfigCode(): String = ConfigurationCodec.encode(state.value, pretty = true)

    fun exportConfigProfileCode(profileId: String): String? {
        val profile = state.value.profiles.find { it.id == profileId } ?: return null
        if (profile.stateJson.isBlank()) return exportConfigCode()
        return runCatching { ConfigProfileOperations.exportSnapshot(profile) }.getOrNull()
    }

    /** Imports append only; picker targets are stable IDs and never fall back to another parent. */
    fun appendImportedPages(pages: List<PageConfig>): Boolean = persistence.withTransactionLock {
        val current = state.value
        if (pages.isEmpty() || current.advancedConfig.layoutLocked || current.editMode) return@withTransactionLock false
        val validSubIds = current.subPanels.mapTo(HashSet()) { it.id }
        if (pages.any { it.subPanelId.isNotEmpty() && it.subPanelId !in validSubIds }) return@withTransactionLock false
        val combined = current.pages + pages
        if (combined.map { it.id }.any { it.isBlank() } || combined.map { it.id }.distinct().size != combined.size) {
            return@withTransactionLock false
        }
        if (runCatching { validateComponentTrees(combined) }.isFailure) return@withTransactionLock false
        persistence.commitImportedState(current.copy(pages = combined), editSessionStore)
    }

    fun appendImportedFolder(folder: ComponentItem, targetPageId: String, targetContainerId: String? = null): Boolean =
        persistence.withTransactionLock {
            val current = state.value
            val updated = RepositoryStateOperations.appendImportedFolderState(
                current, folder, targetPageId, targetContainerId
            ) { page, cid -> nextPlacementY(current, page, cid) } ?: return@withTransactionLock false
            persistence.commitImportedState(updated, editSessionStore)
        }

    fun appendImportedContainers(
        containers: List<ComponentItem>,
        targetPageId: String,
        targetContainerId: String? = null
    ): Boolean = persistence.withTransactionLock {
        val current = state.value
        val updated = RepositoryStateOperations.appendImportedContainersState(
            current, containers, targetPageId, targetContainerId
        ) { page, cid -> nextPlacementY(current, page, cid) } ?: return@withTransactionLock false
        persistence.commitImportedState(updated, editSessionStore)
    }

    fun checkCanRestoreNativeBackup() = persistence.checkCanRestoreNativeBackup()

    /** Called on IO. Keep state publication after all disk writes; a failed commit is never success. */
    fun restoreNativeBackup(
        stateJson: String,
        commitCompanion: () -> Unit,
        rollbackCompanion: () -> Unit,
        expectedStateRevision: Long? = null
    ) = persistence.restoreNativeBackup(
        stateJson = stateJson,
        commitCompanion = commitCompanion,
        rollbackCompanion = rollbackCompanion,
        expectedStateRevision = expectedStateRevision,
        editSession = editSessionStore
    )

    /** Import UI calls on IO; success acknowledges disk persistence instead of apply(). */
    fun importConfigCodeResult(code: String): Result<Unit> = persistence.withTransactionLock {
        runCatching {
            checkCanRestoreNativeBackup()
            val parsed = ConfigurationCodec.decodeValidatedState(code.trim())
            ConfigurationStateValidator.validateFullState(parsed)
            check(persistence.commitImportedState(parsed, editSessionStore)) { "配置写入失败，原配置已保留" }
        }
    }

    // --- AppWidget、待办、便签与剪贴板 ---

    fun addBoundWidget(
        widgetInfo: BoundWidgetInfo,
        pageId: String? = null,
        containerId: String? = null,
        beforeId: String? = null,
        targetGridCell: Pair<Int, Int>? = null
    ): Boolean = mutateBool { current ->
        RepositoryStateOperations.addBoundWidgetState(
            current, widgetInfo, pageId, containerId, beforeId,
            { page, cid -> nextPlacementY(current, page, cid) },
            { widget -> insertionRows(current, widget) },
            targetGridCell, estimatedPageGridWidthDp(), measuredMetrics().fontScale
        )
    }

    fun addTodo(content: String): Boolean {
        val trimmed = content.trim()
        if (trimmed.isEmpty()) return false
        val item = TodoItem(id = UUID.randomUUID().toString(), content = trimmed, done = false)
        return updateState { cur -> cur.copy(todos = UserContentOperations.addTodo(cur.todos, item)) }
    }

    fun toggleTodo(id: String): Boolean = mutateBool { current ->
        if (current.todos.none { it.id == id }) null
        else current.copy(todos = UserContentOperations.toggleTodo(current.todos, id))
    }

    fun deleteTodo(id: String): Boolean = mutateBool { current ->
        if (current.todos.none { it.id == id }) null
        else current.copy(todos = UserContentOperations.deleteTodo(current.todos, id))
    }
    fun updateNoteText(text: String): Boolean = updateState { it.copy(noteText = text) }
    fun appendNoteText(text: String): Boolean =
        updateState { it.copy(noteText = if (it.noteText.isBlank()) text else "${it.noteText}\n$text") }

    fun recordClipboardText(text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        updateState { current ->
            current.copy(clipboardHistory = UserContentOperations.recordClipboard(
                current.clipboardHistory, trimmed,
                refreshTimestamp = System::currentTimeMillis,
                createRecord = { ClipboardRecord(text = it) }
            ))
        }
    }

    fun togglePinClipboard(id: String) {
        updateState { it.copy(clipboardHistory = UserContentOperations.togglePinClipboard(it.clipboardHistory, id)) }
    }

    fun deleteClipboardRecord(id: String) {
        updateState { it.copy(clipboardHistory = UserContentOperations.deleteClipboard(it.clipboardHistory, id)) }
    }

    fun clearUnpinnedClipboard() {
        tryClearUnpinnedClipboard()
    }

    internal fun tryClearUnpinnedClipboard(expectedIds: Set<String>? = null): ClipboardClearResult =
        persistence.withTransactionLock {
            if (expectedIds != null && (expectedIds.isEmpty() ||
                    state.value.clipboardHistory.filterNot { it.pinned }.map { it.id }.toSet() != expectedIds)) {
                return@withTransactionLock ClipboardClearResult.SELECTION_CHANGED
            }
            val accepted = updateState { current ->
                current.copy(clipboardHistory = UserContentOperations.clearUnpinnedClipboard(current.clipboardHistory))
            }
            if (accepted) ClipboardClearResult.ACCEPTED else ClipboardClearResult.SAVE_REJECTED
        }

    fun resetToDefaults() {
        updateState { if (it.advancedConfig.layoutLocked) it else GlobalMinusOneState() }
    }

    private fun replacePageComponentsValidated(
        pages: List<PageConfig>,
        pageIndex: Int,
        components: List<ComponentItem>
    ): List<PageConfig>? {
        val updated = pages.toMutableList()
        updated[pageIndex] = pages[pageIndex].copy(components = components)
        return if (runCatching { validateComponentTrees(updated) }.isSuccess) updated else null
    }

    companion object {
        private const val STATE_FILE_NAME = "state_v5.json"

        /**
         * Wired by `GlobalMinusOneApplication.onCreate()` so `MinusOneRepository` stays
         * decoupled from `data.backup.WebDavAutoSyncCoordinator` (zero `data <-> data/backup` cycle)
         * and unit tests instantiating `MinusOneRepository(prefs)` have zero background sync side effects.
         */
        @Volatile
        internal var onStatePersistedGlobalHook: ((Context) -> Unit)? = null

        @Volatile
        internal var onPanelEditFinishedGlobalHook: ((Context) -> Unit)? = null

        @Volatile
        private var INSTANCE: MinusOneRepository? = null

        fun getInstance(context: Context): MinusOneRepository {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: MinusOneRepository(context.applicationContext).also { INSTANCE = it }
            }
        }
    }
}
