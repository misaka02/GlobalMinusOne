package com.example.globalminusone.ui.panel.agent

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ScreenAssistantConfig
import com.example.globalminusone.data.ai.AiModelPoolPolicy
import com.example.globalminusone.data.ai.AiUsageSlot
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogLevel
import com.example.globalminusone.data.policy.isSingleIconLauncherItem
import com.example.globalminusone.data.style.GmoMetricsDp
import com.example.globalminusone.system.ai.AiModelPoolStore
import com.example.globalminusone.system.ai.ScreenCaptureAiBridge
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.panel.cards.CustomShortcutComponent
import com.example.globalminusone.ui.panel.cards.LocalCardColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Compact native panel card providing 1-tap access to Self-Agent window, diagnostics, and quick prompts. */
@Composable
internal fun AiAgentCardContent(
    item: ComponentItem,
    fallbackSaConfig: ScreenAssistantConfig,
    isEditMode: Boolean,
    modifier: Modifier = Modifier
) {
    if (isSingleIconLauncherItem(item)) {
        Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CustomShortcutComponent(
                item = item.copy(title = item.title.ifBlank { "AI 管家" }),
                enabled = !isEditMode,
                fallbackIcon = Icons.Rounded.AutoAwesome,
                isPopOutLauncherIcon = true,
                onClick = {
                    if (ScreenCaptureAiBridge.panelAiWindow.value.open) {
                        ScreenCaptureAiBridge.closePanelAiWindow()
                    } else {
                        ScreenCaptureAiBridge.openPanelAiWindow()
                    }
                }
            )
        }
        return
    }
    val context = LocalContext.current
    val cardColors = LocalCardColors.current
    val pool by AiModelPoolStore.config.collectAsState()
    val logEntries by AppRuntimeLogStore.entries.collectAsState()
    LaunchedEffect(context, fallbackSaConfig) { withContext(Dispatchers.IO) { AiModelPoolStore.ensureLoaded(context, fallbackSaConfig) } }

    val activeTarget = remember(pool) { AiModelPoolPolicy.resolveActiveTarget(pool, AiUsageSlot.AGENT) }
    val errorCount = remember(logEntries) { logEntries.count { it.level == RuntimeLogLevel.ERROR } }
    val modelLabel = activeTarget?.let { "${it.model} · ${it.profile.name}" } ?: "未配置模型（点此配置）"

    Column(
        modifier = modifier
            .fillMaxSize()
            .clickable(enabled = !isEditMode) { ScreenCaptureAiBridge.openPanelAiWindow() }
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        AiAgentCardHeader(modelLabel, errorCount, cardColors.accent, cardColors.textPrimary, cardColors.textSecondary, isEditMode)
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            AgentCardChip("对话", cardColors.accent, cardColors.iconBackground, !isEditMode, {
                ScreenCaptureAiBridge.openPanelAiWindow()
            }, Modifier.weight(1f))
            AgentCardChip("体检", cardColors.textPrimary, cardColors.iconBackground, !isEditMode, {
                ScreenCaptureAiBridge.openPanelAiWindow(prefillPrompt = "请全面检查负一屏健康度、权限与最近错误日志")
            }, Modifier.weight(1f))
            AgentCardChip("诊断", cardColors.textSecondary, cardColors.iconBackground, !isEditMode, {
                ScreenCaptureAiBridge.openPanelAiWindow(diagnostics = true)
            }, Modifier.weight(1f))
        }
    }
}

@NonRestartableComposable
@Composable
private fun AiAgentCardHeader(
    modelLabel: String,
    errorCount: Int,
    accent: Color,
    textPrimary: Color,
    textSecondary: Color,
    isEditMode: Boolean
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier.size(26.dp).clip(RoundedCornerShape(8.dp))
                    .background(accent.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Rounded.AutoAwesome, null, Modifier.size(15.dp), tint = accent)
            }
            Column {
                Text("AI 管家", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = textPrimary)
                Text(
                    modelLabel,
                    fontSize = 10.sp,
                    color = textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (errorCount > 0) {
            val gmo = GmoTheme.colors
            Surface(
                onClick = { if (!isEditMode) ScreenCaptureAiBridge.openPanelAiWindow(diagnostics = true) },
                shape = RoundedCornerShape(999.dp),
                color = gmo.destructiveSoft
            ) {
                Text(
                    "$errorCount 报错",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Medium,
                    color = gmo.destructive,
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                )
            }
        }
    }
}

@NonRestartableComposable
@Composable
private fun AgentCardChip(
    label: String,
    fg: Color,
    bg: Color,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier,
        shape = RoundedCornerShape(8.dp),
        color = bg
    ) {
        Box(modifier = Modifier.padding(vertical = 6.dp), contentAlignment = Alignment.Center) {
            Text(label, fontSize = 11.sp, fontWeight = FontWeight.Medium, color = fg)
        }
    }
}

private val AGENT_STARTER_ITEMS = listOf(
    "一键体检" to "请全面检查负一屏运行健康度、权限与最近错误日志",
    "排查报错" to "检查最近卡片或悬浮窗报错，并告诉我怎么处理",
    "生成卡片" to "帮我设计并预览一个极简待办/倒计时自定义 JSON 卡片",
    "整理布局" to "查看我当前页卡片布局，给出精简优化建议并等待确认"
)

@NonRestartableComposable
@Composable
internal fun AgentEmptyStarterGrid(onStarterClick: (String) -> Unit, modifier: Modifier = Modifier) {
    val gmo = GmoTheme.colors
    val scroll = rememberScrollState()
    Column(
        modifier = modifier.fillMaxWidth()
            .verticalScroll(scroll, enabled = true)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(Icons.Rounded.AutoAwesome, null, Modifier.size(24.dp), tint = gmo.accent)
        Text("全局负一屏 AI 管家", fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, color = gmo.textPrimary)
        Text(
            "直接读写自身布局与设置，支持流式思考链、卡片生成与截屏识图联动",
            fontSize = 11.sp,
            color = gmo.textSecondary,
            modifier = Modifier.padding(bottom = 4.dp)
        )
        AGENT_STARTER_ITEMS.chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pair.forEach { (title, prompt) ->
                    StarterPromptCard(title, prompt, { onStarterClick(prompt) }, Modifier.weight(1f))
                }
            }
        }
    }
}

@NonRestartableComposable
@Composable
private fun StarterPromptCard(
    title: String,
    prompt: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val gmo = GmoTheme.colors
    val shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp)
    Column(
        modifier.clip(shape).background(gmo.surfaceCard).clickable(onClick = onClick).padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(title, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = gmo.accentText)
        Text(
            prompt,
            fontSize = 10.5.sp,
            color = gmo.textSecondary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}
