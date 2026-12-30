package com.example.globalminusone.system.customcard

import android.content.Context
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.customcard.CustomCardManifest
import com.example.globalminusone.data.customcard.CustomCardPackageStore
import com.example.globalminusone.data.customcard.CustomCardPermission
import com.example.globalminusone.data.customcard.CustomCardStorageReadResult
import com.example.globalminusone.data.customcard.DeclarativeHttpSource
import com.example.globalminusone.system.media.MediaSessionMetadataBridge
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

internal interface WebCardWorkspaceCallbacks {
    fun readClipboardHistory(limit: Int): JsonArray = JsonArray(emptyList())
    fun readNoteText(): String = ""
    fun writeNoteText(text: String): Boolean = false
    fun readTodos(): JsonArray = JsonArray(emptyList())
    fun addTodo(content: String): Boolean = false
    fun toggleTodo(id: String): Boolean = false
    fun deleteTodo(id: String): Boolean = false
}

internal interface WebCardHostCallbacks : WebCardWorkspaceCallbacks {
    fun readActivePackage(): String
    fun readThemeJson(): JsonObject
    fun showToast(message: String)
    fun copyText(text: String)
    fun readClipboard(): String
    fun writeStash(text: String): Boolean
    fun openUri(url: String): Boolean
    fun requestExpandPod()
    fun openAiWindow(prompt: String): Boolean = false
    fun openPanelPage(target: String): Boolean = false
    fun onExternalNavigationLaunched() {}
    fun performHaptic() {}
}

internal object CustomCardWebBridgeHandler {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    suspend fun dispatch(
        method: String,
        payloadJson: String,
        manifest: CustomCardManifest,
        props: Map<String, String>,
        store: CustomCardPackageStore?,
        callbacks: WebCardHostCallbacks,
        context: Context? = null,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
        previewStorage: MutableMap<String, String>? = null
    ): Result<JsonElement> = runCatchingCancellable {
        require(payloadJson.toByteArray(Charsets.UTF_8).size <= CustomCardWebSecurity.MAX_BRIDGE_PAYLOAD_BYTES) {
            "桥接请求参数超过 64 KB 上限"
        }
        val payload = if (payloadJson.isBlank()) JsonObject(emptyMap()) else json.parseToJsonElement(payloadJson).jsonObject
        val perms = manifest.parsedPermissions()
        val op = method.trim()
        when (op) {
            "capabilities" -> buildCapabilities(manifest, perms)
            "getProps" -> JsonObject(props.mapValues { JsonPrimitive(it.value) })
            "getTheme" -> callbacks.readThemeJson()
            "metrics" -> withContext(ioDispatcher) { handleMetrics(context, manifest, callbacks) }
            "storage.get", "storage.set", "storage.remove", "storage.clear" ->
                withContext(ioDispatcher) { handleStorage(op, store, manifest.id, perms, payload, previewStorage) }
            "fetch" -> handleFetch(manifest, perms, payload, ioDispatcher)
            "stashList", "notes.get", "notes.set", "todos.list", "todos.add", "todos.toggle", "todos.delete" ->
                dispatchWorkspaceData(op, perms, payload, callbacks, context, ioDispatcher)
            "apps.list", "apps.launch", "usage.today" ->
                dispatchAppsAndUsage(op, perms, payload, callbacks, context, ioDispatcher)
            "media.status", "media.track", "media.command" ->
                withContext(ioDispatcher) { dispatchMedia(op, perms, payload, context) }
            else -> dispatchUiOrSystem(op, perms, payload, callbacks, ioDispatcher)
        }
    }

    private fun buildCapabilities(manifest: CustomCardManifest, perms: Set<CustomCardPermission>): JsonObject = buildJsonObject {
        put("permissions", buildJsonArray { perms.forEach { add(JsonPrimitive(it.key)) } })
        put("allowedDomains", buildJsonArray { manifest.normalizedDomains().forEach { add(JsonPrimitive(it)) } })
    }

