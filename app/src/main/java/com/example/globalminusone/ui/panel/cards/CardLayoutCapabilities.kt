package com.example.globalminusone.ui.panel.cards

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.LayoutMutationResult
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.data.ThemeConfig
import com.example.globalminusone.data.operations.findComponent
import com.example.globalminusone.data.resolvedContainerPopupMs

/** Only layout/tree data: no configuration owner, persistence, clipboard, profiles or platform services. */
@Immutable
internal data class CardLayoutSnapshot(
    val pages: List<PageConfig>, val editMode: Boolean, val layoutLocked: Boolean,
    val selectedComponentId: String?, val gridColumns: Int, val heightUnitDp: Int,
    val animationDurationMs: Int, val widgetSafeMode: Boolean = false
)
internal fun GlobalMinusOneState.cardLayoutSnapshot() = CardLayoutSnapshot(
    pages, editMode, advancedConfig.layoutLocked, selectedComponentId,
    advancedConfig.gridColumns, advancedConfig.heightUnitDp, themeConfig.resolvedContainerPopupMs(),
    advancedConfig.widgetSafeMode
)

internal interface CardLayoutActions {
    val current: CardLayoutSnapshot
    val imageAccessRevisions: Map<String, Long>
    @Composable fun observe(): CardLayoutSnapshot
    fun setEditMode(enabled: Boolean): Boolean
    fun selectComponent(componentId: String?)
    fun updateComponent(pageIndex: Int, componentId: String, transform: (ComponentItem) -> ComponentItem): Boolean
    fun removeComponent(pageIndex: Int, componentId: String): Boolean
    fun clearContainerActions(pageIndex: Int, containerId: String): Boolean
    fun transferComponent(sourcePageId: String, componentId: String, targetPageId: String, targetContainerId: String?, copy: Boolean): Boolean
    fun placeChildInContainerGrid(pageIndex: Int, containerId: String, movedId: String, targetCol: Int, targetRow: Int,
        widthDp: Float, stepYDp: Float, iconColumns: Int, fontScale: Float): Boolean
    fun placeActionInContainerGrid(pageIndex: Int, containerId: String, movedId: String, targetCol: Int, targetRow: Int, iconColumns: Int): Boolean
    fun compactContainerGridPlacements(pageIndex: Int, containerId: String, widthDp: Float, stepYDp: Float, iconColumns: Int): Boolean
    fun moveComponentOrderInLinearPage(pageIndex: Int, componentId: String, moveUp: Boolean): Boolean = false
    fun updateThemeConfig(transform: (ThemeConfig) -> ThemeConfig): Boolean = false
}

internal fun resolveSourcePageId(
    pages: List<PageConfig>,
    pageIndex: Int,
    componentId: String
): String? =
    pages.getOrNull(pageIndex)?.takeIf { it.components.findComponent(componentId) != null }?.id
        ?: pages.firstOrNull { it.components.findComponent(componentId) != null }?.id

internal fun resolveTargetPageIndex(
    pages: List<PageConfig>,
    sourcePageId: String?
): Int = if (sourcePageId.isNullOrBlank()) -1 else pages.indexOfFirst { it.id == sourcePageId }

/**
 * Resolves the live page index for an open container/folder popup even if pages were reordered
 * or earlier pages were deleted while the popup remained open. Fails closed (`-1`) whenever
 * the page list is empty or the referenced component/page no longer exists.
 */
internal fun resolveLiveEffectivePageIndex(
    pages: List<PageConfig>,
    sourcePageId: String?,
    fallbackPageIndex: Int,
    componentId: String? = null
): Int {
    if (pages.isEmpty()) return -1
    val byId = resolveTargetPageIndex(pages, sourcePageId)
    if (byId >= 0 && (componentId.isNullOrBlank() || pages[byId].components.findComponent(componentId) != null)) {
        return byId
    }
    if (!componentId.isNullOrBlank()) {
        return pages.indexOfFirst { it.components.findComponent(componentId) != null }
    }
    if (!sourcePageId.isNullOrBlank()) return -1
    return fallbackPageIndex.takeIf { it in pages.indices } ?: -1
}

/**
 * Single source of truth for whether a mounted container/folder/quick-layout host may render
 * interactive children or dispatch mutations against [effectivePageIndex].
 */
internal fun isLiveContainerAccessible(hasLayoutActions: Boolean, effectivePageIndex: Int): Boolean =
    !hasLayoutActions || effectivePageIndex >= 0

