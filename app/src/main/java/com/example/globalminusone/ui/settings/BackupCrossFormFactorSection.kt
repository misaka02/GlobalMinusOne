package com.example.globalminusone.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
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
import com.example.globalminusone.data.style.GmoMetricsDp
import com.example.globalminusone.theme.GmoTheme

@NonRestartableComposable @Composable
internal fun BackupCrossFormFactorSection(
    assessment: CrossFormFactorAssessment,
    showCrossFormFactorCard: Boolean,
    missingApps: MissingAppsReport,
    selectedMode: BackupCrossFormFactorMode,
    skipMissingApps: Boolean,
    skipInvalidWidgets: Boolean,
    enabled: Boolean = true,
    onSelectMode: (BackupCrossFormFactorMode) -> Unit,
    onToggleSkipMissingApps: (Boolean) -> Unit,
    onToggleSkipInvalidWidgets: (Boolean) -> Unit
) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (showCrossFormFactorCard) {
            CrossFormFactorModeCard(assessment, selectedMode, enabled, onSelectMode)
        }
        if (missingApps.hasAnyFindings) {
            MissingItemsCleanupCard(
                missingApps = missingApps,
                skipMissingApps = skipMissingApps,
                skipInvalidWidgets = skipInvalidWidgets,
                enabled = enabled,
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
    enabled: Boolean,
    onSelectMode: (BackupCrossFormFactorMode) -> Unit
) {
    val colors = GmoTheme.colors
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
        color = colors.accentSoft
    ) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                "跨设备形态适配（保整体布局）",
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = colors.accentText
            )
            Text(assessment.summaryLine, fontSize = 11.5.sp, color = colors.textPrimary)
            BackupCrossFormFactorMode.entries.forEach { mode ->
                Row(
                    Modifier.fillMaxWidth().clickable(enabled = enabled) { onSelectMode(mode) }.padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    com.example.globalminusone.ui.shared.GmoRadioButton(
                        selected = selectedMode == mode,
                        enabled = enabled,
                        onClick = { onSelectMode(mode) }
                    )
                    Column(Modifier.padding(start = 4.dp)) {
                        Text(mode.label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = colors.textPrimary)
                        Text(mode.description, fontSize = 11.sp, color = colors.textSecondary)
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
    enabled: Boolean,
    onToggleSkipMissingApps: (Boolean) -> Unit,
    onToggleSkipInvalidWidgets: (Boolean) -> Unit
) {
    val colors = GmoTheme.colors
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
        color = colors.surfaceWell
    ) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (missingApps.missingComponentCount > 0) {
                Text(
                    "发现 ${missingApps.missingPackages.size} 个本机未安装应用（共 ${missingApps.missingComponentCount} 个图标）",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary
                )
                Row(
                    Modifier.fillMaxWidth().clickable(enabled = enabled) { onToggleSkipMissingApps(!skipMissingApps) },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    com.example.globalminusone.ui.shared.GmoCheckbox(
                        checked = skipMissingApps,
                        enabled = enabled,
                        onCheckedChange = onToggleSkipMissingApps
                    )
                    Text(
                        "过滤未安装应用图标并紧缩重排（默认保留以维持原排布占位）",
                        fontSize = 11.sp,
                        color = colors.textSecondary,
                        modifier = Modifier.padding(start = 4.dp)
                    )
                }
            }
            if (missingApps.invalidWidgetCount > 0) {
                Text(
                    "含 ${missingApps.invalidWidgetCount} 个系统桌面小部件（跨设备无法直通，导入后需重绑）",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary
                )
                Row(
                    Modifier.fillMaxWidth().clickable(enabled = enabled) { onToggleSkipInvalidWidgets(!skipInvalidWidgets) },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    com.example.globalminusone.ui.shared.GmoCheckbox(
                        checked = skipInvalidWidgets,
                        enabled = enabled,
                        onCheckedChange = onToggleSkipInvalidWidgets
                    )
                    Text(
                        "移除失效系统小部件占位框（默认保留以便重新绑定）",
                        fontSize = 11.sp,
                        color = colors.textSecondary,
                        modifier = Modifier.padding(start = 4.dp)
                    )
                }
            }
        }
    }
}
