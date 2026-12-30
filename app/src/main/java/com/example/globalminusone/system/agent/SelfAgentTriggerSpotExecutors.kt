package com.example.globalminusone.system.agent

import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.GestureAction
import com.example.globalminusone.data.LandscapeTriggerBehavior
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.PANEL_EDGE_MARGIN_PERCENT_MAX
import com.example.globalminusone.data.PANEL_EDGE_MARGIN_PERCENT_MIN
import com.example.globalminusone.data.PANEL_HEIGHT_PERCENT_MAX
import com.example.globalminusone.data.PANEL_HEIGHT_PERCENT_MIN
import com.example.globalminusone.data.PANEL_HORIZONTAL_OFFSET_PERCENT_MAX
import com.example.globalminusone.data.PANEL_HORIZONTAL_OFFSET_PERCENT_MIN
import com.example.globalminusone.data.PANEL_VERTICAL_POSITION_PERCENT_MAX
import com.example.globalminusone.data.PANEL_VERTICAL_POSITION_PERCENT_MIN
import com.example.globalminusone.data.PANEL_WIDTH_PERCENT_MAX
import com.example.globalminusone.data.PANEL_WIDTH_PERCENT_MIN
import com.example.globalminusone.data.PageLayoutType
import com.example.globalminusone.data.ShowSideMode
import com.example.globalminusone.data.TriggerPosition
import com.example.globalminusone.data.TriggerWay
import com.example.globalminusone.data.addTriggerSpot
import com.example.globalminusone.data.createIndependentPanel
import com.example.globalminusone.data.operations.SubPanelConfig
import com.example.globalminusone.data.operations.SubPanelKind
import com.example.globalminusone.data.policy.PanelOpenPageMode
import com.example.globalminusone.data.policy.TriggerSpotBindingMode
import com.example.globalminusone.data.policy.TriggerSpotConfig
import com.example.globalminusone.data.policy.TriggerSpotType
import com.example.globalminusone.data.policy.parseRgbHexColor
import com.example.globalminusone.data.removeTriggerSpot
import com.example.globalminusone.data.updateSubPanelTheme
import com.example.globalminusone.data.updateTriggerSpot
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

internal object SelfAgentTriggerSpotExecutors {
    fun execAddTriggerSpot(repo: MinusOneRepository, args: JsonObject): String {
        val base = buildTriggerSpotFromArgs(args)
        check(repo.addTriggerSpot(base)) { "添加呼出口失败（可能已达到 8 个上限或布局已锁定）" }
        return "已添加呼出口「${base.name}」(${base.spotType.label}, ${base.edge.label})"
    }

    private fun buildTriggerSpotFromArgs(args: JsonObject): TriggerSpotConfig {
        val spotType = parseEnum<TriggerSpotType>(str(args, "spotType")) ?: TriggerSpotType.EDGE_BAR
        val rawEdge = parseEnum<TriggerPosition>(str(args, "edge")) ?: TriggerPosition.LEFT
        val edge = if (rawEdge == TriggerPosition.BOTH) TriggerPosition.LEFT else rawEdge
        val anchorMode = parseEnum<ShowSideMode>(str(args, "openAnchorMode")) ?: defaultAnchorFor(edge)
        val binding = parseEnum<TriggerSpotBindingMode>(str(args, "bindingMode"))
            ?: TriggerSpotBindingMode.SHARED_MAIN
        val isBottom = edge == TriggerPosition.BOTTOM && spotType == TriggerSpotType.EDGE_BAR
        val way = if (spotType == TriggerSpotType.FLOATING_BALL) TriggerWay.SUSPENSION_BALL else TriggerWay.SLIDE
        return TriggerSpotConfig(
            name = str(args, "title").ifBlank { "${edge.label}呼出口" },
            enabled = boolArg(args, "enabled") ?: true,
            spotType = spotType,
            edge = edge,
            triggerWay = way,
            touchWidthPercent = clampInt(args, "touchWidthPercent", 1, 20, 3),
            touchHeightPercent = clampInt(args, "touchHeightPercent", 5, 100, if (isBottom) 22 else 15),
            touchOffsetPercent = clampInt(args, "touchOffsetPercent", 0, 100, if (isBottom) 85 else 70),
            swipeUpAction = if (isBottom) GestureAction.BOTTOM_OPEN_NOS else GestureAction.NONE,
            openAnchorMode = anchorMode,
            bindingMode = binding,
            boundSubPanelId = str(args, "subPanelId")
        )
    }

