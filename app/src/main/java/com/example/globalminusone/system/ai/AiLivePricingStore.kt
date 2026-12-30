package com.example.globalminusone.system.ai

import android.content.Context
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.ai.AiLiveModelMeta
import com.example.globalminusone.data.ai.AiPricingCatalog
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.data.storage.GitHubMirrorPrefixStore
import com.example.globalminusone.system.update.GitHubReleaseApiClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import java.io.File
import java.io.IOException
import java.util.Locale

internal class AiLivePricingCacheSnapshot(
    val updatedAtMs: Long = 0L,
    val publicCatalogUpdatedAtMs: Long = 0L,
    val sourceName: String = "",
    val entries: Map<String, AiLiveModelMeta> = emptyMap(),
    val providerEntries: Map<String, AiLiveModelMeta> = emptyMap()
)

internal class AiLivePricingStatus(
    val updatedAtMs: Long = 0L,
    val sourceName: String = "",
    val modelCount: Int = 0,
    val isRefreshing: Boolean = false,
    val lastError: String = ""
)

/**
 * Multi-source live AI pricing & capability cache persisted in `filesDir/ai_live_pricing_cache_v1.tsv`.
 * Supports OpenRouter `/api/v1/models`, `models.dev/api.json`, LiteLLM (with optional GitHub mirror prefix),
 * and direct enrichment from the user's own `/models` endpoint.
 */
internal object AiLivePricingStore {
    private const val CACHE_FILE_NAME = "ai_live_pricing_cache_v1.tsv"
    private const val MAX_CACHE_FILE_BYTES = 4L * 1024L * 1024L
    private const val AUTO_REFRESH_TTL_MS = 7L * 24L * 3_600_000L
    private const val MAX_FETCH_BYTES = 12 * 1024 * 1024
    private const val MAX_STORED_ENTRIES = 1_500
    internal const val OPENROUTER_MODELS_URL = "https://openrouter.ai/api/v1/models"
    internal const val MODELS_DEV_URL = "https://models.dev/api.json"
    internal const val LITELLM_PRICES_URL =
        "https://raw.githubusercontent.com/BerriAI/litellm/main/model_prices_and_context_window.json"

    private val lock = Any()
    private val persistLock = Any()
    private val _status = MutableStateFlow(AiLivePricingStatus())
    val status: StateFlow<AiLivePricingStatus> = _status.asStateFlow()

    @Volatile private var loaded = false
    @Volatile private var cache = AiLivePricingCacheSnapshot()
    @Volatile private var autoRefreshAttempted = false

    init {
        AiPricingCatalog.liveMetaProvider = { m, url -> lookup(m, url) }
    }

    fun ensureLoaded(context: Context) {
        if (loaded) return
        val file = File(context.applicationContext.filesDir, CACHE_FILE_NAME)
        val parsed = runCatchingCancellable {
            if (!file.isFile) return@runCatchingCancellable null
            require(file.length() <= MAX_CACHE_FILE_BYTES) { "价格缓存文件超出 4 MiB 上限" }
            decodeLivePricingTsv(file.readText(Charsets.UTF_8))
        }.onFailure { err ->
            AppRuntimeLogStore.warn(
                RuntimeLogCategory.AI_AGENT,
                "AI_PRICING_CACHE_READ_FAIL",
                "${err.javaClass.simpleName}: ${err.message.orEmpty().take(120)}"
            )
        }.getOrNull()
        synchronized(lock) {
            if (!loaded) {
                if (parsed != null) cache = parsed
                loaded = true
                publishStatusLocked(isRefreshing = false, lastError = "")
            }
        }
    }

    fun lookup(model: String, providerBaseUrl: String = ""): AiLiveModelMeta? {
        val raw = model.trim().lowercase(Locale.ROOT)
        if (raw.isEmpty()) return null
        val snap = cache
        val epKey = AiClientCompatPolicy.normalizeEndpointKey(providerBaseUrl)
        if (epKey.isNotEmpty() && snap.providerEntries.isNotEmpty()) {
            snap.providerEntries["$epKey|$raw"]?.let { return it }
            val short = raw.substringAfterLast('/')
            if (short != raw) snap.providerEntries["$epKey|$short"]?.let { return it }
        }
        return lookupInPublicMap(snap.entries, raw)
    }

    private fun lookupInPublicMap(map: Map<String, AiLiveModelMeta>, raw: String): AiLiveModelMeta? {
        if (map.isEmpty()) return null
        map[raw]?.let { return it }
        val short = raw.substringAfterLast('/')
        map[short]?.let { return it }
        val stripped = stripModelDateOrTagSuffix(short)
        if (stripped != short) map[stripped]?.let { return it }
        return map.entries.firstOrNull { (k, _) ->
            k.endsWith("/$short") || k == stripped || k.endsWith("/$stripped")
        }?.value
    }

