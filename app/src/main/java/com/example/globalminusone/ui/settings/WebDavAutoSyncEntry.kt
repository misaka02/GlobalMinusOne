package com.example.globalminusone.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.globalminusone.data.backup.WebDavSyncConfig
import com.example.globalminusone.data.backup.WebDavSyncCredentialsStore

@Composable
internal fun WebDavAutoSyncEntryRow(
    config: WebDavSyncConfig,
    enabled: Boolean,
    onConfigChange: (WebDavSyncConfig) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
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
        Switch(
            checked = config.autoSyncWifiEnabled,
            enabled = enabled && ready,
            onCheckedChange = { checked ->
                WebDavSyncCredentialsStore.setAutoSyncWifiEnabled(context, checked)
                onConfigChange(config.copy(autoSyncWifiEnabled = checked))
            }
        )
    }
}
