package com.example.globalminusone.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.globalminusone.data.customcard.CustomCardPackageStore
import com.example.globalminusone.data.customcard.StagedCustomCardPackage
import com.example.globalminusone.data.style.GmoMetricsDp
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.theme.GmoTypography
import com.example.globalminusone.ui.panel.customcard.CustomCardInspectAndPreviewPanel
import com.example.globalminusone.ui.panel.customcard.CustomCardLivePreviewBox
import com.example.globalminusone.ui.panel.customcard.previewCardColors
import com.example.globalminusone.ui.panel.customcard.previewWebTokens
import com.example.globalminusone.ui.shared.GmoTextButton

@Composable
internal fun CustomCardImportStudioDialog(
    store: CustomCardPackageStore,
    confirmLabel: String,
    onConfirm: (StagedCustomCardPackage) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    busy: Boolean = false,
    submitError: String? = null,
    onClearSubmitError: () -> Unit = {},
    initialStaged: StagedCustomCardPackage? = null
) {
    val gmo = GmoTheme.colors
    val previewColors = remember(gmo.isDark, gmo.accent) { previewCardColors(gmo.isDark, gmo.accent) }
    val previewWeb = remember(gmo.isDark, gmo.accent) { previewWebTokens(gmo.isDark, gmo.accent) }
    val title = if (initialStaged == null) "粘贴代码并实时预览" else "实时预览与权限审查"
    val dismissAllowed = canDismissBusyDialog(busy)

    Dialog(
        onDismissRequest = { if (dismissAllowed) onDismiss() },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnClickOutside = dismissAllowed,
            dismissOnBackPress = dismissAllowed
        )
    ) {
        Surface(
            shape = RoundedCornerShape(GmoMetricsDp.SHEET_RADIUS.dp),
            color = gmo.sheetBg,
            contentColor = gmo.textPrimary,
            modifier = modifier.fillMaxWidth(0.94f).heightIn(max = 640.dp)
        ) {
            Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(title, style = GmoTypography.sheetTitle, color = gmo.textPrimary)
                CustomCardInspectAndPreviewPanel(
                    store = store,
                    colors = previewColors,
                    webTokens = previewWeb,
                    confirmLabel = confirmLabel,
                    busy = busy,
                    submitError = submitError,
                    onClearSubmitError = onClearSubmitError,
                    onCancel = { if (dismissAllowed) onDismiss() },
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
    val gmo = GmoTheme.colors
    val previewColors = remember(gmo.isDark, gmo.accent) { previewCardColors(gmo.isDark, gmo.accent) }
    val previewWeb = remember(gmo.isDark, gmo.accent) { previewWebTokens(gmo.isDark, gmo.accent) }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            shape = RoundedCornerShape(GmoMetricsDp.SHEET_RADIUS.dp),
            color = gmo.sheetBg,
            contentColor = gmo.textPrimary,
            modifier = modifier.fillMaxWidth(0.92f)
        ) {
            Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("卡片实时预览", style = GmoTypography.sheetTitle, color = gmo.textPrimary)
                CustomCardLivePreviewBox(staged = staged, colors = previewColors, webTokens = previewWeb)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    GmoTextButton(onClick = onDismiss, contentColor = gmo.accentText) { Text("关闭") }
                }
            }
        }
    }
}
