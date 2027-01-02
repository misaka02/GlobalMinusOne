package com.example.globalminusone.ui.settings

import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.globalminusone.data.backup.WebDavSyncConfig
import com.example.globalminusone.data.backup.WebDavSyncCredentialsStore
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.ui.shared.GmoCompactSwitch

import java.util.concurrent.atomic.AtomicLong

internal class WebDavAutoSyncToggleGuard {
    private val generation = AtomicLong(0L)

    fun nextToken(): Long = generation.incrementAndGet()

    fun shouldApplyRollback(token: Long, currentChecked: Boolean, failedTarget: Boolean): Boolean =
        generation.get() == token && currentChecked == failedTarget
}

@NonRestartableComposable @Composable
internal fun WebDavAutoSyncEntryRow(
    config: WebDavSyncConfig,
    enabled: Boolean,
    onConfigChange: (WebDavSyncConfig) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val appContext = context.applicationContext
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val toggleGuard = remember { WebDavAutoSyncToggleGuard() }
    val latestConfig by rememberUpdatedState(config)
    val latestOnConfigChange by rememberUpdatedState(onConfigChange)
    val ready = config.serverUrl.isNotBlank() && config.encryptionPassphrase.length >= 6
    Row(
        modifier = modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text("Wi-Fi 下静默自动同步", style = MaterialTheme.typography.bodyMedium)
            Text(
                if (ready) "变更配置约 60 秒后仅在不计费 Wi-Fi 下自动加密上传" else "请先在「配置服务器」填好地址与 ≥6 位口令",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        GmoCompactSwitch(
            checked = config.autoSyncWifiEnabled,
            enabled = enabled && ready,
            onCheckedChange = { checked ->
                val token = toggleGuard.nextToken()
                onConfigChange(config.copy(autoSyncWifiEnabled = checked))
                WebDavSyncCredentialsStore.setAutoSyncWifiEnabled(context, checked) { persisted ->
                    if (!persisted) {
                        mainHandler.post {
                            if (toggleGuard.shouldApplyRollback(token, latestConfig.autoSyncWifiEnabled, checked)) {
                                latestOnConfigChange(latestConfig.copy(autoSyncWifiEnabled = !checked))
                                Toast.makeText(appContext, "自动同步开关保存失败", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                }
            },
            colors = GmoTheme.colors
        )
    }
}
