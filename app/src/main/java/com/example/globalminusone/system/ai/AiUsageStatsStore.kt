package com.example.globalminusone.system.ai

import android.content.Context
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.ai.AiCostResult
import com.example.globalminusone.data.ai.AiCostSource
import com.example.globalminusone.data.ai.AiModelUsageEntry
import com.example.globalminusone.data.ai.AiPricingCatalog
import com.example.globalminusone.data.ai.AiProviderProfile
import com.example.globalminusone.data.ai.AiTokenUsage
import com.example.globalminusone.data.ai.AiUsageBucket
import com.example.globalminusone.data.ai.AiUsageLedgerSnapshot
import com.example.globalminusone.data.ai.AiUsageSlot
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.data.storage.AppPrefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Process-wide persistent token & cost ledger across Agent, Translation, and Vision OCR slots.
 * Tracks Today, Current Month, All-Time, per-slot, and top per-model totals in local SharedPreferences.
 */
internal object AiUsageStatsStore {
    private const val KEY_LEDGER = "ledger_json"
    private const val MAX_MODEL_ENTRIES = 40

    private val lock = Any()
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val _snapshot = MutableStateFlow(AiUsageLedgerSnapshot())
    val snapshot: StateFlow<AiUsageLedgerSnapshot> = _snapshot.asStateFlow()

    @Volatile
    private var loaded = false

    internal fun resetForTest() {
        synchronized(lock) {
            _snapshot.value = AiUsageLedgerSnapshot()
            loaded = false
        }
    }

    fun formatDayAndMonthKeys(nowMs: Long = System.currentTimeMillis()): Pair<String, String> {
        val day = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(Date(nowMs))
        return day to day.substring(0, 7)
    }

    fun ensureLoaded(context: Context, nowMs: Long = System.currentTimeMillis()) {
        val (dayKey, monthKey) = formatDayAndMonthKeys(nowMs)
        synchronized(lock) {
            if (!loaded) {
                val raw = AppPrefs.open(context, AppPrefs.AI_USAGE_STATS)
                    .getString(KEY_LEDGER, null)
                val decoded = raw?.takeIf { it.isNotBlank() }?.let { encoded ->
                    runCatchingCancellable { json.decodeFromString<AiUsageLedgerSnapshot>(encoded) }
                        .onFailure { err ->
                            AppRuntimeLogStore.warn(
                                RuntimeLogCategory.AI_AGENT,
                                "AI_USAGE_DECODE_FAIL",
                                "AI 用量账本解析失败(${err.javaClass.simpleName})，已回退为空账本"
                            )
                        }
                        .getOrNull()
                }?.let(::sanitizeSnapshot) ?: AiUsageLedgerSnapshot(todayKey = dayKey, monthKey = monthKey)
                _snapshot.value = rolloverIfNeeded(decoded, dayKey, monthKey)
                loaded = true
            } else {
                val rolled = rolloverIfNeeded(_snapshot.value, dayKey, monthKey)
                if (rolled != _snapshot.value) _snapshot.value = rolled
            }
        }
    }

    fun recordUsage(
        context: Context,
        slot: AiUsageSlot,
        profile: AiProviderProfile?,
        model: String,
        usage: AiTokenUsage,
        nowMs: Long = System.currentTimeMillis(),
        apiCalls: Int = 1
    ): AiCostResult {
        ensureLoaded(context, nowMs)
        val cost = AiPricingCatalog.computeCost(profile, model, usage)
        val (dayKey, monthKey) = formatDayAndMonthKeys(nowMs)
        val providerName = profile?.name?.ifBlank { "默认接口" } ?: "默认接口"
        synchronized(lock) {
            val next = applyUsageToLedger(
                current = _snapshot.value,
                slot = slot,
                providerName = providerName,
                model = model.ifBlank { "unknown" },
                usage = usage,
                cost = cost,
                dayKey = dayKey,
                monthKey = monthKey,
                apiCalls = apiCalls
            )
            _snapshot.value = next
            loaded = true
            runCatchingCancellable {
                val ok = AppPrefs.open(context, AppPrefs.AI_USAGE_STATS)
                    .edit().putString(KEY_LEDGER, json.encodeToString(next)).commit()
                if (!ok) {
                    AppRuntimeLogStore.warn(
                        RuntimeLogCategory.AI_AGENT,
                        "AI_USAGE_COMMIT_FAIL",
                        "AI 用量账本同步写盘失败"
                    )
                }
            }.onFailure { err ->
                AppRuntimeLogStore.warn(
                    RuntimeLogCategory.AI_AGENT,
                    "AI_USAGE_PERSIST_FAIL",
                    "${err.javaClass.simpleName}: ${err.message.orEmpty().take(120)}"
                )
            }
        }
        return cost
    }

