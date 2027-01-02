package com.example.globalminusone.data

import com.example.globalminusone.data.operations.SubPanelConfig
import com.example.globalminusone.data.operations.SubPanelOperations
import com.example.globalminusone.data.operations.resolveSubPanelTheme
import com.example.globalminusone.data.policy.DEFAULT_BALL_ALPHA
import com.example.globalminusone.data.policy.DEFAULT_BALL_POS_X_PERCENT
import com.example.globalminusone.data.policy.DEFAULT_BALL_POS_Y_PERCENT
import com.example.globalminusone.data.policy.DEFAULT_TOUCH_ALPHA
import com.example.globalminusone.data.policy.MAX_BALL_ALPHA
import com.example.globalminusone.data.policy.MAX_BALL_RADIUS_DP
import com.example.globalminusone.data.policy.MAX_SIDE_PULL_OFFSET_DP
import com.example.globalminusone.data.policy.MAX_TOUCH_ALPHA
import com.example.globalminusone.data.policy.MAX_TOUCH_HEIGHT_PERCENT
import com.example.globalminusone.data.policy.MAX_TOUCH_OFFSET_PERCENT
import com.example.globalminusone.data.policy.MAX_TOUCH_WIDTH_PERCENT
import com.example.globalminusone.data.policy.MIN_BALL_ALPHA
import com.example.globalminusone.data.policy.MIN_BALL_RADIUS_DP
import com.example.globalminusone.data.policy.MIN_SIDE_PULL_OFFSET_DP
import com.example.globalminusone.data.policy.MIN_TOUCH_ALPHA
import com.example.globalminusone.data.policy.MIN_TOUCH_HEIGHT_PERCENT
import com.example.globalminusone.data.policy.MIN_TOUCH_OFFSET_PERCENT
import com.example.globalminusone.data.policy.MIN_TOUCH_WIDTH_PERCENT
import com.example.globalminusone.data.policy.TriggerSpotBindingMode
import com.example.globalminusone.data.policy.TriggerSpotConfig
import com.example.globalminusone.data.policy.TriggerSpotOperations
import com.example.globalminusone.data.policy.normalizedPanelGeometry
import com.example.globalminusone.data.policy.sanitizeFiniteIn
import java.util.UUID

internal enum class DragTrashRemoveResult {
    APPLIED,
    LAYOUT_LOCKED,
    NOT_IN_EDIT_MODE,
    TARGET_MISSING,
    WRITE_REJECTED
}

internal enum class PendingIndependentPanelAction(val label: String) {
    CLONE_MAIN("将在保存时复制当前主面板并绑定"),
    NEW_BLANK("将在保存时新建空白面板并绑定")
}

/** Strips references to pages that no longer belong to [snapshot]'s sub-panel. */
internal fun reconcileSubPanelPageRefs(
    snapshot: SubPanelConfig,
    pages: List<PageConfig>
): SubPanelConfig {
    val ownedIds = pages.asSequence()
        .filter { it.subPanelId == snapshot.id }
        .mapTo(HashSet()) { it.id }
    val validLocked = snapshot.lockedOpenPageId.takeIf { it.isNotEmpty() && it in ownedIds }.orEmpty()
    val validLast = snapshot.lastPageId.takeIf { it.isNotEmpty() && it in ownedIds }.orEmpty()
    return if (validLocked == snapshot.lockedOpenPageId && validLast == snapshot.lastPageId) {
        snapshot
    } else {
        snapshot.copy(lockedOpenPageId = validLocked, lastPageId = validLast)
    }
}

/** Sanitizes numeric bounds/NaN and clears stale `initialPageId` references before persistence. */
internal fun sanitizeTriggerSpotForSave(
    spot: TriggerSpotConfig,
    pages: List<PageConfig>,
    pendingPanelAction: PendingIndependentPanelAction? = null
): TriggerSpotConfig {
    val cleanInitialPageId = when {
        spot.bindingMode != TriggerSpotBindingMode.INDEPENDENT_PANEL -> ""
        pendingPanelAction != null -> ""
        spot.boundSubPanelId.isBlank() -> ""
        spot.initialPageId.isNotBlank() &&
            pages.any { it.id == spot.initialPageId && it.subPanelId == spot.boundSubPanelId } -> spot.initialPageId
        else -> ""
    }
    return spot.copy(
        touchWidthPercent = spot.touchWidthPercent.coerceIn(MIN_TOUCH_WIDTH_PERCENT, MAX_TOUCH_WIDTH_PERCENT),
        touchHeightPercent = spot.touchHeightPercent.coerceIn(MIN_TOUCH_HEIGHT_PERCENT, MAX_TOUCH_HEIGHT_PERCENT),
        touchOffsetPercent = spot.touchOffsetPercent.coerceIn(MIN_TOUCH_OFFSET_PERCENT, MAX_TOUCH_OFFSET_PERCENT),
        sidePullHorizontalOffsetDp = spot.sidePullHorizontalOffsetDp.coerceIn(MIN_SIDE_PULL_OFFSET_DP, MAX_SIDE_PULL_OFFSET_DP),
        touchAlpha = spot.touchAlpha.sanitizeFiniteIn(MIN_TOUCH_ALPHA, MAX_TOUCH_ALPHA, DEFAULT_TOUCH_ALPHA),
        ballRadiusDp = spot.ballRadiusDp.coerceIn(MIN_BALL_RADIUS_DP, MAX_BALL_RADIUS_DP),
        ballAlpha = spot.ballAlpha.sanitizeFiniteIn(MIN_BALL_ALPHA, MAX_BALL_ALPHA, DEFAULT_BALL_ALPHA),
        ballPosXPercent = spot.ballPosXPercent.sanitizeFiniteIn(0f, 1f, DEFAULT_BALL_POS_X_PERCENT),
        ballPosYPercent = spot.ballPosYPercent.sanitizeFiniteIn(0f, 1f, DEFAULT_BALL_POS_Y_PERCENT),
        initialPageId = cleanInitialPageId
    )
}

