package com.example.globalminusone.ui.panel.agent

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.agent.AgentChatUiMessage
import com.example.globalminusone.data.ai.AiCostSource
import com.example.globalminusone.data.ai.AiModelUsageEntry
import com.example.globalminusone.data.ai.AiPricingCatalog
import com.example.globalminusone.data.ai.AiUsageBucket
import com.example.globalminusone.data.ai.AiUsageSlot
import com.example.globalminusone.data.style.GmoMetricsDp
import com.example.globalminusone.system.ai.AiLivePricingStatus
import com.example.globalminusone.system.ai.AiLivePricingStore
import com.example.globalminusone.system.ai.AiModelPoolStore
import com.example.globalminusone.system.ai.AiUsageParser
import com.example.globalminusone.system.ai.AiUsageStatsStore
import com.example.globalminusone.system.ai.saveAiDailyCostAlerts
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.ui.shared.GmoDestructivePill
import com.example.globalminusone.ui.shared.GmoTextButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private class SessionUsageAggregate(
    val messageCount: Int,
    val promptTokens: Long,
    val completionTokens: Long,
    val totalTokens: Long,
    val costCny: Double,
    val costUsd: Double,
    val unknownPriceCount: Int,
    val freeCount: Int,
    val estimatedCount: Int,
    val zeroCustomCount: Int,
    val unclassifiedCount: Int
) {
    fun toBucket(): AiUsageBucket = AiUsageBucket(
        requestCount = messageCount,
        promptTokens = promptTokens,
        completionTokens = completionTokens,
        totalTokens = totalTokens,
        costCny = costCny,
        costUsd = costUsd,
        unknownPriceRequests = unknownPriceCount,
        freeRequests = freeCount,
        estimatedPriceRequests = estimatedCount,
        zeroCustomRequests = zeroCustomCount,
        unclassifiedRequests = unclassifiedCount
    )
}

