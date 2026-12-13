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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.backup.BackupCrossFormFactorMode
import com.example.globalminusone.data.backup.CrossFormFactorAssessment
import com.example.globalminusone.data.backup.MissingAppsReport

@Composable
internal fun BackupCrossFormFactorSection(
    assessment: CrossFormFactorAssessment,
    missingApps: MissingAppsReport,
    selectedMode: BackupCrossFormFactorMode,
    skipMissingApps: Boolean,
    onSelectMode: (BackupCrossFormFactorMode) -> Unit,
    onToggleSkipMissingApps: (Boolean) -> Unit
) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (assessment.isCrossFormFactor) {
            CrossFormFactorModeCard(assessment, selectedMode, onSelectMode)
        }
        if (missingApps.missingComponentCount > 0) {
            MissingAppsFilterCard(missingApps, skipMissingApps, onToggleSkipMissingApps)
        }
    }
}

@Composable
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
                "跨设备形态备份识别（源设备 → 当前设备）",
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

@Composable
private fun MissingAppsFilterCard(
    missingApps: MissingAppsReport,
    skipMissingApps: Boolean,
    onToggleSkipMissingApps: (Boolean) -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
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
                    "导入时自动过滤本机未安装的应用图标（推荐）",
                    fontSize = 11.5.sp,
                    modifier = Modifier.padding(start = 4.dp)
                )
            }
        }
    }
}
