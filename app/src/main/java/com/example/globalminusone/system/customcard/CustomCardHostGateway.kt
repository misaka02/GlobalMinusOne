package com.example.globalminusone.system.customcard

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import com.example.globalminusone.core.async.CancellableHttpDisconnect
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.customcard.CustomCardManifest
import com.example.globalminusone.data.customcard.CustomCardPackageStore
import com.example.globalminusone.data.customcard.CustomCardPermission
import com.example.globalminusone.data.customcard.DeclarativeAction
import com.example.globalminusone.data.customcard.DeclarativeEvalContext
import com.example.globalminusone.data.customcard.DeclarativeHttpSource
import com.example.globalminusone.data.customcard.DeclarativeTemplateEvaluator
import com.example.globalminusone.data.customcard.resolveJsonPathText
import com.example.globalminusone.data.storage.StashWriteOutcome
import com.example.globalminusone.data.storage.TransferStashStore
import com.example.globalminusone.data.storage.addTextToStashWithResult
import com.example.globalminusone.system.SystemMonitor
import com.example.globalminusone.system.copyTextWithToast
import com.example.globalminusone.system.readPrimaryClipTextSafely
import com.example.globalminusone.system.startActivitySafely
import java.net.InetAddress
import java.net.URI
import java.net.URL
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.HttpsURLConnection
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

internal class CustomCardActionOutcome(
    val message: String = "",
    val requestRefresh: Boolean = false,
    val requestExpandPod: Boolean = false,
    val requestHaptic: Boolean = false,
    val requestClosePanel: Boolean = false,
    val updatedStorage: Map<String, String>? = null
)

internal data class CustomCardHttpResponse(
    val statusCode: Int,
    val body: String,
    val contentType: String = ""
)

internal object CustomCardHostGateway {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val metricsLock = Any()
    private val httpGuardsByCard = ConcurrentHashMap<String, CustomCardBridgeGuard>()
    @Volatile
    private var cachedSnapshotAtMs: Long = -1L
    private var cachedSnapshot: com.example.globalminusone.system.HardwareStatus? = null
    private var cachedExtras: Map<String, String> = emptyMap()
    private const val METRICS_CACHE_TTL_MS = 1_000L

    fun isDisallowedAddress(address: InetAddress): Boolean =
        CustomCardNetworkSecurity.isDisallowedAddress(address)

    fun validateHttpsUrlForCard(url: String, manifest: CustomCardManifest): Result<URL> =
        CustomCardNetworkSecurity.validateHttpsUrlForCard(url, manifest)

    suspend fun fetchHttpsJson(
        source: DeclarativeHttpSource,
        manifest: CustomCardManifest,
        resolvedUrl: String,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO
    ): Result<JsonElement> {
        val textRes = fetchHttpsText(source, manifest, resolvedUrl, ioDispatcher)
        val resp = textRes.getOrElse { return Result.failure(it) }
        return runCatchingCancellable {
            require(!isHtmlHttpResponse(resp.body, resp.contentType)) {
                "远端接口返回了 HTML 网页而非 JSON 数据"
            }
            json.parseToJsonElement(resp.body)
        }
    }