internal fun MinusOneRepository.saveTriggerSpotDraftAtomic(
    spotId: String,
    draftSpot: TriggerSpotConfig,
    pendingPanelAction: PendingIndependentPanelAction?
): Boolean = mutateStateBool { current ->
    val sanitizedDraft = sanitizeTriggerSpotForSave(draftSpot, current.pages, pendingPanelAction)
    if (pendingPanelAction == null || sanitizedDraft.bindingMode != TriggerSpotBindingMode.INDEPENDENT_PANEL) {
        return@mutateStateBool TriggerSpotOperations.updateSpot(current, spotId, ignoreLock = false) { sanitizedDraft }
    }
    val cloneMain = pendingPanelAction == PendingIndependentPanelAction.CLONE_MAIN
    val createdPair = SubPanelOperations.createIndependentPanel(
        current = current,
        name = "${sanitizedDraft.name} 面板",
        cloneMainPages = cloneMain,
        cloneMainTheme = cloneMain,
        defaultLayout = PageLayoutType.GRID
    ) { UUID.randomUUID().toString() } ?: return@mutateStateBool null
    val (stateWithPanel, createdPanel) = createdPair
    val boundDraft = sanitizedDraft.copy(
        bindingMode = TriggerSpotBindingMode.INDEPENDENT_PANEL,
        boundSubPanelId = createdPanel.id,
        initialPageId = ""
    )
    TriggerSpotOperations.updateSpot(stateWithPanel, spotId, ignoreLock = false) { boundDraft }
}

internal fun MinusOneRepository.restorePrimaryTriggerSpots(): Boolean =
    mutateStateBool { TriggerSpotOperations.restorePrimarySpots(it) }

internal fun MinusOneRepository.enablePrimaryTriggerSpots(): Boolean =
    mutateStateBool { TriggerSpotOperations.enablePrimarySpots(it) }

internal fun MinusOneRepository.addTriggerSpot(spot: TriggerSpotConfig): Boolean =
    mutateStateBool { TriggerSpotOperations.addSpot(it, spot) }

internal fun MinusOneRepository.updateTriggerSpot(
    spotId: String,
    ignoreLock: Boolean = false,
    transform: (TriggerSpotConfig) -> TriggerSpotConfig
): Boolean = mutateStateBool { TriggerSpotOperations.updateSpot(it, spotId, ignoreLock, transform) }

internal fun MinusOneRepository.updateTriggerSpotsBatch(
    updates: Map<String, (TriggerSpotConfig) -> TriggerSpotConfig>,
    ignoreLock: Boolean = false
): Boolean = mutateStateBool { TriggerSpotOperations.updateSpotsBatch(it, updates, ignoreLock) }

internal fun MinusOneRepository.removeTriggerSpot(spotId: String): Boolean =
    mutateStateBool { TriggerSpotOperations.removeSpot(it, spotId) }

internal fun MinusOneRepository.createIndependentPanel(
    name: String,
    cloneMainPages: Boolean = false,
    cloneMainTheme: Boolean = false,
    defaultLayout: PageLayoutType = PageLayoutType.GRID
): SubPanelConfig? = mutateStateWith {
    SubPanelOperations.createIndependentPanel(it, name, cloneMainPages, cloneMainTheme, defaultLayout) {
        UUID.randomUUID().toString()
    }
}

internal fun applySubPanelThemeUpdate(
    current: GlobalMinusOneState,
    subPanelId: String,
    transform: (ThemeConfig) -> ThemeConfig
): GlobalMinusOneState? {
    if (current.advancedConfig.layoutLocked) return null
    val sp = current.subPanels.firstOrNull { it.id == subPanelId } ?: return null
    val base = sp.themeOverride ?: resolveSubPanelTheme(current.themeConfig, sp)
    val nextTheme = transform(base).normalizedPanelGeometry()
    return SubPanelOperations.update(current, subPanelId) {
        it.copy(
            inheritAppearance = false,
            themeOverride = nextTheme,
            isDarkMode = nextTheme.isDarkMode,
            panelBgColorHex = nextTheme.panelBgColorHex,
            panelBgAlphaPercent = nextTheme.panelBgAlphaPercent,
            cardCornerRadiusDp = nextTheme.cardCornerRadiusDp,
            landscapeGeometryOverride = nextTheme.landscapeGeometryOverride ?: it.landscapeGeometryOverride
        )
    }
}

internal fun MinusOneRepository.updateSubPanelTheme(
    subPanelId: String,
    transform: (ThemeConfig) -> ThemeConfig
): Boolean = mutateStateBool { current ->
    applySubPanelThemeUpdate(current, subPanelId, transform)
}

internal fun MinusOneRepository.recordSubPanelLastPage(
    subPanelId: String,
    pageId: String
): Boolean {
    if (subPanelId.isBlank() || pageId.isBlank()) return false
    return mutateStateBool { current ->
        val idx = current.subPanels.indexOfFirst { it.id == subPanelId }
        if (idx < 0) return@mutateStateBool null
        if (current.pages.none { it.id == pageId && it.subPanelId == subPanelId }) return@mutateStateBool null
        val existing = current.subPanels[idx]
        if (existing.lastPageId == pageId) return@mutateStateBool null
        val updated = current.subPanels.toMutableList().apply {
            this[idx] = existing.copy(lastPageId = pageId)
        }
        current.copy(subPanels = updated)
    }
}
