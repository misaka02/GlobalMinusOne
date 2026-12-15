package com.example.globalminusone.ui.panel.agent

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.agent.AgentPrivacySettings
import com.example.globalminusone.data.agent.AgentSafetyTier
import com.example.globalminusone.data.agent.PendingAgentAction
import com.example.globalminusone.ui.panel.cards.CardColorPalette
import com.example.globalminusone.ui.panel.customcard.CustomCardLivePreviewBox
import com.example.globalminusone.ui.panel.customcard.previewCardColors
import com.example.globalminusone.ui.panel.customcard.previewWebTokens

@Composable
internal fun SelfAgentConfirmationCard(
    actions: List<PendingAgentAction>,
    resolved: Boolean,
    confirmed: Boolean,
    repository: MinusOneRepository,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val accent = MaterialTheme.colorScheme.primary
    val colors = remember(isDark, accent) { previewCardColors(isDark, accent) }
    val webTokens = remember(isDark, accent) { previewWebTokens(isDark, accent) }
    val hasHighRisk = actions.any { it.tier == AgentSafetyTier.HIGH_RISK_CONFIRM }
    val borderColor = if (hasHighRisk) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(0.9.dp, borderColor.copy(alpha = 0.65f))
    ) {
        Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = if (hasHighRisk) "⚠ 高风险操作二次确认 (${actions.size} 项)" else "待确认的负一屏变更 (${actions.size} 项)",
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = if (hasHighRisk) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
            )
            actions.forEach { PendingActionItemBlock(it, colors, webTokens, repository) }
            ConfirmationActionFooter(resolved, confirmed, hasHighRisk, onConfirm, onDismiss)
        }
    }
}

@NonRestartableComposable
@Composable
private fun PendingActionItemBlock(
    act: PendingAgentAction,
    colors: CardColorPalette,
    webTokens: com.example.globalminusone.system.customcard.WebCardThemeTokens,
    repository: MinusOneRepository
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("• ${act.title}", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
        Text(act.summary, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        act.stagedCustomCard?.let { stagedPkg ->
            CustomCardLivePreviewBox(
                staged = stagedPkg,
                colors = colors,
                webTokens = webTokens,
                repository = repository,
                untrustedPreview = true
            )
        }
    }
}

@NonRestartableComposable
@Composable
private fun ConfirmationActionFooter(
    resolved: Boolean,
    confirmed: Boolean,
    hasHighRisk: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    if (resolved) {
        val status = if (confirmed) "✓ 已确认执行（支持顶部「撤销」还原）" else "已取消本次变更"
        Text(status, fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    } else {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
            OutlinedButton(onClick = onDismiss) { Text("取消", fontSize = 11.5.sp) }
            FilledTonalButton(onClick = onConfirm) {
                Text(if (hasHighRisk) "二次确认执行" else "确认执行", fontSize = 11.5.sp)
            }
        }
    }
}

@NonRestartableComposable
@Composable
internal fun AgentPrivacySettingsInlinePanel(
    privacy: AgentPrivacySettings,
    onUpdate: (AgentPrivacySettings) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(0.7.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("AI 内容读取隐私授权（默认全关）", fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                TextButton(onClick = onClose) { Text("收起") }
            }
            PrivacyToggleRow("允许读取待办清单", privacy.allowReadTodos) { onUpdate(privacy.copy(allowReadTodos = it)) }
            PrivacyToggleRow("允许读取便签正文", privacy.allowReadNotes) { onUpdate(privacy.copy(allowReadNotes = it)) }
            PrivacyToggleRow("允许读取剪贴板历史", privacy.allowReadClipboard) { onUpdate(privacy.copy(allowReadClipboard = it)) }
            PrivacyToggleRow("允许读取中转站条目", privacy.allowReadStash) { onUpdate(privacy.copy(allowReadStash = it)) }
        }
    }
}

@NonRestartableComposable
@Composable
private fun PrivacyToggleRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(label, fontSize = 12.sp)
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
