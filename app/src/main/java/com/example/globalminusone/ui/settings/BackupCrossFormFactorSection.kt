package com.example.globalminusone.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.backup.BackupCrossFormFactorMode
import com.example.globalminusone.data.backup.CrossFormFactorAssessment
import com.example.globalminusone.data.backup.MissingAppsReport

@Suppress("LongParameterList")
@NonRestartableComposable @Composable
internal fun BackupCrossFormFactorSection(
    assessment: CrossFormFactorAssessment,
    showCrossFormFactorCard: Boolean,
    missingApps: MissingAppsReport,
    selectedMode: BackupCrossFormFactorMode,
    skipMissingApps: Boolean,
    skipInvalidWidgets: Boolean,
    onSelectMode: (BackupCrossFormFactorMode) -> Unit,
    onToggleSkipMissingApps: (Boolean) -> Unit,
    onToggleSkipInvalidWidgets: (Boolean) -> Unit
) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (showCrossFormFactorCard) {
            CrossFormFactorModeCard(assessment, selectedMode, onSelectMode)
        }
        if (missingApps.hasAnyFindings) {
            MissingItemsCleanupCard(
                missingApps = missingApps,
                skipMissingApps = skipMissingApps,
                skipInvalidWidgets = skipInvalidWidgets,
                onToggleSkipMissingApps = onToggleSkipMissingApps,
                onToggleSkipInvalidWidgets = onToggleSkipInvalidWidgets
            )
        }
    }
}

@NonRestartableComposable @Composable
private fun CrossFormFactorModeCard(
    assessment: CrossFormFactorAssessment,
    selectedMode: BackupCrossFormFactorMode,
    onSelectMode: (BackupCrossFormFactorMode) -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f))
    ) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                "跨设备形态适配（保整体布局）",
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )
            Text(assessment.summaryLine, fontSize = 11.5.sp)
            BackupCrossFormFactorMode.entries.forEach { mode ->
                Row(
                    Modifier.fillMaxWidth().clickable { onSelectMode(mode) }.padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(selected = selectedMode == mode, onClick = { onSelectMode(mode) })
                    Column(Modifier.padding(start = 4.dp)) {
                        Text(mode.label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        Text(mode.description, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@NonRestartableComposable @Composable
private fun MissingItemsCleanupCard(
    missingApps: MissingAppsReport,
    skipMissingApps: Boolean,
    skipInvalidWidgets: Boolean,
    onToggleSkipMissingApps: (Boolean) -> Unit,
    onToggleSkipInvalidWidgets: (Boolean) -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (missingApps.missingComponentCount > 0) {
                Text(
                    "发现 ${missingApps.missingPackages.size} 个本机未安装应用（共 ${missingApps.missingComponentCount} 个图标）",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Row(
                    Modifier.fillMaxWidth().clickable { onToggleSkipMissingApps(!skipMissingApps) },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(checked = skipMissingApps, onCheckedChange = onToggleSkipMissingApps)
                    Text(
                        "过滤未安装应用图标并紧缩重排（默认保留以维持原排布占位）",
                        fontSize = 11.sp,
                        modifier = Modifier.padding(start = 4.dp)
                    )
                }
            }
            if (missingApps.invalidWidgetCount > 0) {
                Text(
                    "含 ${missingApps.invalidWidgetCount} 个系统桌面小部件（跨设备无法直通，导入后需重绑）",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Row(
                    Modifier.fillMaxWidth().clickable { onToggleSkipInvalidWidgets(!skipInvalidWidgets) },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(checked = skipInvalidWidgets, onCheckedChange = onToggleSkipInvalidWidgets)
                    Text(
                        "移除失效系统小部件占位框（默认保留以便重新绑定）",
                        fontSize = 11.sp,
                        modifier = Modifier.padding(start = 4.dp)
                    )
                }
            }
        }
    }
}