    fun clearAll(context: Context) {
        val (dayKey, monthKey) = formatDayAndMonthKeys()
        synchronized(lock) {
            _snapshot.value = AiUsageLedgerSnapshot(todayKey = dayKey, monthKey = monthKey)
            loaded = true
            runCatchingCancellable {
                val ok = AppPrefs.open(context, AppPrefs.AI_USAGE_STATS)
                    .edit().remove(KEY_LEDGER).commit()
                if (!ok) {
                    AppRuntimeLogStore.warn(
                        RuntimeLogCategory.AI_AGENT,
                        "AI_USAGE_CLEAR_COMMIT_FAIL",
                        "清空 AI 用量账本同步写盘失败"
                    )
                }
            }.onFailure { err ->
                AppRuntimeLogStore.warn(
                    RuntimeLogCategory.AI_AGENT,
                    "AI_USAGE_CLEAR_FAIL",
                    "${err.javaClass.simpleName}: ${err.message.orEmpty().take(120)}"
                )
            }
        }
    }

    internal fun applyUsageToLedger(
        current: AiUsageLedgerSnapshot,
        slot: AiUsageSlot,
        providerName: String,
        model: String,
        usage: AiTokenUsage,
        cost: AiCostResult,
        dayKey: String,
        monthKey: String,
        apiCalls: Int = 1
    ): AiUsageLedgerSnapshot {
        val base = rolloverIfNeeded(current, dayKey, monthKey)
        val nextSlots = base.bySlot.toMutableMap()
        nextSlots[slot.name] = accumulateBucket(nextSlots[slot.name] ?: AiUsageBucket(), usage, cost, apiCalls)

        val cleanModel = model.trim().ifBlank { "unknown" }
        val cleanProvider = providerName.trim().ifBlank { "默认接口" }
        val entryKey = "${slot.name}|$cleanProvider|$cleanModel"
        val mergedModels = base.byModel.toMutableList()
        val existingIdx = mergedModels.indexOfFirst { it.key == entryKey }
        val existingBucket = if (existingIdx >= 0) mergedModels[existingIdx].bucket else AiUsageBucket()
        val nextEntry = AiModelUsageEntry(
            key = entryKey,
            model = cleanModel,
            providerName = cleanProvider,
            slot = slot,
            currencySymbol = cost.currencySymbol,
            bucket = accumulateBucket(existingBucket, usage, cost, apiCalls)
        )
        if (existingIdx >= 0) mergedModels[existingIdx] = nextEntry else mergedModels += nextEntry
        val trimmedModels = mergedModels.sortedByDescending { it.bucket.totalTokens }.take(MAX_MODEL_ENTRIES)

        return base.copy(
            today = accumulateBucket(base.today, usage, cost, apiCalls),
            month = accumulateBucket(base.month, usage, cost, apiCalls),
            allTime = accumulateBucket(base.allTime, usage, cost, apiCalls),
            bySlot = nextSlots,
            byModel = trimmedModels
        )
    }

    private fun rolloverIfNeeded(
        snap: AiUsageLedgerSnapshot,
        dayKey: String,
        monthKey: String
    ): AiUsageLedgerSnapshot {
        if (snap.todayKey == dayKey && snap.monthKey == monthKey) return snap
        return snap.copy(
            todayKey = dayKey,
            monthKey = monthKey,
            today = if (snap.todayKey == dayKey) snap.today else AiUsageBucket(),
            month = if (snap.monthKey == monthKey) snap.month else AiUsageBucket()
        )
    }

