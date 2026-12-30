package com.example.globalminusone.system.agent

import android.content.Context
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.AdvancedConfig
import com.example.globalminusone.data.AppearanceConfig
import com.example.globalminusone.data.LandscapeTriggerBehavior
import com.example.globalminusone.data.ScreenAssistantConfig
import com.example.globalminusone.data.SuspensionBallConfig
import com.example.globalminusone.data.ThemeConfig
import com.example.globalminusone.data.TriggerConfig
import com.example.globalminusone.data.TriggerWay
import com.example.globalminusone.data.agent.AppSettingDocEntry
import com.example.globalminusone.data.agent.AppSettingsDictionary
import com.example.globalminusone.data.backup.WebDavAutoSyncCoordinator
import com.example.globalminusone.data.policy.TriggerModeProfilePolicy
import com.example.globalminusone.data.storage.AppPrefs
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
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

private val ALLOWED_SEARCH_ENGINES = setOf("BAIDU", "BING", "GOOGLE", "DUCKDUCKGO", "GITHUB")
private val patchJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }
private const val MAX_BLACKLIST_ITEMS = 200
private const val MAX_BLACKLIST_ITEM_LEN = 128

internal fun applyThemePatch(base: ThemeConfig, patch: JsonObject): ThemeConfig =
    applyRulePatch("theme", base, patch, ThemeConfig.serializer())

internal fun applyAppearancePatch(base: AppearanceConfig, patch: JsonObject): AppearanceConfig =
    applyRulePatch("appearance", base, patch, AppearanceConfig.serializer())

internal fun applyTriggerPatch(base: TriggerConfig, patch: JsonObject): TriggerConfig {
    var cur = base
    patch["triggerWay"]?.let { wayEl ->
        val way = reqEnum("triggerWay", wayEl, TriggerWay.entries)
        cur = TriggerModeProfilePolicy.switchTriggerWay(cur, way)
    }
    val remaining = JsonObject(patch.filterKeys { it != "triggerWay" })
    if (remaining.isNotEmpty()) cur = applyRulePatch("trigger", cur, remaining, TriggerConfig.serializer())
    if ("triggerPosition" in patch) cur = cur.withPosition(cur.triggerPosition)
    if ("hideInLandscape" in patch && "landscapeBehavior" !in patch) {
        cur = cur.copy(
            landscapeBehavior = if (cur.hideInLandscape) LandscapeTriggerBehavior.HIDE
            else LandscapeTriggerBehavior.ALLOW_DIRECT
        )
    }
    if (listOf("touchWidthPercent", "touchHeightPercent", "touchOffsetPercent").any { it in patch }) {
        cur = cur.withTouchGeometry(cur.touchOffsetPercent, cur.touchHeightPercent, cur.touchWidthPercent)
    }
    return TriggerModeProfilePolicy.syncActiveProfile(cur)
}

internal fun applyBallPatch(base: SuspensionBallConfig, patch: JsonObject): SuspensionBallConfig {
    val updated = applyRulePatch("ball", base, patch, SuspensionBallConfig.serializer())
    return if ("mouseSpeed" in patch && updated.mouseSpeed.isBlank()) updated.copy(mouseSpeed = "一般") else updated
}

internal fun applyAdvancedPatch(base: AdvancedConfig, patch: JsonObject): AdvancedConfig =
    applyRulePatch(
        "advanced", base, patch, AdvancedConfig.serializer(),
        skipKeys = setOf("accessibilityKeepAliveEnabled")
    )

internal fun applyScreenAssistantPatch(base: ScreenAssistantConfig, patch: JsonObject): ScreenAssistantConfig =
    applyRulePatch("screen_assistant", base, patch, ScreenAssistantConfig.serializer())

internal fun validateBrowserPatch(patch: JsonObject) {
    val rules = AppSettingsDictionary.entriesForSection("browser").associateBy { it.key }
    patch.forEach { (k, v) ->
        val rule = rules[k] ?: error("browser 分区不支持的键名：$k")
        if (k == "searchEngine") {
            val name = (v as? JsonPrimitive)?.contentOrNull?.trim()?.uppercase(Locale.ROOT)
                ?: error("searchEngine 需为字符串")
            require(name in ALLOWED_SEARCH_ENGINES) {
                "不支持的搜索引擎：$name，可选 ${ALLOWED_SEARCH_ENGINES.joinToString("/")}"
            }
        } else {
            coerceRuleValue(k, v, rule)
        }
    }
}

