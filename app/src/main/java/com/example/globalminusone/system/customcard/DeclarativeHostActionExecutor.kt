package com.example.globalminusone.system.customcard

import android.content.Context
import com.example.globalminusone.data.customcard.CustomCardPackageStore
import com.example.globalminusone.data.customcard.CustomCardPermission
import com.example.globalminusone.data.customcard.CustomCardManifest
import com.example.globalminusone.data.customcard.DeclarativeAction
import com.example.globalminusone.data.customcard.DeclarativeEvalContext
import com.example.globalminusone.data.customcard.DeclarativeTemplateEvaluator
import java.util.Locale
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonPrimitive

internal interface DeclarativeHostCallbacks {
    fun readNoteText(): String = ""
    fun writeNoteText(text: String): Boolean = false
    fun readTodos(): JsonArray = JsonArray(emptyList())
    fun addTodo(content: String): Boolean = false
    fun toggleTodo(id: String): Boolean = false
    fun readClipboardHistory(limit: Int): JsonArray = JsonArray(emptyList())
}

internal data class DeclarativeHostSnapshot(
    val extras: Map<String, String> = emptyMap(),
    val lists: Map<String, JsonArray> = emptyMap()
)

internal object DeclarativeHostActionExecutor {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private const val MAX_STORAGE_LIST_ITEMS = 50

    suspend fun readDeclarativeHostBindings(
        context: Context,
        manifest: CustomCardManifest,
        callbacks: DeclarativeHostCallbacks?
    ): DeclarativeHostSnapshot {
        val perms = manifest.parsedPermissions()
        val extras = linkedMapOf<String, String>()
        val lists = linkedMapOf<String, JsonArray>()
        if (CustomCardPermission.NOTES_READ in perms && callbacks != null) {
            extras["note"] = callbacks.readNoteText()
            val todos = callbacks.readTodos()
            lists["todos"] = todos
            extras["todosCount"] = todos.size.toString()
            val doneCount = todos.count { elem ->
                (elem as? JsonObject)?.get("done")?.jsonPrimitive?.booleanOrNull == true
            }
            extras["todosDoneCount"] = doneCount.toString()
        }
        if (CustomCardPermission.CLIPBOARD_READ in perms && callbacks != null) {
            lists["clipboardHistory"] = callbacks.readClipboardHistory(20)
        }
        if (CustomCardPermission.STASH_READ in perms) {
            lists["stash"] = CustomCardHostDataProviders.readStashItemsJson(context, 20)
        }
        if (CustomCardPermission.USAGE_READ in perms) {
            val usage = CustomCardHostDataProviders.readTodayUsageJson(context, 10)
            extras["usageGranted"] = (usage["granted"]?.jsonPrimitive?.booleanOrNull == true).toString()
            extras["usageTotalMinutes"] = usage["totalMinutes"]?.jsonPrimitive?.content ?: "0"
            (usage["topApps"] as? JsonArray)?.let { lists["usageTopApps"] = it }
        }
        return DeclarativeHostSnapshot(extras = extras, lists = lists)
    }

    fun isIoAction(type: String): Boolean = type.trim().lowercase(Locale.ROOT) in IO_ACTIONS

    fun tryExecuteExtendedAction(
        context: Context?,
        store: CustomCardPackageStore,
        cardId: String,
        perms: Set<CustomCardPermission>,
        action: DeclarativeAction,
        safeCtx: DeclarativeEvalContext,
        callbacks: DeclarativeHostCallbacks?
    ): CustomCardActionOutcome? {
        return when (action.type.trim().lowercase(Locale.ROOT)) {
            "storage_toggle" -> executeStorageToggle(store, cardId, perms, action)
            "storage_list_add" -> executeStorageListAdd(store, cardId, perms, action, safeCtx)
            "storage_list_remove" -> executeStorageListRemove(store, cardId, perms, action, safeCtx)
            "notes_set" -> {
                require(CustomCardPermission.NOTES_WRITE in perms) { "缺少 notes.write 权限" }
                val text = DeclarativeTemplateEvaluator.renderText(action.value, safeCtx)
                check(callbacks?.writeNoteText(text) == true) { "无法写入随手便签" }
                CustomCardActionOutcome(requestRefresh = true)
            }
            "todo_add" -> {
                require(CustomCardPermission.NOTES_WRITE in perms) { "缺少 notes.write 权限" }
                val text = DeclarativeTemplateEvaluator.renderText(action.value, safeCtx).trim()
                require(text.isNotEmpty()) { "待办内容不能为空" }
                check(callbacks?.addTodo(text) == true) { "无法添加待办" }
                CustomCardActionOutcome(message = "已添加待办", requestRefresh = true)
            }
            "todo_toggle" -> {
                require(CustomCardPermission.NOTES_WRITE in perms) { "缺少 notes.write 权限" }
                val id = DeclarativeTemplateEvaluator.renderText(action.value.ifBlank { action.key }, safeCtx).trim()
                require(id.isNotEmpty()) { "待办标识为空" }
                check(callbacks?.toggleTodo(id) == true) { "无法更新待办状态" }
                CustomCardActionOutcome(requestRefresh = true)
            }
            "launch_app" -> {
                require(CustomCardPermission.APPS_LAUNCH in perms) { "缺少 apps.launch 权限" }
                val pkg = DeclarativeTemplateEvaluator.renderText(action.value.ifBlank { action.key }, safeCtx).trim()
                require(pkg.isNotEmpty()) { "应用包名为空" }
                check(context != null && CustomCardHostDataProviders.launchInstalledApp(context, pkg)) {
                    "无法启动应用：$pkg"
                }
                CustomCardActionOutcome()
            }
            "media_control" -> {
                require(CustomCardPermission.MEDIA_CONTROL in perms) { "缺少 media.control 权限" }
                val cmd = DeclarativeTemplateEvaluator.renderText(action.value.ifBlank { action.key }, safeCtx).trim()
                require(cmd.isNotEmpty()) { "媒体控制指令为空" }
                check(context != null && CustomCardHostDataProviders.dispatchMediaCommand(context, cmd)) {
                    "不支持的媒体指令：$cmd"
                }
                CustomCardActionOutcome(requestRefresh = true)
            }
            else -> null
        }
    }