    fun execUpdateSubPanel(repo: MinusOneRepository, args: JsonObject): String {
        val id = str(args, "subPanelId").ifBlank { str(args, "id") }.ifBlank { error("缺少 subPanelId") }
        val nextKind = str(args, "kind").takeIf { it.isNotEmpty() }?.let {
            parseEnum<SubPanelKind>(it) ?: error("无效子面板类型：$it")
        }
        val nextOpenMode = str(args, "openPageMode").takeIf { it.isNotEmpty() }?.let {
            parseEnum<PanelOpenPageMode>(it) ?: error("无效启动页模式：$it")
        }
        val lockedPageId = if ("lockedOpenPageId" in args) str(args, "lockedOpenPageId") else null
        val enableThemeOverride = boolArg(args, "enableFullThemeOverride")
        val ok = repo.updateSubPanel(id) { sp ->
            patchSubPanelConfig(sp, args, nextKind, nextOpenMode, lockedPageId, enableThemeOverride)
        }
        if (ok && enableThemeOverride == true) repo.updateSubPanelTheme(id) { it }
        check(ok) { "更新子面板失败：$id" }
        return "已更新子面板「$id」"
    }

    private fun patchSubPanelConfig(
        sp: SubPanelConfig,
        args: JsonObject,
        nextKind: SubPanelKind?,
        nextOpenMode: PanelOpenPageMode?,
        lockedPageId: String?,
        enableThemeOverride: Boolean?
    ): SubPanelConfig {
        val bgHex = (args["panelBgColorHex"] as? JsonPrimitive)?.let { p ->
            p.longOrNull ?: runCatchingCancellable { parsePureColorLong(p.content) }.getOrNull() ?: parseRgbHexColor(p.content)
        }
        return sp.copy(
            name = str(args, "title").ifBlank { sp.name },
            kind = nextKind ?: sp.kind,
            inheritGeometry = boolArg(args, "inheritGeometry") ?: sp.inheritGeometry,
            panelWidthPercent = clampInt(args, "panelWidthPercent", PANEL_WIDTH_PERCENT_MIN, PANEL_WIDTH_PERCENT_MAX, sp.panelWidthPercent),
            panelHeightPercent = clampInt(args, "panelHeightPercent", PANEL_HEIGHT_PERCENT_MIN, PANEL_HEIGHT_PERCENT_MAX, sp.panelHeightPercent),
            panelHorizontalOffsetPercent = clampInt(
                args, "panelHorizontalOffsetPercent",
                PANEL_HORIZONTAL_OFFSET_PERCENT_MIN, PANEL_HORIZONTAL_OFFSET_PERCENT_MAX,
                sp.panelHorizontalOffsetPercent
            ),
            panelVerticalPositionPercent = clampInt(
                args, "panelVerticalPositionPercent",
                PANEL_VERTICAL_POSITION_PERCENT_MIN, PANEL_VERTICAL_POSITION_PERCENT_MAX,
                sp.panelVerticalPositionPercent
            ),
            edgeMarginPercent = clampInt(
                args, "edgeMarginPercent",
                PANEL_EDGE_MARGIN_PERCENT_MIN, PANEL_EDGE_MARGIN_PERCENT_MAX,
                sp.edgeMarginPercent
            ),
            inheritAppearance = boolArg(args, "inheritAppearance") ?: sp.inheritAppearance,
            isDarkMode = boolArg(args, "isDarkMode") ?: sp.isDarkMode,
            panelBgColorHex = bgHex ?: sp.panelBgColorHex,
            panelBgAlphaPercent = clampInt(args, "panelBgAlphaPercent", 0, 100, sp.panelBgAlphaPercent),
            cardCornerRadiusDp = clampInt(args, "cardCornerRadiusDp", 0, 32, sp.cardCornerRadiusDp),
            openPageMode = nextOpenMode ?: sp.openPageMode,
            lockedOpenPageId = lockedPageId ?: sp.lockedOpenPageId,
            themeOverride = if (enableThemeOverride == false) null else sp.themeOverride
        )
    }

