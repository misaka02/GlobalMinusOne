package com.example.globalminusone.system.agent

import android.content.Context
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
import com.example.globalminusone.data.backup.INDEPENDENT_BROWSER_PREFS_NAME
import com.example.globalminusone.data.backup.WebDavAutoSyncCoordinator
import com.example.globalminusone.data.policy.PanelOpenPageMode
import com.example.globalminusone.data.policy.SuspensionBallInteractionMode
import com.example.globalminusone.data.policy.TriggerModeProfilePolicy
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.Locale

private class PatchRule(
    val kind: Char,
    val min: Float = 0f,
    val max: Float = 0f,
    val enums: List<Enum<*>>? = null
)

private val RULE_BOOL = PatchRule('B')
private val RULE_COLOR = PatchRule('C')
private val RULE_OPT_COLOR = PatchRule('O')
private val RULE_STR = PatchRule('S')
private val RULE_NONEMPTY = PatchRule('N')
private val RULE_GESTURE = PatchRule('E', enums = GestureAction.entries)
private val ALLOWED_SEARCH_ENGINES = setOf("BAIDU", "BING", "GOOGLE", "DUCKDUCKGO", "GITHUB")
private val patchJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }

private val THEME_RULES = mapOf(
    "isDarkMode" to RULE_BOOL,
    "followSystemDark" to RULE_BOOL,
    "panelWidthPercent" to PatchRule('I', 30f, 100f),
    "panelHeightPercent" to PatchRule('I', 30f, 100f),
    "panelHorizontalOffsetPercent" to PatchRule('I', 0f, 50f),
    "panelVerticalPositionPercent" to PatchRule('I', 0f, 100f),
    "edgeMarginPercent" to PatchRule('I', 0f, 15f),
    "maskColorHex" to RULE_COLOR,
    "maskAlphaPercent" to PatchRule('I', 0f, 100f),
    "pageTransition" to PatchRule('E', enums = PageTransition.entries),
    "animationDurationMs" to PatchRule('I', 80f, 600f),
    "backgroundBlurRadius" to PatchRule('I', 0f, 60f),
    "cardBackground" to RULE_BOOL,
    "cardCornerRadiusDp" to PatchRule('I', 0f, 32f),
    "cardSpacingDp" to PatchRule('I', -24f, 32f),
    "panelBgColorHex" to RULE_COLOR,
    "panelBgAlphaPercent" to PatchRule('I', 0f, 100f),
    "dockBgColorHex" to RULE_OPT_COLOR,
    "dockBgAlphaPercent" to PatchRule('I', 0f, 100f),
    "dockCornerRadiusDp" to PatchRule('I', 0f, 36f),
    "defaultCardBgColorHex" to RULE_COLOR,
    "cardBgAlphaPercent" to PatchRule('I', 0f, 100f),
    "defaultTextColorHex" to RULE_COLOR,
    "textAlphaPercent" to PatchRule('I', 0f, 100f),
    "titleColorHex" to RULE_OPT_COLOR,
    "titleAlphaPercent" to PatchRule('I', 0f, 100f),
    "accentColorHex" to RULE_COLOR,
    "bgImageAlpha" to PatchRule('F', 0f, 1f),
    "coverStatusBar" to RULE_BOOL
)