internal fun applyBrowserPatch(context: Context?, patch: JsonObject): Boolean {
    val ctx = context ?: error("缺少 Context")
    validateBrowserPatch(patch)
    val ed = AppPrefs.open(ctx, AppPrefs.BROWSER_SETTINGS).edit()
    patch.forEach { (k, v) ->
        when (k) {
            "searchEngine" -> ed.putString("search_engine", v.jsonPrimitive.contentOrNull?.trim()?.uppercase(Locale.ROOT))
            "nightMode" -> ed.putBoolean("night_mode", v.jsonPrimitive.booleanOrNull == true)
            "adBlock" -> ed.putBoolean("ad_block", v.jsonPrimitive.booleanOrNull == true)
            "bottomAddressBar" -> ed.putBoolean("bottom_bar", v.jsonPrimitive.booleanOrNull == true)
            "noImageMode" -> ed.putBoolean("no_image", v.jsonPrimitive.booleanOrNull == true)
            "readerFontSp" -> ed.putInt("reader_font_sp", v.jsonPrimitive.intOrNull ?: 17)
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
    return runCatchingCancellable { parsePureColorLong(str) }.getOrElse { error("$key ${it.message}") }
}

private fun <T> applyRulePatch(
    section: String,
    base: T,
    patch: JsonObject,
    serializer: KSerializer<T>,
    skipKeys: Set<String> = emptySet()
): T {
    val rules = AppSettingsDictionary.entriesForSection(section).filter { it.kind != 'R' }.associateBy { it.key }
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

private fun coerceRuleValue(
    key: String,
    el: JsonElement,
    rule: AppSettingDocEntry
): JsonElement = when (rule.kind) {
    'B' -> JsonPrimitive((el as? JsonPrimitive)?.booleanOrNull ?: error("$key 需为布尔值 true/false"))
    'I' -> {
        val v = (el as? JsonPrimitive)?.intOrNull ?: error("$key 需为整数")
        require(v in rule.min.toInt()..rule.max.toInt()) { "$key 超出合法范围（实际=$v）" }
        JsonPrimitive(v)
    }
    'F' -> {
        val v = (el as? JsonPrimitive)?.floatOrNull ?: error("$key 需为数值")
        require(v in rule.min..rule.max && v.isFinite()) { "$key 超出合法范围 ${rule.min}..${rule.max}" }
        JsonPrimitive(v)
    }
    'C', 'H' -> {
        val raw = (el as? JsonPrimitive)?.contentOrNull?.trim() ?: error("$key 需为颜色字符串如 #FF2196F3")
        val parsed = runCatchingCancellable { parsePureColorLong(raw) }.getOrElse { error("$key ${it.message}") }
        if (rule.kind == 'H') {
            JsonPrimitive("#" + java.lang.Long.toHexString(parsed).uppercase(Locale.ROOT).padStart(8, '0'))
        } else {
            JsonPrimitive(parsed)
        }
    }
    else -> coerceSpecialRule(key, el, rule)
}

private fun coerceSpecialRule(
    key: String,
    el: JsonElement,
    rule: AppSettingDocEntry
): JsonElement = when (rule.kind) {
    'O' -> optColorLong(key, el)?.let(::JsonPrimitive) ?: JsonNull
    'E' -> JsonPrimitive(reqEnum(key, el, rule.enums.orEmpty()).name)
    'N' -> {
        val s = (el as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        require(s.isNotEmpty()) { "$key 不能为空" }
        JsonPrimitive(s)
    }
    'L' -> coerceStringList(key, el)
    else -> JsonPrimitive((el as? JsonPrimitive)?.contentOrNull?.trim().orEmpty())
}

private fun coerceStringList(key: String, el: JsonElement): JsonArray {
    val arr = el as? JsonArray ?: error("$key 需为字符串数组")
    val items = arr.map { elem ->
        val item = (elem as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        require(item.isNotEmpty() && item.length <= MAX_BLACKLIST_ITEM_LEN) {
            "$key 包含空字符串或超长包名"
        }
        item
    }.distinct()
    require(items.size <= MAX_BLACKLIST_ITEMS) { "$key 最多支持 $MAX_BLACKLIST_ITEMS 项" }
    return JsonArray(items.map(::JsonPrimitive))
}

private fun <T : Enum<*>> reqEnum(key: String, el: JsonElement, values: List<T>): T {
    val raw = (el as? JsonPrimitive)?.contentOrNull?.trim()?.uppercase(Locale.ROOT) ?: error("$key 需为枚举字符串")
    return values.firstOrNull { it.name == raw }
        ?: error("$key 无效枚举值：$raw，可选 ${values.joinToString("/") { it.name }}")
}
