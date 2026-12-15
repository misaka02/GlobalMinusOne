package com.example.globalminusone.ui.settings

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import com.example.globalminusone.service.GlobalAccessibilityService
import com.example.globalminusone.system.accessibility.AccessibilityKeepAliveManager
import com.example.globalminusone.system.accessibility.AccessibilityKeepAliveStore
import com.example.globalminusone.system.copyTextWithToast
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

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(Modifier.fillMaxWidth().padding(if (compact) 10.dp else 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            AccessibilityKeepAliveHeader(enabled, compact) { next ->
                AccessibilityKeepAliveStore.setEnabled(context, next)
                refreshNonce++
                if (next && hasPerm) scope.launch {
                    actionFeedback = runKeepAliveCheckIo(context, forceManualPulse = false); refreshNonce++
                }
            }
            Text(
                buildKeepAliveStatusLine(hasPerm, lastStatus), fontSize = 11.sp,
                color = if (hasPerm) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
            )
            AccessibilityKeepAliveActionsRow(context, hasPerm, busy,
                onGrantClick = {
                    busy = true
                    scope.launch {
                        val res = withContext(Dispatchers.IO) {
                            AccessibilityKeepAliveManager.tryGrantWriteSecureSettingsViaPrivilegedChannel(context)
                        }
                        busy = false; refreshNonce++
                        actionFeedback = res.fold({ it }, { it.message ?: "授权失败" })
                    }
                },
                onReconnectClick = {
                    busy = true
                    scope.launch {
                        val label = runKeepAliveCheckIo(context, forceManualPulse = true)
                        busy = false; refreshNonce++; actionFeedback = label
                        Toast.makeText(context, label, Toast.LENGTH_SHORT).show()
                    }
                }
            )
            if (actionFeedback.isNotBlank()) Text(actionFeedback, fontSize = 11.sp, color = MaterialTheme.colorScheme.primary)
        }
    }
}

@NonRestartableComposable
@Composable
private fun AccessibilityKeepAliveHeader(enabled: Boolean, compact: Boolean, onToggle: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            Text(
                "重启/重装无障碍自愈保活",
                fontSize = if (compact) 12.5.sp else 13.5.sp,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                "需一次性授予 WRITE_SECURE_SETTINGS，仅维护本应用自身服务条目，不覆盖第三方无障碍。",
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(checked = enabled, onCheckedChange = onToggle)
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
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (!hasPerm) {
            FilledTonalButton(enabled = !busy, onClick = onGrantClick) {
                Text(if (busy) "授权中…" else "Root/Shizuku 一键授权", fontSize = 11.sp)
            }
            OutlinedButton(onClick = {
                copyTextWithToast(
                    context,
                    "ADB Grant",
                    AccessibilityKeepAliveManager.adbGrantCommand(context),
                    "已复制 ADB 授权命令"
                )
            }) { Text("复制 ADB 命令", fontSize = 11.sp) }
        }
        OutlinedButton(enabled = !busy && hasPerm, onClick = onReconnectClick) {
            Text("立即重连测试", fontSize = 11.sp)
        }
    }
}

private suspend fun runKeepAliveCheckIo(context: Context, forceManualPulse: Boolean): String =
    withContext(Dispatchers.IO) {
        val srvOn = MinusOneRepository.getInstance(context).state.value.triggerConfig.serviceEnabled
        AccessibilityKeepAliveManager.ensureAccessibilityAliveIfOptedIn(
            context = context,
            serviceEnabled = srvOn,
            isConnected = { GlobalAccessibilityService.instance != null },
            allowZombiePulse = true,
            forceManualPulse = forceManualPulse
        ).label
    }

private fun buildKeepAliveStatusLine(hasPerm: Boolean, lastStatus: String): String = buildString {
    append(if (hasPerm) "权限：已授予 WRITE_SECURE_SETTINGS" else "权限：未授予 WRITE_SECURE_SETTINGS")
    if (lastStatus.isNotBlank()) append(" · $lastStatus")
}