    private fun handleMetrics(
        context: Context?,
        manifest: CustomCardManifest,
        callbacks: WebCardHostCallbacks
    ): JsonObject {
        val map = if (context != null) {
            CustomCardHostGateway.readHostMetrics(context, manifest, callbacks::readActivePackage)
        } else {
            val base = linkedMapOf("time" to "00:00", "date" to "01-01")
            if (CustomCardPermission.SYSTEM_METRICS in manifest.parsedPermissions()) {
                base["activeApp"] = callbacks.readActivePackage().ifBlank { "未知" }
            }
            base
        }
        return JsonObject(map.mapValues { JsonPrimitive(it.value) })
    }

    private fun handleStorage(
        op: String,
        store: CustomCardPackageStore?,
        cardId: String,
        perms: Set<CustomCardPermission>,
        payload: JsonObject,
        previewStorage: MutableMap<String, String>?
    ): JsonElement {
        require(CustomCardPermission.STORAGE in perms) { "缺少 storage 权限" }
        val key = payload["key"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        return when (op) {
            "storage.get" -> {
                val all = readBridgeStorageSnapshot(store, cardId, previewStorage)
                if (key.isEmpty()) JsonObject(all.mapValues { JsonPrimitive(it.value) })
                else all[key]?.let(::JsonPrimitive) ?: JsonNull
            }
            "storage.set" -> {
                require(key.isNotEmpty()) { "storage.set 缺少 key" }
                val value = payload["value"]?.jsonPrimitive?.contentOrNull ?: ""
                mutateBridgeStorage(store, cardId, previewStorage) { it[key] = value }
                JsonPrimitive(true)
            }
            "storage.clear" -> {
                mutateBridgeStorage(store, cardId, previewStorage) { it.clear() }
                JsonPrimitive(true)
            }
            else -> {
                require(key.isNotEmpty()) { "storage.remove 缺少 key" }
                mutateBridgeStorage(store, cardId, previewStorage) { it.remove(key) }
                JsonPrimitive(true)
            }
        }
    }

    private fun readBridgeStorageSnapshot(
        store: CustomCardPackageStore?,
        cardId: String,
        previewStorage: MutableMap<String, String>?
    ): Map<String, String> {
        if (previewStorage != null) return synchronized(previewStorage) { previewStorage.toMap() }
        val activeStore = store ?: error("卡片存储不可用")
        return when (val read = activeStore.readStorageResult(cardId)) {
            CustomCardStorageReadResult.Missing -> emptyMap()
            is CustomCardStorageReadResult.Available -> read.values
            is CustomCardStorageReadResult.Corrupt -> error("卡片私有存储已损坏：${read.reason}")
        }
    }

    private fun mutateBridgeStorage(
        store: CustomCardPackageStore?,
        cardId: String,
        previewStorage: MutableMap<String, String>?,
        mutator: (MutableMap<String, String>) -> Unit
    ) {
        if (previewStorage != null) {
            synchronized(previewStorage) { mutator(previewStorage) }
            return
        }
        val activeStore = store ?: error("卡片存储不可用")
        activeStore.mutateStorage(cardId, mutator).getOrThrow()
    }

    private suspend fun handleFetch(
        manifest: CustomCardManifest,
        perms: Set<CustomCardPermission>,
        payload: JsonObject,
        ioDispatcher: CoroutineDispatcher
    ): JsonObject {
        require(CustomCardPermission.NETWORK in perms) { "缺少 network 权限" }
        val url = payload["url"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        require(url.isNotEmpty()) { "fetch 缺少 url" }
        val method = payload["method"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty().ifEmpty { "GET" }
        val body = payload["body"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val timeoutSec = payload["timeoutSec"]?.jsonPrimitive?.intOrNull ?: 8
        val headersObj = payload["headers"] as? JsonObject
        val headers = headersObj?.entries?.mapNotNull { (k, v) ->
            (v as? JsonPrimitive)?.contentOrNull?.let { k to it }
        }?.toMap().orEmpty()
        val resp = CustomCardHostGateway.fetchHttpsText(
            source = DeclarativeHttpSource(url = url, method = method, headers = headers, timeoutSec = timeoutSec, body = body),
            manifest = manifest,
            resolvedUrl = url,
            ioDispatcher = ioDispatcher
        ).getOrThrow()
        return buildJsonObject {
            put("ok", true)
            put("status", resp.statusCode)
            put("text", resp.body)
        }
    }

    private suspend fun dispatchWorkspaceData(
        method: String,
        perms: Set<CustomCardPermission>,
        payload: JsonObject,
        callbacks: WebCardHostCallbacks,
        context: Context?,
        ioDispatcher: CoroutineDispatcher
    ): JsonElement = when (method) {
        "stashList" -> {
            require(CustomCardPermission.STASH_READ in perms) { "缺少 stash.read 权限" }
            val limit = payload["limit"]?.jsonPrimitive?.intOrNull ?: 20
            context?.let { withContext(ioDispatcher) { CustomCardHostDataProviders.readStashItemsJson(it, limit) } }
                ?: JsonArray(emptyList())
        }
        "notes.get" -> {
            require(CustomCardPermission.NOTES_READ in perms) { "缺少 notes.read 权限" }
            JsonPrimitive(callbacks.readNoteText())
        }
        "notes.set" -> {
            require(CustomCardPermission.NOTES_WRITE in perms) { "缺少 notes.write 权限" }
            JsonPrimitive(withContext(ioDispatcher) { callbacks.writeNoteText(payload["text"]?.jsonPrimitive?.contentOrNull.orEmpty()) })
        }
        "todos.list" -> {
            require(CustomCardPermission.NOTES_READ in perms) { "缺少 notes.read 权限" }
            callbacks.readTodos()
        }
        "todos.add" -> {
            require(CustomCardPermission.NOTES_WRITE in perms) { "缺少 notes.write 权限" }
            val content = payload["text"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            require(content.isNotEmpty()) { "待办内容不能为空" }
            JsonPrimitive(withContext(ioDispatcher) { callbacks.addTodo(content) })
        }
        "todos.toggle" -> {
            require(CustomCardPermission.NOTES_WRITE in perms) { "缺少 notes.write 权限" }
            val id = payload["id"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            require(id.isNotEmpty()) { "todos.toggle 缺少 id" }
            JsonPrimitive(withContext(ioDispatcher) { callbacks.toggleTodo(id) })
        }
        else -> {
            require(CustomCardPermission.NOTES_WRITE in perms) { "缺少 notes.write 权限" }
            val id = payload["id"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            require(id.isNotEmpty()) { "todos.delete 缺少 id" }
            JsonPrimitive(withContext(ioDispatcher) { callbacks.deleteTodo(id) })
        }
    }

    private suspend fun dispatchAppsAndUsage(
        method: String,
        perms: Set<CustomCardPermission>,
        payload: JsonObject,
        callbacks: WebCardHostCallbacks,
        context: Context?,
        ioDispatcher: CoroutineDispatcher
    ): JsonElement = when (method) {
        "apps.list" -> {
            require(CustomCardPermission.APPS_READ in perms) { "缺少 apps.read 权限" }
            val q = payload["query"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val limit = payload["limit"]?.jsonPrimitive?.intOrNull ?: 60
            context?.let { withContext(ioDispatcher) { CustomCardHostDataProviders.listInstalledAppsJson(it, q, limit) } }
                ?: JsonArray(emptyList())
        }
        "apps.launch" -> {
            require(CustomCardPermission.APPS_LAUNCH in perms) { "缺少 apps.launch 权限" }
            val pkg = payload["packageName"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            require(pkg.isNotEmpty()) { "apps.launch 缺少 packageName" }
            val launched = context?.let {
                withContext(ioDispatcher) { CustomCardHostDataProviders.launchInstalledApp(it, pkg) }
            } == true
            if (launched) callbacks.onExternalNavigationLaunched()
            JsonPrimitive(launched)
        }
        else -> {
            require(CustomCardPermission.USAGE_READ in perms) { "缺少 usage.read 权限" }
            val limit = payload["limit"]?.jsonPrimitive?.intOrNull ?: 10
            context?.let { withContext(ioDispatcher) { CustomCardHostDataProviders.readTodayUsageJson(it, limit) } }
                ?: buildJsonObject { put("granted", false); put("totalMinutes", 0); put("topApps", JsonArray(emptyList())) }
        }
    }

    private fun dispatchMedia(
        method: String,
        perms: Set<CustomCardPermission>,
        payload: JsonObject,
        context: Context?
    ): JsonElement {
        require(CustomCardPermission.MEDIA_CONTROL in perms) { "缺少 media.control 权限" }
        if (method == "media.status") {
            return context?.let { CustomCardHostDataProviders.readMediaStatusJson(it) } ?: JsonObject(emptyMap())
        }
        if (method == "media.track") {
            val t = MediaSessionMetadataBridge.activeTrack.value
            return buildJsonObject {
                put("available", t != null)
                put("title", t?.title.orEmpty())
                put("artist", t?.artist.orEmpty())
                put("packageName", t?.packageName.orEmpty())
                put("isPlaying", t?.isPlaying == true)
                put("positionMs", t?.positionMs ?: 0L)
                put("durationMs", t?.durationMs ?: 0L)
            }
        }
        val cmd = payload["command"]?.jsonPrimitive?.contentOrNull.orEmpty()
        return JsonPrimitive(context?.let { CustomCardHostDataProviders.dispatchMediaCommand(it, cmd) } == true)
    }

    private suspend fun dispatchUiOrSystem(
        method: String,
        perms: Set<CustomCardPermission>,
        payload: JsonObject,
        callbacks: WebCardHostCallbacks,
        ioDispatcher: CoroutineDispatcher
    ): JsonElement = when (method) {
        "copy" -> {
            require(CustomCardPermission.CLIPBOARD_WRITE in perms) { "缺少 clipboard.write 权限" }
            callbacks.copyText(payload["text"]?.jsonPrimitive?.contentOrNull.orEmpty())
            JsonPrimitive(true)
        }
        "readClipboard" -> {
            require(CustomCardPermission.CLIPBOARD_READ in perms) { "缺少 clipboard.read 权限" }
            JsonPrimitive(callbacks.readClipboard())
        }
        "clipboardHistory" -> {
            require(CustomCardPermission.CLIPBOARD_READ in perms) { "缺少 clipboard.read 权限" }
            callbacks.readClipboardHistory(payload["limit"]?.jsonPrimitive?.intOrNull ?: 20)
        }
        "stash" -> {
            require(CustomCardPermission.STASH_WRITE in perms) { "缺少 stash.write 权限" }
            val text = payload["text"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            require(text.isNotEmpty()) { "写入中转站的内容为空" }
            val added = withContext(ioDispatcher) { callbacks.writeStash(text) }
            JsonPrimitive(added)
        }
        "openUri" -> {
            require(CustomCardPermission.OPEN_URI in perms) { "缺少 open.uri 权限" }
            val target = payload["url"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            validateExternalHttpUri(target)
            require(callbacks.openUri(target)) { "无法打开目标链接" }
            callbacks.onExternalNavigationLaunched()
            JsonPrimitive(true)
        }
        "toast" -> {
            val msg = payload["message"]?.jsonPrimitive?.contentOrNull.orEmpty().take(120)
            if (msg.isNotBlank()) callbacks.showToast(msg)
            JsonPrimitive(true)
        }
        "haptic" -> {
            callbacks.performHaptic()
            JsonPrimitive(true)
        }
        "panel.openAi" -> {
            val prompt = payload["prompt"]?.jsonPrimitive?.contentOrNull.orEmpty().take(2000)
            JsonPrimitive(callbacks.openAiWindow(prompt))
        }
        "panel.openPage" -> {
            val target = payload["target"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            require(target.isNotEmpty()) { "panel.openPage 缺少 target" }
            JsonPrimitive(callbacks.openPanelPage(target))
        }
        "expandPod" -> {
            callbacks.requestExpandPod()
            JsonPrimitive(true)
        }
        else -> error("不支持的桥接方法：$method")
    }
}
