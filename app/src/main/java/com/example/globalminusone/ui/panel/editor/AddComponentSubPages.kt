package com.example.globalminusone.ui.panel.editor

import android.graphics.drawable.BitmapDrawable
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import com.example.globalminusone.core.ports.ActionPickerKind
import com.example.globalminusone.data.AppLaunchMode
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.policy.ALL_PRESET_SHORTCUTS
import com.example.globalminusone.data.policy.SHELL_COMMAND_TEMPLATES
import com.example.globalminusone.data.policy.ShellCommandSpec
import com.example.globalminusone.data.policy.ShellExecutionMode
import com.example.globalminusone.data.style.GmoMetricsDp
import com.example.globalminusone.system.AppAndIntentLauncher
import com.example.globalminusone.system.DeviceShortcutsSnapshot
import com.example.globalminusone.system.InstalledAppInfo
import com.example.globalminusone.system.ShortcutDiscoveryPolicy
import com.example.globalminusone.theme.GmoColors
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.theme.GmoTypography
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.panel.cards.IndexedSelectionList
import com.example.globalminusone.ui.panel.cards.applicationCard
import com.example.globalminusone.ui.panel.cards.getQuickActionIcon
import com.example.globalminusone.ui.panel.cards.resolveFloatingApplicationResult
import com.example.globalminusone.ui.shared.GmoHairlineDivider
import com.example.globalminusone.ui.shared.GmoHorizontalPresetRail
import com.example.globalminusone.ui.shared.GmoPresetChipItem
import com.example.globalminusone.ui.shared.GmoSectionCaption
import com.example.globalminusone.ui.shared.GmoSectionCard
import com.example.globalminusone.ui.shared.GmoSegmentOption
import com.example.globalminusone.ui.shared.GmoSegmentedControl
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun AddComponentShellSubPage(
    onAdd: (ComponentItem, String) -> Unit
) {
    val colors = GmoTheme.colors
    var shellTitle by remember { mutableStateOf("Shell 命令") }
    var shellCommand by remember { mutableStateOf("") }
    var shellMode by remember { mutableStateOf(ShellExecutionMode.NORMAL) }
    var shellRequireConfirm by remember { mutableStateOf(false) }
    var shellCompactTile by remember { mutableStateOf(false) }
    var shellTimeoutSec by remember { mutableIntStateOf(10) }

    val templateItems = remember { SHELL_COMMAND_TEMPLATES.map { GmoPresetChipItem(it, it.title) } }
    val activeTemplate = SHELL_COMMAND_TEMPLATES.firstOrNull { tpl ->
        shellCommand.trim() == tpl.command.trim() && shellMode == tpl.mode
    }
    val modeOptions = remember { ShellExecutionMode.entries.map { GmoSegmentOption(it, it.badge) } }
    val highRisk = ShellCommandSpec.isHighRiskCommand(shellCommand)
    val canSave = shellTitle.isNotBlank() && shellCommand.isNotBlank()

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            GmoSectionCaption(title = "快捷模板与权限模式")
            GmoSectionCard(colors = colors) {
                GmoHorizontalPresetRail(
                    items = templateItems,
                    selected = activeTemplate,
                    onSelect = { tpl ->
                        shellTitle = tpl.title
                        shellCommand = tpl.command
                        shellMode = tpl.mode
                        shellRequireConfirm = tpl.requireConfirm
                        shellCompactTile = tpl.preferCompactTile
                    },
                    colors = colors
                )
                GmoSegmentedControl(options = modeOptions, selected = shellMode, onSelect = { shellMode = it }, colors = colors)
                Text(text = shellExecutionModeHint(shellMode), color = colors.textSecondary, style = GmoTypography.hint)
            }
        }
        ShellCommandContentCard(
            shellTitle = shellTitle,
            shellCommand = shellCommand,
            highRisk = highRisk,
            colors = colors,
            onTitleChange = { shellTitle = it.take(100) },
            onCommandChange = { shellCommand = it.take(4096) }
        )
        ShellPolicyOptionsCard(
            shellCompactTile = shellCompactTile,
            shellRequireConfirm = shellRequireConfirm,
            highRisk = highRisk,
            shellTimeoutSec = shellTimeoutSec,
            colors = colors,
            onCompactChange = { shellCompactTile = it },
            onConfirmChange = { shellRequireConfirm = it },
            onTimeoutChange = { shellTimeoutSec = it }
        )
        ShellSaveActionButton(canSave = canSave, colors = colors) {
            val spec = ShellCommandSpec(
                command = shellCommand.trim(),
                mode = shellMode,
                requireConfirm = shellRequireConfirm || highRisk,
                timeoutSec = shellTimeoutSec,
                showOutputDialog = true,
                preferCompactTile = shellCompactTile
            )
            onAdd(
                ComponentItem(
                    type = ComponentType.SHELL_COMMAND,
                    title = shellTitle.trim(),
                    subtitle = shellMode.label,
                    iconName = "bolt",
                    textContent = spec.command,
                    intentUri = spec.encodeToIntentUri(),
                    w = if (shellCompactTile) 8 else 32,
                    h = if (shellCompactTile) 7 else 9
                ),
                "已添加 Shell 命令卡「${shellTitle.trim()}」"
            )
        }
    }
}

