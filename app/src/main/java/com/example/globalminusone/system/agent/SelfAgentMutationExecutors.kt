package com.example.globalminusone.system.agent

import android.content.Context
import com.example.globalminusone.data.AdvancedConfig
import com.example.globalminusone.data.AppearanceConfig
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentOrientation
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.ContainerLayoutType
import com.example.globalminusone.data.MAX_GRID_GAP_DP
import com.example.globalminusone.data.MAX_ICON_LABEL_GAP_DP
import com.example.globalminusone.data.MIN_GRID_GAP_DP
import com.example.globalminusone.data.MIN_ICON_LABEL_GAP_DP
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.PageLayoutType
import com.example.globalminusone.data.ROW_GAP_INHERIT
import com.example.globalminusone.data.ScreenAssistantConfig
import com.example.globalminusone.data.SuspensionBallConfig
import com.example.globalminusone.data.ThemeConfig
import com.example.globalminusone.data.TriggerConfig
import com.example.globalminusone.data.operations.SubPanelKind
import com.example.globalminusone.data.operations.findComponent
import com.example.globalminusone.data.policy.LauncherCardPresentationMode
import com.example.globalminusone.data.policy.TriggerModeProfilePolicy
import com.example.globalminusone.data.policy.parseRgbHexColor
import com.example.globalminusone.data.policy.withCardPresentationMode
import com.example.globalminusone.system.accessibility.AccessibilityKeepAliveStore
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.util.Locale

private val SETTINGS_WRITABLE_SECTIONS = setOf("theme", "appearance", "trigger", "ball", "advanced", "screen_assistant", "browser")

private val LAYOUT_HANDLERS: Map<String, (MinusOneRepository, Int, JsonObject, Context?) -> String> = mapOf(
    "add_card" to ::execAddCard,
    "update_card" to { repo, pageIdx, args, _ -> execUpdateCard(repo, pageIdx, args) },
    "batch_update_cards" to { repo, _, args, _ ->
        SelfAgentLayoutExtraExecutors.execBatchUpdateCards(repo, args, ::applyCardFieldEdits)
    },
    "reorder_card" to { repo, _, args, _ -> SelfAgentLayoutExtraExecutors.execReorderCard(repo, args) },
    "delete_card" to { repo, _, args, _ -> execDeleteCard(repo, args) },
    "move_card" to { repo, _, args, _ -> SelfAgentLayoutExtraExecutors.execMoveCard(repo, args) },
    "reorder_page" to { repo, _, args, _ -> SelfAgentLayoutExtraExecutors.execReorderPage(repo, args) },
    "add_page" to { repo, _, args, _ -> execAddPage(repo, args) },
    "add_sub_panel" to { repo, _, args, _ -> execAddSubPanel(repo, args) },
    "update_sub_panel" to { repo, _, args, _ -> execUpdateSubPanel(repo, args) },
    "update_page" to { repo, pageIdx, args, _ -> execUpdatePage(repo, pageIdx, args) },
    "update_theme" to { repo, _, args, _ ->
        args["darkMode"]?.jsonPrimitive?.booleanOrNull?.let { repo.applyLightDarkPreset(it) }
        "已更新主题设置"
    },
    "update_trigger" to { repo, _, args, _ ->
        val w = args["touchWidthPercent"]?.jsonPrimitive?.intOrNull
            ?: args["triggerWidthDp"]?.jsonPrimitive?.intOrNull
        repo.updateTriggerConfig { cfg ->
            TriggerModeProfilePolicy.syncActiveProfile(
                cfg.withTouchGeometry(widthPercent = w?.coerceIn(1, 20) ?: cfg.touchWidthPercent)
            )
        }
        "已更新触发区宽度"
    }
)

/** Executes validated structural panel mutations and partitioned settings patches. */
internal object SelfAgentMutationExecutors {