private val TRIGGER_RULES = mapOf(
    "serviceEnabled" to RULE_BOOL,
    "triggerWay" to PatchRule('E', enums = TriggerWay.entries),
    "triggerPosition" to PatchRule('E', enums = TriggerPosition.entries),
    "defaultShowSide" to PatchRule('E', enums = ShowSideMode.entries),
    "touchWidthPercent" to PatchRule('I', 1f, 20f),
    "touchHeightPercent" to PatchRule('I', 5f, 100f),
    "touchOffsetPercent" to PatchRule('I', 0f, 100f),
    "touchVisible" to RULE_BOOL,
    "touchAlpha" to PatchRule('F', 0f, 1f),
    "touchColorHex" to RULE_COLOR,
    "vibrate" to RULE_BOOL,
    "useSystemVibrate" to RULE_BOOL,
    "avoidInputMethod" to RULE_BOOL,
    "minimumSwipeDistanceDp" to PatchRule('I', 12f, 140f),
    "secondSlideTimeoutMs" to PatchRule('I', 400f, 4000f),
    "sidePullHorizontalOffsetDp" to PatchRule('I', -1f, 120f),
    "hideInLandscape" to RULE_BOOL,
    "autoStartOnBoot" to RULE_BOOL,
    "singleTapAction" to RULE_GESTURE,
    "doubleTapAction" to RULE_GESTURE,
    "longPressAction" to RULE_GESTURE,
    "swipeUpAction" to RULE_GESTURE,
    "swipeDownAction" to RULE_GESTURE,
    "swipeLeftAction" to RULE_GESTURE,
    "swipeRightAction" to RULE_GESTURE
)

private val BALL_RULES = mapOf(
    "radiusDp" to PatchRule('I', 12f, 44f),
    "alpha" to PatchRule('F', 0.15f, 1f),
    "breatheMode" to RULE_BOOL,
    "breatheFrequencySeconds" to PatchRule('I', 1f, 10f),
    "autoFadeSeconds" to PatchRule('I', 0f, 30f),
    "mouseMode" to RULE_BOOL,
    "mouseSpeed" to RULE_STR,
    "mouseRange" to PatchRule('I', 10f, 120f),
    "posXPercent" to PatchRule('F', 0.02f, 0.98f),
    "posYPercent" to PatchRule('F', 0.02f, 0.98f),
    "snapToEdge" to RULE_BOOL,
    "showIcon" to RULE_BOOL,
    "defaultShowSide" to PatchRule('E', enums = ShowSideMode.entries),
    "vibrate" to RULE_BOOL,
    "useSystemVibrate" to RULE_BOOL,
    "interactionMode" to PatchRule('E', enums = SuspensionBallInteractionMode.entries),
    "positionLocked" to RULE_BOOL,
    "singleTapAction" to RULE_GESTURE,
    "doubleTapAction" to RULE_GESTURE,
    "longPressAction" to RULE_GESTURE,
    "swipeUpAction" to RULE_GESTURE,
    "swipeDownAction" to RULE_GESTURE,
    "swipeLeftAction" to RULE_GESTURE,
    "swipeRightAction" to RULE_GESTURE
)

private val ADVANCED_RULES = mapOf(
    "iconClickBehavior" to PatchRule('E', enums = IconClickBehavior.entries),
    "autoCloseInLandscape" to RULE_BOOL,
    "autoCloseOnWidgetClick" to RULE_BOOL,
    "autoStartOnBoot" to RULE_BOOL,
    "gridColumns" to PatchRule('I', 8f, 64f),
    "heightUnitDp" to PatchRule('I', 0f, 48f),
    "layoutLocked" to RULE_BOOL,
    "settingsDarkMode" to RULE_BOOL,
    "settingsFollowSystemTheme" to RULE_BOOL,
    "rootModeEnabled" to RULE_BOOL,
    "autoJumpAccessibility" to RULE_BOOL,
    "highestOverlayLevel" to RULE_BOOL,
    "eyeProtectionEnabled" to RULE_BOOL,
    "eyeProtectionColorHex" to RULE_COLOR,
    "autoCopyVerificationCode" to RULE_BOOL,
    "panelOpenPageMode" to PatchRule('E', enums = PanelOpenPageMode.entries),
    "lockedOpenPageId" to RULE_STR,
    "widgetSafeMode" to RULE_BOOL,
    "batteryCurrentUnitMode" to PatchRule('E', enums = BatteryCurrentUnitMode.entries),
    "accessibilityKeepAliveEnabled" to RULE_BOOL
)

