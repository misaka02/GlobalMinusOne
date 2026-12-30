package com.example.globalminusone.data.storage

import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.MAX_CARD_SPACING_DP
import com.example.globalminusone.data.MAX_GRID_GAP_DP
import com.example.globalminusone.data.MAX_ICON_LABEL_GAP_DP
import com.example.globalminusone.data.MIN_CARD_SPACING_DP
import com.example.globalminusone.data.MIN_GRID_GAP_DP
import com.example.globalminusone.data.MIN_ICON_LABEL_GAP_DP
import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.data.ROW_GAP_INHERIT
import com.example.globalminusone.data.operations.checkConfigurationJsonEnvelope
import com.example.globalminusone.data.operations.flattenComponents
import com.example.globalminusone.data.operations.validateComponentTrees
import com.example.globalminusone.data.policy.MAX_TRIGGER_SWIPE_DP
import com.example.globalminusone.data.policy.MIN_TRIGGER_SWIPE_DP
import kotlinx.serialization.json.JsonObject

/**
 * Unified pure validation contract for [GlobalMinusOneState].
 *
 * Shared by local persistence ([ConfigurationCodec]), import/restore transactions ([MinusOneRepository]),
 * and native backup archives ([com.example.globalminusone.data.backup.NativeBackupCodec]) so `data/`
 * has zero cross-subdomain dependency on `data/backup/`.
 */
internal object ConfigurationStateValidator {

    /**
     * Core invariants enforced on every decoded local state (cold start, profile apply, import).
     * Error messages are preserved verbatim for user-facing dialogs and existing behavioral contracts.
     */
    fun validateCoreInvariants(state: GlobalMinusOneState) {
        require(state.advancedConfig.gridColumns in 8..64) { "网格列数必须在 8 到 64 之间" }
        require(state.pages.isNotEmpty()) { "配置必须至少包含一页" }
        require(state.currentPageIndex in state.pages.indices) { "当前页面下标无效" }
        require(state.triggerConfig.minimumSwipeDistanceDp in MIN_TRIGGER_SWIPE_DP..MAX_TRIGGER_SWIPE_DP) {
            "最小滑动距离必须在 $MIN_TRIGGER_SWIPE_DP 到 $MAX_TRIGGER_SWIPE_DP dp 之间"
        }
        val rawUris = state.fileBrowserConfig.roots.map { it.uri }
        require(rawUris.all { it.isNotBlank() }) { "文件目录地址不能为空" }
        val normalizedUris = rawUris.map { it.trim() }
        require(normalizedUris.distinct().size == normalizedUris.size) { "文件目录地址不能重复" }
        validateComponentTrees(state.pages)
        state.subPanelLibrary.forEach { validateComponentTrees(it.pages) }
    }

    /**
     * Full structural and profile-graph validation used before importing config codes or restoring backups.
     */
    fun validateFullState(state: GlobalMinusOneState, snapshot: Boolean = false) {
        ConfigurationCodec.ensureSupportedSchemaVersion(state.schemaVersion)
        require(state.pages.isNotEmpty() && state.pages.size <= 1000 && state.currentPageIndex in state.pages.indices) {
            "页面配置无效"
        }
        require(state.pages.any { it.subPanelId.isEmpty() }) { "主面板至少需保留一页" }
        validateSubPanelsAndLibrary(state)
        require(
            state.advancedConfig.gridColumns in 8..64 &&
                state.triggerConfig.minimumSwipeDistanceDp in MIN_TRIGGER_SWIPE_DP..MAX_TRIGGER_SWIPE_DP
        ) {
            "网格或触发设置无效"
        }
        val rootUris = state.fileBrowserConfig.roots.map { it.uri }
        val trimmedUris = rootUris.map { it.trim() }
        require(rootUris.all { it.isNotBlank() } && trimmedUris.distinct().size == trimmedUris.size) {
            "文件目录配置无效"
        }
        require(state.themeConfig.cardSpacingDp in MIN_CARD_SPACING_DP..MAX_CARD_SPACING_DP) { "主题卡片间距参数无效" }
        validatePagesAndComponents(state.pages, allowEmpty = false)
        validateProfiles(state, snapshot)
    }