    suspend fun fetchHttpsText(
        source: DeclarativeHttpSource,
        manifest: CustomCardManifest,
        resolvedUrl: String,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO
    ): Result<CustomCardHttpResponse> = withContext(ioDispatcher) {
        val connRef = AtomicReference<HttpsURLConnection?>(null)
        suspendCancellableCoroutine { cont ->
            cont.invokeOnCancellation {
                val activeConn = connRef.getAndSet(null) ?: return@invokeOnCancellation
                CancellableHttpDisconnect.disconnectAsync(activeConn)
            }
            val fetchTask = Runnable {
                deliverCancellableCardFetch(cont, connRef, source, manifest, resolvedUrl)
            }
            if (ioDispatcher.isDispatchNeeded(EmptyCoroutineContext)) {
                ioDispatcher.dispatch(EmptyCoroutineContext, fetchTask)
            } else {
                fetchTask.run()
            }
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun deliverCancellableCardFetch(
        cont: CancellableContinuation<Result<CustomCardHttpResponse>>,
        connRef: AtomicReference<HttpsURLConnection?>,
        source: DeclarativeHttpSource,
        manifest: CustomCardManifest,
        resolvedUrl: String
    ) {
        try {
            val result = executeBlockingHttpsText(source, manifest, resolvedUrl, connRef) { cont.isActive }
            if (cont.isActive) cont.resume(result)
        } catch (c: CancellationException) {
            if (cont.isActive) cont.cancel(c)
        } catch (err: Throwable) {
            if (cont.isActive) cont.resumeWithException(err)
        }
    }

    private fun executeBlockingHttpsText(
        source: DeclarativeHttpSource,
        manifest: CustomCardManifest,
        resolvedUrl: String,
        connRef: AtomicReference<HttpsURLConnection?>,
        isStillActive: () -> Boolean
    ): Result<CustomCardHttpResponse> = runCatchingCancellable {
        val cleanMethod = source.method.trim().uppercase(Locale.ROOT).ifEmpty { "GET" }
        require(cleanMethod == "GET" || cleanMethod == "POST") { "当前仅支持 GET / POST 请求" }
        var currentSource = source.copy(method = cleanMethod)
        var currentUrl = validateHttpsUrlForCard(resolvedUrl, manifest).getOrThrow()
        var hops = 0
        while (true) {
            if (!isStillActive()) throw CancellationException("Custom card HTTP cancelled")
            val addresses = CustomCardNetworkSecurity.verifyAndListPublicAddresses(currentUrl.host)
            val conn = CustomCardNetworkSecurity.openPinnedRequestWithFallback(currentUrl, addresses, currentSource)
            connRef.set(conn)
            try {
                if (!isStillActive()) throw CancellationException("Custom card HTTP cancelled")
                val code = conn.responseCode
                if (code in setOf(301, 302, 303, 307, 308)) {
                    hops++
                    require(hops <= CustomCardNetworkSecurity.MAX_REDIRECT_HOPS) { "重定向次数过多" }
                    val (nextUrl, nextSource) = CustomCardNetworkSecurity.resolveRedirectStep(
                        currentUrl, code, conn.getHeaderField("Location").orEmpty(), currentSource, manifest
                    )
                    currentUrl = nextUrl
                    currentSource = nextSource
                    continue
                }
                require(code in 200..299) { "HTTP 请求失败 ($code)" }
                val raw = CustomCardNetworkSecurity.readCappedUtf8(conn.inputStream)
                return@runCatchingCancellable CustomCardHttpResponse(
                    statusCode = code,
                    body = raw,
                    contentType = conn.contentType.orEmpty()
                )
            } finally {
                if (connRef.compareAndSet(conn, null)) conn.disconnect() else runCatchingCancellable { conn.disconnect() }
            }
        }
        error("HTTP 请求未返回响应")
    }

    fun readHostMetrics(
        context: Context,
        manifest: CustomCardManifest,
        activePackageProvider: () -> String
    ): Map<String, String> {
        val cal = Calendar.getInstance()
        val year = cal.get(Calendar.YEAR)
        val month = cal.get(Calendar.MONTH) + 1
        val day = cal.get(Calendar.DAY_OF_MONTH)
        val hour = cal.get(Calendar.HOUR_OF_DAY)
        val minute = cal.get(Calendar.MINUTE)
        val second = cal.get(Calendar.SECOND)
        val weekdays = arrayOf("周日", "周一", "周二", "周三", "周四", "周五", "周六")
        val metrics = linkedMapOf(
            "time" to String.format(Locale.ROOT, "%02d:%02d", hour, minute),
            "timeSec" to String.format(Locale.ROOT, "%02d:%02d:%02d", hour, minute, second),
            "date" to String.format(Locale.ROOT, "%02d-%02d", month, day),
            "fullDate" to String.format(Locale.ROOT, "%04d-%02d-%02d", year, month, day),
            "weekday" to weekdays[(cal.get(Calendar.DAY_OF_WEEK) - 1).coerceIn(0, 6)],
            "timestampMs" to cal.timeInMillis.toString()
        )
        if (CustomCardPermission.SYSTEM_METRICS !in manifest.parsedPermissions()) return metrics
        val (status, extras) = readCachedSystemSnapshot(context)
        val activePkg = activePackageProvider().ifBlank { "未知" }
        metrics["deviceModel"] = android.os.Build.MODEL.orEmpty()
        metrics["battery"] = status.batteryLevel.toString()
        metrics["charging"] = if (status.isCharging) "充电中" else "未充电"
        metrics["isCharging"] = status.isCharging.toString()
        metrics["batteryTemp"] = formatOneDecimal(status.batteryTempCelsius)
        metrics["batteryVoltageMv"] = status.batteryVoltageMv.toString()
        metrics["batteryCurrentMa"] = status.batteryCurrentMa.toString()
        metrics["batteryPowerW"] = formatOneDecimal(status.batteryPowerWatts)
        metrics["ramPercent"] = status.ramPercent.toString()
        metrics["ramUsedGb"] = formatOneDecimal(status.ramUsedGb)
        metrics["ramTotalGb"] = formatOneDecimal(status.ramTotalGb)
        metrics["romPercent"] = status.romPercent.toString()
        metrics["romUsedGb"] = formatOneDecimal(status.romUsedGb)
        metrics["romTotalGb"] = formatOneDecimal(status.romTotalGb)
        metrics["rxSpeed"] = formatRate(status.rxBytesPerSec)
        metrics["txSpeed"] = formatRate(status.txBytesPerSec)
        metrics["rxBytesPerSec"] = status.rxBytesPerSec.toString()
        metrics["txBytesPerSec"] = status.txBytesPerSec.toString()
        metrics["activeApp"] = activePkg
        metrics["activeAppName"] = if (activePkg == "未知") "未知" else CustomCardHostDataProviders.resolveAppLabel(context, activePkg)
        metrics.putAll(extras)
        return metrics
    }

    private fun readCachedSystemSnapshot(
        context: Context
    ): Pair<com.example.globalminusone.system.HardwareStatus, Map<String, String>> = synchronized(metricsLock) {
        val nowMs = runCatchingCancellable { android.os.SystemClock.elapsedRealtime() }.getOrDefault(System.currentTimeMillis())
        val cached = cachedSnapshot
        if (cached != null && cachedSnapshotAtMs >= 0L && nowMs - cachedSnapshotAtMs in 0L..METRICS_CACHE_TTL_MS) {
            return@synchronized cached to cachedExtras
        }
        val fresh = SystemMonitor.snapshot(context)
        val extras = CustomCardHostDataProviders.readSystemExtras(context)
        cachedSnapshot = fresh
        cachedExtras = extras
        cachedSnapshotAtMs = nowMs
        fresh to extras
    }

    suspend fun executeActionChain(
        context: Context,
        store: CustomCardPackageStore,
        manifest: CustomCardManifest,
        actions: List<DeclarativeAction>,
        evalCtx: DeclarativeEvalContext,
        hostCallbacks: DeclarativeHostCallbacks? = null,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
        manifestGuard: (suspend () -> CustomCardManifest)? = null
    ): Result<CustomCardActionOutcome> {
        var curCtx = evalCtx
        var lastStorage: Map<String, String>? = null
        var needRefresh = false
        var needExpand = false
        var needHaptic = false
        var needClosePanel = false
        var lastMsg = ""
        for (act in actions) {
            val activeManifest = if (manifestGuard != null) {
                runCatchingCancellable { manifestGuard() }.getOrElse { return Result.failure(it) }
            } else manifest
            if (!DeclarativeTemplateEvaluator.evaluateCondition(act.whenExpr, curCtx)) continue
            val res = executeActionAsync(context, store, activeManifest, act, curCtx, hostCallbacks, ioDispatcher, manifestGuard)
            val outcome = res.getOrElse { return Result.failure(it) }
            outcome.updatedStorage?.let { st ->
                lastStorage = st
                curCtx = curCtx.copy(storage = st)
            }
            if (outcome.message.isNotBlank()) lastMsg = outcome.message
            needRefresh = needRefresh || outcome.requestRefresh
            needExpand = needExpand || outcome.requestExpandPod
            needHaptic = needHaptic || outcome.requestHaptic
            needClosePanel = needClosePanel || outcome.requestClosePanel
        }
        return Result.success(
            CustomCardActionOutcome(
                message = lastMsg,
                requestRefresh = needRefresh,
                requestExpandPod = needExpand,
                requestHaptic = needHaptic,
                requestClosePanel = needClosePanel,
                updatedStorage = lastStorage
            )
        )
    }

    suspend fun executeActionAsync(
        context: Context,
        store: CustomCardPackageStore,
        manifest: CustomCardManifest,
        action: DeclarativeAction,
        evalCtx: DeclarativeEvalContext,
        hostCallbacks: DeclarativeHostCallbacks? = null,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
        manifestGuard: (suspend () -> CustomCardManifest)? = null
    ): Result<CustomCardActionOutcome> {
        val perms = manifest.parsedPermissions()
        val type = action.type.trim().lowercase(Locale.ROOT)
        if (type == "http_request") {
            return executeHttpRequestAction(store, manifest, perms, action, evalCtx, ioDispatcher, manifestGuard)
        }
        if (type == "clipboard_to_storage") {
            return runCatchingCancellable {
                require(CustomCardPermission.CLIPBOARD_READ in perms) { "缺少 clipboard.read 权限" }
                require(CustomCardPermission.STORAGE in perms) { "缺少 storage 权限" }
                val key = action.key.trim().ifEmpty { "clip" }
                val clip = readPrimaryClipTextSafely(context)
                val postManifest = manifestGuard?.invoke() ?: manifest
                require(CustomCardPermission.STORAGE in postManifest.parsedPermissions()) { "缺少 storage 权限" }
                val updated = withContext(ioDispatcher) {
                    store.mutateStorage(postManifest.id) { current -> current[key] = clip }.getOrThrow()
                }
                CustomCardActionOutcome(message = "已读取剪贴板", updatedStorage = updated)
            }
        }
        if (DeclarativeHostActionExecutor.isIoAction(type)) {
            return withContext(ioDispatcher) {
                executeAction(context, store, manifest, action, evalCtx, hostCallbacks)
            }
        }
        return executeAction(context, store, manifest, action, evalCtx, hostCallbacks)
    }

    private suspend fun executeHttpRequestAction(
        store: CustomCardPackageStore,
        manifest: CustomCardManifest,
        perms: Set<CustomCardPermission>,
        action: DeclarativeAction,
        evalCtx: DeclarativeEvalContext,
        ioDispatcher: CoroutineDispatcher,
        manifestGuard: (suspend () -> CustomCardManifest)? = null
    ): Result<CustomCardActionOutcome> = runCatchingCancellable {
        require(CustomCardPermission.NETWORK in perms) { "缺少 network 权限" }
        val guard = httpGuardsByCard.getOrPut(manifest.id) { CustomCardBridgeGuard() }
        guard.checkAndConsume("fetch").getOrThrow()
        val resolvedUrl = DeclarativeTemplateEvaluator.renderText(action.url, evalCtx).trim()
        val resolvedHeaders = action.headers.mapValues { (_, v) -> DeclarativeTemplateEvaluator.renderText(v, evalCtx) }
        val resolvedBody = DeclarativeTemplateEvaluator.renderText(action.body, evalCtx)
        val src = DeclarativeHttpSource(
            url = resolvedUrl,
            method = action.method.ifBlank { "GET" },
            headers = resolvedHeaders,
            body = resolvedBody
        )
        val resp = guard.withFetchSlot { fetchHttpsText(src, manifest, resolvedUrl, ioDispatcher).getOrThrow() }
        val postManifest = manifestGuard?.invoke() ?: manifest
        val nextStorage = persistHttpResponseStorageIfAllowed(
            store, postManifest.id, postManifest.parsedPermissions(), action, resp.body, ioDispatcher, resp.contentType
        )
        val msg = DeclarativeTemplateEvaluator.renderText(action.message, evalCtx)
        CustomCardActionOutcome(message = msg, requestRefresh = true, updatedStorage = nextStorage)
    }.fold(
        onSuccess = { Result.success(it) },
        onFailure = { err ->
            if (err is CancellationException) throw err
            val customMsg = action.failMessage.takeIf { it.isNotBlank() }
            Result.failure(IllegalStateException(customMsg ?: err.message ?: "请求失败", err))
        }
    )

    internal suspend fun persistHttpResponseStorageIfAllowed(
        store: CustomCardPackageStore,
        cardId: String,
        perms: Set<CustomCardPermission>,
        action: DeclarativeAction,
        body: String,
        ioDispatcher: CoroutineDispatcher,
        contentType: String = ""
    ): Map<String, String>? {
        val shouldPersist = CustomCardPermission.STORAGE in perms &&
            (action.saveToKey.isNotBlank() || action.responseMap.isNotEmpty())
        if (!shouldPersist) return null
        require(!isHtmlHttpResponse(body, contentType)) {
            "远端接口返回了 HTML 网页，已拒绝写入卡片存储"
        }
        val parsedJson = if (action.responseMap.isNotEmpty()) {
            runCatchingCancellable { json.parseToJsonElement(body) }.getOrElse { err ->
                throw IllegalStateException(
                    "远端接口返回非 JSON 响应，无法按 responseMap 映射写入存储：${err.message ?: err.javaClass.simpleName}",
                    err
                )
            }
        } else null
        return withContext(ioDispatcher) {
            store.mutateStorage(cardId) { cur ->
                if (action.saveToKey.isNotBlank()) cur[action.saveToKey.trim()] = body
                if (parsedJson != null) {
                    action.responseMap.forEach { (storeKey, jsonPath) ->
                        cur[storeKey] = resolveJsonPathText(parsedJson, jsonPath.removePrefix("data."))
                    }
                }
            }.getOrThrow()
        }
    }

    fun executeAction(
        context: Context,
        store: CustomCardPackageStore,
        manifest: CustomCardManifest,
        action: DeclarativeAction,
        evalCtx: DeclarativeEvalContext,
        hostCallbacks: DeclarativeHostCallbacks? = null
    ): Result<CustomCardActionOutcome> = runCatchingCancellable {
        val perms = manifest.parsedPermissions()
        val safeCtx = if (CustomCardPermission.STORAGE in perms) evalCtx else evalCtx.copy(storage = emptyMap())
        when (action.type.trim().lowercase(Locale.ROOT)) {
            "refresh" -> CustomCardActionOutcome(requestRefresh = true)
            "expand_pod" -> CustomCardActionOutcome(requestExpandPod = true)
            "toast" -> {
                val msg = DeclarativeTemplateEvaluator.renderText(action.message, safeCtx).take(120)
                if (msg.isNotBlank()) Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                CustomCardActionOutcome(message = msg)
            }
            "copy", "clipboard_copy" -> executeCopyAction(context, perms, action, safeCtx)
            "stash" -> executeStashAction(context, perms, action, safeCtx)
            "open_uri", "open_url" -> executeOpenUriAction(context, perms, action, safeCtx)
            "storage_set", "storage_inc" -> executeStorageMutation(store, manifest.id, perms, action, safeCtx)
            "clipboard_to_storage" -> executeClipboardToStorage(context, store, manifest.id, perms, action)
            else -> DeclarativeHostActionExecutor.tryExecuteExtendedAction(
                context = context,
                store = store,
                cardId = manifest.id,
                perms = perms,
                action = action,
                safeCtx = safeCtx,
                callbacks = hostCallbacks
            ) ?: error("不支持的卡片动作类型：${action.type}")
        }
    }

    internal fun executeStorageMutation(
        store: CustomCardPackageStore,
        cardId: String,
        perms: Set<CustomCardPermission>,
        action: DeclarativeAction,
        evalCtx: DeclarativeEvalContext
    ): CustomCardActionOutcome {
        require(CustomCardPermission.STORAGE in perms) { "缺少 storage 权限" }
        val key = action.key.trim()
        require(key.isNotEmpty()) { "storage 操作缺少 key" }
        val isSet = action.type.equals("storage_set", ignoreCase = true)
        val renderedValue = if (isSet) DeclarativeTemplateEvaluator.renderText(action.value, evalCtx) else ""
        val updated = store.mutateStorage(cardId) { current ->
            if (isSet) {
                current[key] = renderedValue
            } else {
                val prev = current[key]?.toDoubleOrNull() ?: 0.0
                current[key] = formatNumericString(prev + action.delta)
            }
        }.getOrThrow()
        return CustomCardActionOutcome(updatedStorage = updated)
    }

    internal fun applyClipboardToStorage(
        store: CustomCardPackageStore,
        cardId: String,
        perms: Set<CustomCardPermission>,
        key: String,
        clipText: String
    ): CustomCardActionOutcome {
        require(CustomCardPermission.CLIPBOARD_READ in perms) { "缺少 clipboard.read 权限" }
        require(CustomCardPermission.STORAGE in perms) { "缺少 storage 权限" }
        val safeKey = key.trim().ifEmpty { "clip" }
        val updated = store.mutateStorage(cardId) { current ->
            current[safeKey] = clipText
        }.getOrThrow()
        return CustomCardActionOutcome(message = "已读取剪贴板", updatedStorage = updated)
    }

    private fun executeClipboardToStorage(
        context: Context,
        store: CustomCardPackageStore,
        cardId: String,
        perms: Set<CustomCardPermission>,
        action: DeclarativeAction
    ): CustomCardActionOutcome {
        require(CustomCardPermission.CLIPBOARD_READ in perms) { "缺少 clipboard.read 权限" }
        require(CustomCardPermission.STORAGE in perms) { "缺少 storage 权限" }
        val key = action.key.trim().ifEmpty { "clip" }
        return applyClipboardToStorage(store, cardId, perms, key, readPrimaryClipTextSafely(context))
    }
}

private fun executeCopyAction(
    context: Context,
    perms: Set<CustomCardPermission>,
    action: DeclarativeAction,
    evalCtx: DeclarativeEvalContext
): CustomCardActionOutcome {
    require(CustomCardPermission.CLIPBOARD_WRITE in perms) { "缺少 clipboard.write 权限" }
    val payload = DeclarativeTemplateEvaluator.renderText(action.value, evalCtx)
    copyTextWithToast(context, "custom_card", payload, "已复制卡片内容")
    return CustomCardActionOutcome(message = "已复制")
}

private fun executeStashAction(
    context: Context,
    perms: Set<CustomCardPermission>,
    action: DeclarativeAction,
    evalCtx: DeclarativeEvalContext
): CustomCardActionOutcome {
    require(CustomCardPermission.STASH_WRITE in perms) { "缺少 stash.write 权限" }
    val payload = DeclarativeTemplateEvaluator.renderText(action.value, evalCtx).trim()
    require(payload.isNotEmpty()) { "写入中转站的内容为空" }
    when (addTextToStashWithResult(context, payload)) {
        StashWriteOutcome.SAVED -> Unit
        StashWriteOutcome.REJECTED_FULL -> throw IllegalArgumentException("中转站已满（30 条均已置顶），请先清理")
        StashWriteOutcome.PERSIST_FAILED -> throw IllegalArgumentException("中转站落盘失败，请检查存储空间")
    }
    return CustomCardActionOutcome(message = "已存入中转站")
}

internal fun isHtmlHttpResponse(body: String, contentType: String = ""): Boolean {
    if (contentType.contains("text/html", ignoreCase = true)) return true
    val trimmed = body.trimStart().lowercase(Locale.ROOT)
    return trimmed.startsWith("<!doctype html") ||
        trimmed.startsWith("<html") ||
        trimmed.startsWith("<head") ||
        trimmed.startsWith("<body")
}

internal fun validateExternalHttpUri(rawUrl: String): URI {
    val clean = rawUrl.trim()
    val uri = runCatchingCancellable { URI(clean) }.getOrElse {
        throw IllegalArgumentException("目标链接格式无效")
    }
    val scheme = uri.scheme?.lowercase(Locale.ROOT)
    require(scheme == "https" || scheme == "http") { "仅允许打开 http/https 链接" }
    require(uri.rawUserInfo.isNullOrBlank()) { "禁止打开包含凭据信息的链接" }
    require(!uri.host.isNullOrBlank()) { "链接缺少有效域名" }
    return uri
}

private fun executeOpenUriAction(
    context: Context,
    perms: Set<CustomCardPermission>,
    action: DeclarativeAction,
    evalCtx: DeclarativeEvalContext
): CustomCardActionOutcome {
    require(CustomCardPermission.OPEN_URI in perms) { "缺少 open.uri 权限" }
    val target = DeclarativeTemplateEvaluator.renderText(action.url, evalCtx).trim()
    validateExternalHttpUri(target)
    val parsed = Uri.parse(target)
    val ok = startActivitySafely(context, Intent(Intent.ACTION_VIEW, parsed))
    require(ok) { "无法打开目标链接" }
    return CustomCardActionOutcome(requestClosePanel = true)
}

private fun formatOneDecimal(value: Float): String =
    String.format(Locale.US, "%.1f", value)

private fun formatRate(bytesPerSec: Long): String = when {
    bytesPerSec >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB/s", bytesPerSec / (1024f * 1024f))
    bytesPerSec >= 1024L -> "${bytesPerSec / 1024L} KB/s"
    else -> "$bytesPerSec B/s"
}

private fun formatNumericString(value: Double): String {
    val rounded = value.toLong()
    return if (abs(value - rounded.toDouble()) < 1e-9) {
        rounded.toString()
    } else {
        String.format(Locale.US, "%.2f", value).trimEnd('0').trimEnd('.')
    }
}