private val SA_RULES = mapOf(
    "ocrEngine" to PatchRule('E', enums = ScreenOcrEngine.entries),
    "translateEngine" to PatchRule('E', enums = ScreenTranslateEngine.entries),
    "traditionalProvider" to PatchRule('E', enums = TraditionalTranslateProvider.entries),
    "targetLanguage" to RULE_NONEMPTY,
    "usePrivilegedCapture" to RULE_BOOL,
    "extractSubImagesEnabled" to RULE_BOOL,
    "breenoAutoFallbackToBuiltin" to RULE_BOOL,
    "breenoUsePrivilegedShell" to RULE_BOOL
)

internal fun applyThemePatch(base: ThemeConfig, patch: JsonObject): ThemeConfig =
    applyRulePatch("theme", base, patch, THEME_RULES, ThemeConfig.serializer())

internal fun applyTriggerPatch(base: TriggerConfig, patch: JsonObject): TriggerConfig {
    var cur = base
    patch["triggerWay"]?.let { wayEl ->
        val way = reqEnum("triggerWay", wayEl, TriggerWay.entries)
        cur = TriggerModeProfilePolicy.switchTriggerWay(cur, way)
    }
    val remaining = JsonObject(patch.filterKeys { it != "triggerWay" })
    if (remaining.isNotEmpty()) cur = applyRulePatch("trigger", cur, remaining, TRIGGER_RULES, TriggerConfig.serializer())
    if ("triggerPosition" in patch) cur = cur.withPosition(cur.triggerPosition)
    if (listOf("touchWidthPercent", "touchHeightPercent", "touchOffsetPercent").any { it in patch }) {
        cur = cur.withTouchGeometry(cur.touchOffsetPercent, cur.touchHeightPercent, cur.touchWidthPercent)
    }
    if ("vibrate" in patch) cur = cur.copy(vibrateOnTrigger = cur.vibrate)
    return TriggerModeProfilePolicy.syncActiveProfile(cur)
}

internal fun applyBallPatch(base: SuspensionBallConfig, patch: JsonObject): SuspensionBallConfig {
    val updated = applyRulePatch("ball", base, patch, BALL_RULES, SuspensionBallConfig.serializer())
    return if ("mouseSpeed" in patch && updated.mouseSpeed.isBlank()) updated.copy(mouseSpeed = "一般") else updated
}

internal fun applyAdvancedPatch(base: AdvancedConfig, patch: JsonObject): AdvancedConfig =
    applyRulePatch(
        "advanced", base, patch, ADVANCED_RULES, AdvancedConfig.serializer(),
        skipKeys = setOf("accessibilityKeepAliveEnabled")
    )

internal fun applyScreenAssistantPatch(base: ScreenAssistantConfig, patch: JsonObject): ScreenAssistantConfig =
    applyRulePatch("screen_assistant", base, patch, SA_RULES, ScreenAssistantConfig.serializer())

internal fun validateBrowserPatch(patch: JsonObject) {
    patch.forEach { (k, v) ->
        when (k) {
            "searchEngine" -> {
                val name = (v as? JsonPrimitive)?.contentOrNull?.trim()?.uppercase(Locale.ROOT)
                    ?: error("searchEngine 需为字符串")
                require(name in ALLOWED_SEARCH_ENGINES) {
                    "不支持的搜索引擎：$name，可选 ${ALLOWED_SEARCH_ENGINES.joinToString("/")}"
                }
            }
            "nightMode", "adBlock", "bottomAddressBar", "noImageMode" -> reqBool(k, v)
            "readerFontSp" -> reqInt(k, v, 12, 32)
            else -> error("browser 分区不支持的键名：$k")
        }
    }
}