    fun mergeProviderEndpointMeta(
        context: Context?,
        providerName: String,
        metaByModel: Map<String, AiLiveModelMeta>,
        nowMs: Long = System.currentTimeMillis(),
        providerBaseUrl: String = ""
    ) {
        if (metaByModel.isEmpty()) return
        context?.let { ensureLoaded(it) }
        val epKey = AiClientCompatPolicy.normalizeEndpointKey(providerBaseUrl).ifBlank { normalizeModelKey(providerName) }
        if (epKey.isEmpty()) return
        synchronized(lock) {
            val nextProv = LinkedHashMap(cache.providerEntries)
            metaByModel.forEach { (rawId, meta) ->
                val key = normalizeModelKey(rawId)
                if (key.isNotEmpty()) {
                    val scoped = "$epKey|$key"
                    nextProv.remove(scoped)
                    nextProv[scoped] = meta.withSourceLabel(meta.sourceLabel.ifBlank { "$providerName /models" })
                }
            }
            cache = AiLivePricingCacheSnapshot(
                updatedAtMs = maxOf(cache.updatedAtMs, nowMs),
                publicCatalogUpdatedAtMs = cache.publicCatalogUpdatedAtMs,
                sourceName = cache.sourceName.ifBlank { "$providerName /models" },
                entries = cache.entries,
                providerEntries = trimEntries(nextProv)
            )
            loaded = true
            publishStatusLocked(isRefreshing = _status.value.isRefreshing, lastError = "")
        }
        context?.let { persistLatestSnapshot(it) }
    }

    suspend fun refreshIfStale(
        context: Context,
        nowMs: Long = System.currentTimeMillis(),
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO
    ) {
        withContext(ioDispatcher) { ensureLoaded(context) }
        val publicUpdated = cache.publicCatalogUpdatedAtMs
        val stale = cache.entries.isEmpty() || (nowMs - publicUpdated) >= AUTO_REFRESH_TTL_MS
        if (!stale || autoRefreshAttempted) return
        autoRefreshAttempted = true
        try {
            refreshNow(context, nowMs = nowMs, ioDispatcher = ioDispatcher)
        } catch (c: CancellationException) {
            autoRefreshAttempted = false
            throw c
        }
    }

    suspend fun refreshNow(
        context: Context,
        nowMs: Long = System.currentTimeMillis(),
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
        fetcher: (String) -> String = { url ->
            GitHubReleaseApiClient.get(url, "application/json", MAX_FETCH_BYTES).body.toString(Charsets.UTF_8)
        }
    ): Result<AiLivePricingStatus> = withContext(ioDispatcher) {
        ensureLoaded(context)
        synchronized(lock) { publishStatusLocked(isRefreshing = true, lastError = "") }
        var finished = false
        try {
            val mirror = runCatchingCancellable { GitHubMirrorPrefixStore.getMirrorPrefix(context) }.getOrDefault("")
            val sources = buildSourceChain(mirror)
            val errors = ArrayList<String>(sources.size)
            for ((name, url, parser) in sources) {
                val attempt = fetchSinglePricingSource(name, url, parser, fetcher)
                val parsed = attempt.getOrNull()
                if (!parsed.isNullOrEmpty()) {
                    val snap = commitSyncedEntries(context, name, parsed, nowMs)
                    finished = true
                    val totalCount = snap.entries.size + snap.providerEntries.size
                    return@withContext Result.success(
                        AiLivePricingStatus(snap.updatedAtMs, snap.sourceName, totalCount, false, "")
                    )
                }
                errors += attempt.exceptionOrNull()?.message ?: "$name: 返回空列表"
            }
            val errMsg = errors.firstOrNull()?.take(120) ?: "无法连接公开价格源"
            finished = true
            synchronized(lock) { publishStatusLocked(isRefreshing = false, lastError = errMsg) }
            Result.failure(IllegalStateException("同步失败（已保留本地缓存与内置参考价）：$errMsg"))
        } finally {
            if (!finished) {
                synchronized(lock) { publishStatusLocked(isRefreshing = false, lastError = _status.value.lastError) }
            }
        }
    }

    internal fun resetForTests() {
        synchronized(lock) {
            cache = AiLivePricingCacheSnapshot()
            loaded = false
            autoRefreshAttempted = false
            _status.value = AiLivePricingStatus()
        }
    }