private fun shellExecutionModeHint(mode: ShellExecutionMode): String = when (mode) {
    ShellExecutionMode.NORMAL -> "普通 UID (/system/bin/sh)：无需 Root，安全读写标准命令与网络检查。"
    ShellExecutionMode.SHIZUKU -> "Shizuku (ADB Shell UID)：可查看系统状态、模拟按键与电源/窗口控制，仅用户点击时请求授权。"
    ShellExecutionMode.ROOT -> "Root (su uid 0)：最高权限，仅绑定当前会话授权，绝不在配置或后台静默执行。"
}

@Composable
private fun ShellCommandContentCard(
    shellTitle: String,
    shellCommand: String,
    highRisk: Boolean,
    colors: GmoColors,
    onTitleChange: (String) -> Unit,
    onCommandChange: (String) -> Unit
) {
    val wellShape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        GmoSectionCaption(title = "命令内容")
        GmoSectionCard(colors = colors) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 38.dp)
                    .clip(wellShape)
                    .background(colors.surfaceWell)
                    .padding(horizontal = 10.dp, vertical = 9.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                if (shellTitle.isEmpty()) Text("卡片名称", color = colors.textMuted, fontSize = 12.5.sp)
                BasicTextField(
                    value = shellTitle,
                    onValueChange = onTitleChange,
                    singleLine = true,
                    textStyle = TextStyle(color = colors.textPrimary, fontSize = 13.sp),
                    cursorBrush = SolidColor(colors.accent),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 84.dp, max = 160.dp)
                    .clip(wellShape)
                    .background(colors.surfaceWell)
                    .padding(horizontal = 10.dp, vertical = 9.dp)
            ) {
                if (shellCommand.isEmpty()) Text("Shell 命令（/system/bin/sh -c）", color = colors.textMuted, fontSize = 12.sp)
                BasicTextField(
                    value = shellCommand,
                    onValueChange = onCommandChange,
                    textStyle = TextStyle(color = colors.textPrimary, fontSize = 12.5.sp),
                    cursorBrush = SolidColor(colors.accent),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            if (highRisk) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(GmoMetricsDp.PILL_RADIUS.dp))
                        .background(colors.destructiveSoft)
                        .padding(horizontal = 10.dp, vertical = 7.dp)
                ) {
                    Text("检测到潜在高危关键字，执行前将强制弹出二次确认窗。", color = colors.destructive, style = GmoTypography.hint)
                }
            }
        }
    }
}

