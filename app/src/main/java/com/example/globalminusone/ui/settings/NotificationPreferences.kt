package com.example.globalminusone.ui.settings

import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.system.AppAndIntentLauncher
import com.example.globalminusone.system.InstalledAppInfo
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.ui.collectStateSlice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.example.globalminusone.ui.shared.GmoConfirmSpec
import com.example.globalminusone.ui.shared.WorkspaceConfirmDialog
import com.example.globalminusone.ui.shared.WorkspaceDialogFrame
import com.example.globalminusone.ui.shared.WorkspaceDialogChoiceRow

private val PACKAGE_NAME_REGEX = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+")

internal data class ParsedPackageWhitelist(
    val validPackages: Set<String>,
    val invalidTokens: List<String>
)

internal fun parseNotificationPackageWhitelist(raw: String): ParsedPackageWhitelist {
    val tokens = raw.split(Regex("[\\s,，;；]+"))
        .map { it.trim() }
        .filter { it.isNotEmpty() }
    val valid = LinkedHashSet<String>()
    val invalid = ArrayList<String>()
    for (tok in tokens) {
        if (PACKAGE_NAME_REGEX.matches(tok)) {
            if (valid.size < 100) valid.add(tok)
        } else {
            invalid.add(tok)
        }
    }
    return ParsedPackageWhitelist(validPackages = valid, invalidTokens = invalid)
}

@Composable
fun NotificationPreferences(repository: MinusOneRepository) {
    val context = LocalContext.current
    val colors = GmoTheme.colors
    val prefs by repository.collectStateSlice { it.advancedConfig.notificationPreferences }
    var packages by remember(prefs.allowedPackages) { mutableStateOf(prefs.allowedPackages.joinToString("\n")) }
    var inputError by remember(prefs.allowedPackages) { mutableStateOf<String?>(null) }
    var showPicker by remember { mutableStateOf(false) }
    var advanced by remember { mutableStateOf(false) }
    var confirmClearWhitelist by remember { mutableStateOf(false) }
    val whitelistActive = prefs.reminderEnabled || prefs.autoJumpEnabled

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            "需开启本应用无障碍服务。仅处理已选应用的新通知；空白名单不处理任何通知，轻提示不保存通知正文。",
            Modifier.padding(horizontal = 20.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textSecondary
        )
        PreferenceSwitchItem(
            title = "轻提示",
            summary = "仅对白名单内应用生效",
            checked = prefs.reminderEnabled,
            onCheckedChange = { value ->
                repository.updateAdvancedConfig {
                    it.copy(notificationPreferences = it.notificationPreferences.copy(reminderEnabled = value))
                }
            }
        )
        PreferenceSwitchItem(
            title = "提醒时震动",
            summary = if (prefs.reminderEnabled) "收到白名单应用轻提示时震动" else "请先开启上方「轻提示」开关",
            checked = prefs.vibrate,
            enabled = prefs.reminderEnabled,
            onCheckedChange = { value ->
                repository.updateAdvancedConfig {
                    it.copy(notificationPreferences = it.notificationPreferences.copy(vibrate = value))
                }
            }
        )
        PreferenceSwitchItem(
            title = "自动跳转白名单通知",
            summary = "默认关闭；仅在解锁亮屏、面板收起且未编辑时打开通知页面",
            checked = prefs.autoJumpEnabled,
            onCheckedChange = { value ->
                repository.updateAdvancedConfig {
                    it.copy(notificationPreferences = it.notificationPreferences.copy(autoJumpEnabled = value))
                }
            }
        )
        NotificationWhitelistSection(
            whitelistActive = whitelistActive,
            allowedPackages = prefs.allowedPackages,
            advanced = advanced,
            packages = packages,
            inputError = inputError,
            onOpenPicker = { showPicker = true },
            onToggleAdvanced = { advanced = !advanced },
            onPackagesChange = { packages = it; inputError = null },
            onSaveAdvanced = {
                val parsed = parseNotificationPackageWhitelist(packages)
                when {
                    parsed.invalidTokens.isNotEmpty() -> {
                        inputError = "存在无效包名（如：${parsed.invalidTokens.take(3).joinToString("、")}），请修正后再保存"
                    }
                    parsed.validPackages.isEmpty() && prefs.allowedPackages.isNotEmpty() -> {
                        confirmClearWhitelist = true
                    }
                    else -> {
                        val saved = repository.updateAdvancedConfig {
                            it.copy(notificationPreferences = it.notificationPreferences.copy(allowedPackages = parsed.validPackages))
                        }
                        if (saved) {
                            inputError = null
                            Toast.makeText(context, "已保存 ${parsed.validPackages.size} 个通知白名单应用", Toast.LENGTH_SHORT).show()
                        } else {
                            inputError = "保存失败，请重试"
                        }
                    }
                }
            }
        )
    }
    if (confirmClearWhitelist) {
        WorkspaceConfirmDialog(
            spec = GmoConfirmSpec(
                title = "清空通知应用白名单？",
                message = "当前输入为空，保存将清空全部 ${prefs.allowedPackages.size} 个已选通知应用。",
                confirmLabel = "确认清空",
                destructive = true,
                onConfirm = {
                    repository.updateAdvancedConfig {
                        it.copy(notificationPreferences = it.notificationPreferences.copy(allowedPackages = emptySet()))
                    }
                }
            ),
            onDismiss = { confirmClearWhitelist = false }
        )
    }
    if (showPicker) NotificationApplicationPicker(prefs.allowedPackages, onDismiss = { showPicker = false }) { selected ->
        repository.updateAdvancedConfig { it.copy(notificationPreferences = it.notificationPreferences.copy(allowedPackages = selected)) }
        showPicker = false
    }
}

