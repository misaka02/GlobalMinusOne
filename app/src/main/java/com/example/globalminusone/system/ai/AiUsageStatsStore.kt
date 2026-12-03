package com.example.globalminusone.system.ai

import android.content.Context
import com.example.globalminusone.data.ai.AiCostResult
import com.example.globalminusone.data.ai.AiModelUsageEntry
import com.example.globalminusone.data.ai.AiPricingCatalog
import com.example.globalminusone.data.ai.AiProviderProfile
import com.example.globalminusone.data.ai.AiTokenUsage
import com.example.globalminusone.data.ai.AiUsageBucket
import com.example.globalminusone.data.ai.AiUsageLedgerSnapshot
import com.example.globalminusone.data.ai.AiUsageSlot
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
    private const val PREFS_NAME = "gmo_ai_usage_stats_v1"
    private const val KEY_LEDGER = "ledger_json"
    private const val MAX_MODEL_ENTRIES = 40

    private val lock = Any()
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val _snapshot = MutableStateFlow(AiUsageLedgerSnapshot())
    val snapshot: StateFlow<AiUsageLedgerSnapshot> = _snapshot.asStateFlow()

    @Volatile
    private var loaded = false

    fun formatDayAndMonthKeys(nowMs: Long = System.currentTimeMillis()): Pair<String, String> {
        val day = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(Date(nowMs))
        return day to day.substring(0, 7)
    }

    fun ensureLoaded(context: Context, nowMs: Long = System.currentTimeMillis()) {
        val (dayKey, monthKey) = formatDayAndMonthKeys(nowMs)
        synchronized(lock) {
            if (!loaded) {
                val raw = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .getString(KEY_LEDGER, null)
                val decoded = raw?.takeIf { it.isNotBlank() }?.let {
                    runCatching { json.decodeFromString<AiUsageLedgerSnapshot>(it) }.getOrNull()
                } ?: AiUsageLedgerSnapshot(todayKey = dayKey, monthKey = monthKey)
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
        nowMs: Long = System.currentTimeMillis()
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
                monthKey = monthKey
            )
            _snapshot.value = next
            loaded = true
            runCatching {
                context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit().putString(KEY_LEDGER, json.encodeToString(next)).apply()
            }
        }
        return cost
    }

    fun clearAll(context: Context) {
        val (dayKey, monthKey) = formatDayAndMonthKeys()
        synchronized(lock) {
            _snapshot.value = AiUsageLedgerSnapshot(todayKey = dayKey, monthKey = monthKey)
            loaded = true
            runCatching {
                context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit().remove(KEY_LEDGER).apply()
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
        monthKey: String
    ): AiUsageLedgerSnapshot {
        val base = rolloverIfNeeded(current, dayKey, monthKey)
        val nextSlots = base.bySlot.toMutableMap()
        nextSlots[slot.name] = accumulateBucket(nextSlots[slot.name] ?: AiUsageBucket(), usage, cost)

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
            bucket = accumulateBucket(existingBucket, usage, cost)
        )
        if (existingIdx >= 0) mergedModels[existingIdx] = nextEntry else mergedModels += nextEntry
        val trimmedModels = mergedModels.sortedByDescending { it.bucket.totalTokens }.take(MAX_MODEL_ENTRIES)

        return base.copy(
            today = accumulateBucket(base.today, usage, cost),
            month = accumulateBucket(base.month, usage, cost),
            allTime = accumulateBucket(base.allTime, usage, cost),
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

    private fun accumulateBucket(
        bucket: AiUsageBucket,
        usage: AiTokenUsage,
        cost: AiCostResult
    ): AiUsageBucket {
        val addUsd = if (cost.currencySymbol == "$") cost.totalCost else 0.0
        val addCny = if (cost.currencySymbol == "$") 0.0 else cost.totalCost
        return bucket.copy(
            requestCount = bucket.requestCount + 1,
            promptTokens = bucket.promptTokens + usage.promptTokens.coerceAtLeast(0),
            completionTokens = bucket.completionTokens + usage.completionTokens.coerceAtLeast(0),
            totalTokens = bucket.totalTokens + usage.totalTokens.coerceAtLeast(0),
            cachedTokens = bucket.cachedTokens + usage.cachedTokens.coerceAtLeast(0),
            reasoningTokens = bucket.reasoningTokens + usage.reasoningTokens.coerceAtLeast(0),
            costCny = bucket.costCny + addCny,
            costUsd = bucket.costUsd + addUsd
        )
    }
}