    fun validateSettingsArgs(args: JsonObject): String? {
        val section = str(args, "section").lowercase(Locale.ROOT)
        if (section !in SETTINGS_WRITABLE_SECTIONS) {
            return "不支持的 section：$section，可选 ${SETTINGS_WRITABLE_SECTIONS.joinToString("/")}"
        }
        val patch = args["patch"] as? JsonObject ?: return "patch 必须为 JSON 对象"
        if (patch.isEmpty()) return "patch 不能为空"
        return when (section) {
            "theme" -> runCatching { applyThemePatch(ThemeConfig(), patch) }.exceptionOrNull()?.message
            "appearance" -> runCatching { applyAppearancePatch(AppearanceConfig(), patch) }.exceptionOrNull()?.message
            "trigger" -> runCatching { applyTriggerPatch(TriggerConfig(), patch) }.exceptionOrNull()?.message
            "ball" -> runCatching { applyBallPatch(SuspensionBallConfig(), patch) }.exceptionOrNull()?.message
            "advanced" -> runCatching { applyAdvancedPatch(AdvancedConfig(), patch) }.exceptionOrNull()?.message
            "screen_assistant" -> runCatching { applyScreenAssistantPatch(ScreenAssistantConfig(), patch) }.exceptionOrNull()?.message
            "browser" -> runCatching { validateBrowserPatch(patch) }.exceptionOrNull()?.message
            else -> null
        }
    }

    fun applySettingsMutation(context: Context?, repo: MinusOneRepository, args: JsonObject): String {
        val section = str(args, "section").lowercase(Locale.ROOT)
        val patch = args["patch"]?.jsonObject ?: error("缺少 patch")
        val ok = when (section) {
            "theme" -> repo.updateThemeConfig { applyThemePatch(it, patch) }
            "appearance" -> repo.updateAppearanceConfig { applyAppearancePatch(it, patch) }
            "trigger" -> repo.updateTriggerConfig { applyTriggerPatch(it, patch) }
            "ball" -> repo.updateSuspensionBallConfig { applyBallPatch(it, patch) }
            "advanced" -> applyAdvancedSettingsPatch(context, repo, patch)
            "screen_assistant" -> repo.updateAdvancedConfig { adv ->
                adv.copy(screenAssistantConfig = applyScreenAssistantPatch(adv.screenAssistantConfig, patch))
            }
            "browser" -> applyBrowserPatch(context, patch)
            else -> error("未知设置分区：$section")
        }
        check(ok) { "保存设置失败，请检查权限或存储状态" }
        return "已更新 $section 分区 ${patch.size} 项设置 (${patch.keys.joinToString()})"
    }

    private fun applyAdvancedSettingsPatch(context: Context?, repo: MinusOneRepository, patch: JsonObject): Boolean {
        val keepAliveVal = patch["accessibilityKeepAliveEnabled"]?.jsonPrimitive?.booleanOrNull
        val layoutLockedVal = patch["layoutLocked"]?.jsonPrimitive?.booleanOrNull
        val keepAliveCtx = if (keepAliveVal != null) checkNotNull(context) { "缺少 Context" } else null
        if (layoutLockedVal == true && repo.state.value.editMode && repo.hasPanelEditChanges()) return false
        val prevAdv = repo.state.value.advancedConfig
        if (layoutLockedVal == false && !repo.setLayoutLocked(false)) return false
        val remainingKeys = patch.keys - setOf("accessibilityKeepAliveEnabled", "layoutLocked")
        val cfgOk = if (remainingKeys.isEmpty()) true else {
            val subPatch = JsonObject(patch.filterKeys { it in remainingKeys })
            repo.updateAdvancedConfig { applyAdvancedPatch(it, subPatch) }
        }
        if (!cfgOk) {
            if (layoutLockedVal == false) repo.setLayoutLocked(prevAdv.layoutLocked)
            return false
        }
        if (layoutLockedVal == true && !repo.setLayoutLocked(true)) {
            if (remainingKeys.isNotEmpty()) repo.updateAdvancedConfig { prevAdv }
            return false
        }
        keepAliveVal?.let { AccessibilityKeepAliveStore.setEnabled(keepAliveCtx!!, it) }
        return true
    }

    fun applyLayoutMutation(repo: MinusOneRepository, args: JsonObject, context: Context? = null): String {
        val op = str(args, "operation")
        if (op != "update_theme" && op != "update_trigger") {
            check(!repo.state.value.advancedConfig.layoutLocked) { "当前已开启布局锁定，无法修改面板或卡片" }
        }
        val state = repo.state.value
        val hasBoundPage = str(args, ARG_RESOLVED_PAGE_ID).isNotBlank()
        val pageIdx = if (hasBoundPage && op in setOf("add_card", "update_page")) {
            SelfAgentUndoAndApprovalSupport.resolveBoundPageIndex(repo, args, fallbackIndex = state.currentPageIndex)
        } else {
            (args["pageIndex"]?.jsonPrimitive?.intOrNull ?: state.currentPageIndex)
                .coerceIn(0, (state.pages.size - 1).coerceAtLeast(0))
        }
        val handler = LAYOUT_HANDLERS[op] ?: error("无效布局操作：$op")
        return handler(repo, pageIdx, args, context)
    }
}

