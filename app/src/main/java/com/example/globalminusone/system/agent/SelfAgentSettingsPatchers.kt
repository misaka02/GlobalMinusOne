package com.example.globalminusone.system.agent

import com.example.globalminusone.data.AdvancedConfig
import com.example.globalminusone.data.BatteryCurrentUnitMode
import com.example.globalminusone.data.GestureAction
import com.example.globalminusone.data.IconClickBehavior
import com.example.globalminusone.data.PageTransition
import com.example.globalminusone.data.ScreenAssistantConfig
import com.example.globalminusone.data.ScreenOcrEngine
import com.example.globalminusone.data.ScreenTranslateEngine
import com.example.globalminusone.data.ShowSideMode
import com.example.globalminusone.data.SuspensionBallConfig
import com.example.globalminusone.data.ThemeConfig
import com.example.globalminusone.data.TraditionalTranslateProvider
import com.example.globalminusone.data.TriggerConfig
import com.example.globalminusone.data.TriggerPosition
import com.example.globalminusone.data.TriggerWay
import com.example.globalminusone.data.policy.PanelOpenPageMode
import com.example.globalminusone.data.policy.TriggerModeProfilePolicy
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.util.Locale

private val THEME_PATCHERS: Map<String, (ThemeConfig, JsonElement) -> ThemeConfig> = mapOf(
    "isDarkMode" to { c, v -> c.copy(isDarkMode = reqBool("isDarkMode", v)) },
    "followSystemDark" to { c, v -> c.copy(followSystemDark = reqBool("followSystemDark", v)) },
    "panelWidthPercent" to { c, v -> c.copy(panelWidthPercent = reqInt("panelWidthPercent", v, 30, 100)) },
    "panelHeightPercent" to { c, v -> c.copy(panelHeightPercent = reqInt("panelHeightPercent", v, 30, 100)) },
    "panelHorizontalOffsetPercent" to { c, v -> c.copy(panelHorizontalOffsetPercent = reqInt("panelHorizontalOffsetPercent", v, 0, 50)) },
    "panelVerticalPositionPercent" to { c, v -> c.copy(panelVerticalPositionPercent = reqInt("panelVerticalPositionPercent", v, 0, 100)) },
    "maskAlphaPercent" to { c, v -> c.copy(maskAlphaPercent = reqInt("maskAlphaPercent", v, 0, 100)) },
    "pageTransition" to { c, v -> c.copy(pageTransition = reqEnum("pageTransition", v, PageTransition.entries)) },
    "animationDurationMs" to { c, v -> c.copy(animationDurationMs = reqInt("animationDurationMs", v, 80, 600)) },
    "backgroundBlurRadius" to { c, v -> c.copy(backgroundBlurRadius = reqInt("backgroundBlurRadius", v, 0, 60)) },
    "cardBackground" to { c, v -> c.copy(cardBackground = reqBool("cardBackground", v)) },
    "cardCornerRadiusDp" to { c, v -> c.copy(cardCornerRadiusDp = reqInt("cardCornerRadiusDp", v, 0, 32)) },
    "cardSpacingDp" to { c, v -> c.copy(cardSpacingDp = reqInt("cardSpacingDp", v, -24, 32)) },
    "cardBgAlphaPercent" to { c, v -> c.copy(cardBgAlphaPercent = reqInt("cardBgAlphaPercent", v, 0, 100)) },
    "dockBgAlphaPercent" to { c, v -> c.copy(dockBgAlphaPercent = reqInt("dockBgAlphaPercent", v, 0, 100)) },
    "coverStatusBar" to { c, v -> c.copy(coverStatusBar = reqBool("coverStatusBar", v)) }
)

