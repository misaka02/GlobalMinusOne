package com.example.globalminusone.data.backup

import android.content.Context
import android.content.SharedPreferences
import com.example.globalminusone.data.operations.checkConfigurationJsonEnvelope
import com.example.globalminusone.data.storage.TransferStashKind
import com.example.globalminusone.data.storage.TransferStashOperations
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonArray
import java.util.concurrent.CopyOnWriteArrayList

internal class CompanionPrefSpec(
    val allowedKeys: Set<String>?,
    val maxEntryBytes: Int = 512_000
)

/**
 * Authoritative registry of ALL `SharedPreferences` across the codebase.
 * Separates primary/browser stores, non-secret companion stores backed up in [NativeBackupPayload],
 * and explicitly excluded runtime/secret stores so drift-guard tests catch any unregistered prefs.
 */
internal object CompanionBackupRegistry {
    const val AI_SESSIONS_PREFS_NAME = "gmo_ai_agent_sessions_v1"
    const val KEY_AI_SESSIONS_JSON = "sessions_json"
    const val KEY_AI_ACTIVE_SESSION_ID = "active_session_id"
    const val MAX_AI_SESSIONS_BACKUP_BYTES = 2_000_000

    private val secretKeyRegex = Regex("(?i)(api_key|secret|password|passphrase|token|cookie)")
    private val sessionsJson = Json { ignoreUnknownKeys = true; isLenient = true }
    private val postRestoreListeners = CopyOnWriteArrayList<(Context) -> Unit>()

    /** Non-secret companion stores included in full backups (keys stripped of any secrets). */
    val COMPANION_PREFS_SPECS: Map<String, CompanionPrefSpec> = mapOf(
        "gmo_ai_model_pool_v1" to CompanionPrefSpec(allowedKeys = setOf("pool_config_json")),
        "gmo_ai_agent_prefs_v1" to CompanionPrefSpec(
            allowedKeys = setOf("allow_notes", "allow_clipboard", "allow_todos", "allow_stash")
        ),
        "gmo_ai_window_prefs" to CompanionPrefSpec(
            allowedKeys = setOf("wFrac", "hFrac", "xFrac", "yFrac", "isExpanded", "restoreW", "restoreH", "restoreX", "restoreY")
        ),
        "embedded_app_window_prefs" to CompanionPrefSpec(allowedKeys = null),
        "gmo_a11y_keepalive_prefs" to CompanionPrefSpec(allowedKeys = setOf("keep_alive_enabled")),
        "ocr_extension_private" to CompanionPrefSpec(allowedKeys = setOf("github_mirror_prefix")),
        "gmo_transfer_stash_v1" to CompanionPrefSpec(
            allowedKeys = setOf("items_json", "burn_after_read", "auto_expire_days")
        )
    )

    fun registerPostRestoreListener(listener: (Context) -> Unit) {
        postRestoreListeners.addIfAbsent(listener)
    }

    fun notifyPostRestore(context: Context) {
        val app = context.applicationContext
        postRestoreListeners.forEach { listener -> runCatching { listener(app) } }
    }

    fun captureCompanionPrefs(context: Context): Map<String, Map<String, BackupPreference>> {
        val app = context.applicationContext
        val out = linkedMapOf<String, Map<String, BackupPreference>>()
        COMPANION_PREFS_SPECS.forEach { (prefsName, spec) ->
            val sp = app.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
            val captured = linkedMapOf<String, BackupPreference>()
            sp.all.forEach { (key, rawVal) ->
                if (secretKeyRegex.containsMatchIn(key)) return@forEach
                if (spec.allowedKeys != null && key !in spec.allowedKeys) return@forEach
                val pref = toBackupPreference(rawVal) ?: return@forEach
                val sanitized = sanitizePrefForBackup(prefsName, key, pref) ?: return@forEach
                if (sanitized.value.length <= spec.maxEntryBytes) {
                    captured[key] = sanitized
                }
            }
            if (captured.isNotEmpty()) out[prefsName] = captured
        }
        return out
    }

    fun sanitizePrefForBackup(prefsName: String, key: String, pref: BackupPreference): BackupPreference? {
        if (prefsName == "gmo_transfer_stash_v1" && key == "items_json") {
            val textOnly = TransferStashOperations.decode(pref.value)
                .filter { it.kind == TransferStashKind.TEXT && it.textPayload.isNotBlank() }
                .map { it.copy(localCachePath = "", uriString = "", ownsPersistableUriGrant = false) }
            if (textOnly.isEmpty()) return null
            return pref.copy(type = "string", value = TransferStashOperations.encode(textOnly))
        }
        return pref
    }

