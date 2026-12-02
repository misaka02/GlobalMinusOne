package com.example.globalminusone.system.customcard

import android.content.Context
import com.example.globalminusone.data.customcard.CustomCardManifest
import com.example.globalminusone.data.customcard.CustomCardPackageStore
import com.example.globalminusone.data.customcard.CustomCardPermission
import com.example.globalminusone.data.customcard.DeclarativeHttpSource
import java.net.URI
import java.util.Locale
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

internal interface WebCardHostCallbacks {
    fun readActivePackage(): String
    fun readThemeJson(): JsonObject
    fun showToast(message: String)
    fun copyText(text: String)
    fun readClipboard(): String
    fun writeStash(text: String)
    fun openUri(url: String): Boolean
    fun requestExpandPod()
}

internal object CustomCardWebBridgeHandler {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    suspend fun dispatch(
        method: String,
        payloadJson: String,
        manifest: CustomCardManifest,
        props: Map<String, String>,
        store: CustomCardPackageStore,
        callbacks: WebCardHostCallbacks,
        context: Context? = null,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO
    ): Result<JsonElement> = runCatching {
        require(payloadJson.toByteArray(Charsets.UTF_8).size <= CustomCardWebSecurity.MAX_BRIDGE_PAYLOAD_BYTES) {
            "桥接请求参数超过 64 KB 上限"
        }
        val payload = if (payloadJson.isBlank()) {
            JsonObject(emptyMap())
        } else {
            json.parseToJsonElement(payloadJson).jsonObject
        }
        val perms = manifest.parsedPermissions()
        when (method.trim()) {
            "getProps" -> JsonObject(props.mapValues { JsonPrimitive(it.value) })
            "getTheme" -> callbacks.readThemeJson()
            "metrics" -> withContext(ioDispatcher) { handleMetrics(context, manifest, callbacks) }
            "storage.get" -> withContext(ioDispatcher) { handleStorageGet(store, manifest.id, perms, payload) }
            "storage.set" -> withContext(ioDispatcher) { handleStorageSet(store, manifest.id, perms, payload) }
            "storage.remove" -> withContext(ioDispatcher) { handleStorageRemove(store, manifest.id, perms, payload) }
            "fetch" -> handleFetch(manifest, perms, payload)
            "copy", "readClipboard", "stash", "openUri", "toast", "expandPod" ->
                dispatchUiOrSystem(method.trim(), perms, payload, callbacks)
            else -> error("不支持的桥接方法：$method")
        }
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

    private fun handleStorageGet(
        store: CustomCardPackageStore,
        cardId: String,
        perms: Set<CustomCardPermission>,
        payload: JsonObject
    ): JsonElement {
        require(CustomCardPermission.STORAGE in perms) { "缺少 storage 权限" }
        val all = store.readStorage(cardId)
        val key = payload["key"]?.jsonPrimitive?.contentOrNull?.trim()
        return if (key.isNullOrEmpty()) {
            JsonObject(all.mapValues { JsonPrimitive(it.value) })
        } else {
            all[key]?.let { JsonPrimitive(it) } ?: JsonNull
        }
    }

    private fun handleStorageSet(
        store: CustomCardPackageStore,
        cardId: String,
        perms: Set<CustomCardPermission>,
        payload: JsonObject
    ): JsonElement {
        require(CustomCardPermission.STORAGE in perms) { "缺少 storage 权限" }
        val key = payload["key"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        require(key.isNotEmpty()) { "storage.set 缺少 key" }
        val value = payload["value"]?.jsonPrimitive?.contentOrNull ?: ""
        store.mutateStorage(cardId) { it[key] = value }.getOrThrow()
        return JsonPrimitive(true)
    }

    private fun handleStorageRemove(
        store: CustomCardPackageStore,
        cardId: String,
        perms: Set<CustomCardPermission>,
        payload: JsonObject
    ): JsonElement {
        require(CustomCardPermission.STORAGE in perms) { "缺少 storage 权限" }
        val key = payload["key"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        require(key.isNotEmpty()) { "storage.remove 缺少 key" }
        store.mutateStorage(cardId) { it.remove(key) }.getOrThrow()
        return JsonPrimitive(true)
    }

    private suspend fun handleFetch(
        manifest: CustomCardManifest,
        perms: Set<CustomCardPermission>,
        payload: JsonObject
    ): JsonObject {
        require(CustomCardPermission.NETWORK in perms) { "缺少 network 权限" }
        val url = payload["url"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        require(url.isNotEmpty()) { "fetch 缺少 url" }
        val timeoutSec = payload["timeoutSec"]?.jsonPrimitive?.intOrNull ?: 8
        val headersObj = payload["headers"] as? JsonObject
        val headers = headersObj?.entries?.mapNotNull { (k, v) ->
            (v as? JsonPrimitive)?.contentOrNull?.let { k to it }
        }?.toMap().orEmpty()
        val resp = CustomCardHostGateway.fetchHttpsText(
            source = DeclarativeHttpSource(url = url, method = "GET", headers = headers, timeoutSec = timeoutSec),
            manifest = manifest,
            resolvedUrl = url
        ).getOrThrow()
        return buildJsonObject {
            put("ok", true)
            put("status", resp.statusCode)
            put("text", resp.body)
        }
    }

    private fun dispatchUiOrSystem(
        method: String,
        perms: Set<CustomCardPermission>,
        payload: JsonObject,
        callbacks: WebCardHostCallbacks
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
        "stash" -> {
            require(CustomCardPermission.STASH_WRITE in perms) { "缺少 stash.write 权限" }
            val text = payload["text"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            require(text.isNotEmpty()) { "写入中转站的内容为空" }
            callbacks.writeStash(text)
            JsonPrimitive(true)
        }
        "openUri" -> {
            require(CustomCardPermission.OPEN_URI in perms) { "缺少 open.uri 权限" }
            val target = payload["url"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val scheme = runCatching { URI(target).scheme?.lowercase(Locale.ROOT) }.getOrNull()
            require(scheme == "https" || scheme == "http") { "仅允许打开 http/https 链接" }
            require(callbacks.openUri(target)) { "无法打开目标链接" }
            JsonPrimitive(true)
        }
        "toast" -> {
            val msg = payload["message"]?.jsonPrimitive?.contentOrNull.orEmpty().take(120)
            if (msg.isNotBlank()) callbacks.showToast(msg)
            JsonPrimitive(true)
        }
        else -> {
            callbacks.requestExpandPod()
            JsonPrimitive(true)
        }
    }
}
