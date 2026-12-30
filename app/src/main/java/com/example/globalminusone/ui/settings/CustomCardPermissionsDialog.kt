package com.example.globalminusone.ui.settings

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.customcard.CustomCardInstallRecord
import com.example.globalminusone.data.customcard.CustomCardPackageStore
import com.example.globalminusone.data.customcard.CustomCardPermission
import com.example.globalminusone.data.style.GmoMetricsDp
import com.example.globalminusone.system.startActivitySafely
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.ui.shared.GmoCompactSwitch
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun CustomCardPermissionsDialog(
    record: CustomCardInstallRecord,
    onTogglePermission: (permissionKey: String, revoked: Boolean) -> Unit,
    onDismiss: () -> Unit,
    busy: Boolean = false,
    errorMessage: String? = null
) {
    val declared = record.manifest.parsedPermissions().toList()
    val revoked = record.revokedPermissionSet()
    val domains = record.manifest.normalizedDomains()

    Dialog(
        onDismissRequest = { if (!busy) onDismiss() },
        properties = DialogProperties(
            dismissOnClickOutside = !busy,
            dismissOnBackPress = !busy
        )
    ) {
        val colors = GmoTheme.colors
        Surface(
            shape = RoundedCornerShape(GmoMetricsDp.CARD_RADIUS.dp),
            color = colors.surfaceCard,
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
        ) {
            Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("运行时权限控制 · ${record.manifest.name}", style = com.example.globalminusone.theme.GmoTypography.sheetTitle, color = colors.textPrimary)
                Text(
                    "可随时单独撤回或恢复此卡片的宿主权限；变更立即生效。",
                    style = com.example.globalminusone.theme.GmoTypography.hint,
                    color = colors.textSecondary
                )
                if (!errorMessage.isNullOrBlank()) {
                    Text(
                        text = errorMessage,
                        style = com.example.globalminusone.theme.GmoTypography.hint,
                        color = colors.destructive
                    )
                }
                CustomCardPermissionsList(
                    declared = declared,
                    revoked = revoked,
                    domains = domains,
                    busy = busy,
                    onTogglePermission = onTogglePermission
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    com.example.globalminusone.ui.shared.GmoTonalButton(
                        enabled = !busy,
                        tone = com.example.globalminusone.ui.shared.GmoButtonTone.PRIMARY,
                        shape = RoundedCornerShape(GmoMetricsDp.CTA_RADIUS.dp),
                        onClick = onDismiss,
                        colors = colors
                    ) { Text("完成") }
                }
            }
        }
    }
}

@Composable
private fun CustomCardPermissionsList(
    declared: List<CustomCardPermission>,
    revoked: Set<CustomCardPermission>,
    domains: Set<String>,
    busy: Boolean,
    onTogglePermission: (permissionKey: String, revoked: Boolean) -> Unit
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp).verticalScroll(rememberScrollState())
    ) {
        if (declared.isEmpty()) {
            Text(
                "此卡片未申请任何宿主权限（纯本地静态渲染）。",
                style = com.example.globalminusone.theme.GmoTypography.hint,
                color = GmoTheme.colors.textSecondary
            )
        } else {
            declared.forEach { perm ->
                PermissionToggleCard(
                    perm = perm,
                    granted = perm !in revoked,
                    domains = if (perm == CustomCardPermission.NETWORK) domains else emptySet(),
                    enabled = !busy,
                    onCheckedChange = { granted -> onTogglePermission(perm.key, !granted) }
                )
            }
        }
    }
}

@Composable
private fun PermissionToggleCard(
    perm: CustomCardPermission,
    granted: Boolean,
    domains: Set<String>,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean = true
) {
    val colors = GmoTheme.colors
    Surface(
        shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
        color = colors.surfaceWell,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = if (perm.sensitive) "${perm.label} [敏感]" else perm.label,
                    fontWeight = FontWeight.SemiBold,
                    color = if (perm.sensitive && granted) colors.destructive else colors.textPrimary
                )
                Text(
                    text = perm.description,
                    style = com.example.globalminusone.theme.GmoTypography.hint,
                    color = colors.textSecondary
                )
                if (domains.isNotEmpty()) {
                    Text(
                        text = "白名单域名：${domains.joinToString(", ")}",
                        style = com.example.globalminusone.theme.GmoTypography.hint,
                        color = colors.accentText
                    )
                }
            }
            GmoCompactSwitch(checked = granted, enabled = enabled, onCheckedChange = onCheckedChange, colors = colors)
        }
    }
}

internal suspend fun exportAndShareCustomCardZip(
    context: Context,
    store: CustomCardPackageStore,
    record: CustomCardInstallRecord
): Result<Unit> = runCatchingCancellable {
    val file = withContext(Dispatchers.IO) {
        val zipBytes = store.exportCardZipBytes(record.manifest.id).getOrThrow()
        val dir = File(context.cacheDir, "custom_card_exports").apply { mkdirs() }
        val cutoff = System.currentTimeMillis() - 3_600_000L
        dir.listFiles().orEmpty().filter { it.isFile && it.lastModified() < cutoff }.forEach { it.delete() }
        val safeId = record.manifest.id.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val safeVer = record.manifest.version.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "1.0.0" }
        File(dir, "$safeId-v$safeVer.gmocard.zip").apply { writeBytes(zipBytes) }
    }
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "application/zip"
        putExtra(Intent.EXTRA_STREAM, uri)
        putExtra(Intent.EXTRA_SUBJECT, "${record.manifest.name}.gmocard.zip")
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    check(startActivitySafely(context, Intent.createChooser(send, "分享自定义卡片包"))) { "未找到可接收分享的应用" }
}
