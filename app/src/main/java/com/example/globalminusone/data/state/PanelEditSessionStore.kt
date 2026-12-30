package com.example.globalminusone.data.state

import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.PageLayoutType
import com.example.globalminusone.data.operations.savedWidgetIds
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Transactional panel edit baseline.
 * Only panel configuration is transactional; file bookmarks, todos, clipboard, and non-layout
 * advanced preferences (including `blacklistPackages`) remain independent during an active edit.
 */
internal data class PanelEditSnapshot(private val saved: GlobalMinusOneState) {
    fun widgetIds(): Set<Int> = saved.savedWidgetIds()

    fun restore(current: GlobalMinusOneState): GlobalMinusOneState = current.copy(
        pages = saved.pages,
        themeConfig = saved.themeConfig,
        advancedConfig = current.advancedConfig.copy(
            gridColumns = saved.advancedConfig.gridColumns,
            autoStartOnBoot = saved.triggerConfig.autoStartOnBoot
        ),
        appearanceConfig = saved.appearanceConfig,
        appAppearanceOverrides = saved.appAppearanceOverrides,
        triggerConfig = saved.triggerConfig.copy(blacklistPackages = current.triggerConfig.blacklistPackages),
        suspensionBallConfig = saved.suspensionBallConfig,
        subPanels = saved.subPanels,
        subPanelLibrary = saved.subPanelLibrary,
        cards = saved.cards,
        quickActions = saved.quickActions,
        boundWidgets = saved.boundWidgets,
        currentPageIndex = current.currentPageIndex.coerceIn(saved.pages.indices)
    )

    fun changed(current: GlobalMinusOneState): Boolean = restore(current) != current
}

/** A drop belongs to one live edit session and one unchanged component tree. */
internal class LinearReorderSession(
    val pageId: String,
    internal val baseline: PanelEditSnapshot,
    internal val componentIds: List<String>
)

internal enum class LinearReorderOutcome {
    APPLIED,
    NO_CHANGE,
    LOCKED_OR_INACTIVE,
    TARGET_CHANGED,
    WRITE_REJECTED
}

internal fun evaluateLinearReorder(
    state: GlobalMinusOneState,
    activeBaseline: PanelEditSnapshot?,
    session: LinearReorderSession,
    order: List<String>?
): Pair<LinearReorderOutcome, Int> {
    if (!state.editMode || state.advancedConfig.layoutLocked || activeBaseline !== session.baseline) {
        return LinearReorderOutcome.LOCKED_OR_INACTIVE to -1
    }
    val index = state.pages.indexOfFirst { it.id == session.pageId && it.layoutType == PageLayoutType.LINEAR }
    if (index < 0 || order == null) return LinearReorderOutcome.TARGET_CHANGED to -1
    val currentIds = state.pages[index].components.map { it.id }
    val validOrder = currentIds == session.componentIds &&
        order.size == session.componentIds.size &&
        order.toSet().size == order.size &&
        order.toSet() == session.componentIds.toSet()
    if (!validOrder) return LinearReorderOutcome.TARGET_CHANGED to -1
    if (order == currentIds) return LinearReorderOutcome.NO_CHANGE to index
    return LinearReorderOutcome.APPLIED to index
}

/**
 * Domain 2 owner for transient panel editing sessions.
 *
 * All baseline transitions execute inside the owning persistence transaction lock so edit draft
 * isolation, widget retention, linear drag reorder sessions, and [editSlice] stay strictly atomic.
 */
