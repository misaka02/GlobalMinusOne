package com.example.globalminusone.ui.shared

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.ai.AiPricingCatalog
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.data.style.GmoMetricsDp
import com.example.globalminusone.system.ai.AiLivePricingStore
import com.example.globalminusone.theme.GmoTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun AiModelPriceFields(
    draft: AiProfileDraft,
    onDraftChange: (AiProfileDraft) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val liveStatus by AiLivePricingStore.status.collectAsState()
    LaunchedEffect(context) {
        runCatchingCancellable {
            withContext(Dispatchers.IO) { AiLivePricingStore.ensureLoaded(context) }
        }.onFailure { err ->
            AppRuntimeLogStore.warn(RuntimeLogCategory.AI_AGENT, "AI_LIVE_PRICE_LOAD_FAIL", err.message.orEmpty().take(100))
        }
    }
    val targetModel = resolveDraftTargetModel(draft)
    val refRate = remember(targetModel, liveStatus.updatedAtMs, liveStatus.modelCount) {
        AiPricingCatalog.resolveRate(null, targetModel)
    }
    val curSym = AiPricingCatalog.normalizeCurrency(draft.currencySymbol)

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        AiModelPriceHeaderRow(targetModel, curSym, enabled = enabled) { onDraftChange(draft.copy(currencySymbol = it)) }
        AiModelPriceInputsRow(draft, curSym, enabled = enabled, onDraftChange = onDraftChange)
        AiModelPriceHintAndSyncRow(refRate, enabled = enabled, refreshing = liveStatus.isRefreshing) {
            val appCtx = context.applicationContext
            scope.launch {
                val res = runCatchingCancellable { AiLivePricingStore.refreshNow(appCtx) }
                    .getOrElse { err ->
                        AppRuntimeLogStore.warn(RuntimeLogCategory.AI_AGENT, "AI_LIVE_PRICE_REFRESH_FAIL", err.message.orEmpty().take(100))
                        Result.failure(err)
                    }
                val msg = res.fold(
                    onSuccess = { "已更新 ${it.modelCount} 个最新模型价格（${it.sourceName}）" },
                    onFailure = { it.message ?: "在线价格同步失败" }
                )
                Toast.makeText(appCtx, msg, Toast.LENGTH_SHORT).show()
            }
        }
    }
}

@NonRestartableComposable
@Composable
private fun AiModelPriceHeaderRow(
    targetModel: String,
    curSym: String,
    enabled: Boolean,
    onSelectCurrency: (String) -> Unit
) {
    val gmo = GmoTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = if (targetModel.isNotBlank()) "单模型单价：$targetModel" else "单模型单价（每百万 Tokens，可选）",
            fontSize = 11.5.sp, fontWeight = FontWeight.Medium, color = gmo.textPrimary, modifier = Modifier.weight(1f)
        )
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            listOf("¥", "$").forEach { sym ->
                AiPriceCurrencyPill(symbol = sym, selected = curSym == sym, enabled = enabled) { onSelectCurrency(sym) }
            }
        }
    }
}

@NonRestartableComposable
@Composable
private fun AiPriceCurrencyPill(symbol: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val gmo = GmoTheme.colors
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        color = if (selected) gmo.accentSoft else gmo.surfaceWell
    ) {
        Text(
            text = symbol,
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) gmo.accentText else gmo.textSecondary,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
        )
    }
}

@NonRestartableComposable
@Composable
private fun AiModelPriceInputsRow(
    draft: AiProfileDraft,
    curSym: String,
    enabled: Boolean,
    onDraftChange: (AiProfileDraft) -> Unit
) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        CompactPriceField(draft.inputPriceText, "输入($curSym/1M)", enabled, { onDraftChange(draft.copy(inputPriceText = it)) }, Modifier.weight(1f))
        CompactPriceField(draft.outputPriceText, "输出($curSym/1M)", enabled, { onDraftChange(draft.copy(outputPriceText = it)) }, Modifier.weight(1f))
        CompactPriceField(draft.cachePriceText, "缓存($curSym/1M)", enabled, { onDraftChange(draft.copy(cachePriceText = it)) }, Modifier.weight(1f))
    }
}

@NonRestartableComposable
@Composable
private fun CompactPriceField(
    value: String,
    label: String,
    enabled: Boolean,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val gmo = GmoTheme.colors
    GmoTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label, fontSize = 10.5.sp) },
        singleLine = true,
        enabled = enabled,
        shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
        colors = gmo,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = modifier
    )
}

@NonRestartableComposable
@Composable
private fun AiModelPriceHintAndSyncRow(
    refRate: com.example.globalminusone.data.ai.AiModelPriceRate,
    enabled: Boolean,
    refreshing: Boolean,
    onRefresh: () -> Unit
) {
    val gmo = GmoTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        val cachePart = refRate.cacheReadPerMillion?.let { " / 缓存 ${refRate.currencySymbol}$it" }.orEmpty()
        val hintText = if (refRate.inputPerMillion > 0.0 || refRate.outputPerMillion > 0.0) {
            "留空自动用 ${refRate.matchedLabel}：${refRate.currencySymbol}${refRate.inputPerMillion} / " +
                "${refRate.currencySymbol}${refRate.outputPerMillion}$cachePart"
        } else {
            "留空自动查在线价库与参考表，本地模型默认免费"
        }
        Text(hintText, fontSize = 10.sp, color = gmo.textSecondary, modifier = Modifier.weight(1f))
        GmoTextButton(enabled = enabled && !refreshing, contentColor = gmo.accentText, onClick = onRefresh) {
            Text(if (refreshing) "同步中…" else "更新最新价", fontSize = 10.5.sp)
        }
    }
}