    private fun Double.safeCost(): Double = takeIf { it.isFinite() && it >= 0.0 } ?: 0.0

    private fun sanitizeBucket(b: AiUsageBucket): AiUsageBucket = b.copy(
        requestCount = b.requestCount.coerceAtLeast(0),
        apiCallCount = b.apiCallCount.coerceAtLeast(0),
        promptTokens = b.promptTokens.coerceAtLeast(0L),
        completionTokens = b.completionTokens.coerceAtLeast(0L),
        totalTokens = b.totalTokens.coerceAtLeast(0L),
        cachedTokens = b.cachedTokens.coerceAtLeast(0L),
        reasoningTokens = b.reasoningTokens.coerceAtLeast(0L),
        costCny = b.costCny.safeCost(),
        costUsd = b.costUsd.safeCost(),
        unknownPriceRequests = b.unknownPriceRequests.coerceAtLeast(0),
        freeRequests = b.freeRequests.coerceAtLeast(0),
        estimatedPriceRequests = b.estimatedPriceRequests.coerceAtLeast(0),
        zeroCustomRequests = b.zeroCustomRequests.coerceAtLeast(0),
        unclassifiedRequests = b.unclassifiedRequests.coerceAtLeast(0)
    )

    private fun sanitizeSnapshot(snap: AiUsageLedgerSnapshot): AiUsageLedgerSnapshot = snap.copy(
        today = sanitizeBucket(snap.today),
        month = sanitizeBucket(snap.month),
        allTime = sanitizeBucket(snap.allTime),
        bySlot = snap.bySlot.mapValues { (_, v) -> sanitizeBucket(v) },
        byModel = snap.byModel.map { it.copy(bucket = sanitizeBucket(it.bucket)) }
    )

    private fun accumulateBucket(
        bucket: AiUsageBucket,
        usage: AiTokenUsage,
        cost: AiCostResult,
        apiCalls: Int = 1
    ): AiUsageBucket {
        val safeBase = sanitizeBucket(bucket)
        val safeCalls = apiCalls.coerceAtLeast(1)
        val safeTotal = cost.totalCost.safeCost()
        val addUsd = if (cost.currencySymbol == "$") safeTotal else 0.0
        val addCny = if (cost.currencySymbol == "$") 0.0 else safeTotal
        val addUnknown = if (cost.costSource == AiCostSource.UNKNOWN) 1 else 0
        val addFree = if (cost.costSource == AiCostSource.LOCAL_FREE) 1 else 0
        val addEstimated = if (cost.costSource == AiCostSource.CATALOG || cost.costSource == AiCostSource.LIVE_CATALOG) 1 else 0
        val addZeroCustom = if (safeTotal == 0.0 &&
            (cost.costSource == AiCostSource.CUSTOM ||
                cost.costSource == AiCostSource.CATALOG ||
                cost.costSource == AiCostSource.LIVE_CATALOG)
        ) 1 else 0
        return safeBase.copy(
            requestCount = safeBase.requestCount + 1,
            apiCallCount = safeBase.apiCallCount + safeCalls,
            promptTokens = safeBase.promptTokens + usage.promptTokens.coerceAtLeast(0),
            completionTokens = safeBase.completionTokens + usage.completionTokens.coerceAtLeast(0),
            totalTokens = safeBase.totalTokens + usage.totalTokens.coerceAtLeast(0),
            cachedTokens = safeBase.cachedTokens + usage.cachedTokens.coerceAtLeast(0),
            reasoningTokens = safeBase.reasoningTokens + usage.reasoningTokens.coerceAtLeast(0),
            costCny = (safeBase.costCny + addCny).safeCost(),
            costUsd = (safeBase.costUsd + addUsd).safeCost(),
            unknownPriceRequests = safeBase.unknownPriceRequests + addUnknown,
            freeRequests = safeBase.freeRequests + addFree,
            estimatedPriceRequests = safeBase.estimatedPriceRequests + addEstimated,
            zeroCustomRequests = safeBase.zeroCustomRequests + addZeroCustom
        )
    }
}