    private fun executeStorageToggle(
        store: CustomCardPackageStore,
        cardId: String,
        perms: Set<CustomCardPermission>,
        action: DeclarativeAction
    ): CustomCardActionOutcome {
        require(CustomCardPermission.STORAGE in perms) { "缺少 storage 权限" }
        val key = action.key.trim()
        require(key.isNotEmpty()) { "storage_toggle 操作缺少 key" }
        val current = store.readStorage(cardId).toMutableMap()
        val prev = current[key].orEmpty().trim().lowercase(Locale.ROOT)
        val next = !(prev == "true" || prev == "1" || prev == "yes" || prev == "on")
        current[key] = next.toString()
        store.writeStorage(cardId, current).getOrThrow()
        return CustomCardActionOutcome(updatedStorage = current)
    }

    private fun executeStorageListAdd(
        store: CustomCardPackageStore,
        cardId: String,
        perms: Set<CustomCardPermission>,
        action: DeclarativeAction,
        safeCtx: DeclarativeEvalContext
    ): CustomCardActionOutcome {
        require(CustomCardPermission.STORAGE in perms) { "缺少 storage 权限" }
        val key = action.key.trim()
        require(key.isNotEmpty()) { "storage_list_add 操作缺少 key" }
        val item = DeclarativeTemplateEvaluator.renderText(action.value, safeCtx).trim()
        require(item.isNotEmpty()) { "添加条目内容不能为空" }
        val current = store.readStorage(cardId).toMutableMap()
        val existing = parseJsonList(current[key]).toMutableList()
        if (existing.size >= MAX_STORAGE_LIST_ITEMS) existing.removeAt(0)
        existing.add(JsonPrimitive(item))
        current[key] = json.encodeToString(JsonArray.serializer(), JsonArray(existing))
        store.writeStorage(cardId, current).getOrThrow()
        return CustomCardActionOutcome(updatedStorage = current)
    }

    private fun executeStorageListRemove(
        store: CustomCardPackageStore,
        cardId: String,
        perms: Set<CustomCardPermission>,
        action: DeclarativeAction,
        safeCtx: DeclarativeEvalContext
    ): CustomCardActionOutcome {
        require(CustomCardPermission.STORAGE in perms) { "缺少 storage 权限" }
        val key = action.key.trim()
        require(key.isNotEmpty()) { "storage_list_remove 操作缺少 key" }
        val target = DeclarativeTemplateEvaluator.renderText(action.value, safeCtx).trim()
        val current = store.readStorage(cardId).toMutableMap()
        val existing = parseJsonList(current[key]).toMutableList()
        val matchPos = existing.indexOfFirst { elem ->
            (elem as? JsonPrimitive)?.content == target || elem.toString() == target
        }
        if (matchPos >= 0) {
            existing.removeAt(matchPos)
        } else {
            val idx = target.toIntOrNull()
            if (idx != null && idx in existing.indices) existing.removeAt(idx)
        }
        current[key] = json.encodeToString(JsonArray.serializer(), JsonArray(existing))
        store.writeStorage(cardId, current).getOrThrow()
        return CustomCardActionOutcome(updatedStorage = current)
    }

    internal fun parseJsonList(raw: String?): List<JsonElement> {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return emptyList()
        return (runCatching { json.parseToJsonElement(text) as? JsonArray }.getOrNull())?.toList().orEmpty()
    }

    private val IO_ACTIONS = setOf(
        "storage_set",
        "storage_inc",
        "storage_toggle",
        "storage_list_add",
        "storage_list_remove",
        "stash"
    )
}