@Composable
internal fun AgentUsageOverlayBody(
    sessionMessages: List<AgentChatUiMessage>,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val ledger by AiUsageStatsStore.snapshot.collectAsState()
    val liveStatus by AiLivePricingStore.status.collectAsState()
    val pool by AiModelPoolStore.config.collectAsState()
    var confirmClear by remember { mutableStateOf(false) }
    var refreshingPricing by remember { mutableStateOf(false) }

    LaunchedEffect(context) {
        withContext(Dispatchers.IO) {
            AiUsageStatsStore.ensureLoaded(context)
            AiLivePricingStore.ensureLoaded(context)
        }
    }

    val sessionTotals = remember(sessionMessages) { summarizeSessionUsage(sessionMessages) }
    val todayOverBudget = (pool.dailyCostAlertCny > 0.0 && ledger.today.costCny >= pool.dailyCostAlertCny) ||
        (pool.dailyCostAlertUsd > 0.0 && ledger.today.costUsd >= pool.dailyCostAlertUsd)
    val appCtx = context.applicationContext
    LazyColumn(modifier = modifier.fillMaxWidth().heightIn(max = 360.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (todayOverBudget) item(key = "budget_warn") { BudgetExceededBanner(ledger.today) }
        item(key = "session_card") { SessionTotalsUsageCard(sessionTotals) }
        item(key = "live_pricing_card") {
            LivePricingSyncCard(
                status = liveStatus,
                refreshing = liveStatus.isRefreshing || refreshingPricing,
                onRefresh = {
                    tryLaunchLivePricingRefresh(
                        appCtx = appCtx,
                        scope = scope,
                        isBusy = refreshingPricing || liveStatus.isRefreshing,
                        setBusy = { refreshingPricing = it }
                    )
                }
            )
        }
        item(key = "pricing_note") { UsagePricingNoteText(ledger.allTime.cachedTokens) }
        item(key = "global_periods") {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                PeriodBucketTile("今日", ledger.today, Modifier.weight(1f))
                PeriodBucketTile("本月", ledger.month, Modifier.weight(1f))
                PeriodBucketTile("累计", ledger.allTime, Modifier.weight(1f))
            }
        }
        item(key = "slots_card") { SlotBreakdownCard(ledger.bySlot) }
        item(key = "daily_alert") {
            DailyBudgetAlertCard(pool.dailyCostAlertCny, pool.dailyCostAlertUsd) { cny, usd ->
                scope.launch {
                    val ok = withContext(Dispatchers.IO) { saveAiDailyCostAlerts(appCtx, cny, usd) }
                    Toast.makeText(
                        appCtx,
                        if (ok) "已保存每日费用提醒阈值" else "保存每日费用提醒阈值失败，请重试",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
        if (ledger.byModel.isNotEmpty()) {
            item(key = "models_header") { Text("按模型明细（近 ${ledger.byModel.size} 项）", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold) }
            items(ledger.byModel.take(15), key = { it.key }) { entry -> ModelUsageRow(entry) }
        }
        item(key = "clear_ledger") {
            ClearLedgerRow(confirmClear, { confirmClear = true }, { confirmClear = false }) {
                confirmClear = false
                scope.launch {
                    withContext(Dispatchers.IO) { AiUsageStatsStore.clearAll(appCtx) }
                    Toast.makeText(appCtx, "已清空全部 Tokens 与费用统计记录", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
}

private fun tryLaunchLivePricingRefresh(
    appCtx: android.content.Context,
    scope: kotlinx.coroutines.CoroutineScope,
    isBusy: Boolean,
    setBusy: (Boolean) -> Unit
) {
    if (isBusy) return
    setBusy(true)
    launchLivePricingRefresh(appCtx, scope) { setBusy(false) }
}

private fun launchLivePricingRefresh(
    appCtx: android.content.Context,
    scope: kotlinx.coroutines.CoroutineScope,
    onDone: () -> Unit
) {
    scope.launch {
        try {
            val res = AiLivePricingStore.refreshNow(appCtx)
            val msg = res.fold(
                onSuccess = { "已更新 ${it.modelCount} 个模型最新价（${it.sourceName}）" },
                onFailure = { it.message ?: "在线价格同步失败" }
            )
            Toast.makeText(appCtx, msg, Toast.LENGTH_SHORT).show()
        } finally {
            onDone()
        }
    }
}

@NonRestartableComposable
@Composable
private fun BudgetExceededBanner(today: AiUsageBucket) {
    val gmo = GmoTheme.colors
    Surface(
        shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
        color = gmo.destructiveSoft
    ) {
        Text(
            "今日 AI 估算费用已达到提醒阈值（今日 ${AiPricingCatalog.formatBucketCost(today)}）",
            fontSize = 11.sp, fontWeight = FontWeight.Medium,
            color = gmo.destructive,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 7.dp)
        )
    }
}

@NonRestartableComposable
@Composable
private fun SessionTotalsUsageCard(sessionTotals: SessionUsageAggregate) {
    UsageSummaryCard(
        title = "当前会话合计（${sessionTotals.messageCount} 次回复）",
        tokensLine = "${AiPricingCatalog.formatTokenCount(sessionTotals.promptTokens)}↑ / " +
            "${AiPricingCatalog.formatTokenCount(sessionTotals.completionTokens)}↓ · 共 " +
            "${AiPricingCatalog.formatTokenCount(sessionTotals.totalTokens)} tok",
        costLine = AiPricingCatalog.formatBucketCost(sessionTotals.toBucket())
    )
}

@NonRestartableComposable
@Composable
private fun UsagePricingNoteText(allTimeCachedTokens: Long) {
    val gmo = GmoTheme.colors
    val cachedStr = if (allTimeCachedTokens > 0L) {
        "；累计缓存命中 ${AiPricingCatalog.formatTokenCount(allTimeCachedTokens)} tok（已按缓存折扣核算）。"
    } else "。"
    Text(
        "注：未配置单价的云端模型记为「单价未知」而非 ¥0；在线最新价/参考价仅作估算$cachedStr",
        fontSize = 10.sp, color = gmo.textMuted
    )
}

internal fun summarizeSessionUsageBucket(messages: List<AgentChatUiMessage>): AiUsageBucket =
    summarizeSessionUsage(messages).toBucket()

private enum class SessionCostKind { UNKNOWN, FREE, ZERO_CUSTOM, ESTIMATED, CATALOG_ZERO, UNCLASSIFIED, PAID }

private fun classifyMessageCost(msg: AgentChatUiMessage, safeCost: Double): SessionCostKind = when (msg.costSource) {
    AiCostSource.UNKNOWN -> SessionCostKind.UNKNOWN
    AiCostSource.LOCAL_FREE -> SessionCostKind.FREE
    AiCostSource.CUSTOM -> if (safeCost == 0.0) SessionCostKind.ZERO_CUSTOM else SessionCostKind.PAID
    AiCostSource.CATALOG, AiCostSource.LIVE_CATALOG ->
        if (safeCost == 0.0) SessionCostKind.CATALOG_ZERO else SessionCostKind.ESTIMATED
    null -> when {
        msg.costUnknown -> SessionCostKind.UNKNOWN
        msg.costEstimated -> SessionCostKind.ESTIMATED
        safeCost == 0.0 -> SessionCostKind.UNCLASSIFIED
        else -> SessionCostKind.PAID
    }
}

private fun summarizeSessionUsage(messages: List<AgentChatUiMessage>): SessionUsageAggregate {
    var count = 0; var prompt = 0L; var completion = 0L; var total = 0L
    var cny = 0.0; var usd = 0.0
    var unknownCount = 0; var freeCount = 0; var estCount = 0; var zeroCustomCount = 0; var unclassifiedCount = 0
    messages.forEach { msg ->
        val u = msg.usage ?: return@forEach
        count++; prompt += u.promptTokens.coerceAtLeast(0)
        completion += u.completionTokens.coerceAtLeast(0); total += u.totalTokens.coerceAtLeast(0)
        val safeCost = msg.costAmount.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
        when (classifyMessageCost(msg, safeCost)) {
            SessionCostKind.UNKNOWN -> unknownCount++
            SessionCostKind.FREE -> freeCount++
            SessionCostKind.ZERO_CUSTOM -> zeroCustomCount++
            SessionCostKind.ESTIMATED -> estCount++
            SessionCostKind.CATALOG_ZERO -> { estCount++; zeroCustomCount++ }
            SessionCostKind.UNCLASSIFIED -> unclassifiedCount++
            SessionCostKind.PAID -> Unit
        }
        if (msg.currencySymbol == "$") usd += safeCost else cny += safeCost
    }
    return SessionUsageAggregate(
        count, prompt, completion, total, cny, usd,
        unknownCount, freeCount, estCount, zeroCustomCount, unclassifiedCount
    )
}

@NonRestartableComposable
@Composable
private fun UsageSummaryCard(title: String, tokensLine: String, costLine: String) {
    val gmo = GmoTheme.colors
    Surface(
        shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
        color = gmo.accentSoft
    ) {
        Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = gmo.accentText)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(tokensLine, style = TextStyle(fontSize = 11.sp, fontFeatureSettings = "tnum", color = gmo.textPrimary))
                Text(costLine, style = TextStyle(fontSize = 12.5.sp, fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum", color = gmo.textPrimary))
            }
        }
    }
}

@NonRestartableComposable
@Composable
private fun PeriodBucketTile(label: String, bucket: AiUsageBucket, modifier: Modifier = Modifier) {
    val gmo = GmoTheme.colors
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
        color = gmo.surfaceCard
    ) {
        Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, fontSize = 10.5.sp, color = gmo.textSecondary)
            Text(
                AiPricingCatalog.formatBucketCost(bucket),
                style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum", color = gmo.textPrimary),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            val callsText = if (bucket.apiCallCount > bucket.requestCount) {
                "${bucket.requestCount}轮/${bucket.apiCallCount}调"
            } else {
                "${bucket.requestCount}次"
            }
            Text(
                "${AiPricingCatalog.formatTokenCount(bucket.totalTokens)} tok · $callsText",
                style = TextStyle(fontSize = 10.sp, fontFeatureSettings = "tnum"),
                color = gmo.textMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@NonRestartableComposable
@Composable
private fun SlotBreakdownCard(bySlot: Map<String, AiUsageBucket>) {
    val gmo = GmoTheme.colors
    Surface(
        shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
        color = gmo.surfaceCard
    ) {
        Column(Modifier.fillMaxWidth().padding(9.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("分功能模块统计", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = gmo.textPrimary)
            AiUsageSlot.entries.forEach { slot ->
                val b = bySlot[slot.name] ?: AiUsageBucket()
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("${slot.label} (${b.requestCount}次)", fontSize = 11.sp, color = gmo.textSecondary)
                    Text(
                        "${AiPricingCatalog.formatTokenCount(b.totalTokens)} tok · " +
                            AiPricingCatalog.formatBucketCost(b),
                        style = TextStyle(fontSize = 11.sp, fontFeatureSettings = "tnum", color = gmo.textPrimary)
                    )
                }
            }
        }
    }
}

@NonRestartableComposable
@Composable
private fun ModelUsageRow(entry: AiModelUsageEntry) {
    val gmo = GmoTheme.colors
    Surface(
        shape = RoundedCornerShape(GmoMetricsDp.PILL_RADIUS.dp),
        color = gmo.surfaceCard
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 9.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f).padding(end = 8.dp)) {
                Text(entry.model, fontSize = 11.5.sp, fontWeight = FontWeight.Medium, color = gmo.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    "${entry.providerName} · ${entry.slot.label} · ${entry.bucket.requestCount}次",
                    fontSize = 10.sp,
                    color = gmo.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    AiPricingCatalog.formatBucketCost(entry.bucket),
                    style = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum", color = gmo.textPrimary)
                )
                Text(
                    "${AiPricingCatalog.formatTokenCount(entry.bucket.promptTokens)}↑ " +
                        "${AiPricingCatalog.formatTokenCount(entry.bucket.completionTokens)}↓",
                    style = TextStyle(fontSize = 9.5.sp, fontFeatureSettings = "tnum"),
                    color = gmo.textMuted
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@NonRestartableComposable
@Composable
private fun ClearLedgerRow(
    confirmClear: Boolean,
    onRequestClear: () -> Unit,
    onCancel: () -> Unit,
    onConfirmClear: () -> Unit
) {
    val gmo = GmoTheme.colors
    FlowRow(
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (confirmClear) {
            Surface(
                onClick = onCancel,
                shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
                color = gmo.surfaceControl
            ) {
                Text("取消", fontSize = 11.5.sp, color = gmo.textPrimary, modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp))
            }
            GmoDestructivePill(label = "确认清零", onClick = onConfirmClear, colors = gmo)
        } else {
            GmoDestructivePill(label = "清空全局统计记录", onClick = onRequestClear, colors = gmo)
        }
    }
}

@NonRestartableComposable
@Composable
internal fun MessageUsageMetaRow(msg: AgentChatUiMessage, modifier: Modifier = Modifier) {
    val gmo = GmoTheme.colors
    val usage = msg.usage ?: return
    val text = AiUsageParser.formatCompactMessageUsage(
        usage = usage,
        costAmount = msg.costAmount,
        currencySymbol = msg.currencySymbol,
        costEstimated = msg.costEstimated,
        costUnknown = msg.costUnknown,
        costSource = msg.costSource
    )
    Text(
        text = text,
        modifier = modifier,
        style = TextStyle(
            fontSize = 10.sp,
            fontFeatureSettings = "tnum",
            color = gmo.textMuted
        )
    )
}

@Composable
private fun LivePricingSyncCard(
    status: AiLivePricingStatus,
    refreshing: Boolean = status.isRefreshing,
    onRefresh: () -> Unit
) {
    val gmo = GmoTheme.colors
    val timeText = remember(status.updatedAtMs) {
        if (status.updatedAtMs > 0L) SimpleDateFormat("MM-dd HH:mm", Locale.ROOT).format(Date(status.updatedAtMs)) else "未同步"
    }
    Surface(
        shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
        color = gmo.surfaceCard
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text("在线最新价格库", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = gmo.textPrimary)
                val desc = if (status.modelCount > 0) {
                    "已同步 ${status.modelCount} 项（${status.sourceName.ifBlank { "在线源" }} · $timeText）"
                } else {
                    "当前使用内置参考价表，可点击拉取全网最新价格"
                }
                Text(
                    desc, fontSize = 10.sp, color = gmo.textSecondary,
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
            GmoTextButton(enabled = !refreshing, contentColor = gmo.accentText, onClick = onRefresh) {
                Text(if (refreshing) "同步中…" else "刷新价格", fontSize = 11.sp)
            }
        }
    }
}

internal data class DailyBudgetParseOutcome(
    val alertCny: Double? = null,
    val alertUsd: Double? = null,
    val errorMessage: String? = null
) {
    val isValid: Boolean get() = errorMessage == null && alertCny != null && alertUsd != null
}

internal fun parseDailyBudgetAlertInputs(cnyRaw: String, usdRaw: String): DailyBudgetParseOutcome {
    val cny = parseSingleBudgetField(cnyRaw, "人民币阈值")
        ?: return DailyBudgetParseOutcome(errorMessage = "人民币阈值格式无效，请输入非负数字（或留空关闭）")
    val usd = parseSingleBudgetField(usdRaw, "美元阈值")
        ?: return DailyBudgetParseOutcome(errorMessage = "美元阈值格式无效，请输入非负数字（或留空关闭）")
    return DailyBudgetParseOutcome(alertCny = cny, alertUsd = usd)
}

private fun parseSingleBudgetField(raw: String, @Suppress("UNUSED_PARAMETER") field: String): Double? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return 0.0
    val parsed = trimmed.toDoubleOrNull() ?: return null
    if (!parsed.isFinite() || parsed < 0.0 || parsed > 1_000_000.0) return null
    return parsed
}

@Composable
private fun DailyBudgetAlertCard(
    alertCny: Double,
    alertUsd: Double,
    onSave: (Double, Double) -> Unit
) {
    val gmo = GmoTheme.colors
    var cnyText by remember(alertCny) { mutableStateOf(if (alertCny > 0.0) alertCny.toString() else "") }
    var usdText by remember(alertUsd) { mutableStateOf(if (alertUsd > 0.0) alertUsd.toString() else "") }
    var validationError by remember(alertCny, alertUsd) { mutableStateOf<String?>(null) }
    val parsed = parseDailyBudgetAlertInputs(cnyText, usdText)
    Surface(
        shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
        color = gmo.surfaceCard
    ) {
        Column(Modifier.fillMaxWidth().padding(9.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            DailyBudgetHeaderRow(
                canSave = parsed.isValid,
                onSaveClick = {
                    val check = parseDailyBudgetAlertInputs(cnyText, usdText)
                    if (!check.isValid) {
                        validationError = check.errorMessage
                    } else {
                        validationError = null
                        onSave(check.alertCny!!, check.alertUsd!!)
                    }
                }
            )
            DailyBudgetFieldsRow(
                cnyText = cnyText,
                usdText = usdText,
                onCnyChange = { cnyText = it; validationError = null },
                onUsdChange = { usdText = it; validationError = null }
            )
            (validationError ?: parsed.errorMessage)?.let { displayError ->
                Text(displayError, fontSize = 10.5.sp, color = gmo.destructive)
            }
        }
    }
}

@NonRestartableComposable
@Composable
private fun DailyBudgetHeaderRow(canSave: Boolean, onSaveClick: () -> Unit) {
    val gmo = GmoTheme.colors
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            "每日费用提醒阈值（留空关闭）",
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = gmo.textPrimary,
            modifier = Modifier.weight(1f)
        )
        GmoTextButton(enabled = canSave, contentColor = gmo.accentText, onClick = onSaveClick) {
            Text("保存", fontSize = 11.sp)
        }
    }
}

@NonRestartableComposable
@Composable
private fun DailyBudgetFieldsRow(
    cnyText: String,
    usdText: String,
    onCnyChange: (String) -> Unit,
    onUsdChange: (String) -> Unit
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        BudgetLimitField(
            value = cnyText,
            label = "每日提醒 (¥)",
            isError = parseSingleBudgetField(cnyText, "") == null,
            onValueChange = onCnyChange,
            modifier = Modifier.weight(1f)
        )
        BudgetLimitField(
            value = usdText,
            label = "每日提醒 ($)",
            isError = parseSingleBudgetField(usdText, "") == null,
            onValueChange = onUsdChange,
            modifier = Modifier.weight(1f)
        )
    }
}

@NonRestartableComposable
@Composable
private fun BudgetLimitField(
    value: String,
    label: String,
    isError: Boolean = false,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val gmo = GmoTheme.colors
    com.example.globalminusone.ui.shared.GmoTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label, fontSize = 10.5.sp, color = gmo.textSecondary) },
        singleLine = true,
        isError = isError,
        shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
        colors = gmo,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = modifier
    )
}
