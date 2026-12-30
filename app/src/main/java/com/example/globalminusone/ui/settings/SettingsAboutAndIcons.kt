package com.example.globalminusone.ui.settings

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.style.GmoMetricsDp
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.ui.AppIcons
import com.example.globalminusone.ui.collectStateSlice
import com.example.globalminusone.ui.shared.GmoSectionCard
import com.example.globalminusone.ui.shared.WorkspaceDialogFrame
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal const val CURRENT_PRIVACY_POLICY_VERSION = 2

internal fun formatPrivacyConsentSummary(version: Int, acceptedAtMs: Long): String {
    if (version < CURRENT_PRIVACY_POLICY_VERSION || acceptedAtMs <= 0L) {
        return "待阅读并确认（v$CURRENT_PRIVACY_POLICY_VERSION · 本地优先与可选联网边界说明）"
    }
    val dateStr = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(acceptedAtMs))
    return "已确认 v$version（$dateStr）· 点击随时复阅"
}

// ======================================================================================
// 矢量图标定义
// ======================================================================================

internal fun customIcon(name: String, pathData: String): ImageVector = AppIcons.cached(name, pathData)

internal val IconAccessibility: ImageVector
    get() = customIcon(
        "IconAccessibility",
        "M12 2c1.1 0 2 .9 2 2s-.9 2-2 2-2-.9-2-2 .9-2 2-2zm9 7h-6v13h-2v-6h-2v6H9V9H3V7h18v2z"
    )

internal val IconOverlayWindow: ImageVector
    get() = customIcon(
        "IconOverlayWindow",
        "M19 4H5c-1.11 0-2 .9-2 2v12c0 1.1.89 2 2 2h14c1.1 0 2-.9 2-2V6c0-1.1-.9-2-2-2zm0 14H5V9h14v9zm0-11H5V6h14v1z"
    )

internal val IconFloppy: ImageVector
    get() = customIcon(
        "IconFloppy",
        "M17 3H5c-1.11 0-2 .9-2 2v14c0 1.1.89 2 2 2h14c1.1 0 2-.9 2-2V7l-4-4zm-5 16c-1.66 0-3-1.34-3-3s1.34-3 3-3 3 1.34 3 3-1.34 3-3 3zm3-10H5V5h10v4z"
    )

internal val IconBarChart: ImageVector
    get() = customIcon(
        "IconBarChart",
        "M4 9h4v11H4zm6-5h4v16h-4zm6 8h4v8h-4z"
    )

internal val IconPhoneAndroid: ImageVector
    get() = customIcon(
        "IconPhoneAndroid",
        "M17 1.01L7 1c-1.1 0-2 .9-2 2v18c0 1.1.9 2 2 2h10c1.1 0 2-.9 2-2V3c0-1.1-.9-1.99-2-1.99zM17 19H7V5h10v14z"
    )

internal val IconProhibited: ImageVector
    get() = customIcon(
        "IconProhibited",
        "M12 2C6.48 2 2 6.48 2 12s4.48 10 10 10 10-4.48 10-10S17.52 2 12 2zm0 18c-4.42 0-8-3.58-8-8 0-1.85.63-3.55 1.69-4.9L16.9 18.31C15.55 19.37 13.85 20 12 20zm6.31-3.1L7.1 5.69C8.45 4.63 10.15 4 12 4c4.42 0 8 3.58 8 8 0 1.85-.63 3.55-1.69 4.9z"
    )

// ======================================================================================
// 关于页面 ("ABOUT") 与使用教程弹窗
// ======================================================================================

private const val PROJECT_DEVELOPER = "misaka02"
private const val PROJECT_DEVELOPER_URL = "https://github.com/misaka02"
private const val PROJECT_REPO_URL = "https://github.com/misaka02/GlobalMinusOne"
private const val PROJECT_ISSUES_URL = "https://github.com/misaka02/GlobalMinusOne/issues"

private fun openProjectWebUrl(context: Context, url: String) {
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { context.startActivity(intent) }.onFailure {
        Toast.makeText(context, "未找到可用浏览器，请手动访问：$url", Toast.LENGTH_SHORT).show()
    }
}