@Composable
private fun ShellPolicyOptionsCard(
    shellCompactTile: Boolean,
    shellRequireConfirm: Boolean,
    highRisk: Boolean,
    shellTimeoutSec: Int,
    colors: GmoColors,
    onCompactChange: (Boolean) -> Unit,
    onConfirmChange: (Boolean) -> Unit,
    onTimeoutChange: (Int) -> Unit
) {
    val timeoutOptions = remember { listOf(5, 10, 20, 45).map { GmoSegmentOption(it, "${it}s") } }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        GmoSectionCaption(title = "展示与执行策略")
        GmoSectionCard(colors = colors) {
            InlinePropertySwitchRow("紧凑图标样式 (1×1)", shellCompactTile, onChange = onCompactChange)
            InlinePropertySwitchRow(
                label = "每次点击前弹出确认",
                checked = shellRequireConfirm || highRisk,
                enabled = !highRisk,
                onChange = onConfirmChange
            )
            GmoHairlineDivider(colors = colors)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("超时上限", color = colors.textSecondary, style = GmoTypography.hint, fontWeight = FontWeight.Medium)
                GmoSegmentedControl(
                    options = timeoutOptions,
                    selected = shellTimeoutSec,
                    onSelect = onTimeoutChange,
                    modifier = Modifier.weight(1f),
                    colors = colors
                )
            }
        }
    }
}

@Composable
private fun ShellSaveActionButton(
    canSave: Boolean,
    colors: GmoColors,
    onClick: () -> Unit
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 42.dp)
            .clip(RoundedCornerShape(GmoMetricsDp.CTA_RADIUS.dp))
            .background(colors.ctaPrimaryBg)
            .clickable(enabled = canSave, onClick = onClick)
            .alpha(if (canSave) 1f else 0.45f)
            .padding(horizontal = 16.dp, vertical = 10.dp)
    ) {
        Text("保存命令卡片", style = GmoTypography.ctaLabel, color = colors.ctaPrimaryFg)
    }
}

@Composable
internal fun AddComponentAppSubPage(
    installedApps: List<InstalledAppInfo>,
    loadingApps: Boolean = false,
    loadError: String? = null,
    onRetryLoad: (() -> Unit)? = null,
    onAdd: (ComponentItem, String) -> Unit
) {
    val context = LocalContext.current
    val colors = GmoTheme.colors
    val addScope = rememberCoroutineScope()
    var applicationMode by rememberSaveable { mutableStateOf(AppLaunchMode.NORMAL) }
    var checkingApplication by remember { mutableStateOf<String?>(null) }
    val launchOptions = remember(checkingApplication == null) {
        val enabled = checkingApplication == null
        listOf(
            GmoSegmentOption(AppLaunchMode.NORMAL, "普通打开", enabled = enabled),
            GmoSegmentOption(AppLaunchMode.FLOATING, "小窗打开", enabled = enabled)
        )
    }

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        GmoSegmentedControl(
            options = launchOptions,
            selected = applicationMode,
            onSelect = { applicationMode = it },
            colors = colors
        )
        if (checkingApplication != null) {
            Text("正在检查小窗支持…", style = GmoTypography.hint, color = colors.textSecondary)
        }
        if (loadError != null && installedApps.isEmpty()) {
            ScanErrorRetryBanner(
                message = loadError,
                retryLabel = "重试读取",
                colors = colors,
                onRetry = onRetryLoad
            )
            return@Column
        }
        if (loadingApps && installedApps.isEmpty()) {
            Text(
                text = "正在读取已安装应用列表…",
                style = GmoTypography.hint,
                color = colors.textSecondary,
                modifier = Modifier.padding(8.dp)
            )
            return@Column
        }
        IndexedSelectionList(
            entries = installedApps,
            key = { it.packageName },
            label = { it.label },
            searchText = { "${it.label} ${it.packageName}" },
            modifier = Modifier.weight(1f).fillMaxWidth()
        ) { app ->
            AddComponentAppItemRow(
                app = app,
                enabled = checkingApplication == null,
                colors = colors,
                onClick = {
                    handleAddComponentAppClick(
                        context = context,
                        scope = addScope,
                        app = app,
                        mode = applicationMode,
                        onCheckingChange = { checkingApplication = it },
                        onAdd = onAdd
                    )
                }
            )
        }
    }
}

