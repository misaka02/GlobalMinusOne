package com.example.globalminusone.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.example.globalminusone.data.customcard.CustomCardHtmlParser
import com.example.globalminusone.system.readPrimaryClipTextSafely

@Composable
internal fun CustomCardPasteImportDialog(
    busy: Boolean,
    onInspectCode: (rawText: String, fileNameHint: String) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var rawCode by remember { mutableStateOf("") }
    var localError by remember { mutableStateOf<String?>(null) }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface,
            modifier = modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("粘贴自定义卡片代码", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    "支持直接粘贴单文件 HTML（推荐）或 `.gmocard.json`，提交后会弹出权限与域名审查。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = rawCode,
                    onValueChange = {
                        rawCode = it
                        localError = null
                    },
                    label = { Text("HTML 或 JSON 卡片内容") },
                    placeholder = { Text("<!doctype html>... 或 {\"manifest\":..., \"spec\":...}") },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 160.dp, max = 260.dp),
                    maxLines = 12
                )
                localError?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                PasteDialogActionRow(
                    busy = busy,
                    canSubmit = rawCode.isNotBlank(),
                    onPasteClipboard = {
                        val clip = readPrimaryClipTextSafely(context)
                        if (clip.isBlank()) localError = "剪贴板为空" else { rawCode = clip; localError = null }
                    },
                    onDismiss = onDismiss,
                    onSubmit = { onInspectCode(rawCode, inferPastedFileNameHint(rawCode)) }
                )
            }
        }
    }
}

@Composable
private fun PasteDialogActionRow(
    busy: Boolean,
    canSubmit: Boolean,
    onPasteClipboard: () -> Unit,
    onDismiss: () -> Unit,
    onSubmit: () -> Unit
) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        OutlinedButton(onClick = onPasteClipboard) { Text("粘贴剪贴板") }
        Row {
            TextButton(onClick = onDismiss) { Text("取消") }
            Spacer(modifier = Modifier.width(6.dp))
            Button(enabled = !busy && canSubmit, onClick = onSubmit) { Text("检查并导入") }
        }
    }
}

private fun inferPastedFileNameHint(rawCode: String): String {
    val bytes = rawCode.toByteArray(Charsets.UTF_8)
    return if (CustomCardHtmlParser.looksLikeHtml(bytes, "pasted")) "pasted_card.html" else "pasted_card.gmocard.json"
}