    fun captureAiSessionsJson(context: Context): String {
        val sp = context.applicationContext.getSharedPreferences(AI_SESSIONS_PREFS_NAME, Context.MODE_PRIVATE)
        val raw = sp.getString(KEY_AI_SESSIONS_JSON, "").orEmpty().trim()
        if (raw.isEmpty() || raw.toByteArray(Charsets.UTF_8).size > MAX_AI_SESSIONS_BACKUP_BYTES) return ""
        return runCatching {
            validateAiSessionsJson(raw)
            raw
        }.getOrDefault("")
    }

    fun validateCompanionPrefs(values: Map<String, Map<String, BackupPreference>>) {
        require(values.size <= COMPANION_PREFS_SPECS.size) { "附属设置分组数量超限" }
        values.forEach { (prefsName, entries) ->
            val spec = requireNotNull(COMPANION_PREFS_SPECS[prefsName]) { "不支持恢复的附属设置分组：$prefsName" }
            require(entries.size <= 128) { "附属设置条目过多：$prefsName" }
            entries.forEach { (key, pref) ->
                require(key.length in 1..256 && !secretKeyRegex.containsMatchIn(key)) {
                    "备份包含受保护或无效键名：$key"
                }
                require(spec.allowedKeys == null || key in spec.allowedKeys) {
                    "附属设置 $prefsName 不允许备份键名：$key"
                }
                require(pref.value.length <= spec.maxEntryBytes && pref.values.size <= 200) {
                    "附属设置内容过大：$prefsName/$key"
                }
                validatePreferenceValue(pref)
                if (prefsName == "gmo_transfer_stash_v1" && key == "items_json") {
                    require(pref.type == "string") { "中转站条目类型无效" }
                    val items = TransferStashOperations.decode(pref.value)
                    require(items.all { it.kind == TransferStashKind.TEXT }) { "备份中转站仅支持纯文本条目" }
                }
            }
        }
    }

    fun validateAiSessionsJson(raw: String) {
        if (raw.isBlank()) return
        require(raw.toByteArray(Charsets.UTF_8).size <= MAX_AI_SESSIONS_BACKUP_BYTES) { "AI 历史对话备份体积超过安全上限" }
        checkConfigurationJsonEnvelope(raw)
        val arr = sessionsJson.parseToJsonElement(raw) as? JsonArray ?: error("AI 历史对话数据格式无效")
        require(arr.size <= 32) { "AI 历史对话条数超出限制" }
    }

    fun snapshotCompanionPrefs(
        context: Context,
        storeNames: Set<String>
    ): Map<String, Map<String, BackupPreference>> {
        val app = context.applicationContext
        val out = linkedMapOf<String, Map<String, BackupPreference>>()
        storeNames.forEach { name ->
            if (name !in COMPANION_PREFS_SPECS) return@forEach
            val sp = app.getSharedPreferences(name, Context.MODE_PRIVATE)
            val map = linkedMapOf<String, BackupPreference>()
            sp.all.forEach { (k, v) -> toBackupPreference(v)?.let { map[k] = it } }
            out[name] = map
        }
        return out
    }

    fun restoreCompanionPrefs(
        context: Context,
        values: Map<String, Map<String, BackupPreference>>,
        preserveSecretAndUnlistedKeys: Boolean = true
    ): Boolean {
        val app = context.applicationContext
        return values.all { (prefsName, entries) ->
            val spec = COMPANION_PREFS_SPECS[prefsName] ?: return@all false
            val sp = app.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
            val ed = sp.edit()
            if (preserveSecretAndUnlistedKeys) {
                sp.all.keys.forEach { existingKey ->
                    val protected = secretKeyRegex.containsMatchIn(existingKey) ||
                        (spec.allowedKeys != null && existingKey !in spec.allowedKeys)
                    if (!protected) ed.remove(existingKey)
                }
            } else {
                ed.clear()
            }
            entries.forEach { (k, v) -> writeBackupPreference(ed, k, v) }
            ed.commit()
        }
    }

    fun snapshotAiSessionsPrefs(context: Context): Map<String, BackupPreference> {
        val sp = context.applicationContext.getSharedPreferences(AI_SESSIONS_PREFS_NAME, Context.MODE_PRIVATE)
        val out = linkedMapOf<String, BackupPreference>()
        sp.all.forEach { (k, v) -> toBackupPreference(v)?.let { out[k] = it } }
        return out
    }