private fun execAddCard(repo: MinusOneRepository, pageIdx: Int, args: JsonObject, context: Context?): String {
    val type = ComponentType.valueOf(str(args, "componentType").uppercase(Locale.ROOT))
    val title = str(args, "title").ifBlank { type.label }
    var item = ComponentItem(
        type = type,
        title = title,
        gridCol = (args["gridCol"]?.jsonPrimitive?.intOrNull ?: -1).coerceIn(-1, 64),
        gridRow = (args["gridRow"]?.jsonPrimitive?.intOrNull ?: -1).coerceIn(-1, 64),
        gridSpanX = (args["gridSpanX"]?.jsonPrimitive?.intOrNull ?: 0).coerceIn(0, 99),
        gridSpanY = (args["gridSpanY"]?.jsonPrimitive?.intOrNull ?: 0).coerceIn(0, 20),
        x = (args["x"]?.jsonPrimitive?.intOrNull ?: 0).coerceIn(0, 200),
        y = (args["y"]?.jsonPrimitive?.intOrNull ?: 0).coerceIn(0, 200),
        w = args["w"]?.jsonPrimitive?.intOrNull?.coerceIn(2, 32) ?: type.defaultW,
        h = args["h"]?.jsonPrimitive?.intOrNull?.coerceIn(2, 60) ?: type.defaultH
    )
    item = SelfAgentLayoutExtraExecutors.resolveAppIconCard(context, args, item)
    com.example.globalminusone.data.AppLaunchMode.entries
        .firstOrNull { it.name.equals(str(args, "appLaunchMode"), ignoreCase = true) }
        ?.takeIf { item.type == ComponentType.APP_ICON }
        ?.let { item = item.copy(appLaunchMode = it) }
    val presName = str(args, "presentationMode")
    LauncherCardPresentationMode.entries.firstOrNull { it.name.equals(presName, ignoreCase = true) }?.let {
        item = withCardPresentationMode(item, it)
    }
    val containerId = str(args, "containerId")
    return if (containerId.isNotBlank()) {
        check(repo.addComponentToContainer(pageIdx, containerId, item)) { "向容器添加卡片失败（容器不存在或已锁定）" }
        "已向容器内添加「${item.title}」"
    } else {
        val before = repo.state.value.pages.getOrNull(pageIdx)?.components?.size ?: 0
        repo.addComponentToPage(pageIdx, item)
        val after = repo.state.value.pages.getOrNull(pageIdx)?.components?.size ?: 0
        check(after > before) { "添加卡片失败（布局可能已锁定或页码无效）" }
        "已在第 ${pageIdx + 1} 页添加「${item.title}」"
    }
}

private fun execUpdateCard(repo: MinusOneRepository, fallbackPageIdx: Int, args: JsonObject): String {
    val cardId = str(args, "cardId").ifBlank { error("缺少 cardId") }
    val pages = repo.state.value.pages
    val targetPageIdx = args["pageIndex"]?.jsonPrimitive?.intOrNull?.takeIf { it in pages.indices }
        ?: pages.indexOfFirst { it.components.findComponent(cardId) != null }.takeIf { it >= 0 }
        ?: fallbackPageIdx
    val ok = repo.updateComponent(targetPageIdx, cardId) { cur -> applyCardFieldEdits(cur, args) }
    check(ok) { "更新卡片失败：$cardId（未找到或布局已锁定）" }
    return "已更新卡片「$cardId」属性与位置"
}

private fun applyCardFieldEdits(cur: ComponentItem, args: JsonObject): ComponentItem =
    applyCardAppearanceEdits(applyCardGeometryEdits(cur, args), args)