internal fun applyBrowserPatch(context: Context?, patch: JsonObject): Boolean {
    val ctx = context ?: error("缺少 Context")
    validateBrowserPatch(patch)
    val ed = ctx.getSharedPreferences(INDEPENDENT_BROWSER_PREFS_NAME, Context.MODE_PRIVATE).edit()
    patch.forEach { (k, v) ->
        when (k) {
            "searchEngine" -> ed.putString("search_engine", v.jsonPrimitive.contentOrNull?.trim()?.uppercase(Locale.ROOT))
            "nightMode" -> ed.putBoolean("night_mode", reqBool(k, v))
            "adBlock" -> ed.putBoolean("ad_block", reqBool(k, v))
            "bottomAddressBar" -> ed.putBoolean("bottom_bar", reqBool(k, v))
            "noImageMode" -> ed.putBoolean("no_image", reqBool(k, v))
            "readerFontSp" -> ed.putInt("reader_font_sp", reqInt(k, v, 12, 32))
        }
    }
    ed.apply()
    WebDavAutoSyncCoordinator.onExternalDataCommitted(ctx, replacePending = false)
    return true
}

internal fun parsePureColorLong(raw: String): Long {
    val clean = raw.trim().removePrefix("#").removePrefix("0x").removePrefix("0X")
    require(clean.length == 6 || clean.length == 8) { "颜色长度需为 6 位或 8 位十六进制：$raw" }
    require(clean.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) {
        "无效颜色格式：$raw（请用 #RRGGBB 或 #AARRGGBB）"
    }
    val value = clean.toLong(16)
    return if (clean.length == 6) (0xFF000000L or value) and 0xFFFFFFFFL else value and 0xFFFFFFFFL
}

internal fun optColorLong(key: String, el: JsonElement): Long? {
    val str = (el as? JsonPrimitive)?.contentOrNull?.trim() ?: return null
    if (str.isEmpty()) return null
    return runCatching { parsePureColorLong(str) }.getOrElse { error("$key ${it.message}") }
}

private fun <T> applyRulePatch(
    section: String,
    base: T,
    patch: JsonObject,
    rules: Map<String, PatchRule>,
    serializer: KSerializer<T>,
    skipKeys: Set<String> = emptySet()
): T {
    val coerced = LinkedHashMap<String, JsonElement>(patch.size)
    patch.forEach { (k, v) ->
        val rule = rules[k] ?: error("$section 分区不支持的键名：$k")
        val normalized = coerceRuleValue(k, v, rule)
        if (k !in skipKeys) coerced[k] = normalized
    }
    if (coerced.isEmpty()) return base
    val encoded = patchJson.parseToJsonElement(patchJson.encodeToString(serializer, base)).jsonObject
    val merged = JsonObject(encoded + coerced)
    return patchJson.decodeFromString(serializer, merged.toString())
}

private fun coerceRuleValue(key: String, el: JsonElement, rule: PatchRule): JsonElement = when (rule.kind) {
    'B' -> JsonPrimitive(reqBool(key, el))
    'I' -> JsonPrimitive(reqInt(key, el, rule.min.toInt(), rule.max.toInt()))
    'F' -> JsonPrimitive(reqFloat(key, el, rule.min, rule.max))
    'C' -> {
        val raw = (el as? JsonPrimitive)?.contentOrNull?.trim() ?: error("$key 需为颜色字符串如 #FF2196F3")
        JsonPrimitive(runCatching { parsePureColorLong(raw) }.getOrElse { error("$key ${it.message}") })
    }
    'O' -> optColorLong(key, el)?.let(::JsonPrimitive) ?: JsonNull
    'E' -> JsonPrimitive(reqEnum(key, el, rule.enums.orEmpty()).name)
    'N' -> {
        val str = (el as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        require(str.isNotEmpty()) { "$key 不能为空" }
        JsonPrimitive(str)
    }
    else -> JsonPrimitive((el as? JsonPrimitive)?.contentOrNull?.trim().orEmpty())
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

private fun <T : Enum<*>> reqEnum(key: String, el: JsonElement, values: List<T>): T {
    val raw = (el as? JsonPrimitive)?.contentOrNull?.trim()?.uppercase(Locale.ROOT) ?: error("$key 需为枚举字符串")
    return values.firstOrNull { it.name == raw }
        ?: error("$key 无效枚举值：$raw，可选 ${values.joinToString("/") { it.name }}")
}
