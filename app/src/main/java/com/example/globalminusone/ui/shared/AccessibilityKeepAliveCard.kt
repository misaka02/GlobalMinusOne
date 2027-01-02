package com.example.globalminusone.ui.shared

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.style.GmoMetricsDp
import com.example.globalminusone.system.SystemAccessibilityActionsOwner
import com.example.globalminusone.system.accessibility.AccessibilityKeepAliveManager
import com.example.globalminusone.system.accessibility.AccessibilityKeepAliveStore
import com.example.globalminusone.system.copyTextWithToast
import com.example.globalminusone.theme.GmoTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Self-contained card allowing users to enable reboot/reinstall Accessibility Keep-Alive,
 * grant `WRITE_SECURE_SETTINGS` via Root/Shizuku/ADB, and manually trigger a reconnect test.
 */
@Composable
internal fun AccessibilityKeepAliveCard(
    modifier: Modifier = Modifier,
    compact: Boolean = false
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var refreshNonce by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    val enabled = remember(refreshNonce) { AccessibilityKeepAliveStore.isEnabled(context) }
    val hasPerm = remember(refreshNonce) { AccessibilityKeepAliveManager.hasWriteSecureSettings(context) }
    val lastStatus = remember(refreshNonce) { AccessibilityKeepAliveStore.lastHealStatus(context) }
    var actionFeedback by remember { mutableStateOf("") }

    val gmo = GmoTheme.colors
    fun launchKeepAliveTask(action: suspend () -> String) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                actionFeedback = action()
            } finally {
                busy = false
                refreshNonce++
            }
        }
    }
    GmoSectionCard(
        modifier = modifier,
        contentPadding = PaddingValues(if (compact) 10.dp else 12.dp),
        contentSpacing = 6.dp,
        colors = gmo
    ) {
        AccessibilityKeepAliveHeader(enabled, compact, busy) { next ->
            if (!busy) {
                AccessibilityKeepAliveStore.enqueueSetEnabled(context, next) { saved ->
                    refreshNonce++
                    handleKeepAliveTogglePersisted(saved, next, hasPerm, { actionFeedback = it }) {
                        launchKeepAliveTask { runKeepAliveCheckIo(context, forceManualPulse = false) }
                    }
                }
            }
        }
        Text(
            buildKeepAliveStatusLine(hasPerm, lastStatus), fontSize = 11.sp,
            color = if (hasPerm) gmo.accentText else gmo.destructive
        )
        AccessibilityKeepAliveActionsRow(context, hasPerm, busy,
            onGrantClick = {
                launchKeepAliveTask {
                    val res = withContext(Dispatchers.IO) {
                        AccessibilityKeepAliveManager.tryGrantWriteSecureSettingsViaPrivilegedChannel(context)
                    }
                    res.fold({ it }, { it.message ?: "授权失败" })
                }
            },
            onReconnectClick = {
                launchKeepAliveTask {
                    val label = runKeepAliveCheckIo(context, forceManualPulse = true)
                    Toast.makeText(context, label, Toast.LENGTH_SHORT).show()
                    label
                }
            }
        )
        if (actionFeedback.isNotBlank()) Text(actionFeedback, fontSize = 11.sp, color = gmo.accentText)
    }
}

@NonRestartableComposable
private fun handleKeepAliveTogglePersisted(
    saved: Boolean,
    next: Boolean,
    hasPerm: Boolean,
    onFeedback: (String) -> Unit,
    onRunCheck: () -> Unit
) {
    if (!saved) onFeedback("保活开关保存失败，请重试")
    else if (next && hasPerm) onRunCheck()
}

@Composable
private fun AccessibilityKeepAliveHeader(enabled: Boolean, compact: Boolean, busy: Boolean, onToggle: (Boolean) -> Unit) {
    val gmo = GmoTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            Text(
                "重启/重装无障碍自愈保活",
                fontSize = if (compact) 12.5.sp else 13.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = gmo.textPrimary
            )
            Text(
                "需一次性授予 WRITE_SECURE_SETTINGS，仅维护本应用自身服务条目，不覆盖第三方无障碍。",
                fontSize = 11.sp,
                color = gmo.textSecondary
            )
        }
        GmoCompactSwitch(checked = enabled, enabled = !busy, onCheckedChange = onToggle, colors = gmo)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@NonRestartableComposable
@Composable
private fun AccessibilityKeepAliveActionsRow(
    context: Context,
    hasPerm: Boolean,
    busy: Boolean,
    onGrantClick: () -> Unit,
    onReconnectClick: () -> Unit
) {
    val gmo = GmoTheme.colors
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (!hasPerm) {
            KeepAliveActionPill(
                label = if (busy) "授权中…" else "Root/Shizuku 一键授权",
                accent = true,
                enabled = !busy,
                onClick = onGrantClick,
                colors = gmo
            )
            KeepAliveActionPill(
                label = "复制 ADB 命令",
                accent = false,
                enabled = true,
                onClick = {
                    copyTextWithToast(
                        context,
                        "ADB Grant",
                        AccessibilityKeepAliveManager.adbGrantCommand(context),
                        "已复制 ADB 授权命令"
                    )
                },
                colors = gmo
            )
        }
        KeepAliveActionPill(
            label = "立即重连测试",
            accent = false,
            enabled = !busy && hasPerm,
            onClick = onReconnectClick,
            colors = gmo
        )
    }
}

@NonRestartableComposable
@Composable
private fun KeepAliveActionPill(
    label: String,
    accent: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    colors: com.example.globalminusone.theme.GmoColors
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
        color = if (accent) colors.accentSoft else colors.surfaceControl
    ) {
        Text(
            text = label,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            color = when {
                !enabled -> colors.textMuted
                accent -> colors.accentText
                else -> colors.textPrimary
            },
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
        )
    }
}

private suspend fun runKeepAliveCheckIo(context: Context, forceManualPulse: Boolean): String =
    withContext(Dispatchers.IO) {
        val srvOn = MinusOneRepository.getInstance(context).state.value.triggerConfig.serviceEnabled
        AccessibilityKeepAliveManager.ensureAccessibilityAliveIfOptedIn(
            context = context,
            serviceEnabled = srvOn,
            isConnected = {
                (context.applicationContext as? SystemAccessibilityActionsOwner)
                    ?.currentSystemAccessibilityActions() != null
            },
            allowZombiePulse = true,
            forceManualPulse = forceManualPulse
        ).label
    }

private fun buildKeepAliveStatusLine(hasPerm: Boolean, lastStatus: String): String = buildString {
    append(if (hasPerm) "权限：已授予 WRITE_SECURE_SETTINGS" else "权限：未授予 WRITE_SECURE_SETTINGS")
    if (lastStatus.isNotBlank()) append(" · $lastStatus")
}
