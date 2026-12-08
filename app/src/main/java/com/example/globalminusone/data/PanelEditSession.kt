package com.example.globalminusone.data

import com.example.globalminusone.data.operations.savedWidgetIds

/** Only panel configuration is transactional; file bookmarks and live records remain independent. */
internal data class PanelEditSnapshot(private val saved: GlobalMinusOneState) {
    fun widgetIds(): Set<Int> = saved.savedWidgetIds()
    fun restore(current: GlobalMinusOneState): GlobalMinusOneState = current.copy(
        pages = saved.pages, themeConfig = saved.themeConfig,
        advancedConfig = current.advancedConfig.copy(gridColumns = saved.advancedConfig.gridColumns),
        appearanceConfig = saved.appearanceConfig, appAppearanceOverrides = saved.appAppearanceOverrides,
        triggerConfig = saved.triggerConfig, suspensionBallConfig = saved.suspensionBallConfig,
        subPanels = saved.subPanels, subPanelLibrary = saved.subPanelLibrary,
        cards = saved.cards, quickActions = saved.quickActions, boundWidgets = saved.boundWidgets,
        currentPageIndex = current.currentPageIndex.coerceIn(saved.pages.indices)
    )

    fun changed(current: GlobalMinusOneState): Boolean {
        val original = restore(current)
        return original != current
    }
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