private fun applyCardGeometryEdits(cur: ComponentItem, args: JsonObject): ComponentItem {
    val orientation = str(args, "orientation").uppercase(Locale.ROOT)
        .let { n -> ComponentOrientation.entries.firstOrNull { it.name == n } } ?: cur.orientation
    return cur.copy(
        title = str(args, "title").ifBlank { cur.title },
        subtitle = if ("subtitle" in args) str(args, "subtitle") else cur.subtitle,
        showTitle = args["showTitle"]?.jsonPrimitive?.booleanOrNull ?: cur.showTitle,
        textContent = if ("textContent" in args) args["textContent"]?.jsonPrimitive?.contentOrNull.orEmpty() else cur.textContent,
        packageName = str(args, "packageName").ifBlank { cur.packageName },
        orientation = orientation,
        gridCol = (args["gridCol"]?.jsonPrimitive?.intOrNull ?: cur.gridCol).coerceIn(-1, 64),
        gridRow = (args["gridRow"]?.jsonPrimitive?.intOrNull ?: cur.gridRow).coerceIn(-1, 64),
        gridSpanX = (args["gridSpanX"]?.jsonPrimitive?.intOrNull ?: cur.gridSpanX).coerceIn(0, 99),
        gridSpanY = (args["gridSpanY"]?.jsonPrimitive?.intOrNull ?: cur.gridSpanY).coerceIn(0, 20),
        x = (args["x"]?.jsonPrimitive?.intOrNull ?: cur.x).coerceIn(0, 200),
        y = (args["y"]?.jsonPrimitive?.intOrNull ?: cur.y).coerceIn(0, 200),
        w = args["w"]?.jsonPrimitive?.intOrNull?.coerceIn(2, 32) ?: cur.w,
        h = args["h"]?.jsonPrimitive?.intOrNull?.coerceIn(2, 60) ?: cur.h,
        autoHeight = args["autoHeight"]?.jsonPrimitive?.booleanOrNull ?: cur.autoHeight
    )
}

private fun JsonObject.clampInt(key: String, min: Int, max: Int, fallback: Int): Int =
    this[key]?.jsonPrimitive?.intOrNull?.coerceIn(min, max) ?: fallback

private fun applyCardAppearanceEdits(cur: ComponentItem, args: JsonObject): ComponentItem {
    val rawGap = args["containerRowGapDp"]?.jsonPrimitive?.intOrNull
    val rowGap = when {
        rawGap == null -> cur.containerRowGapDp
        rawGap == ROW_GAP_INHERIT -> ROW_GAP_INHERIT
        else -> rawGap.coerceIn(MIN_GRID_GAP_DP, MAX_GRID_GAP_DP)
    }
    var next = cur.copy(
        cornerRadiusDp = args.clampInt("cornerRadiusDp", -1, 32, cur.cornerRadiusDp),
        rotationDeg = args.clampInt("rotationDeg", -180, 180, cur.rotationDeg),
        bgAlphaPercent = args.clampInt("bgAlphaPercent", -1, 100, cur.bgAlphaPercent),
        bgColorHex = if ("bgColorHex" in args) optColorLong("bgColorHex", args.getValue("bgColorHex")) else cur.bgColorHex,
        textColorHex = if ("textColorHex" in args) optColorLong("textColorHex", args.getValue("textColorHex")) else cur.textColorHex,
        textAlphaPercent = args.clampInt("textAlphaPercent", -1, 100, cur.textAlphaPercent),
        containerCompact = args["containerCompact"]?.jsonPrimitive?.booleanOrNull ?: cur.containerCompact,
        containerColumns = args.clampInt("containerColumns", 0, 8, cur.containerColumns),
        containerItemSizeDp = args.clampInt("containerItemSizeDp", 0, 140, cur.containerItemSizeDp),
        containerItemGapDp = args.clampInt("containerItemGapDp", MIN_GRID_GAP_DP, MAX_GRID_GAP_DP, cur.containerItemGapDp),
        containerRowGapDp = rowGap,
        containerItemPaddingVerticalDp = args.clampInt("containerItemPaddingVerticalDp", 0, 48, cur.containerItemPaddingVerticalDp),
        containerIconLabelGapDp = args.clampInt(
            "containerIconLabelGapDp", MIN_ICON_LABEL_GAP_DP, MAX_ICON_LABEL_GAP_DP, cur.containerIconLabelGapDp
        )
    )
    (args["customCardProps"] as? JsonObject)?.let { next = next.copy(customCardPropsJson = it.toString()) }
    ContainerLayoutType.entries.firstOrNull { it.name.equals(str(args, "containerLayout"), ignoreCase = true) }?.let {
        next = next.copy(containerLayout = it)
    }
    com.example.globalminusone.data.AppLaunchMode.entries
        .firstOrNull { it.name.equals(str(args, "appLaunchMode"), ignoreCase = true) }
        ?.takeIf { next.type == ComponentType.APP_ICON }
        ?.let { next = next.copy(appLaunchMode = it) }
    val presName = str(args, "presentationMode")
    LauncherCardPresentationMode.entries.firstOrNull { it.name.equals(presName, ignoreCase = true) }?.let {
        next = withCardPresentationMode(next, it)
    }
    return next
}