    private fun defaultAnchorFor(edge: TriggerPosition): ShowSideMode =
        if (edge == TriggerPosition.BOTTOM) ShowSideMode.BOTTOM else ShowSideMode.FOLLOW_TRIGGER

    private fun clampInt(obj: JsonObject, key: String, minVal: Int, maxVal: Int, fallback: Int): Int =
        (intArg(obj, key) ?: fallback).coerceIn(minVal, maxVal)

    private fun boolArg(obj: JsonObject, key: String): Boolean? =
        (obj[key] as? JsonPrimitive)?.booleanOrNull

    fun execUpdateTriggerSpot(repo: MinusOneRepository, args: JsonObject): String {
        val spotId = str(args, "spotId").ifBlank { str(args, "id") }.ifBlank { error("缺少 spotId") }
        val ok = repo.updateTriggerSpot(spotId) { cur ->
            val nextEdge = parseEnum<TriggerPosition>(str(args, "edge"))
                ?.takeUnless { it == TriggerPosition.BOTH } ?: cur.edge
            val nextAnchor = parseEnum<ShowSideMode>(str(args, "openAnchorMode")) ?: cur.openAnchorMode
            val nextBinding = parseEnum<TriggerSpotBindingMode>(str(args, "bindingMode")) ?: cur.bindingMode
            val nextLandscape = parseEnum<LandscapeTriggerBehavior>(str(args, "landscapeBehavior"))
                ?: cur.landscapeBehavior
            cur.copy(
                name = str(args, "title").ifBlank { cur.name },
                enabled = (args["enabled"] as? JsonPrimitive)?.booleanOrNull ?: cur.enabled,
                edge = nextEdge,
                touchWidthPercent = (intArg(args, "touchWidthPercent") ?: cur.touchWidthPercent).coerceIn(1, 20),
                touchHeightPercent = (intArg(args, "touchHeightPercent") ?: cur.touchHeightPercent).coerceIn(5, 100),
                touchOffsetPercent = (intArg(args, "touchOffsetPercent") ?: cur.touchOffsetPercent).coerceIn(0, 100),
                openAnchorMode = nextAnchor,
                landscapeBehavior = nextLandscape,
                bindingMode = nextBinding,
                boundSubPanelId = str(args, "subPanelId").ifBlank { cur.boundSubPanelId }
            )
        }
        check(ok) { "更新呼出口失败：未找到 $spotId 或布局已锁定" }
        return "已更新呼出口「$spotId」"
    }

    fun execRemoveTriggerSpot(repo: MinusOneRepository, args: JsonObject): String {
        val spotId = str(args, "spotId").ifBlank { str(args, "id") }.ifBlank { error("缺少 spotId") }
        check(repo.removeTriggerSpot(spotId)) { "移除呼出口失败：未找到 $spotId 或布局已锁定" }
        return "已移除呼出口「$spotId」"
    }

    fun execCreateIndependentPanel(repo: MinusOneRepository, args: JsonObject): String {
        val name = str(args, "title").ifBlank { "独立面板" }
        val clonePages = (args["cloneMainPages"] as? JsonPrimitive)?.booleanOrNull ?: false
        val cloneTheme = (args["cloneMainTheme"] as? JsonPrimitive)?.booleanOrNull ?: false
        val layout = parseEnum<PageLayoutType>(str(args, "layoutType")) ?: PageLayoutType.GRID
        val created = repo.createIndependentPanel(name, clonePages, cloneTheme, layout)
            ?: error("创建独立面板失败（布局已锁定或数量已达上限）")
        val bindSpotId = str(args, "spotId")
        if (bindSpotId.isNotBlank()) {
            repo.updateTriggerSpot(bindSpotId) {
                it.copy(bindingMode = TriggerSpotBindingMode.INDEPENDENT_PANEL, boundSubPanelId = created.id)
            }
        }
        return "已创建等效主面板独立配置「${created.name}」(subPanelId=${created.id})"
    }

    private inline fun <reified T : Enum<T>> parseEnum(raw: String): T? =
        if (raw.isBlank()) null else enumValues<T>().firstOrNull { it.name.equals(raw, ignoreCase = true) }

    private fun str(obj: JsonObject, key: String): String =
        (obj[key] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()

    private fun intArg(obj: JsonObject, key: String): Int? =
        (obj[key] as? JsonPrimitive)?.intOrNull
}
