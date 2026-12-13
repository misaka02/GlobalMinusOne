package com.example.globalminusone.data.agent

import com.example.globalminusone.data.BatteryCurrentUnitMode
import com.example.globalminusone.data.GestureAction
import com.example.globalminusone.data.IconClickBehavior
import com.example.globalminusone.data.LandscapeTriggerBehavior
import com.example.globalminusone.data.PageTransition
import com.example.globalminusone.data.ScreenOcrEngine
import com.example.globalminusone.data.ScreenTranslateEngine
import com.example.globalminusone.data.ShowSideMode
import com.example.globalminusone.data.ThemePreset
import com.example.globalminusone.data.TraditionalTranslateProvider
import com.example.globalminusone.data.TriggerPosition
import com.example.globalminusone.data.TriggerWay
import com.example.globalminusone.data.customcard.CustomCardPermission
import com.example.globalminusone.data.customcard.DeclarativeSpecValidator
import com.example.globalminusone.data.policy.PanelOpenPageMode
import com.example.globalminusone.data.policy.SuspensionBallInteractionMode

internal class AppSettingDocEntry(
    val section: String,
    val key: String,
    val title: String,
    val description: String,
    val permissionRequired: String = "",
    val kind: Char = 'R',
    val min: Float = 0f,
    val max: Float = 0f,
    val enums: List<Enum<*>>? = null,
    private val typeOverride: String = "",
    private val rangeOverride: String = ""
) {
    val valueType: String
        get() = typeOverride.ifEmpty {
            when (kind) {
                'B' -> "Boolean"
                'I' -> "Int"
                'F' -> "Float"
                'C', 'O' -> "Color"
                'H' -> "ColorHex"
                'E' -> "Enum"
                'L' -> "StringList"
                'N', 'S' -> "String"
                else -> "Info"
            }
        }

    val rangeOrOptions: String
        get() = rangeOverride.ifEmpty {
            when (kind) {
                'B' -> "true/false"
                'I' -> "${min.toInt()}..${max.toInt()}"
                'F' -> "$min..$max"
                'C' -> "#RRGGBB/#AARRGGBB"
                'H' -> "#RRGGBB"
                'O' -> "#RRGGBB 或空串"
                'E' -> enums.orEmpty().joinToString("/") { it.name }
                'L' -> "包名字符串数组"
                'N', 'S' -> "字符串"
                else -> "只读"
            }
        }
}

internal class SettingsRouteDocEntry(
    val route: String,
    val tab: String,
    val description: String
)

private val ENUM_TABLE_MAP: Map<String, List<Enum<*>>> = mapOf(
    "PT" to PageTransition.entries,
    "TP" to ThemePreset.entries,
    "TW" to TriggerWay.entries,
    "TPO" to TriggerPosition.entries,
    "LTB" to LandscapeTriggerBehavior.entries,
    "SSM" to ShowSideMode.entries,
    "GA" to GestureAction.entries,
    "SBI" to SuspensionBallInteractionMode.entries,
    "ICB" to IconClickBehavior.entries,
    "POP" to PanelOpenPageMode.entries,
    "BCU" to BatteryCurrentUnitMode.entries,
    "SOE" to ScreenOcrEngine.entries,
    "STE" to ScreenTranslateEngine.entries,
    "TTP" to TraditionalTranslateProvider.entries
)

/** Single authoritative dictionary + schema source for settings, routes, and SDK capabilities. */
internal object AppSettingsDictionary {
    val entries: List<AppSettingDocEntry> by lazy { parseDocTable() }

    private val bySection: Map<String, List<AppSettingDocEntry>> by lazy { entries.groupBy { it.section } }

    fun entriesForSection(section: String): List<AppSettingDocEntry> = bySection[section].orEmpty()

    val routes: List<SettingsRouteDocEntry> by lazy { parseRoutesTable() }

    fun buildSdkSummaryMap(): Map<String, Any> = mapOf(
        "permissions" to CustomCardPermission.entries.map { "${it.key}: ${it.label}" },
        "nodes" to DeclarativeSpecValidator.ALLOWED_NODE_TYPES.sorted(),
        "expressions" to "支持 ?:, ??, ||, &&, == != > >= < <= (数值优先如 \"9\" < \"10\"), " +
            "contains/startsWith/endsWith, + - * / %, !, 函数 round/floor/ceil/abs/min/max/clamp/" +
            "num/str/fixed/percent/fmtTime/fmtBytes/len/upper/lower/trim/replace/nowMs/elapsedSec",
        "actions" to listOf(
            "storage_set/inc/toggle/push/remove_at/remove/clear/list_update",
            "todo_add/toggle/delete", "notes_set", "clipboard_copy", "trigger_gesture",
            "open_url/open_app/open_panel_page/open_ai", "haptic", "http_request", "actions链(when+confirm)"
        ),
        "webApi" to "HTML卡须含 <script id=\"gmo-manifest\" type=\"application/json\">，可调用 Promise API：" +
            "window.GMO.{capabilities(),getProps(),getTheme(),metrics()," +
            "storage.{get(key?),set(k,v),remove(k),clear()},fetch(url,opts),fetchJson(url,opts)," +
            "copy(text),readClipboard(),clipboardHistory(limit?),stash(text),stashList(limit?)," +
            "notes.{get(),set(text)},todos.{list(),add(text),toggle(id),delete(id)}," +
            "apps.{list(query?,limit?),launch(pkg)},usage.today(limit?)," +
            "media.{status(),track(),command(cmd)},panel.{openAi(prompt?),openPage(target)}," +
            "openUri(url),toast(msg),haptic(),expandPod(),onThemeChange(fn)}"
    )

}

private fun readCatalogSection(index: Int): String = checkNotNull(
    AppSettingsDictionary::class.java.getResourceAsStream("/gmo_catalog/catalog.tsv")
) { "Missing /gmo_catalog/catalog.tsv" }.bufferedReader(Charsets.UTF_8).use { it.readText() }
    .split('\u001C')[index]

private fun parseDocTable(): List<AppSettingDocEntry> =
    readCatalogSection(1).lineSequence().mapNotNull { line ->
        if (line.isEmpty()) return@mapNotNull null
        val c = line.split('\t')
        if (c.size < 11) return@mapNotNull null
        AppSettingDocEntry(
            section = c[0],
            key = c[1],
            title = c[2],
            description = c[3],
            permissionRequired = c[8],
            kind = c[4].firstOrNull() ?: 'R',
            min = c[5].toFloatOrNull() ?: 0f,
            max = c[6].toFloatOrNull() ?: 0f,
            enums = ENUM_TABLE_MAP[c[7]],
            typeOverride = c[9],
            rangeOverride = c[10]
        )
    }.toList()

private fun parseRoutesTable(): List<SettingsRouteDocEntry> =
    readCatalogSection(2).lineSequence().mapNotNull { line ->
        if (line.isEmpty()) return@mapNotNull null
        val c = line.split('\t')
        if (c.size < 3) return@mapNotNull null
        SettingsRouteDocEntry(c[0], c[1], c[2])
    }.toList()