private fun handleAddComponentAppClick(
    context: android.content.Context,
    scope: kotlinx.coroutines.CoroutineScope,
    app: InstalledAppInfo,
    mode: AppLaunchMode,
    onCheckingChange: (String?) -> Unit,
    onAdd: (ComponentItem, String) -> Unit
) {
    if (mode == AppLaunchMode.NORMAL) {
        onAdd(applicationCard(app.packageName, app.label, mode), "已添加应用「${app.label}」")
        return
    }
    onCheckingChange(app.packageName)
    scope.launch {
        try {
            val (target, reason) = resolveFloatingApplicationResult(context, app.packageName, app.label)
            if (target == null) {
                Toast.makeText(context, "不支持独立小窗：${reason ?: "未知原因"}", Toast.LENGTH_LONG).show()
            } else {
                onAdd(applicationCard(app.packageName, app.label, mode), "已添加小窗入口「${app.label}」")
            }
        } finally {
            onCheckingChange(null)
        }
    }
}

@Composable
private fun AddComponentAppItemRow(
    app: InstalledAppInfo,
    enabled: Boolean,
    colors: GmoColors,
    onClick: () -> Unit
) {
    GmoSectionCard(
        modifier = Modifier
            .clip(RoundedCornerShape(GmoMetricsDp.CARD_RADIUS.dp))
            .clickable(enabled = enabled, onClick = onClick),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
        colors = colors
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CachedAppRowIcon(
                packageName = app.packageName,
                label = app.label,
                colors = colors
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = app.label,
                    color = colors.textPrimary,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = app.packageName,
                    color = colors.textSecondary,
                    style = GmoTypography.hint,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
internal fun AddComponentShortcutSubPage(
    shortcutSnapshot: DeviceShortcutsSnapshot?,
    loadingShortcuts: Boolean,
    scanError: String? = null,
    onRetryScan: (() -> Unit)? = null,
    onSelectAction: (ActionPickerKind, String?) -> Unit,
    onOpenShell: () -> Unit,
    onAdd: (ComponentItem, String) -> Unit
) {
    val colors = GmoTheme.colors
    var shortcutQuery by remember { mutableStateOf("") }
    val snap = shortcutSnapshot
    val q = shortcutQuery.trim()
    val filteredProviders = remember(snap, q) {
        (snap?.createProviders ?: emptyList()).filter {
            q.isBlank() || it.appLabel.contains(q, true) || it.shortcutLabel.contains(q, true) || it.packageName.contains(q, true)
        }
    }
    val filteredHostShortcuts = remember(snap, q) {
        (snap?.hostPinnedShortcuts ?: emptyList()).filter {
            q.isBlank() || it.title.contains(q, true) || it.subtitle.contains(q, true) || it.packageName.contains(q, true)
        }
    }
    val installedPresets = remember(snap, q) {
        val base = if (snap != null) {
            ShortcutDiscoveryPolicy.filterBuiltInPresets(
                ALL_PRESET_SHORTCUTS,
                snap.installedPackageNames,
                includeUninstalled = false
            ).first
        } else {
            ALL_PRESET_SHORTCUTS
        }
        base.filter { q.isBlank() || it.title.contains(q, true) || it.subtitle.contains(q, true) }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ShortcutSearchWell(query = shortcutQuery, colors = colors) { shortcutQuery = it }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            item(key = "create_shortcut_picker") {
                val providerSubtitle = when {
                    snap != null -> "已发现 ${snap.createProviders.size} 个真实生成器 · 支持微信/支付宝/系统设置页等"
                    scanError != null -> "本机生成器列表读取失败，仍可直接打开系统快捷选择器"
                    else -> "正在扫描本机 ACTION_CREATE_SHORTCUT 提供方…"
                }
                ShortcutHighlightActionCard(
                    icon = Icons.Rounded.Add,
                    title = "浏览本机应用快捷方式生成器",
                    subtitle = providerSubtitle,
                    colors = colors,
                    onClick = { onSelectAction(ActionPickerKind.CREATE_SHORTCUT, null) }
                )
            }
            if (scanError != null) {
                item(key = "shortcut_scan_error") {
                    ScanErrorRetryBanner(
                        message = scanError,
                        retryLabel = "重试扫描",
                        colors = colors,
                        onRetry = onRetryScan
                    )
                }
            }

            if (filteredHostShortcuts.isNotEmpty()) {
                item(key = "hdr_host_shortcuts") {
                    GmoSectionCaption(
                        title = "本机动态/固定快捷方式 (${filteredHostShortcuts.size})",
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
                items(filteredHostShortcuts, key = { it.id }) { sc ->
                    GmoSectionCard(
                        modifier = Modifier
                            .clip(RoundedCornerShape(GmoMetricsDp.CARD_RADIUS.dp))
                            .clickable {
                                onAdd(
                                    ComponentItem(
                                        type = ComponentType.CUSTOM_SHORTCUT,
                                        title = sc.title,
                                        subtitle = sc.subtitle,
                                        iconName = sc.iconName,
                                        intentUri = sc.intentUri,
                                        packageName = sc.packageName
                                    ),
                                    "已添加本机快捷方式「${sc.title}」"
                                )
                            },
                        contentPadding = PaddingValues(10.dp),
                        colors = colors
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CachedAppRowIcon(packageName = sc.packageName, label = sc.title, colors = colors)
                            Spacer(modifier = Modifier.width(10.dp))
                            Column {
                                Text(sc.title, color = colors.textPrimary, style = GmoTypography.rowLabel, fontWeight = FontWeight.SemiBold)
                                Text(sc.subtitle, color = colors.textSecondary, style = GmoTypography.hint)
                            }
                        }
                    }
                }
            } else if (snap != null && !snap.hasShortcutHostPermission) {
                item(key = "host_hint") {
                    Text(
                        text = "系统限制：仅默认桌面可直接读取 App 桌面二级长按菜单，上方生成器与下方预设均真实可用。",
                        color = colors.textMuted,
                        style = GmoTypography.hint,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                    )
                }
            }

            if (filteredProviders.isNotEmpty()) {
                item(key = "hdr_create_providers") {
                    GmoSectionCaption(
                        title = "本机应用快捷生成器 (${filteredProviders.size})",
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
                items(filteredProviders, key = { "prov_${it.packageName}/${it.activityName}" }) { provider ->
                    GmoSectionCard(
                        modifier = Modifier
                            .clip(RoundedCornerShape(GmoMetricsDp.CARD_RADIUS.dp))
                            .clickable {
                                onSelectAction(
                                    ActionPickerKind.CREATE_SHORTCUT,
                                    "${provider.packageName}/${provider.activityName}"
                                )
                            },
                        contentPadding = PaddingValues(10.dp),
                        colors = colors
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CachedAppRowIcon(packageName = provider.packageName, label = provider.appLabel, colors = colors)
                            Spacer(modifier = Modifier.width(10.dp))
                            Column {
                                Text(
                                    text = "${provider.appLabel} · ${provider.shortcutLabel}",
                                    color = colors.textPrimary,
                                    style = GmoTypography.rowLabel,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = provider.packageName,
                                    color = colors.textSecondary,
                                    style = GmoTypography.hint,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            } else if (loadingShortcuts) {
                item(key = "loading_sc") {
                    Text(
                        text = "正在扫描本机可添加快捷方式…",
                        color = colors.textSecondary,
                        style = GmoTypography.hint,
                        modifier = Modifier.padding(8.dp)
                    )
                }
            }

            item(key = "hdr_shell_shortcut_entry") {
                ShortcutHighlightActionCard(
                    icon = Icons.Rounded.Bolt,
                    title = "新建 Shell 命令卡",
                    subtitle = "支持普通 UID / Shizuku / Root 脚本、模板与回显弹窗",
                    colors = colors,
                    onClick = onOpenShell
                )
            }

            item(key = "hdr_installed_presets") {
                GmoSectionCaption(
                    title = "内置工具与已安装预设动作 (${installedPresets.size})",
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
            items(installedPresets, key = { it.id }) { sc ->
                GmoSectionCard(
                    modifier = Modifier
                        .clip(RoundedCornerShape(GmoMetricsDp.CARD_RADIUS.dp))
                        .clickable {
                            onAdd(
                                ComponentItem(
                                    type = ComponentType.CUSTOM_SHORTCUT,
                                    title = sc.title,
                                    subtitle = sc.subtitle,
                                    iconName = sc.iconName,
                                    intentUri = sc.intentUri,
                                    packageName = sc.packageName
                                ),
                                "已添加快捷方式「${sc.title}」"
                            )
                        },
                    contentPadding = PaddingValues(10.dp),
                    colors = colors
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(colors.accentSoft),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = getQuickActionIcon(sc.iconName),
                                contentDescription = null,
                                tint = colors.accent,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text(sc.title, color = colors.textPrimary, style = GmoTypography.rowLabel, fontWeight = FontWeight.SemiBold)
                            Text(sc.subtitle, color = colors.textSecondary, style = GmoTypography.hint)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ShortcutSearchWell(
    query: String,
    colors: GmoColors,
    onQueryChange: (String) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 40.dp)
            .clip(RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp))
            .background(colors.surfaceWell)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(Icons.Rounded.Search, contentDescription = null, tint = colors.textMuted, modifier = Modifier.size(17.dp))
        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (query.isEmpty()) {
                Text("搜索本机快捷入口、应用或工具动作", color = colors.textMuted, fontSize = 12.5.sp)
            }
            BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                singleLine = true,
                textStyle = TextStyle(color = colors.textPrimary, fontSize = 13.sp),
                cursorBrush = SolidColor(colors.accent),
                modifier = Modifier.fillMaxWidth()
            )
        }
        if (query.isNotEmpty()) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(colors.surfaceControl)
                    .clickable { onQueryChange("") }
            ) {
                Icon(Icons.Rounded.Close, "清空搜索", tint = colors.textSecondary, modifier = Modifier.size(13.dp))
            }
        }
    }
}

@Composable
private fun ShortcutHighlightActionCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    colors: GmoColors,
    onClick: () -> Unit
) {
    GmoSectionCard(
        modifier = Modifier
            .clip(RoundedCornerShape(GmoMetricsDp.CARD_RADIUS.dp))
            .clickable(onClick = onClick),
        contentPadding = PaddingValues(10.dp),
        colors = colors
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(colors.accentSoft),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = null, tint = colors.accent, modifier = Modifier.size(18.dp))
            }
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(title, color = colors.textPrimary, style = GmoTypography.rowLabel, fontWeight = FontWeight.SemiBold)
                Text(subtitle, color = colors.textSecondary, style = GmoTypography.hint)
            }
        }
    }
}

@Composable
private fun ScanErrorRetryBanner(
    message: String,
    retryLabel: String,
    colors: GmoColors,
    onRetry: (() -> Unit)?
) {
    GmoSectionCard(
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
        colors = colors
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = message,
                color = colors.destructive,
                style = GmoTypography.hint,
                modifier = Modifier.weight(1f)
            )
            if (onRetry != null) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(GmoMetricsDp.PILL_RADIUS.dp))
                        .background(colors.accentSoft)
                        .clickable(onClick = onRetry)
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                ) {
                    Text(
                        text = retryLabel,
                        color = colors.accentText,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}

@Composable
private fun CachedAppRowIcon(
    packageName: String,
    label: String,
    colors: GmoColors
) {
    val context = LocalContext.current
    val initialBitmap = remember(packageName) {
        AppAndIntentLauncher.peekAppIconBitmap(packageName)
    }
    val loadedBitmap by produceState<ImageBitmap?>(initialValue = initialBitmap, packageName) {
        if (value == null) {
            val info = AppAndIntentLauncher.getAppInfoCached(context, packageName, notify = false)
            value = AppAndIntentLauncher.peekAppIconBitmap(packageName)
                ?: info?.icon?.let { drawable ->
                    withContext(Dispatchers.Default) {
                        (drawable as? BitmapDrawable)?.bitmap?.asImageBitmap()
                            ?: runCatching { drawable.toBitmap().asImageBitmap() }.getOrNull()
                    }
                }
        }
    }
    val bmp = loadedBitmap
    if (bmp != null) {
        Image(
            bitmap = bmp,
            contentDescription = label,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(8.dp))
        )
    } else {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(colors.accentSoft),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label.trim().take(1).uppercase().ifEmpty { "?" },
                color = colors.accentText,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
}
