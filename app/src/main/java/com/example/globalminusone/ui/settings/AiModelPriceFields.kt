package com.example.globalminusone.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.ai.AiPricingCatalog

@Composable
internal fun AiModelPriceFields(
    draft: AiProfileDraft,
    onDraftChange: (AiProfileDraft) -> Unit,
    modifier: Modifier = Modifier
) {
    val refRate = remember(draft.selectedModel) { AiPricingCatalog.resolveRate(null, draft.selectedModel) }
    val curSym = AiPricingCatalog.normalizeCurrency(draft.currencySymbol)
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("单价配置（元 / 百万 Tokens，可选）", fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("¥", "$").forEach { sym ->
                    FilterChip(
                        selected = curSym == sym,
                        onClick = { onDraftChange(draft.copy(currencySymbol = sym)) },
                        label = { Text(sym, fontSize = 11.sp) }
                    )
                }
            }
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = draft.inputPriceText,
                onValueChange = { onDraftChange(draft.copy(inputPriceText = it)) },
                label = { Text("输入单价 ($curSym/1M)", fontSize = 11.sp) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.weight(1f)
            )
            OutlinedTextField(
                value = draft.outputPriceText,
                onValueChange = { onDraftChange(draft.copy(outputPriceText = it)) },
                label = { Text("输出单价 ($curSym/1M)", fontSize = 11.sp) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.weight(1f)
            )
        }
        val hintText = if (refRate.inputPerMillion > 0.0 || refRate.outputPerMillion > 0.0) {
            "留空将按参考价（${refRate.matchedLabel}：输入 ${refRate.currencySymbol}${refRate.inputPerMillion} / " +
                "输出 ${refRate.currencySymbol}${refRate.outputPerMillion} 每百万）估算"
        } else {
            "留空则尝试按内置主流模型参考价估算，本地模型默认免费"
        }
        Text(hintText, fontSize = 10.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