@Composable
internal fun AboutSettingsScreen(
    repository: MinusOneRepository,
    onBack: () -> Unit,
    onOpenDiagnostics: () -> Unit = {}
) {
    val context = LocalContext.current
    val versionLabel = remember(context) {
        runCatching {
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    context.packageName,
                    PackageManager.PackageInfoFlags.of(0L)
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(context.packageName, 0)
            }
            "v${info.versionName ?: "2.4.43"}"
        }.getOrDefault("v2.4.43")
    }
    var showResetConfirmDialog by remember { mutableStateOf(false) }
    var showPrivacyDialog by remember { mutableStateOf(false) }
    var showLicensesDialog by remember { mutableStateOf(false) }
    val (privacyVersion, privacyAcceptedAt) = repository.collectStateSlice {
        it.advancedConfig.privacyPolicyAcceptedVersion to it.advancedConfig.privacyPolicyAcceptedAtMs
    }.value

    val colors = GmoTheme.colors
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.sheetBg)
    ) {
        SubPageTopBar(title = "关于", onBack = onBack)

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .background(colors.sheetBg),
            contentPadding = PaddingValues(bottom = 36.dp)
        ) {
            item {
                GmoSectionCard(
                    modifier = Modifier.padding(horizontal = GmoMetricsDp.SHEET_HORIZONTAL_PADDING.dp, vertical = 10.dp),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                    contentSpacing = 6.dp,
                    colors = colors
                ) {
                    Text(
                        text = "全局负一屏 · GlobalMinusOne $versionLabel",
                        fontSize = 16.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = colors.textPrimary
                    )
                    Text(
                        text = "项目来源：本开源项目灵感与设计延续自已停更的原 Android 应用《全局负一屏》，由 $PROJECT_DEVELOPER 发起并主要由 AI 辅助与主导完成架构重构、代码实现与测试（AI-Developed / AI-Assisted），基于 Kotlin + Jetpack Compose 独立实现并遵循 Apache License 2.0 协议开源；与原闭源版本及原作者无隶属或官方延续关系。",
                        fontSize = 12.5.sp,
                        lineHeight = 18.5.sp,
                        color = colors.textSecondary
                    )
                    Text(
                        text = "开发者：$PROJECT_DEVELOPER · 仓库：$PROJECT_REPO_URL",
                        fontSize = 12.sp,
                        color = colors.accentText
                    )
                }
            }

            item { AppUpdateSettingsCard() }

            item { PreferenceCategoryTitle(title = "项目与开发者信息") }

            item {
                PreferenceItem(
                    title = "开发者",
                    summary = "$PROJECT_DEVELOPER（$PROJECT_DEVELOPER_URL）",
                    onClick = { openProjectWebUrl(context, PROJECT_DEVELOPER_URL) }
                )
            }

            item {
                PreferenceItem(
                    title = "开源项目地址",
                    summary = PROJECT_REPO_URL,
                    onClick = { openProjectWebUrl(context, PROJECT_REPO_URL) }
                )
            }

            item {
                PreferenceItem(
                    title = "问题反馈与交流",
                    summary = "$PROJECT_ISSUES_URL（点击前往 GitHub Issues 提交反馈）",
                    onClick = { openProjectWebUrl(context, PROJECT_ISSUES_URL) }
                )
            }

            item { PreferenceDivider() }

            item { PreferenceCategoryTitle(title = "合规与维护") }

            item {
                PreferenceItem(
                    title = "运行诊断与离线日志",
                    summary = "无需配置 AI，随时查看运行体检、筛选、复制或导出脱敏日志",
                    onClick = onOpenDiagnostics
                )
            }

            item {
                PreferenceItem(
                    title = "开源许可与第三方声明",
                    summary = "Apache-2.0 · 包含 AI 开发说明及 RE2/J、Shizuku API、libsu 归属",
                    onClick = { showLicensesDialog = true }
                )
            }

            item {
                PreferenceItem(
                    title = "隐私政策与联网边界",
                    summary = formatPrivacyConsentSummary(privacyVersion, privacyAcceptedAt),
                    onClick = { showPrivacyDialog = true }
                )
            }

            item {
                PreferenceItem(
                    title = "恢复初始默认布局",
                    summary = "重置负一屏所有卡片与排版为初始状态",
                    onClick = {
                        if (repository.state.value.advancedConfig.layoutLocked) {
                            Toast.makeText(context, "请先解锁布局，再恢复默认", Toast.LENGTH_SHORT).show()
                        } else {
                            showResetConfirmDialog = true
                        }
                    }
                )
            }
        }
    }

    if (showResetConfirmDialog) {
        WorkspaceDialogFrame(
            title = "恢复初始默认布局",
            subtitle = "此操作将重置自定义卡片与排版",
            onDismiss = { showResetConfirmDialog = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (repository.state.value.advancedConfig.layoutLocked) {
                            Toast.makeText(context, "请先解锁布局，再恢复默认", Toast.LENGTH_SHORT).show()
                        } else {
                            repository.resetToDefaults()
                            Toast.makeText(context, "已恢复初始默认布局", Toast.LENGTH_SHORT).show()
                        }
                        showResetConfirmDialog = false
                    }
                ) { Text("确认重置", color = colors.destructive) }
            },
            dismissButton = {
                TextButton(onClick = { showResetConfirmDialog = false }) { Text("取消", color = colors.textSecondary) }
            }
        ) {
            Text("此操作将清除所有自定义卡片与排版，恢复为默认的线性卡片流（应用、快捷方式、支付、网站与操作栏），是否确认重置？")
        }
    }

    if (showPrivacyDialog) {
        PrivacyPolicyConsentDialog(
            repository = repository,
            onDismiss = { showPrivacyDialog = false }
        )
    }

    if (showLicensesDialog) {
        AboutLicensesDialog(onDismiss = { showLicensesDialog = false })
    }
}

