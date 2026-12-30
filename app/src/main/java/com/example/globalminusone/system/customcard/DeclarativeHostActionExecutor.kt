package com.example.globalminusone.system.customcard

import android.content.Context
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.customcard.CustomCardManifest
import com.example.globalminusone.data.customcard.CustomCardPackageStore
import com.example.globalminusone.data.customcard.CustomCardPermission
import com.example.globalminusone.data.customcard.DeclarativeAction
import com.example.globalminusone.data.customcard.DeclarativeEvalContext
import com.example.globalminusone.data.customcard.DeclarativeTemplateEvaluator
import com.example.globalminusone.data.customcard.resolveJsonPathText
import com.example.globalminusone.system.SystemAccessibilityActions
import com.example.globalminusone.system.SystemAccessibilityActionsOwner
import com.example.globalminusone.system.media.ActiveMediaTrack
import com.example.globalminusone.system.media.MediaSessionMetadataBridge
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.Locale

internal interface DeclarativeHostCallbacks {
    fun readNoteText(): String = ""
    fun writeNoteText(text: String): Boolean = false
    fun readTodos(): JsonArray = JsonArray(emptyList())
    fun addTodo(content: String): Boolean = false
    fun toggleTodo(id: String): Boolean = false
    fun deleteTodo(id: String): Boolean = false
    fun readClipboardHistory(limit: Int): JsonArray = JsonArray(emptyList())
    fun openPanelPage(target: String): Boolean = false
    fun openAiWindow(prompt: String): Boolean = false
}

internal data class DeclarativeHostSnapshot(
    val extras: Map<String, String> = emptyMap(),
    val lists: Map<String, JsonArray> = emptyMap()
)