    fun restoreAiSessionsJson(context: Context, raw: String): Boolean {
        if (raw.isBlank()) return true
        val arr = runCatching { sessionsJson.parseToJsonElement(raw).jsonArray }.getOrNull() ?: return false
        val firstId = arr.firstOrNull()?.let { el ->
            (el as? kotlinx.serialization.json.JsonObject)?.get("id")
                ?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }
        }.orEmpty()
        val sp = context.applicationContext.getSharedPreferences(AI_SESSIONS_PREFS_NAME, Context.MODE_PRIVATE)
        return sp.edit()
            .putString(KEY_AI_SESSIONS_JSON, raw)
            .apply { if (firstId.isNotBlank()) putString(KEY_AI_ACTIVE_SESSION_ID, firstId) }
            .commit()
    }

    fun restoreAiSessionsRawPrefs(context: Context, values: Map<String, BackupPreference>): Boolean {
        val ed = context.applicationContext.getSharedPreferences(AI_SESSIONS_PREFS_NAME, Context.MODE_PRIVATE).edit().clear()
        values.forEach { (k, v) -> writeBackupPreference(ed, k, v) }
        return ed.commit()
    }

    fun applyTransaction(
        context: Context,
        payload: NativeBackupPayload,
        selection: BackupImportSelection
    ): Pair<() -> Unit, () -> Boolean> {
        val restoreCompanion = selection.importCompanionSettings &&
            !payload.configurationOnly && payload.companionPreferences.isNotEmpty()
        val restoreSessions = (selection.importAiSessions || selection.restoreFullUserData) &&
            !payload.configurationOnly && payload.aiSessionsJson.isNotBlank()
        var priorComp: Map<String, Map<String, BackupPreference>>? = null
        var priorSessions: Map<String, BackupPreference>? = null
        val commitFn: () -> Unit = {
            if (restoreCompanion) {
                priorComp = snapshotCompanionPrefs(context, payload.companionPreferences.keys)
                check(restoreCompanionPrefs(context, payload.companionPreferences)) { "附属 AI 与界面偏好写入失败" }
            }
            if (restoreSessions) {
                priorSessions = snapshotAiSessionsPrefs(context)
                check(restoreAiSessionsJson(context, payload.aiSessionsJson)) { "AI 历史对话写入失败" }
            }
        }
        val rollbackFn: () -> Boolean = {
            val compOk = priorComp?.let { restoreCompanionPrefs(context, it, preserveSecretAndUnlistedKeys = false) } ?: true
            val sessOk = priorSessions?.let { restoreAiSessionsRawPrefs(context, it) } ?: true
            compOk && sessOk
        }
        return commitFn to rollbackFn
    }
}

private fun validatePreferenceValue(pref: BackupPreference) {
    when (pref.type) {
        "string" -> Unit
        "boolean" -> require(pref.value == "true" || pref.value == "false")
        "int" -> require(pref.value.toIntOrNull() != null)
        "long" -> require(pref.value.toLongOrNull() != null)
        "float" -> require(pref.value.toFloatOrNull()?.isFinite() == true)
        "set" -> require(pref.values.all { it.length <= 8192 })
        else -> error("不支持的设置类型：${pref.type}")
    }
}

private fun toBackupPreference(value: Any?): BackupPreference? = when (value) {
    is String -> BackupPreference("string", value)
    is Boolean -> BackupPreference("boolean", value.toString())
    is Int -> BackupPreference("int", value.toString())
    is Long -> BackupPreference("long", value.toString())
    is Float -> BackupPreference("float", value.toString())
    is Set<*> -> BackupPreference("set", values = value.filterIsInstance<String>())
    else -> null
}

private fun writeBackupPreference(editor: SharedPreferences.Editor, key: String, value: BackupPreference) {
    when (value.type) {
        "string" -> editor.putString(key, value.value)
        "boolean" -> editor.putBoolean(key, value.value.toBooleanStrict())
        "int" -> editor.putInt(key, value.value.toInt())
        "long" -> editor.putLong(key, value.value.toLong())
        "float" -> editor.putFloat(key, value.value.toFloat())
        "set" -> editor.putStringSet(key, value.values.toSet())
        else -> error("不支持的设置类型：${value.type}")
    }
}