    private fun validateSubPanelsAndLibrary(state: GlobalMinusOneState) {
        require(
            state.subPanels.size <= 64 &&
                state.subPanels.all { it.id.isNotBlank() } &&
                state.subPanels.map { it.id }.distinct().size == state.subPanels.size
        ) { "子面板配置无效" }
        val validSubPanelIds = state.subPanels.map { it.id }.toSet()
        require(state.pages.all { it.subPanelId.isEmpty() || it.subPanelId in validSubPanelIds }) { "子面板页面引用无效" }
        require(
            state.subPanelLibrary.size <= 64 &&
                state.subPanelLibrary.all { it.id.isNotBlank() } &&
                state.subPanelLibrary.map { it.id }.distinct().size == state.subPanelLibrary.size
        ) { "子面板仓库无效" }
        state.subPanelLibrary.forEach { validatePagesAndComponents(it.pages, allowEmpty = true) }
    }

    private fun validatePagesAndComponents(pages: List<PageConfig>, allowEmpty: Boolean) {
        require(pages.size <= 1000 && (allowEmpty || pages.isNotEmpty())) { "页面配置无效" }
        require(pages.all { it.id.isNotBlank() } && pages.map { it.id }.distinct().size == pages.size) {
            "页面 ID 无效"
        }
        require(pages.all(::hasValidPageGridParams)) { "页面网格参数无效" }
        validateComponentTrees(pages)
        validateComponentsBounds(pages.flatMap { it.components.flattenComponents() })
    }

    private fun hasValidPageGridParams(page: PageConfig): Boolean =
        page.gridColumnCount in 0..12 &&
            page.gridRowCount in 0..24 &&
            page.gridIconSizeDp in 0..192 &&
            page.gridItemGapDp in MIN_GRID_GAP_DP..MAX_GRID_GAP_DP &&
            (page.gridRowGapDp == ROW_GAP_INHERIT || page.gridRowGapDp in MIN_GRID_GAP_DP..MAX_GRID_GAP_DP)

    private fun validateComponentsBounds(allComponents: List<com.example.globalminusone.data.ComponentItem>) {
        require(allComponents.all { it.containerIconSizeDp in 0..192 }) { "容器图标参数无效" }
        require(allComponents.all {
            it.containerItemGapDp in MIN_GRID_GAP_DP..MAX_GRID_GAP_DP &&
                (it.containerRowGapDp == ROW_GAP_INHERIT || it.containerRowGapDp in MIN_GRID_GAP_DP..MAX_GRID_GAP_DP) &&
                it.containerItemPaddingVerticalDp in 0..48 &&
                it.containerIconLabelGapDp in MIN_ICON_LABEL_GAP_DP..MAX_ICON_LABEL_GAP_DP
        }) { "容器纵向间距参数无效" }
        allComponents.forEach {
            require(it.w in 1..100_000 && it.h in 1..100_000 && it.x in 0..1_000_000 && it.y in 0..1_000_000) {
                "卡片尺寸或位置无效"
            }
        }
    }

    private fun validateProfiles(state: GlobalMinusOneState, snapshot: Boolean) {
        require(state.profiles.size <= 200 && state.profiles.map { it.id }.distinct().size == state.profiles.size) {
            "方案库无效"
        }
        if (snapshot) require(state.profiles.isEmpty()) { "方案快照不能嵌套方案库" }
        state.profiles.forEach { profile ->
            if (profile.stateJson.isNotBlank()) {
                checkConfigurationJsonEnvelope(profile.stateJson)
                val snapObj = runCatching {
                    ConfigurationCodec.json.parseToJsonElement(profile.stateJson) as? JsonObject
                }.getOrNull()
                requireNotNull(snapObj) { "方案快照格式无效" }
                val snapVer = ConfigurationCodec.validateStateSchemaVersion(snapObj)
                val decoded = ConfigurationCodec.decodeStateFromJsonObject(snapObj)
                val prepared = ConfigurationCodec.prepareDecodedState(
                    state = decoded,
                    rawRootObj = snapObj,
                    outerSchemaVersion = snapVer,
                    isProfileSnapshot = true
                )
                validateFullState(prepared, snapshot = true)
            }
        }
    }
}