private typealias ExtendedActionFn = (
    Context?,
    CustomCardPackageStore,
    String,
    Set<CustomCardPermission>,
    DeclarativeAction,
    DeclarativeEvalContext,
    DeclarativeHostCallbacks?
) -> CustomCardActionOutcome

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
            extras["todosDoneCount"] = todos.count {
                (it as? JsonObject)?.get("done")?.jsonPrimitive?.booleanOrNull == true
            }.toString()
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
        if (CustomCardPermission.MEDIA_CONTROL in perms) {
            appendMediaHostBindings(extras, MediaSessionMetadataBridge.activeTrack.value)
        }
        return DeclarativeHostSnapshot(extras = extras, lists = lists)
    }

    internal fun appendMediaHostBindings(extras: MutableMap<String, String>, track: ActiveMediaTrack?) {
        extras["mediaAvailable"] = (track != null).toString()
        extras["mediaTitle"] = track?.title.orEmpty()
        extras["mediaArtist"] = track?.artist.orEmpty()
        extras["mediaPackage"] = track?.packageName.orEmpty()
        extras["mediaPlaying"] = (track?.isPlaying == true).toString()
        extras["mediaPositionMs"] = (track?.positionMs ?: 0L).toString()
        extras["mediaDurationMs"] = (track?.durationMs ?: 0L).toString()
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
        val handler = ACTION_HANDLERS[action.type.trim().lowercase(Locale.ROOT)] ?: return null
        return handler(context, store, cardId, perms, action, safeCtx, callbacks)
    }

    internal fun parseJsonList(raw: String?): List<JsonElement> {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return emptyList()
        return (runCatchingCancellable { json.parseToJsonElement(text) as? JsonArray }.getOrNull())?.toList().orEmpty()
    }

    private val ACTION_HANDLERS: Map<String, ExtendedActionFn> = mapOf(
        "storage_toggle" to { _, store, cardId, perms, action, _, _ ->
            require(CustomCardPermission.STORAGE in perms) { "缺少 storage 权限" }
            val key = action.key.trim().ifEmpty { error("storage_toggle 操作缺少 key") }
            val updated = store.mutateStorage(cardId) { cur ->
                val prev = cur[key].orEmpty().trim().lowercase(Locale.ROOT)
                cur[key] = (!(prev == "true" || prev == "1" || prev == "yes" || prev == "on")).toString()
            }.getOrThrow()
            CustomCardActionOutcome(updatedStorage = updated)
        },
        "storage_remove" to { _, store, cardId, perms, action, _, _ ->
            require(CustomCardPermission.STORAGE in perms) { "缺少 storage 权限" }
            val key = action.key.trim().ifEmpty { error("storage_remove 操作缺少 key") }
            val updated = store.mutateStorage(cardId) { it.remove(key) }.getOrThrow()
            CustomCardActionOutcome(updatedStorage = updated)
        },
        "storage_clear" to { _, store, cardId, perms, _, _, _ ->
            require(CustomCardPermission.STORAGE in perms) { "缺少 storage 权限" }
            val updated = store.mutateStorage(cardId) { it.clear() }.getOrThrow()
            CustomCardActionOutcome(updatedStorage = updated)
        },
        "storage_list_add" to { _, store, cardId, perms, action, ctx, _ -> executeStorageListAdd(store, cardId, perms, action, ctx) },
        "storage_push" to { _, store, cardId, perms, action, ctx, _ -> executeStorageListAdd(store, cardId, perms, action, ctx) },
        "storage_list_remove" to { _, store, cardId, perms, action, ctx, _ ->
            executeStorageListRemove(store, cardId, perms, action, ctx, strictIndexOnly = false)
        },
        "storage_remove_at" to { _, store, cardId, perms, action, ctx, _ ->
            executeStorageListRemove(store, cardId, perms, action, ctx, strictIndexOnly = true)
        },
        "storage_list_update" to { _, store, cardId, perms, action, ctx, _ -> executeStorageListUpdate(store, cardId, perms, action, ctx) },
        "notes_set" to { _, _, _, perms, action, ctx, cb ->
            require(CustomCardPermission.NOTES_WRITE in perms) { "缺少 notes.write 权限" }
            check(cb?.writeNoteText(DeclarativeTemplateEvaluator.renderText(action.value, ctx)) == true) { "无法写入便签" }
            CustomCardActionOutcome(requestRefresh = true)
        },
        "todo_add" to { _, _, _, perms, action, ctx, cb ->
            require(CustomCardPermission.NOTES_WRITE in perms) { "缺少 notes.write 权限" }
            val text = DeclarativeTemplateEvaluator.renderText(action.value, ctx).trim().ifEmpty { error("待办内容不能为空") }
            check(cb?.addTodo(text) == true) { "无法添加待办" }
            CustomCardActionOutcome(message = "已添加待办", requestRefresh = true)
        },
        "todo_toggle" to { _, _, _, perms, action, ctx, cb ->
            require(CustomCardPermission.NOTES_WRITE in perms) { "缺少 notes.write 权限" }
            val id = DeclarativeTemplateEvaluator.renderText(action.value.ifBlank { action.key }, ctx).trim().ifEmpty { error("待办 ID 为空") }
            check(cb?.toggleTodo(id) == true) { "无法切换待办状态" }
            CustomCardActionOutcome(requestRefresh = true)
        },
        "todo_delete" to { _, _, _, perms, action, ctx, cb ->
            require(CustomCardPermission.NOTES_WRITE in perms) { "缺少 notes.write 权限" }
            val id = DeclarativeTemplateEvaluator.renderText(action.value.ifBlank { action.key }, ctx).trim().ifEmpty { error("待办 ID 为空") }
            check(cb?.deleteTodo(id) == true) { "无法删除待办" }
            CustomCardActionOutcome(requestRefresh = true)
        },
        "launch_app" to { context, _, _, perms, action, ctx, _ -> executeLaunchApp(context, perms, action, ctx) },
        "open_app" to { context, _, _, perms, action, ctx, _ -> executeLaunchApp(context, perms, action, ctx) },
        "media_control" to { context, _, _, perms, action, ctx, _ ->
            require(CustomCardPermission.MEDIA_CONTROL in perms) { "缺少 media.control 权限" }
            val cmd = DeclarativeTemplateEvaluator.renderText(action.value.ifBlank { action.key }, ctx).trim().ifEmpty { error("媒体指令为空") }
            check(context != null && CustomCardHostDataProviders.dispatchMediaCommand(context, cmd)) { "不支持的媒体指令：$cmd" }
            CustomCardActionOutcome(requestRefresh = true)
        },
        "open_panel_page" to { _, _, _, _, action, ctx, cb ->
            val target = DeclarativeTemplateEvaluator.renderText(action.value.ifBlank { action.key }, ctx).trim()
            check(cb?.openPanelPage(target) == true) { "无法跳转到指定页：$target" }
            CustomCardActionOutcome()
        },
        "open_ai" to { _, _, _, _, action, ctx, cb ->
            val prompt = DeclarativeTemplateEvaluator.renderText(action.message.ifBlank { action.value }, ctx).take(2000)
            check(cb?.openAiWindow(prompt) == true) { "无法打开 AI 管家" }
            CustomCardActionOutcome()
        },
        "haptic" to { _, _, _, _, _, _, _ -> CustomCardActionOutcome(requestHaptic = true) },
        "trigger_gesture" to { context, _, _, perms, action, ctx, _ -> executeSystemGesture(context, perms, action, ctx) }
    )

    private fun executeStorageListAdd(
        store: CustomCardPackageStore,
        cardId: String,
        perms: Set<CustomCardPermission>,
        action: DeclarativeAction,
        safeCtx: DeclarativeEvalContext
    ): CustomCardActionOutcome {
        require(CustomCardPermission.STORAGE in perms) { "缺少 storage 权限" }
        val key = action.key.trim().ifEmpty { error("storage_list_add 操作缺少 key") }
        val rawItem = DeclarativeTemplateEvaluator.renderText(action.value, safeCtx).trim().ifEmpty { error("添加条目内容不能为空") }
        val element = runCatchingCancellable { json.parseToJsonElement(rawItem) }.getOrElse { JsonPrimitive(rawItem) }
        val updated = store.mutateStorage(cardId) { current ->
            val existing = parseJsonList(current[key]).toMutableList()
            if (existing.size >= MAX_STORAGE_LIST_ITEMS) existing.removeAt(0)
            existing.add(element)
            current[key] = json.encodeToString(JsonArray.serializer(), JsonArray(existing))
        }.getOrThrow()
        return CustomCardActionOutcome(updatedStorage = updated)
    }

    private fun resolveEffectiveSourceIndex(ctx: DeclarativeEvalContext): Int =
        if (ctx.sourceIndex >= 0) ctx.sourceIndex else ctx.index

    private fun executeStorageListRemove(
        store: CustomCardPackageStore,
        cardId: String,
        perms: Set<CustomCardPermission>,
        action: DeclarativeAction,
        safeCtx: DeclarativeEvalContext,
        strictIndexOnly: Boolean
    ): CustomCardActionOutcome {
        require(CustomCardPermission.STORAGE in perms) { "缺少 storage 权限" }
        val key = action.key.trim().ifEmpty { error("storage_list_remove 操作缺少 key") }
        val mode = if (strictIndexOnly) "index" else action.targetMode.trim().lowercase(Locale.ROOT)
        val evalCtx = if ((mode == "index" || mode.isEmpty()) && safeCtx.sourceIndex >= 0) {
            safeCtx.copy(index = safeCtx.sourceIndex)
        } else safeCtx
        val target = DeclarativeTemplateEvaluator.renderText(action.value, evalCtx).trim()
        val fallbackIdx = resolveEffectiveSourceIndex(safeCtx)
        var removed = false
        val updated = store.mutateStorage(cardId) { current ->
            val existing = parseJsonList(current[key]).toMutableList()
            val removeIdx = resolveListRemoveIndex(existing, target, mode, fallbackIdx)
            if (removeIdx >= 0) {
                existing.removeAt(removeIdx)
                removed = true
                current[key] = json.encodeToString(JsonArray.serializer(), JsonArray(existing))
            }
        }.getOrThrow()
        val msg = if (removed) "" else "列表中未找到目标条目：$target"
        return CustomCardActionOutcome(message = msg, updatedStorage = updated)
    }

    private fun resolveListRemoveIndex(
        existing: List<JsonElement>,
        target: String,
        mode: String,
        fallbackCtxIndex: Int
    ): Int = when (mode) {
        "index" -> {
            val idx = target.toIntOrNull() ?: fallbackCtxIndex
            require(idx in existing.indices) { "storage_remove_at 下标无效或越界：$target" }
            idx
        }
        "value" -> {
            require(target.isNotEmpty()) { "storage_list_remove 按值删除缺少目标值" }
            val pos = existing.indexOfFirst { (it as? JsonPrimitive)?.content == target || it.toString() == target }
            require(pos >= 0) { "列表中未找到目标条目：$target" }
            pos
        }
        else -> {
            val matchPos = existing.indexOfFirst { (it as? JsonPrimitive)?.content == target || it.toString() == target }
            if (matchPos >= 0) matchPos
            else target.toIntOrNull()?.takeIf { it in existing.indices } ?: -1
        }
    }

    private fun executeStorageListUpdate(
        store: CustomCardPackageStore,
        cardId: String,
        perms: Set<CustomCardPermission>,
        action: DeclarativeAction,
        safeCtx: DeclarativeEvalContext
    ): CustomCardActionOutcome {
        require(CustomCardPermission.STORAGE in perms) { "缺少 storage 权限" }
        val key = action.key.trim().ifEmpty { error("storage_list_update 操作缺少 key") }
        val rendered = DeclarativeTemplateEvaluator.renderText(action.value, safeCtx).trim()
        val effectiveIdx = resolveEffectiveSourceIndex(safeCtx)
        val updated = store.mutateStorage(cardId) { current ->
            val existingList = parseJsonList(current[key]).toMutableList()
            val resolvedIdx = resolveStorageListUpdateIndex(action, effectiveIdx, existingList.indices)
            if (resolvedIdx in existingList.indices) {
                val curElem = existingList[resolvedIdx]
                val patchObj = runCatchingCancellable { json.parseToJsonElement(rendered).jsonObject }.getOrNull()
                existingList[resolvedIdx] = if (curElem is JsonObject && patchObj != null) {
                    JsonObject(curElem + patchObj)
                } else JsonPrimitive(rendered)
                current[key] = json.encodeToString(JsonArray.serializer(), JsonArray(existingList))
            }
        }.getOrThrow()
        return CustomCardActionOutcome(updatedStorage = updated)
    }

    internal fun resolveStorageListUpdateIndex(
        action: DeclarativeAction,
        effectiveIdx: Int,
        indices: IntRange
    ): Int = when {
        action.index != null -> if (action.index in indices) action.index else -1
        action.targetMode.equals("index", ignoreCase = true) && action.delta >= 0.0 ->
            action.delta.toInt().takeIf { it in indices } ?: -1
        action.delta != 1.0 && action.delta >= 0.0 ->
            action.delta.toInt().takeIf { it in indices } ?: effectiveIdx.takeIf { it in indices } ?: -1
        else -> effectiveIdx.takeIf { it in indices } ?: -1
    }

    private fun executeLaunchApp(
        context: Context?,
        perms: Set<CustomCardPermission>,
        action: DeclarativeAction,
        safeCtx: DeclarativeEvalContext
    ): CustomCardActionOutcome {
        require(CustomCardPermission.APPS_LAUNCH in perms) { "缺少 apps.launch 权限" }
        val pkg = DeclarativeTemplateEvaluator.renderText(action.value.ifBlank { action.key }, safeCtx).trim().ifEmpty { error("应用包名为空") }
        check(context != null && CustomCardHostDataProviders.launchInstalledApp(context, pkg)) { "无法启动应用：$pkg" }
        return CustomCardActionOutcome(requestClosePanel = true)
    }

    private fun executeSystemGesture(
        context: Context?,
        perms: Set<CustomCardPermission>,
        action: DeclarativeAction,
        ctx: DeclarativeEvalContext
    ): CustomCardActionOutcome {
        require(CustomCardPermission.SYSTEM_CONTROL in perms) { "缺少 system.control 权限" }
        val a11y = (context?.applicationContext as? SystemAccessibilityActionsOwner)?.currentSystemAccessibilityActions()
            ?: error("无障碍服务未连接")
        val target = DeclarativeTemplateEvaluator.renderText(action.value.ifBlank { action.key }, ctx).trim().uppercase(Locale.ROOT)
        val ok = when (target) {
            "BACK" -> a11y.performBack()
            "HOME" -> a11y.performHome()
            "RECENT", "RECENTS" -> a11y.performRecents()
            "NOTIFICATIONS" -> a11y.performNotifications()
            "QUICK_SETTINGS" -> a11y.performQuickSettings()
            else -> false
        }
        check(ok) { "不支持或无法执行手势：$target" }
        return CustomCardActionOutcome()
    }

    private val IO_ACTIONS = setOf(
        "storage_set", "storage_inc", "storage_toggle", "storage_remove", "storage_clear",
        "storage_list_add", "storage_push", "storage_list_remove", "storage_remove_at",
        "storage_list_update", "stash", "http_request"
    )
}