@Composable
private fun PrivacyPolicyConsentDialog(
    repository: MinusOneRepository,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val colors = GmoTheme.colors
    WorkspaceDialogFrame(
        title = "隐私政策与联网边界说明（v$CURRENT_PRIVACY_POLICY_VERSION）",
        onDismiss = onDismiss,
        scrollableContent = true,
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("暂不确认", color = colors.textSecondary) }
        },
        confirmButton = {
            TextButton(onClick = {
                val saved = repository.updateAdvancedConfig {
                    it.copy(
                        privacyPolicyAcceptedVersion = CURRENT_PRIVACY_POLICY_VERSION,
                        privacyPolicyAcceptedAtMs = System.currentTimeMillis()
                    )
                }
                if (!saved) {
                    Toast.makeText(context, "保存确认记录失败，请重试", Toast.LENGTH_SHORT).show()
                } else {
                    onDismiss()
                }
            }) { Text("同意并保存确认", color = colors.accentText) }
        }
    ) {
        Text(
            text = "《全局负一屏》坚持本地优先与最小必要原则，严格保护您的隐私数据：\n\n" +
                "1. 核心功能默认本地离线运行，应用不包含任何广告 SDK、行为统计或第三方数据上报，不收集、不出售个人隐私信息；\n" +
                "2. 悬浮窗与无障碍服务权限仅用于在屏幕边缘识别手势、展示侧边面板及按您配置执行快捷动作，不会上传按键或剪贴板内容；\n" +
                "3. 存储/目录权限仅用于文件浏览、内置预览及本地配置备份与恢复；\n" +
                "4. 可选联网能力完全由您主动开启与控制：包括 GitHub Releases 在线检查更新（可关闭每日静默检查）、您自行配置的 GitHub / Google Drive / WebDAV 端到端 AES-256-GCM 加密同步、您主动下载的外置 OCR 引擎/模型包/词库，以及您自行配置的翻译或 AI 接口；本机密钥均经 AndroidKeyStore 加密存储，永不随配置导出。"
        )
    }
}

@Composable
private fun AboutLicensesDialog(onDismiss: () -> Unit) {
    val colors = GmoTheme.colors
    WorkspaceDialogFrame(
        title = "开源许可与第三方声明",
        onDismiss = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } }
    ) {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                Text(
                    text = "本应用以 Apache License 2.0 协议开源，灵感与设计延续自已停更的原《全局负一屏》，由 AI 辅助与主导独立重构并由 $PROJECT_DEVELOPER 维护发布（项目地址：$PROJECT_REPO_URL）。感谢并声明所使用第三方开源组件：",
                    fontSize = 13.sp,
                    color = colors.textPrimary
                )
            }
            item {
                Text(
                    text = "• AndroidX / Jetpack Compose / Kotlin / Kotlinx Serialization (Apache-2.0)\n" +
                        "• Google RE2/J 1.8 (Go / BSD-3-Clause, Copyright 2009 The Go Authors)\n" +
                        "• RikkaApps Shizuku API 13.1.5 (MIT License, Copyright 2021 RikkaW)\n" +
                        "• topjohnwu libsu 6.0.0 (Apache-2.0，包含本地 root-session-retry 补丁；完整许可原文打包于应用 assets/licenses 及 assets/third_party/)",
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    color = colors.textSecondary
                )
            }
        }
    }
}

@Composable
internal fun TutorialDialog(onDismiss: () -> Unit) {
    val colors = GmoTheme.colors
    WorkspaceDialogFrame(
        title = "全局负一屏 · 使用教程",
        onDismiss = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("我知道了", color = colors.accentText) } }
    ) {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Text(
                    text = "1. 侧边滑出：\n在任意界面从屏幕预设边缘（默认左侧70%高度处）向内滑动，即可呼出沉浸式负一屏面板。",
                    fontSize = 13.5.sp,
                    color = colors.textPrimary
                )
            }
            item {
                Text(
                    text = "2. 底部工具栏：\n在负一屏底部操作栏可一键打开添加组件、编辑布局、文件浏览或控制中心操作台！",
                    fontSize = 13.5.sp,
                    color = colors.textPrimary
                )
            }
            item {
                Text(
                    text = "3. 编辑与组件添加：\n点击底部「编辑」，可拖动组件或调节坐标、尺寸与外观；点击「添加」可选用丰富系统功能组件。",
                    fontSize = 13.5.sp,
                    color = colors.textPrimary
                )
            }
            item {
                Text(
                    text = "4. 自由布局网格：\n支持网格与自由布局分页，支持 32 等分网格坐标系中拖动移动、拉伸 4 个边缘缩放。",
                    fontSize = 13.5.sp,
                    color = colors.textPrimary
                )
            }
        }
    }
}