private val TRIGGER_PATCHERS: Map<String, (TriggerConfig, JsonElement) -> TriggerConfig> = mapOf(
    "serviceEnabled" to { c, v -> c.copy(serviceEnabled = reqBool("serviceEnabled", v)) },
    "triggerWay" to { c, v -> TriggerModeProfilePolicy.switchTriggerWay(c, reqEnum("triggerWay", v, TriggerWay.entries)) },
    "triggerPosition" to { c, v -> c.withPosition(reqEnum("triggerPosition", v, TriggerPosition.entries)) },
    "defaultShowSide" to { c, v -> c.copy(defaultShowSide = reqEnum("defaultShowSide", v, ShowSideMode.entries)) },
    "touchWidthPercent" to { c, v -> c.withTouchGeometry(widthPercent = reqInt("touchWidthPercent", v, 1, 20)) },
    "touchHeightPercent" to { c, v -> c.withTouchGeometry(heightPercent = reqInt("touchHeightPercent", v, 5, 100)) },
    "touchOffsetPercent" to { c, v -> c.withTouchGeometry(offsetPercent = reqInt("touchOffsetPercent", v, 0, 100)) },
    "touchVisible" to { c, v -> c.copy(touchVisible = reqBool("touchVisible", v)) },
    "touchAlpha" to { c, v -> c.copy(touchAlpha = reqFloat("touchAlpha", v, 0f, 1f)) },
    "vibrate" to { c, v -> val on = reqBool("vibrate", v); c.copy(vibrate = on, vibrateOnTrigger = on) },
    "useSystemVibrate" to { c, v -> c.copy(useSystemVibrate = reqBool("useSystemVibrate", v)) },
    "avoidInputMethod" to { c, v -> c.copy(avoidInputMethod = reqBool("avoidInputMethod", v)) },
    "minimumSwipeDistanceDp" to { c, v -> c.copy(minimumSwipeDistanceDp = reqInt("minimumSwipeDistanceDp", v, 12, 140)) },
    "autoStartOnBoot" to { c, v -> c.copy(autoStartOnBoot = reqBool("autoStartOnBoot", v)) },
    "singleTapAction" to { c, v -> c.copy(singleTapAction = reqEnum("singleTapAction", v, GestureAction.entries)) },
    "doubleTapAction" to { c, v -> c.copy(doubleTapAction = reqEnum("doubleTapAction", v, GestureAction.entries)) },
    "longPressAction" to { c, v -> c.copy(longPressAction = reqEnum("longPressAction", v, GestureAction.entries)) },
    "swipeUpAction" to { c, v -> c.copy(swipeUpAction = reqEnum("swipeUpAction", v, GestureAction.entries)) },
    "swipeDownAction" to { c, v -> c.copy(swipeDownAction = reqEnum("swipeDownAction", v, GestureAction.entries)) },
    "swipeLeftAction" to { c, v -> c.copy(swipeLeftAction = reqEnum("swipeLeftAction", v, GestureAction.entries)) },
    "swipeRightAction" to { c, v -> c.copy(swipeRightAction = reqEnum("swipeRightAction", v, GestureAction.entries)) }
)

private val BALL_PATCHERS: Map<String, (SuspensionBallConfig, JsonElement) -> SuspensionBallConfig> = mapOf(
    "radiusDp" to { c, v -> c.copy(radiusDp = reqInt("radiusDp", v, 12, 44)) },
    "alpha" to { c, v -> c.copy(alpha = reqFloat("alpha", v, 0.15f, 1f)) },
    "breatheMode" to { c, v -> c.copy(breatheMode = reqBool("breatheMode", v)) },
    "autoFadeSeconds" to { c, v -> c.copy(autoFadeSeconds = reqInt("autoFadeSeconds", v, 0, 30)) },
    "mouseMode" to { c, v -> c.copy(mouseMode = reqBool("mouseMode", v)) },
    "snapToEdge" to { c, v -> c.copy(snapToEdge = reqBool("snapToEdge", v)) },
    "positionLocked" to { c, v -> c.copy(positionLocked = reqBool("positionLocked", v)) },
    "singleTapAction" to { c, v -> c.copy(singleTapAction = reqEnum("singleTapAction", v, GestureAction.entries)) },
    "doubleTapAction" to { c, v -> c.copy(doubleTapAction = reqEnum("doubleTapAction", v, GestureAction.entries)) },
    "longPressAction" to { c, v -> c.copy(longPressAction = reqEnum("longPressAction", v, GestureAction.entries)) }
)

private val ADVANCED_PATCHERS: Map<String, (AdvancedConfig, JsonElement) -> AdvancedConfig> = mapOf(
    "iconClickBehavior" to { c, v -> c.copy(iconClickBehavior = reqEnum("iconClickBehavior", v, IconClickBehavior.entries)) },
    "autoCloseInLandscape" to { c, v -> c.copy(autoCloseInLandscape = reqBool("autoCloseInLandscape", v)) },
    "autoCloseOnWidgetClick" to { c, v -> c.copy(autoCloseOnWidgetClick = reqBool("autoCloseOnWidgetClick", v)) },
    "layoutLocked" to { c, v -> c.copy(layoutLocked = reqBool("layoutLocked", v)) },
    "settingsDarkMode" to { c, v -> c.copy(settingsDarkMode = reqBool("settingsDarkMode", v)) },
    "settingsFollowSystemTheme" to { c, v -> c.copy(settingsFollowSystemTheme = reqBool("settingsFollowSystemTheme", v)) },
    "rootModeEnabled" to { c, v -> c.copy(rootModeEnabled = reqBool("rootModeEnabled", v)) },
    "autoJumpAccessibility" to { c, v -> c.copy(autoJumpAccessibility = reqBool("autoJumpAccessibility", v)) },
    "highestOverlayLevel" to { c, v -> c.copy(highestOverlayLevel = reqBool("highestOverlayLevel", v)) },
    "eyeProtectionEnabled" to { c, v -> c.copy(eyeProtectionEnabled = reqBool("eyeProtectionEnabled", v)) },
    "autoCopyVerificationCode" to { c, v -> c.copy(autoCopyVerificationCode = reqBool("autoCopyVerificationCode", v)) },
    "panelOpenPageMode" to { c, v -> c.copy(panelOpenPageMode = reqEnum("panelOpenPageMode", v, PanelOpenPageMode.entries)) },
    "lockedOpenPageId" to { c, v -> c.copy(lockedOpenPageId = v.jsonPrimitive.contentOrNull?.trim().orEmpty()) },
    "widgetSafeMode" to { c, v -> c.copy(widgetSafeMode = reqBool("widgetSafeMode", v)) },
    "batteryCurrentUnitMode" to { c, v ->
        c.copy(batteryCurrentUnitMode = reqEnum("batteryCurrentUnitMode", v, BatteryCurrentUnitMode.entries))
    },
    "accessibilityKeepAliveEnabled" to { c, v -> reqBool("accessibilityKeepAliveEnabled", v); c }
)

