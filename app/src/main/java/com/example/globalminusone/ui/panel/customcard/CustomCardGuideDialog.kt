package com.example.globalminusone.ui.panel.customcard

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.system.copyTextWithToast
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.ui.panel.PanelAlertDialog
import com.example.globalminusone.ui.shared.GmoButtonTone
import com.example.globalminusone.ui.shared.GmoTextButton
import com.example.globalminusone.ui.shared.GmoTonalButton
import com.example.globalminusone.ui.shared.WorkspaceDialogFrame

internal val AI_JSON_CARD_PROMPT: String
    get() = com.example.globalminusone.data.customcard.BuiltInCustomCardTemplates
        .loadBundledTemplate("ai_json_card_prompt.txt")

internal val AI_HTML_CARD_PROMPT: String
    get() = com.example.globalminusone.data.customcard.BuiltInCustomCardTemplates
        .loadBundledTemplate("ai_html_card_prompt.txt")

@Composable
internal fun CustomCardPanelGuideDialog(
    onInstallSamples: () -> Unit,
    onDismiss: () -> Unit,
    busy: Boolean = false
) {
    PanelAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("自定义卡片开发与导入指南", fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 380.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                CustomCardGuideContent(onInstallSamples = onInstallSamples, busy = busy)
            }
        },
        confirmButton = { GmoTextButton(onClick = onDismiss) { Text("知道了") } }
    )
}

@Composable
internal fun CustomCardSettingsGuideDialog(
    onInstallSamples: () -> Unit,
    onDismiss: () -> Unit,
    @Suppress("UNUSED_PARAMETER") modifier: Modifier = Modifier,
    busy: Boolean = false
) {
    WorkspaceDialogFrame(
        title = "自定义卡片开发与导入指南",
        onDismiss = onDismiss,
        scrollableContent = true,
        confirmButton = {
            GmoTonalButton(tone = GmoButtonTone.PRIMARY, onClick = onDismiss) { Text("关闭") }
        }
    ) {
        CustomCardGuideContent(onInstallSamples = onInstallSamples, busy = busy)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CustomCardGuideContent(
    onInstallSamples: () -> Unit,
    modifier: Modifier = Modifier,
    busy: Boolean = false
) {
    val context = LocalContext.current
    val gmo = GmoTheme.colors
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("一、快速开始（所见即所得）", fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = gmo.textPrimary)
        Text(
            "1. 复制下方新版防幻觉提示词发给 AI（已完整列出 14 项权限与全部 GMO 接口）；\n" +
                "2. 在负一屏「添加组件 → 自定义卡片 → 粘贴并预览」直接粘贴（支持 Markdown 代码块），立即查看实时效果与报错诊断；\n" +
                "3. 确认无误后点击「导入并添加到面板」，一步完成导入与上屏。",
            fontSize = 12.sp,
            color = gmo.textSecondary
        )
        Text("二、常用宿主能力一览", fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = gmo.textPrimary)
        Text(
            "• 硬件与系统：电量/温度/电压/电流/功率、内存、存储、实时网速、当前应用名、亮度、音量、今日解锁与通知计数；\n" +
                "• 个人数据与交互：剪贴板历史、临时中转站列表、随手便签与待办事项、已安装应用启动、今日使用时长、媒体播控；\n" +
                "• 受控联网：GMO.fetch / fetchJson（GET & POST，支持 res.json()），自动兼容 Fake-IP 代理。",
            fontSize = 12.sp,
            color = gmo.textSecondary
        )
        Text("三、安全沙箱边界", fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = gmo.textPrimary)
        Text(
            "卡片数据独立存于 custom_cards/<id>/；默认禁止 shell/root；Web 卡片运行于虚拟域 https://card.gmo.local/，" +
                "外部请求统一走 GMO.fetch() 并由卡片下方诊断条实时汇报 JS/权限/网络异常。",
            fontSize = 12.sp,
            color = gmo.textSecondary
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            GmoTonalButton(
                tone = GmoButtonTone.ACCENT_SOFT,
                onClick = {
                    copyTextWithToast(context, "gmo_html_prompt", AI_HTML_CARD_PROMPT, "已复制 HTML 卡片 AI 提示词")
                }
            ) { Text("复制 HTML 提示词", fontSize = 11.5.sp) }
            GmoTonalButton(
                tone = GmoButtonTone.ACCENT_SOFT,
                onClick = {
                    copyTextWithToast(context, "gmo_json_prompt", AI_JSON_CARD_PROMPT, "已复制 JSON 卡片 AI 提示词")
                }
            ) { Text("复制 JSON 提示词", fontSize = 11.5.sp) }
            GmoTonalButton(
                enabled = !busy,
                tone = GmoButtonTone.NEUTRAL,
                onClick = onInstallSamples
            ) {
                Text("安装官方示例 (5张)", fontSize = 11.5.sp)
            }
        }
    }
}