@Composable
private fun NotificationWhitelistSection(
    whitelistActive: Boolean,
    allowedPackages: Set<String>,
    advanced: Boolean,
    packages: String,
    inputError: String?,
    onOpenPicker: () -> Unit,
    onToggleAdvanced: () -> Unit,
    onPackagesChange: (String) -> Unit,
    onSaveAdvanced: () -> Unit
) {
    val colors = GmoTheme.colors
    if (!whitelistActive) {
        Text(
            "开启「轻提示」或「自动跳转白名单通知」后，可配置生效应用白名单。",
            Modifier.padding(horizontal = 20.dp),
            style = MaterialTheme.typography.bodySmall,
            color = colors.textMuted
        )
    } else if (allowedPackages.isEmpty()) {
        Text(
            "当前白名单为空，请至少选择 1 个应用，通知功能才会生效。",
            Modifier.padding(horizontal = 20.dp),
            style = MaterialTheme.typography.bodySmall,
            color = colors.destructive
        )
    }
    com.example.globalminusone.ui.shared.GmoTonalButton(
        onClick = onOpenPicker,
        enabled = whitelistActive,
        modifier = Modifier.padding(horizontal = 20.dp)
    ) { Text("选择通知应用 · 已选 ${allowedPackages.size} 个") }
    com.example.globalminusone.ui.shared.GmoTextButton(
        onClick = onToggleAdvanced,
        enabled = whitelistActive,
        modifier = Modifier.padding(horizontal = 20.dp)
    ) { Text(if (advanced && whitelistActive) "收起高级输入" else "高级输入") }
    if (advanced && whitelistActive) {
        com.example.globalminusone.ui.shared.GmoTextField(
            value = packages,
            onValueChange = onPackagesChange,
            isError = inputError != null,
            label = { Text("应用包名（每行一个）") },
            supportingText = {
                Text(
                    text = inputError ?: "用于没有桌面图标的应用；保存会替换整个白名单。留空保存即清空。",
                    color = if (inputError != null) colors.destructive else colors.textSecondary
                )
            },
            colors = colors,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp)
        )
        com.example.globalminusone.ui.shared.GmoTextButton(
            onClick = onSaveAdvanced,
            modifier = Modifier.padding(horizontal = 20.dp)
        ) {
            Text("保存高级输入")
        }
    }
}

@Composable
private fun NotificationApplicationPicker(initial: Set<String>, onDismiss: () -> Unit, onSave: (Set<String>) -> Unit) {
    val context = LocalContext.current.applicationContext
    var apps by remember { mutableStateOf<List<InstalledAppInfo>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var query by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf(initial) }
    LaunchedEffect(context) {
        apps = withContext(Dispatchers.IO) { AppAndIntentLauncher.getInstalledApps(context) }.distinctBy { it.packageName }
        loading = false
    }
    val visible = remember(apps, query) { apps.filter { it.label.contains(query, true) || it.packageName.contains(query, true) } }
    WorkspaceDialogFrame(
        title = "选择通知应用",
        subtitle = "已选 ${selected.size} 个；保存后生效",
        onDismiss = onDismiss,
        confirmButton = { TextButton(onClick = { onSave(selected) }, enabled = !loading) { Text("保存已选应用") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            com.example.globalminusone.ui.shared.GmoTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text("搜索应用名称或包名") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            if (loading) CircularProgressIndicator()
            else if (visible.isEmpty()) Text("没有匹配的应用")
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 320.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                items(visible, key = { it.packageName }) { app ->
                    WorkspaceDialogChoiceRow(
                        label = app.label,
                        subtitle = app.packageName,
                        selected = app.packageName in selected,
                        onClick = { selected = if (app.packageName in selected) selected - app.packageName else selected + app.packageName }
                    )
                }
            }
            var confirmClearSelected by remember { mutableStateOf(false) }
            TextButton(
                enabled = selected.isNotEmpty(),
                onClick = { confirmClearSelected = true }
            ) { Text("清空选择") }
            if (confirmClearSelected) {
                WorkspaceConfirmDialog(
                    spec = GmoConfirmSpec(
                        title = "清空当前已选应用？",
                        message = "将取消勾选全部 ${selected.size} 个已选应用。",
                        confirmLabel = "确认清空",
                        destructive = true,
                        onConfirm = { selected = emptySet() }
                    ),
                    onDismiss = { confirmClearSelected = false }
                )
            }
        }
    }
}