private val SA_PATCHERS: Map<String, (ScreenAssistantConfig, JsonElement) -> ScreenAssistantConfig> = mapOf(
    "ocrEngine" to { c, v -> c.copy(ocrEngine = reqEnum("ocrEngine", v, ScreenOcrEngine.entries)) },
    "translateEngine" to { c, v -> c.copy(translateEngine = reqEnum("translateEngine", v, ScreenTranslateEngine.entries)) },
    "traditionalProvider" to { c, v ->
        c.copy(traditionalProvider = reqEnum("traditionalProvider", v, TraditionalTranslateProvider.entries))
    },
    "targetLanguage" to { c, v ->
        val lang = v.jsonPrimitive.contentOrNull?.trim().orEmpty()
        require(lang.isNotEmpty()) { "targetLanguage 不能为空" }
        c.copy(targetLanguage = lang)
    },
    "usePrivilegedCapture" to { c, v -> c.copy(usePrivilegedCapture = reqBool("usePrivilegedCapture", v)) },
    "extractSubImagesEnabled" to { c, v -> c.copy(extractSubImagesEnabled = reqBool("extractSubImagesEnabled", v)) },
    "breenoAutoFallbackToBuiltin" to { c, v -> c.copy(breenoAutoFallbackToBuiltin = reqBool("breenoAutoFallbackToBuiltin", v)) },
    "breenoUsePrivilegedShell" to { c, v -> c.copy(breenoUsePrivilegedShell = reqBool("breenoUsePrivilegedShell", v)) }
)

internal fun applyThemePatch(base: ThemeConfig, patch: JsonObject): ThemeConfig =
    applyTablePatch("theme", base, patch, THEME_PATCHERS)

internal fun applyTriggerPatch(base: TriggerConfig, patch: JsonObject): TriggerConfig {
    var cur = base
    patch["triggerWay"]?.let { wayEl ->
        cur = TRIGGER_PATCHERS.getValue("triggerWay")(cur, wayEl)
    }
    patch.forEach { (k, v) ->
        if (k == "triggerWay") return@forEach
        val handler = TRIGGER_PATCHERS[k] ?: error("trigger 分区不支持的键名：$k")
        cur = handler(cur, v)
    }
    return TriggerModeProfilePolicy.syncActiveProfile(cur)
}

internal fun applyBallPatch(base: SuspensionBallConfig, patch: JsonObject): SuspensionBallConfig =
    applyTablePatch("ball", base, patch, BALL_PATCHERS)

internal fun applyAdvancedPatch(base: AdvancedConfig, patch: JsonObject): AdvancedConfig =
    applyTablePatch("advanced", base, patch, ADVANCED_PATCHERS)

internal fun applyScreenAssistantPatch(base: ScreenAssistantConfig, patch: JsonObject): ScreenAssistantConfig =
    applyTablePatch("screen_assistant", base, patch, SA_PATCHERS)

private fun <T> applyTablePatch(section: String, base: T, patch: JsonObject, handlers: Map<String, (T, JsonElement) -> T>): T {
    var cur = base
    patch.forEach { (k, v) ->
        val handler = handlers[k] ?: error("$section 分区不支持的键名：$k")
        cur = handler(cur, v)
    }
    return cur
}

private fun reqBool(key: String, el: JsonElement): Boolean =
    (el as? JsonPrimitive)?.booleanOrNull ?: error("$key 需为布尔值 true/false")

private fun reqInt(key: String, el: JsonElement, min: Int, max: Int): Int {
    val v = (el as? JsonPrimitive)?.intOrNull ?: error("$key 需为整数")
    require(v in min..max) { "$key 超出合法范围 $min..$max（实际=$v）" }
    return v
}

private fun reqFloat(key: String, el: JsonElement, min: Float, max: Float): Float {
    val v = (el as? JsonPrimitive)?.floatOrNull ?: error("$key 需为数值")
    require(v.isFinite() && v in min..max) { "$key 超出合法范围 $min..$max" }
    return v
}

private fun <T : Enum<T>> reqEnum(key: String, el: JsonElement, values: List<T>): T {
    val raw = (el as? JsonPrimitive)?.contentOrNull?.trim()?.uppercase(Locale.ROOT) ?: error("$key 需为枚举字符串")
    return values.firstOrNull { it.name == raw }
        ?: error("$key 无效枚举值：$raw，可选 ${values.joinToString("/") { it.name }}")
}
