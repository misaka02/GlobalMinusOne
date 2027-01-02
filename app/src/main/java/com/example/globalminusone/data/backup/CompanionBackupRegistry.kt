package com.example.globalminusone.data.backup

import android.content.Context
import android.content.SharedPreferences
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.data.operations.checkConfigurationJsonEnvelope
import com.example.globalminusone.data.storage.AppPrefs
import com.example.globalminusone.data.storage.AppPrefsSpec
import com.example.globalminusone.data.storage.TransferStashKind
import com.example.globalminusone.data.storage.TransferStashOperations
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonArray
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Coordinates backup/restore of companion and AI session stores defined in [AppPrefs].
 * Non-secret companion stores are derived automatically from [AppPrefs.backupCompanionSpecs].
 */
internal object CompanionBackupRegistry {
    const val AI_SESSIONS_PREFS_NAME = "gmo_ai_agent_sessions_v1"
    const val KEY_AI_SESSIONS_JSON = "sessions_json"
    const val KEY_AI_ACTIVE_SESSION_ID = "active_session_id"
    const val MAX_AI_SESSIONS_BACKUP_BYTES = 2_000_000

    private val secretKeyRegex = Regex("(?i)(api_key|secret|password|passphrase|token|cookie)")
    private val sessionsJson = Json { ignoreUnknownKeys = true; isLenient = true }
    private val postRestoreListeners = CopyOnWriteArrayList<(Context) -> Unit>()

    /** Non-secret companion stores derived from [AppPrefs.backupCompanionSpecs]. */
    val COMPANION_PREFS_SPECS: Map<String, AppPrefsSpec>
        get() = AppPrefs.backupCompanionSpecs

    fun registerPostRestoreListener(listener: (Context) -> Unit) {
        postRestoreListeners.addIfAbsent(listener)
    }

    fun notifyPostRestore(context: Context) {
        val app = context.applicationContext ?: context
        postRestoreListeners.forEach { listener ->
            runCatching { listener(app) }.onFailure { err ->
                AppRuntimeLogStore.warn(
                    RuntimeLogCategory.BACKUP,
                    "POST_RESTORE_LISTENER_FAIL",
                    "恢复后回调通知异常：${err.message ?: err.javaClass.simpleName}"
                )
            }
        }
    }

    fun captureCompanionPrefs(context: Context): Map<String, Map<String, BackupPreference>> {
        val out = linkedMapOf<String, Map<String, BackupPreference>>()
        COMPANION_PREFS_SPECS.forEach { (prefsName, spec) ->
            val sp = AppPrefs.open(context, spec)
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
        val sp = AppPrefs.open(context, AppPrefs.AI_SESSIONS)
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
                validateBackupPreferenceValue(pref)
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
        val out = linkedMapOf<String, Map<String, BackupPreference>>()
        storeNames.forEach { name ->
            val spec = COMPANION_PREFS_SPECS[name] ?: return@forEach
            val sp = AppPrefs.open(context, spec)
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
        return values.all { (prefsName, entries) ->
            val spec = COMPANION_PREFS_SPECS[prefsName] ?: return@all false
            val sp = AppPrefs.open(context, spec)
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
        val sp = AppPrefs.open(context, AppPrefs.AI_SESSIONS)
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
        val sp = AppPrefs.open(context, AppPrefs.AI_SESSIONS)
        return sp.edit()
            .putString(KEY_AI_SESSIONS_JSON, raw)
            .apply {
                if (firstId.isNotBlank()) putString(KEY_AI_ACTIVE_SESSION_ID, firstId)
                else remove(KEY_AI_ACTIVE_SESSION_ID)
            }
            .commit()
    }

    fun restoreAiSessionsRawPrefs(context: Context, values: Map<String, BackupPreference>): Boolean {
        val ed = AppPrefs.open(context, AppPrefs.AI_SESSIONS).edit().clear()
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

internal fun validateBackupPreferenceValue(
    pref: BackupPreference,
    unsupportedMessage: String = "不支持的设置类型：${pref.type}"
) {
    when (pref.type) {
        "string" -> Unit
        "boolean" -> require(pref.value == "true" || pref.value == "false")
        "int" -> require(pref.value.toIntOrNull() != null)
        "long" -> require(pref.value.toLongOrNull() != null)
        "float" -> require(pref.value.toFloatOrNull()?.isFinite() == true)
        "set" -> require(pref.values.all { it.length <= 8192 })
        else -> error(unsupportedMessage)
    }
}

internal fun toBackupPreference(value: Any?): BackupPreference? = when (value) {
    is String -> BackupPreference("string", value)
    is Boolean -> BackupPreference("boolean", value.toString())
    is Int -> BackupPreference("int", value.toString())
    is Long -> BackupPreference("long", value.toString())
    is Float -> BackupPreference("float", value.toString())
    is Set<*> -> BackupPreference("set", values = value.filterIsInstance<String>())
    else -> null
}

internal fun writeBackupPreference(editor: SharedPreferences.Editor, key: String, value: BackupPreference) {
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
