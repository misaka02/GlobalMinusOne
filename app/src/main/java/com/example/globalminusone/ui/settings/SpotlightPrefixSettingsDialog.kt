package com.example.globalminusone.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.policy.CustomSpotlightPrefix

@Composable
internal fun SpotlightPrefixSettingsDialog(
    repository: MinusOneRepository,
    onDismiss: () -> Unit
) {
    val state by repository.state.collectAsState()
    val customList = state.advancedConfig.customSpotlightPrefixes
    var prefixInput by remember { mutableStateOf("") }
    var labelInput by remember { mutableStateOf("") }
    var templateInput by remember { mutableStateOf("") }

    val cleanPrefix = prefixInput.trimStart()
    val normalizedTemplate = templateInput.trim()
    val canAdd = cleanPrefix.isNotBlank() && labelInput.isNotBlank() &&
        (normalizedTemplate.startsWith("https://", true) || normalizedTemplate.startsWith("http://", true))

    WorkspaceDialogFrame(
        title = "Spotlight 搜索指令前缀",
        subtitle = "在键盘快启输入「前缀 + 内容」直达自定义搜索（占位符 {q}）；内置 /shot /ocr /lock /home 动作",
        onDismiss = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("完成") } }
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(
                    value = prefixInput, onValueChange = { prefixInput = it },
                    label = { Text("前缀(如 xhs)") }, singleLine = true, modifier = Modifier.weight(0.9f)
                )
                OutlinedTextField(
                    value = labelInput, onValueChange = { labelInput = it },
                    label = { Text("显示名称") }, singleLine = true, modifier = Modifier.weight(1.1f)
                )
            }
            OutlinedTextField(
                value = templateInput, onValueChange = { templateInput = it },
                label = { Text("模板 URL（用 {q} 替换关键词）") }, singleLine = true, modifier = Modifier.fillMaxWidth()
            )
            FilledTonalButton(
                enabled = canAdd,
                onClick = {
                    val finalPrefix = if (cleanPrefix.endsWith(' ')) cleanPrefix else "$cleanPrefix "
                    val entry = CustomSpotlightPrefix(finalPrefix, labelInput.trim(), normalizedTemplate)
                    repository.updateAdvancedConfig { cfg ->
                        val next = cfg.customSpotlightPrefixes.filterNot { it.prefix.equals(finalPrefix, true) } + entry
                        cfg.copy(customSpotlightPrefixes = next)
                    }
                    prefixInput = ""; labelInput = ""; templateInput = ""
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("添加自定义指令前缀")
            }
            LazyColumn(modifier = Modifier.heightIn(max = 220.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                itemsIndexed(customList, key = { idx, item -> "${item.prefix}_$idx" }) { _, item ->
                    SpotlightPrefixItemRow(item) {
                        repository.updateAdvancedConfig { cfg ->
                            cfg.copy(customSpotlightPrefixes = cfg.customSpotlightPrefixes.filterNot { it.prefix == item.prefix })
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SpotlightPrefixItemRow(item: CustomSpotlightPrefix, onDelete: () -> Unit) {
    Surface(
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("${item.prefix.trim()} · ${item.label}", fontSize = 13.sp)
                Text(item.urlTemplate, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
            TextButton(onClick = onDelete) { Text("删除") }
        }
    }
}
