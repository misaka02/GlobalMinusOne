package com.example.globalminusone.ui.panel.agent

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.agent.AgentSafetyTier
import com.example.globalminusone.data.agent.PendingAgentAction
import com.example.globalminusone.data.style.GmoMetricsDp
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.ui.panel.cards.CardColorPalette
import com.example.globalminusone.ui.panel.customcard.CustomCardLivePreviewBox
import com.example.globalminusone.ui.panel.customcard.previewCardColors
import com.example.globalminusone.ui.panel.customcard.previewWebTokens
import com.example.globalminusone.ui.shared.GmoDestructivePill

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
    val gmo = GmoTheme.colors
    val colors = remember(gmo.isDark, gmo.accent) { previewCardColors(gmo.isDark, gmo.accent) }
    val webTokens = remember(gmo.isDark, gmo.accent) { previewWebTokens(gmo.isDark, gmo.accent) }
    val hasHighRisk = actions.any { it.tier == AgentSafetyTier.HIGH_RISK_CONFIRM }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
        color = if (hasHighRisk) gmo.destructiveSoft else gmo.surfaceWell
    ) {
        Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = if (hasHighRisk) "⚠ 高风险操作二次确认 (${actions.size} 项)" else "待确认的负一屏变更 (${actions.size} 项)",
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (hasHighRisk) gmo.destructive else gmo.accentText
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
    val gmo = GmoTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("• ${act.title}", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = gmo.textPrimary)
        Text(act.summary, fontSize = 11.sp, color = gmo.textSecondary)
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
    val gmo = GmoTheme.colors
    if (resolved) {
        val status = if (confirmed) "✓ 已确认执行（支持顶部「撤销」还原）" else "已取消本次变更"
        Text(status, fontSize = 11.5.sp, color = gmo.textSecondary)
    } else {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                onClick = onDismiss,
                shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
                color = gmo.surfaceControl
            ) {
                Text("取消", fontSize = 11.5.sp, color = gmo.textPrimary, modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp))
            }
            if (hasHighRisk) {
                GmoDestructivePill(label = "二次确认执行", onClick = onConfirm, colors = gmo)
            } else {
                Surface(
                    onClick = onConfirm,
                    shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
                    color = gmo.ctaPrimaryBg
                ) {
                    Text(
                        "确认执行",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = gmo.ctaPrimaryFg,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                    )
                }
            }
        }
    }
}
