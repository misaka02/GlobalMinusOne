package com.example.globalminusone.ui.settings

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.globalminusone.data.customcard.CustomCardPackageStore
import com.example.globalminusone.data.customcard.StagedCustomCardPackage
import com.example.globalminusone.ui.panel.customcard.CustomCardInspectAndPreviewPanel
import com.example.globalminusone.ui.panel.customcard.CustomCardLivePreviewBox
import com.example.globalminusone.ui.panel.customcard.previewCardColors
import com.example.globalminusone.ui.panel.customcard.previewWebTokens

@Composable
internal fun CustomCardImportStudioDialog(
    store: CustomCardPackageStore,
    confirmLabel: String,
    onConfirm: (StagedCustomCardPackage) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    initialStaged: StagedCustomCardPackage? = null
) {
    val isDark = isSystemInDarkTheme()
    val accent = MaterialTheme.colorScheme.primary
    val previewColors = remember(isDark, accent) { previewCardColors(isDark, accent) }
    val previewWeb = remember(isDark, accent) { previewWebTokens(isDark, accent) }
    val title = if (initialStaged == null) "粘贴代码并实时预览" else "实时预览与权限审查"

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface,
            modifier = modifier.fillMaxWidth(0.94f).heightIn(max = 640.dp)
        ) {
            Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                CustomCardInspectAndPreviewPanel(
                    store = store,
                    colors = previewColors,
                    webTokens = previewWeb,
                    confirmLabel = confirmLabel,
                    onCancel = onDismiss,
                    onConfirm = onConfirm,
                    initialStaged = initialStaged
                )
            }
        }
    }
}

@Composable
internal fun CustomCardInstalledPreviewDialog(
    staged: StagedCustomCardPackage,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isDark = isSystemInDarkTheme()
    val accent = MaterialTheme.colorScheme.primary
    val previewColors = remember(isDark, accent) { previewCardColors(isDark, accent) }
    val previewWeb = remember(isDark, accent) { previewWebTokens(isDark, accent) }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface,
            modifier = modifier.fillMaxWidth(0.92f)
        ) {
            Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("卡片实时预览", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                CustomCardLivePreviewBox(staged = staged, colors = previewColors, webTokens = previewWeb)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onDismiss) { Text("关闭") }
                }
            }
        }
    }
}