    private fun commitSyncedEntries(
        context: Context,
        sourceName: String,
        parsed: Map<String, AiLiveModelMeta>,
        nowMs: Long
    ): AiLivePricingCacheSnapshot {
        val snap = synchronized(lock) {
            val merged = LinkedHashMap(cache.entries)
            parsed.forEach { (k, v) ->
                merged.remove(k)
                merged[k] = v
            }
            val next = AiLivePricingCacheSnapshot(
                updatedAtMs = nowMs,
                publicCatalogUpdatedAtMs = nowMs,
                sourceName = sourceName,
                entries = trimEntries(merged),
                providerEntries = cache.providerEntries
            )
            cache = next
            loaded = true
            publishStatusLocked(isRefreshing = false, lastError = "")
            next
        }
        persistLatestSnapshot(context)
        return snap
    }

    private fun publishStatusLocked(isRefreshing: Boolean, lastError: String) {
        _status.value = AiLivePricingStatus(
            updatedAtMs = cache.updatedAtMs,
            sourceName = cache.sourceName,
            modelCount = cache.entries.size + cache.providerEntries.size,
            isRefreshing = isRefreshing,
            lastError = lastError
        )
    }

    private fun persistLatestSnapshot(context: Context) {
        synchronized(persistLock) {
            val latest = synchronized(lock) { cache }
            runCatchingCancellable {
                val dir = context.applicationContext.filesDir
                val target = File(dir, CACHE_FILE_NAME)
                val tmp = File(dir, "$CACHE_FILE_NAME.tmp")
                tmp.writeText(encodeLivePricingTsv(latest), Charsets.UTF_8)
                if (!tmp.renameTo(target)) {
                    target.writeText(tmp.readText(Charsets.UTF_8), Charsets.UTF_8)
                    tmp.delete()
                }
            }.onFailure { err ->
                AppRuntimeLogStore.warn(
                    RuntimeLogCategory.AI_AGENT,
                    "AI_PRICING_CACHE_WRITE_FAIL",
                    "${err.javaClass.simpleName}: ${err.message.orEmpty().take(120)}"
                )
            }
        }
    }

    private fun buildSourceChain(mirror: String): List<Triple<String, String, (String) -> Map<String, AiLiveModelMeta>>> {
        val list = mutableListOf(
            Triple("OpenRouter", OPENROUTER_MODELS_URL) { raw: String -> parseOpenRouterModelsMeta(raw) },
            Triple("models.dev", MODELS_DEV_URL) { raw: String -> parseModelsDevJson(raw) }
        )
        if (mirror.isNotBlank()) {
            val mirrored = GitHubReleaseApiClient.applyMirrorPrefix(LITELLM_PRICES_URL, mirror)
            list += Triple("LiteLLM(镜像)", mirrored) { raw: String -> parseLiteLlmPricingJson(raw) }
        }
        list += Triple("LiteLLM", LITELLM_PRICES_URL) { raw: String -> parseLiteLlmPricingJson(raw) }
        return list
    }

    private fun trimEntries(map: Map<String, AiLiveModelMeta>): Map<String, AiLiveModelMeta> {
        if (map.size <= MAX_STORED_ENTRIES) return map
        val dropCount = map.size - MAX_STORED_ENTRIES
        val out = LinkedHashMap<String, AiLiveModelMeta>(MAX_STORED_ENTRIES)
        map.entries.drop(dropCount).forEach { (k, v) -> out[k] = v }
        return out
    }
}

private fun fetchSinglePricingSource(
    name: String,
    url: String,
    parser: (String) -> Map<String, AiLiveModelMeta>,
    fetcher: (String) -> String
): Result<Map<String, AiLiveModelMeta>> = try {
    val parsed = parser(fetcher(url))
    if (parsed.isNotEmpty()) Result.success(parsed) else Result.failure(IllegalStateException("$name: 返回空列表"))
} catch (c: CancellationException) {
    throw c
} catch (e: IOException) {
    Result.failure(IllegalStateException("$name: ${e.message ?: "网络异常"}"))
} catch (e: SecurityException) {
    Result.failure(IllegalStateException("$name: ${e.message ?: "网络权限受限"}"))
} catch (e: SerializationException) {
    Result.failure(IllegalStateException("$name: ${e.message ?: "JSON 解析失败"}"))
} catch (e: IllegalArgumentException) {
    Result.failure(IllegalStateException("$name: ${e.message ?: "数据异常"}"))
} catch (e: IllegalStateException) {
    Result.failure(IllegalStateException("$name: ${e.message ?: "解析失败"}"))
}