internal class PanelEditSessionStore(
    private val readState: () -> GlobalMinusOneState,
    private val withTxLock: (() -> Unit) -> Unit,
    private val withTxLockResult: (() -> Boolean) -> Boolean,
    private val updateState: (resolvePanelEdit: Boolean, flushSync: Boolean, (GlobalMinusOneState) -> GlobalMinusOneState) -> Boolean,
    private val needsSyncFlushOnDiscard: () -> Boolean,
    private val onEditFinished: () -> Unit
) : PanelEditSessionContract {
    private var baseline: PanelEditSnapshot? = null
    private var lastObserved: PanelEditSnapshot? = null
    private val undoHistory = ArrayDeque<PanelEditSnapshot>()
    private val redoHistory = ArrayDeque<PanelEditSnapshot>()
    private var applyingHistory: Boolean = false

    private val _editSlice = MutableStateFlow(PanelEditSlice())
    override val editSlice: StateFlow<PanelEditSlice> = _editSlice.asStateFlow()

    override val isEditMode: Boolean
        get() = _editSlice.value.editMode

    override val selectedComponentId: String?
        get() = _editSlice.value.selectedComponentId

    /** Must be called under the owning transaction lock. */
    internal fun baselineLocked(): PanelEditSnapshot? = baseline

    /** Must be called under the owning transaction lock. */
    internal fun clearBaselineLocked() {
        baseline = null
        lastObserved = null
        undoHistory.clear()
        redoHistory.clear()
    }

    /** Must be called under the owning transaction lock. */
    internal fun baselineWidgetIdsLocked(): Set<Int> = baseline?.widgetIds().orEmpty()

    /** Must be called under the owning transaction lock whenever published state changes. */
    internal fun syncFromPublishedStateLocked(state: GlobalMinusOneState) {
        if (!state.editMode) {
            lastObserved = null
            undoHistory.clear()
            redoHistory.clear()
        } else {
            val prev = lastObserved
            if (prev == null) {
                lastObserved = PanelEditSnapshot(state)
            } else if (!applyingHistory && prev.changed(state)) {
                if (undoHistory.size >= MAX_EDIT_UNDO_STEPS) undoHistory.removeFirst()
                undoHistory.addLast(prev)
                redoHistory.clear()
                lastObserved = PanelEditSnapshot(state)
            } else if (applyingHistory) {
                lastObserved = PanelEditSnapshot(state)
            }
        }
        val next = PanelEditSlice(
            editMode = state.editMode,
            selectedComponentId = state.selectedComponentId,
            hasDraftChanges = baseline?.changed(state) == true,
            canUndo = state.editMode && undoHistory.isNotEmpty(),
            canRedo = state.editMode && redoHistory.isNotEmpty()
        )
        if (_editSlice.value != next) {
            _editSlice.value = next
        }
    }

    override fun beginEdit(): Boolean = withTxLockResult {
        val current = readState()
        if (current.editMode) return@withTxLockResult true
        if (current.advancedConfig.layoutLocked) return@withTxLockResult false
        val initial = PanelEditSnapshot(current)
        baseline = initial
        lastObserved = initial
        undoHistory.clear()
        redoHistory.clear()
        val accepted = updateState(false, false) { state ->
            if (state.advancedConfig.layoutLocked) return@updateState state
            state.copy(editMode = true, selectedComponentId = state.selectedComponentId)
        }
        if (!accepted) {
            clearBaselineLocked()
            syncFromPublishedStateLocked(readState())
        }
        accepted
    }

    fun setEditMode(enabled: Boolean): Boolean =
        if (enabled) beginEdit() else finishEdit(save = true)

    override fun selectComponent(componentId: String?) {
        updateState(false, false) { current ->
            current.copy(selectedComponentId = componentId.takeUnless { current.advancedConfig.layoutLocked })
        }
    }

    override fun hasDraftChanges(): Boolean = withTxLockResult {
        baseline?.changed(readState()) == true
    }

    override fun commitEdit(): Boolean = finishEdit(save = true)

    override fun discardEdit(): Boolean = finishEdit(save = false)

    override fun undoEdit(): Boolean = withTxLockResult {
        val current = readState()
        if (!current.editMode || current.advancedConfig.layoutLocked) return@withTxLockResult false
        val target = undoHistory.removeLastOrNull() ?: return@withTxLockResult false
        val currentSnapshot = PanelEditSnapshot(current)
        applyingHistory = true
        val ok = try {
            updateState(false, false) { cur ->
                target.restore(cur).copy(editMode = true, selectedComponentId = null)
            }
        } finally {
            applyingHistory = false
        }
        if (ok) {
            if (redoHistory.size >= MAX_EDIT_UNDO_STEPS) redoHistory.removeFirst()
            redoHistory.addLast(currentSnapshot)
            syncFromPublishedStateLocked(readState())
        } else {
            undoHistory.addLast(target)
        }
        ok
    }

    override fun redoEdit(): Boolean = withTxLockResult {
        val current = readState()
        if (!current.editMode || current.advancedConfig.layoutLocked) return@withTxLockResult false
        val target = redoHistory.removeLastOrNull() ?: return@withTxLockResult false
        val currentSnapshot = PanelEditSnapshot(current)
        applyingHistory = true
        val ok = try {
            updateState(false, false) { cur ->
                target.restore(cur).copy(editMode = true, selectedComponentId = null)
            }
        } finally {
            applyingHistory = false
        }
        if (ok) {
            if (undoHistory.size >= MAX_EDIT_UNDO_STEPS) undoHistory.removeFirst()
            undoHistory.addLast(currentSnapshot)
            syncFromPublishedStateLocked(readState())
        } else {
            redoHistory.addLast(target)
        }
        ok
    }

    private companion object {
        private const val MAX_EDIT_UNDO_STEPS = 20
    }

    fun finishEdit(save: Boolean): Boolean {
        val ok = updateState(true, save || needsSyncFlushOnDiscard()) { cur ->
            val target = if (!save) baseline?.restore(cur) ?: cur else cur
            target.copy(editMode = false, selectedComponentId = null)
        }
        if (ok) onEditFinished()
        return ok
    }

    fun beginLinearReorder(pageId: String): LinearReorderSession? {
        var session: LinearReorderSession? = null
        withTxLock {
            val current = readState()
            val activeBaseline = baseline ?: return@withTxLock
            if (!current.editMode || current.advancedConfig.layoutLocked) return@withTxLock
            val page = current.pages.firstOrNull { it.id == pageId && it.layoutType == PageLayoutType.LINEAR }
                ?: return@withTxLock
            session = LinearReorderSession(page.id, activeBaseline, page.components.map { it.id })
        }
        return session
    }

    fun commitLinearReorderDetailed(session: LinearReorderSession, order: List<String>?): LinearReorderOutcome {
        var result = LinearReorderOutcome.LOCKED_OR_INACTIVE
        withTxLock {
            val (outcome, index) = evaluateLinearReorder(readState(), baseline, session, order)
            if (outcome != LinearReorderOutcome.APPLIED || order == null) {
                result = outcome
                return@withTxLock
            }
            val ok = updateState(false, false) { state ->
                val page = state.pages[index]
                val items = page.components.associateBy { it.id }
                state.copy(pages = state.pages.toMutableList().apply {
                    this[index] = page.copy(components = order.map { items.getValue(it) })
                })
            }
            result = if (ok) LinearReorderOutcome.APPLIED else LinearReorderOutcome.WRITE_REJECTED
        }
        return result
    }
}