private fun execDeleteCard(repo: MinusOneRepository, args: JsonObject): String {
    val cardId = str(args, "cardId").ifBlank { error("缺少 cardId") }
    val pages = repo.state.value.pages
    val actualIdx = pages.indexOfFirst { it.components.findComponent(cardId) != null }
    val boundId = str(args, ARG_RESOLVED_PAGE_ID)
    val requestedIdx = if (boundId.isNotBlank()) {
        SelfAgentUndoAndApprovalSupport.resolveBoundPageIndex(repo, args)
    } else {
        args["pageIndex"]?.jsonPrimitive?.intOrNull
    }
    val pageIdx = if (requestedIdx != null) {
        check(requestedIdx in pages.indices) { "页码越界：pageIndex=$requestedIdx" }
        check(actualIdx == requestedIdx) {
            if (actualIdx >= 0) "卡片「$cardId」不在第 ${requestedIdx + 1} 页，实际位于第 ${actualIdx + 1} 页"
            else "第 ${requestedIdx + 1} 页未找到卡片：$cardId"
        }
        requestedIdx
    } else {
        check(actualIdx in pages.indices) { "未找到卡片：$cardId" }
        actualIdx
    }
    check(repo.removeComponent(pageIdx, cardId)) { "删除卡片失败（布局可能已锁定）" }
    check(repo.state.value.pages.getOrNull(pageIdx)?.components?.findComponent(cardId) == null) {
        "删除卡片后校验未通过：$cardId 仍存在于第 ${pageIdx + 1} 页"
    }
    return "已从第 ${pageIdx + 1} 页移除卡片「$cardId」"
}

private fun execAddPage(repo: MinusOneRepository, args: JsonObject): String {
    val layout = PageLayoutType.entries.firstOrNull { it.name == str(args, "layoutType").uppercase(Locale.ROOT) } ?: PageLayoutType.GRID
    val newIdx = repo.addPage(layout, name = str(args, "title").ifBlank { str(args, "pageName") }, subPanelId = str(args, "subPanelId"))
    check(newIdx >= 0) { "新建页面失败（布局可能已锁定或子面板不存在）" }
    return "已新建第 ${newIdx + 1} 页（${layout.label}）"
}

private fun execAddSubPanel(repo: MinusOneRepository, args: JsonObject): String {
    val name = str(args, "title").ifBlank { "子面板" }
    val inheritGeo = args["inheritGeometry"]?.jsonPrimitive?.booleanOrNull ?: true
    val kind = str(args, "kind").uppercase(Locale.ROOT)
        .let { n -> SubPanelKind.entries.firstOrNull { it.name == n } } ?: SubPanelKind.CARDS
    val layout = PageLayoutType.entries.firstOrNull {
        it.name == str(args, "layoutType").uppercase(Locale.ROOT)
    } ?: PageLayoutType.GRID
    val sp = repo.createSubPanel(name, inheritGeometry = inheritGeo, defaultLayout = layout)
        ?: error("新建子面板失败（布局可能已锁定）")
    if (kind != SubPanelKind.CARDS && !repo.updateSubPanel(sp.id) { it.copy(kind = kind) }) {
        repo.deleteSubPanel(sp.id)
        error("设置子面板类型失败")
    }
    return "已新建子面板「${sp.name}」(ID=${sp.id}, kind=${kind.name})"
}

