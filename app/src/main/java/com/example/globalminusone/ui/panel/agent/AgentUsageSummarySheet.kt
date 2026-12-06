package com.example.globalminusone.ui.panel.agent

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.agent.AgentChatUiMessage
import com.example.globalminusone.data.ai.AiCostSource
import com.example.globalminusone.data.ai.AiModelUsageEntry
import com.example.globalminusone.data.ai.AiPricingCatalog
import com.example.globalminusone.data.ai.AiUsageBucket
import com.example.globalminusone.data.ai.AiUsageSlot
import com.example.globalminusone.system.ai.AiUsageParser
import com.example.globalminusone.system.ai.AiUsageStatsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class SessionUsageAggregate(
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
    var confirmClear by remember { mutableStateOf(false) }

    LaunchedEffect(context) {
        withContext(Dispatchers.IO) { AiUsageStatsStore.ensureLoaded(context) }
    }

    val sessionTotals = remember(sessionMessages) { summarizeSessionUsage(sessionMessages) }
    LazyColumn(
        modifier = modifier.fillMaxWidth().heightIn(max = 360.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item(key = "session_card") {
            UsageSummaryCard(
                title = "当前会话合计（${sessionTotals.messageCount} 次回复）",
                tokensLine = "${AiPricingCatalog.formatTokenCount(sessionTotals.promptTokens)}↑ / " +
                    "${AiPricingCatalog.formatTokenCount(sessionTotals.completionTokens)}↓ · 共 " +
                    "${AiPricingCatalog.formatTokenCount(sessionTotals.totalTokens)} tok",
                costLine = AiPricingCatalog.formatBucketCost(sessionTotals.toBucket())
            )
        }
        item(key = "pricing_note") {
            Text(
                "注：未配置单价的云端模型记为「单价未知」而非 ¥0；内置参考价仅作估算，不代表供应商实际账单。",
                fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        item(key = "global_periods") {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                PeriodBucketTile("今日", ledger.today, Modifier.weight(1f))
                PeriodBucketTile("本月", ledger.month, Modifier.weight(1f))
                PeriodBucketTile("累计", ledger.allTime, Modifier.weight(1f))
            }
        }
        item(key = "slots_card") { SlotBreakdownCard(ledger.bySlot) }
        if (ledger.byModel.isNotEmpty()) {
            item(key = "models_header") {
                Text("按模型明细（近 ${ledger.byModel.size} 项）", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
            }
            items(ledger.byModel.take(15), key = { it.key }) { entry -> ModelUsageRow(entry) }
        }
        item(key = "clear_ledger") {
            ClearLedgerRow(
                confirmClear = confirmClear, onRequestClear = { confirmClear = true }, onCancel = { confirmClear = false },
                onConfirmClear = {
                    confirmClear = false
                    val appContext = context.applicationContext
                    scope.launch {
                        withContext(Dispatchers.IO) { AiUsageStatsStore.clearAll(appContext) }
                        Toast.makeText(appContext, "已清空全部 Tokens 与费用统计记录", Toast.LENGTH_SHORT).show()
                    }
                }
            )
        }
    }
}

internal fun summarizeSessionUsageBucket(messages: List<AgentChatUiMessage>): AiUsageBucket =
    summarizeSessionUsage(messages).toBucket()

private enum class SessionCostKind { UNKNOWN, FREE, ZERO_CUSTOM, ESTIMATED, CATALOG_ZERO, UNCLASSIFIED, PAID }

private fun classifyMessageCost(msg: AgentChatUiMessage, safeCost: Double): SessionCostKind = when (msg.costSource) {
    AiCostSource.UNKNOWN -> SessionCostKind.UNKNOWN
    AiCostSource.LOCAL_FREE -> SessionCostKind.FREE
    AiCostSource.CUSTOM -> if (safeCost == 0.0) SessionCostKind.ZERO_CUSTOM else SessionCostKind.PAID
    AiCostSource.CATALOG -> if (safeCost == 0.0) SessionCostKind.CATALOG_ZERO else SessionCostKind.ESTIMATED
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

@Composable
private fun UsageSummaryCard(title: String, tokensLine: String, costLine: String) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
        border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f))
    ) {
        Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(tokensLine, style = TextStyle(fontSize = 11.sp, fontFeatureSettings = "tnum"))
                Text(costLine, style = TextStyle(fontSize = 12.5.sp, fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum"))
            }
        }
    }
}

@Composable
private fun PeriodBucketTile(label: String, bucket: AiUsageBucket, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, fontSize = 10.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                AiPricingCatalog.formatBucketCost(bucket),
                style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum"),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                "${AiPricingCatalog.formatTokenCount(bucket.totalTokens)} tok · ${bucket.requestCount}次",
                style = TextStyle(fontSize = 10.sp, fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun SlotBreakdownCard(bySlot: Map<String, AiUsageBucket>) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(Modifier.fillMaxWidth().padding(9.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("分功能模块统计", fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
            AiUsageSlot.entries.forEach { slot ->
                val b = bySlot[slot.name] ?: AiUsageBucket()
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("${slot.label} (${b.requestCount}次)", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        "${AiPricingCatalog.formatTokenCount(b.totalTokens)} tok · " +
                            AiPricingCatalog.formatBucketCost(b),
                        style = TextStyle(fontSize = 11.sp, fontFeatureSettings = "tnum")
                    )
                }
            }
        }
    }
}

@Composable
private fun ModelUsageRow(entry: AiModelUsageEntry) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f))
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 9.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f).padding(end = 8.dp)) {
                Text(entry.model, fontSize = 11.5.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    "${entry.providerName} · ${entry.slot.label} · ${entry.bucket.requestCount}次",
                    fontSize = 10.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    AiPricingCatalog.formatBucketCost(entry.bucket),
                    style = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum")
                )
                Text(
                    "${AiPricingCatalog.formatTokenCount(entry.bucket.promptTokens)}↑ " +
                        "${AiPricingCatalog.formatTokenCount(entry.bucket.completionTokens)}↓",
                    style = TextStyle(fontSize = 9.5.sp, fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun ClearLedgerRow(
    confirmClear: Boolean,
    onRequestClear: () -> Unit,
    onCancel: () -> Unit,
    onConfirmClear: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)
    ) {
        if (confirmClear) {
            OutlinedButton(onClick = onCancel) { Text("取消", fontSize = 11.5.sp) }
            OutlinedButton(
                onClick = onConfirmClear,
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)
            ) { Text("确认清零", fontSize = 11.5.sp) }
        } else {
            OutlinedButton(
                onClick = onRequestClear,
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)
            ) { Text("清空全局统计记录", fontSize = 11.5.sp) }
        }
    }
}

@Composable
internal fun MessageUsageMetaRow(msg: AgentChatUiMessage, modifier: Modifier = Modifier) {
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
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f)
        )
    )
}