internal data class LiveContainerResolution(
    val sourcePageId: String?,
    val effectivePageIndex: Int,
    val accessible: Boolean
)

internal fun resolveLiveContainer(
    pages: List<PageConfig>,
    pageIndex: Int,
    containerId: String,
    hasLayoutActions: Boolean
): LiveContainerResolution {
    val sourcePageId = resolveSourcePageId(pages, pageIndex, containerId)
    val effectivePageIndex = if (hasLayoutActions) {
        resolveLiveEffectivePageIndex(pages, sourcePageId, pageIndex, containerId)
    } else {
        pageIndex
    }
    return LiveContainerResolution(
        sourcePageId = sourcePageId,
        effectivePageIndex = effectivePageIndex,
        accessible = isLiveContainerAccessible(hasLayoutActions, effectivePageIndex)
    )
}

internal fun CardLayoutActions.updateComponentByPageId(
    sourcePageId: String?,
    fallbackPageIndex: Int,
    componentId: String,
    transform: (ComponentItem) -> ComponentItem
): Boolean {
    val pages = current.pages
    val targetIndex = if (!sourcePageId.isNullOrBlank()) {
        resolveTargetPageIndex(pages, sourcePageId)
    } else {
        val verifiedFallback = pages.getOrNull(fallbackPageIndex)
            ?.takeIf { it.components.findComponent(componentId) != null }
        if (verifiedFallback != null) {
            fallbackPageIndex
        } else {
            pages.indexOfFirst { it.components.findComponent(componentId) != null }
        }
    }
    if (targetIndex < 0) return false
    return updateComponent(targetIndex, componentId, transform)
}

@Composable
internal fun rememberCardLayoutActions(repository: MinusOneRepository): CardLayoutActions = remember(repository) { cardLayoutActions(repository) }

internal fun cardLayoutActions(repository: MinusOneRepository): CardLayoutActions =
    object : CardLayoutActions {
        private val streams = CardStateStreams(repository.state)
        override val current: CardLayoutSnapshot get() = repository.state.value.cardLayoutSnapshot()
        override val imageAccessRevisions: Map<String, Long> get() = repository.imageAccessRevisions.value
        @Composable override fun observe(): CardLayoutSnapshot = streams.observeLayout()
        override fun setEditMode(enabled: Boolean) = repository.setEditMode(enabled)
        override fun selectComponent(componentId: String?) = repository.selectComponent(componentId)
        override fun updateComponent(pageIndex: Int, componentId: String, transform: (ComponentItem) -> ComponentItem) = repository.updateComponent(pageIndex, componentId, transform)
        override fun removeComponent(pageIndex: Int, componentId: String): Boolean {
            val pageId = repository.state.value.pages.getOrNull(pageIndex)?.id ?: return false
            return repository.tryRemoveComponent(pageId, componentId) == LayoutMutationResult.APPLIED
        }
        override fun clearContainerActions(pageIndex: Int, containerId: String) = repository.tryClearContainerChildren(pageIndex, containerId)
        override fun transferComponent(sourcePageId: String, componentId: String, targetPageId: String, targetContainerId: String?, copy: Boolean) = repository.transferComponent(sourcePageId, componentId, targetPageId, targetContainerId, copy)
        override fun placeChildInContainerGrid(pageIndex: Int, containerId: String, movedId: String, targetCol: Int, targetRow: Int, widthDp: Float, stepYDp: Float, iconColumns: Int, fontScale: Float) = repository.placeChildInContainerGrid(pageIndex, containerId, movedId, targetCol, targetRow, widthDp, stepYDp, iconColumns, fontScale)
        override fun placeActionInContainerGrid(pageIndex: Int, containerId: String, movedId: String, targetCol: Int, targetRow: Int, iconColumns: Int) = repository.placeActionInContainerGrid(pageIndex, containerId, movedId, targetCol, targetRow, iconColumns)
        override fun compactContainerGridPlacements(pageIndex: Int, containerId: String, widthDp: Float, stepYDp: Float, iconColumns: Int) = repository.compactContainerGridPlacements(pageIndex, containerId, widthDp, stepYDp, iconColumns)
        override fun moveComponentOrderInLinearPage(pageIndex: Int, componentId: String, moveUp: Boolean): Boolean =
            repository.moveComponentOrderInLinearPage(pageIndex, componentId, moveUp)
        override fun updateThemeConfig(transform: (ThemeConfig) -> ThemeConfig) = repository.updateThemeConfig(transform)
    }