private fun execUpdateSubPanel(repo: MinusOneRepository, args: JsonObject): String {
    val id = str(args, "subPanelId").ifBlank { str(args, "id") }.ifBlank { error("缺少 subPanelId") }
    val bgHex = args["panelBgColorHex"]?.jsonPrimitive?.let { p ->
        p.longOrNull ?: runCatching { parsePureColorLong(p.content) }.getOrNull() ?: parseRgbHexColor(p.content)
    }
    val kindName = str(args, "kind").uppercase(Locale.ROOT)
    val nextKind = if (kindName.isEmpty()) null else SubPanelKind.entries.firstOrNull { it.name == kindName }
        ?: error("无效子面板类型：$kindName")
    val ok = repo.updateSubPanel(id) { sp ->
        sp.copy(
            name = str(args, "title").ifBlank { sp.name },
            kind = nextKind ?: sp.kind,
            inheritGeometry = args["inheritGeometry"]?.jsonPrimitive?.booleanOrNull ?: sp.inheritGeometry,
            panelWidthPercent = args.clampInt("panelWidthPercent", 30, 100, sp.panelWidthPercent),
            panelHeightPercent = args.clampInt("panelHeightPercent", 30, 100, sp.panelHeightPercent),
            panelHorizontalOffsetPercent = args.clampInt("panelHorizontalOffsetPercent", 0, 50, sp.panelHorizontalOffsetPercent),
            panelVerticalPositionPercent = args.clampInt("panelVerticalPositionPercent", 0, 100, sp.panelVerticalPositionPercent),
            edgeMarginPercent = args.clampInt("edgeMarginPercent", 0, 15, sp.edgeMarginPercent),
            inheritAppearance = args["inheritAppearance"]?.jsonPrimitive?.booleanOrNull ?: sp.inheritAppearance,
            isDarkMode = args["isDarkMode"]?.jsonPrimitive?.booleanOrNull ?: sp.isDarkMode,
            panelBgColorHex = bgHex ?: sp.panelBgColorHex,
            panelBgAlphaPercent = args.clampInt("panelBgAlphaPercent", 0, 100, sp.panelBgAlphaPercent),
            cardCornerRadiusDp = args.clampInt("cardCornerRadiusDp", 0, 32, sp.cardCornerRadiusDp)
        )
    }
    check(ok) { "更新子面板失败：$id" }
    return "已更新子面板「$id」"
}

private fun execUpdatePage(repo: MinusOneRepository, pageIdx: Int, args: JsonObject): String {
    val layout = str(args, "layoutType").uppercase(Locale.ROOT).let { n -> PageLayoutType.entries.firstOrNull { it.name == n } }
    layout?.let { repo.setPageLayoutType(pageIdx, it) }
    applyPageGridProps(repo, pageIdx, args)
    val title = str(args, "title").ifBlank { str(args, "pageName") }
    val fillGaps = args["gridFillGaps"]?.jsonPrimitive?.booleanOrNull
    if (title.isNotBlank() || fillGaps != null) {
        check(
            repo.updatePageConfig(pageIdx) { p ->
                p.copy(name = if (title.isNotBlank()) title.take(24) else p.name, gridFillGaps = fillGaps ?: p.gridFillGaps)
            }
        ) { "更新第 ${pageIdx + 1} 页配置失败" }
    }
    return "已更新第 ${pageIdx + 1} 页排版"
}

private fun applyPageGridProps(repo: MinusOneRepository, pageIdx: Int, args: JsonObject) {
    val cols = args["gridColumns"]?.jsonPrimitive?.intOrNull
    val gap = args["gridItemGapDp"]?.jsonPrimitive?.intOrNull
    val rowGap = args["gridRowGapDp"]?.jsonPrimitive?.intOrNull
    val iconSize = args["gridIconSizeDp"]?.jsonPrimitive?.intOrNull
    val rowCount = args["gridRowCount"]?.jsonPrimitive?.intOrNull
    val autoRows = args["gridAutoRows"]?.jsonPrimitive?.booleanOrNull
    val hasAny = listOf(cols, gap, rowGap, iconSize, rowCount, autoRows).any { it != null }
    if (!hasAny) return
    val rowGapClamped = rowGap?.let { if (it == ROW_GAP_INHERIT) ROW_GAP_INHERIT else it.coerceIn(MIN_GRID_GAP_DP, MAX_GRID_GAP_DP) }
    val ok = repo.updatePageGridStyle(
        pageIdx,
        itemGapDp = gap?.coerceIn(MIN_GRID_GAP_DP, MAX_GRID_GAP_DP),
        columnCount = cols?.coerceIn(0, 12),
        iconSizeDp = iconSize?.coerceIn(0, 192),
        rowGapDp = rowGapClamped,
        rowCount = rowCount?.coerceIn(0, 20),
        autoRows = autoRows
    )
    check(ok) { "更新第 ${pageIdx + 1} 页网格样式失败" }
}

private fun str(obj: JsonObject, key: String): String = obj[key]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
