@file:Suppress("MatchingDeclarationName")

package com.example.globalminusone.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.ThemeConfig
import com.example.globalminusone.data.policy.resolveDockVisualStyle
import com.example.globalminusone.data.style.GmoMetricsDp
import com.example.globalminusone.data.style.LightOverlayChromeTokens
import com.example.globalminusone.data.style.ResolvedPanelStyle
import com.example.globalminusone.data.style.ThemeStyleResolver
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.theme.GmoTypography
import com.example.globalminusone.ui.shared.GmoHorizontalPresetRail
import com.example.globalminusone.ui.shared.GmoPresetChipItem
import com.example.globalminusone.ui.shared.SettingsMicroHintBanner
import com.example.globalminusone.ui.shared.rememberLongPressHintState
import kotlin.math.roundToInt

internal enum class AppearanceStudioSection(val label: String) {
    STYLE("风格色彩"),
    CANVAS("画布尺寸"),
    MOTION("动效与界面")
}

private val PREVIEW_SAMPLE_CARD = ComponentItem(id = "appearance-preview-sample", type = ComponentType.NOTE_CARD)

internal data class AppearancePresetOption(
    val label: String,
    val darkMode: Boolean,
    val cardAlpha: Int,
    val panelAlpha: Int,
    val swatchColor: Color,
    val hint: String
)

internal val APPEARANCE_PRESETS = listOf(
    AppearancePresetOption("极简亮白", darkMode = false, cardAlpha = 100, panelAlpha = 0, swatchColor = Color(0xFFFFFFFF), hint = "纯白实底卡片 + 无底框，日间清晰通透"),
    AppearancePresetOption("暖炭暗夜", darkMode = true, cardAlpha = 100, panelAlpha = 0, swatchColor = Color(0xFF26262A), hint = "暖炭哑光实底卡片，夜间护眼不刺眼"),
    AppearancePresetOption("轻透亮卡片", darkMode = false, cardAlpha = 75, panelAlpha = 0, swatchColor = Color(0xFFD9DEE6), hint = "75% 半透轻雾亮色卡片，兼顾壁纸透视"),
    AppearancePresetOption("雾透暗卡片", darkMode = true, cardAlpha = 72, panelAlpha = 0, swatchColor = Color(0xFF42424A), hint = "72% 半透暖炭卡片，深浅壁纸均易读"),
    AppearancePresetOption("无底悬浮", darkMode = true, cardAlpha = 0, panelAlpha = 0, swatchColor = Color(0xFF76767F), hint = "隐去卡片与面板底板，仅悬浮内容")
)

internal fun findActiveAppearancePreset(themeConfig: ThemeConfig): AppearancePresetOption? =
    if (themeConfig.followSystemDark) {
        null
    } else {
        APPEARANCE_PRESETS.firstOrNull { preset ->
            themeConfig.isDarkMode == preset.darkMode &&
                themeConfig.cardBgAlphaPercent == preset.cardAlpha &&
                themeConfig.panelBgAlphaPercent == preset.panelAlpha
        }
    }

@NonRestartableComposable @Composable
internal fun AppearanceLivePreviewCard(
    themeConfig: ThemeConfig,
    modifier: Modifier = Modifier,
    panelOnRight: Boolean = false
) {
    val maskColor = Color((themeConfig.maskColorHex and 0x00FFFFFFL) or 0xFF000000L)
        .copy(alpha = (themeConfig.maskAlphaPercent / 100f).coerceIn(0f, 0.9f))
    Surface(
        modifier = modifier.fillMaxWidth().height(164.dp),
        shape = RoundedCornerShape(GmoMetricsDp.CARD_RADIUS.dp)
    ) {
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .background(Brush.linearGradient(listOf(Color(0xFF2B3D4F), Color(0xFF3E5860), Color(0xFFC4CED6))))
        ) {
            Box(Modifier.fillMaxSize().background(maskColor))
            val widgetAlign = if (panelOnRight) Alignment.CenterStart else Alignment.CenterEnd
            PreviewMockDesktopWidgets(panelOnRight, Modifier.align(widgetAlign).padding(horizontal = 14.dp))
            PreviewScaledPanel(
                themeConfig = themeConfig,
                screenW = constraints.maxWidth.toFloat(),
                screenH = constraints.maxHeight.toFloat(),
                panelOnRight = panelOnRight
            )
            PreviewStatusBadgeRow(
                blurPx = themeConfig.backgroundBlurRadius,
                widthPct = themeConfig.panelWidthPercent,
                heightPct = themeConfig.panelHeightPercent,
                modifier = Modifier.align(if (panelOnRight) Alignment.BottomStart else Alignment.BottomEnd).padding(8.dp)
            )
        }
    }
}

@NonRestartableComposable @Composable
private fun PreviewMockDesktopWidgets(panelOnRight: Boolean, modifier: Modifier = Modifier) {
    val horiz = if (panelOnRight) Alignment.Start else Alignment.End
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(6.dp), horizontalAlignment = horiz) {
        Box(Modifier.size(width = 48.dp, height = 10.dp).background(Color.White.copy(alpha = 0.28f), RoundedCornerShape(5.dp)))
        Box(Modifier.size(width = 36.dp, height = 36.dp).background(Color.White.copy(alpha = 0.18f), RoundedCornerShape(10.dp)))
    }
}

@NonRestartableComposable @Composable
private fun PreviewScaledPanel(
    themeConfig: ThemeConfig,
    screenW: Float,
    screenH: Float,
    panelOnRight: Boolean
) {
    val panelWFrac = (themeConfig.panelWidthPercent.coerceIn(30, 100) / 100f)
    val panelHFrac = (themeConfig.panelHeightPercent.coerceIn(30, 100) / 100f)
    val gapX = ((1f - panelWFrac) * screenW).coerceAtLeast(0f)
    val gapY = ((1f - panelHFrac) * screenH).coerceAtLeast(0f)
    val horizFrac = themeConfig.panelHorizontalOffsetPercent.coerceIn(0, 100) / 100f
    val xPx = if (panelOnRight) gapX * (1f - horizFrac) else gapX * horizFrac
    val yPx = gapY * (themeConfig.panelVerticalPositionPercent.coerceIn(0, 100) / 100f)
    val panelShape = if (panelOnRight) {
        RoundedCornerShape(topStart = 10.dp, bottomStart = 10.dp)
    } else {
        RoundedCornerShape(topEnd = 10.dp, bottomEnd = 10.dp)
    }
    val panelStyle = ThemeStyleResolver.resolvePanelStyle(themeConfig, subPanel = null, systemDark = isSystemInDarkTheme())
    val pageStyle = ThemeStyleResolver.resolvePageStyle(panelStyle, page = null)
    val cardStyle = ThemeStyleResolver.resolveCardStyle(PREVIEW_SAMPLE_CARD, pageStyle)
    val panelBgBrush = resolvePreviewPanelBrush(panelStyle)
    val previewPanelBorderMod = if (panelStyle.panelAlpha >= 0.05f && !panelStyle.isDark) {
        Modifier.border(0.5.dp, Color(LightOverlayChromeTokens.cardBorderArgb), panelShape)
    } else {
        Modifier
    }
    Column(
        Modifier
            .offset { IntOffset(xPx.roundToInt(), yPx.roundToInt()) }
            .fillMaxWidth(panelWFrac)
            .fillMaxHeight(panelHFrac)
            .clip(panelShape)
            .background(panelBgBrush)
            .then(previewPanelBorderMod)
            .padding(8.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        PreviewSampleCardsColumn(
            cardColor = Color(cardStyle.bgArgb),
            titleColor = Color(cardStyle.titleArgb),
            bodyColor = Color(cardStyle.textPrimaryArgb),
            cardRadius = (cardStyle.cornerRadiusDp / 2f).coerceIn(2f, 14f).dp,
            cardSpacing = (themeConfig.cardSpacingDp / 2f).coerceIn(3f, 12f).dp,
            showLightRim = cardStyle.bgAlpha >= 0.05f && !cardStyle.isDarkSurface
        )
        PreviewMiniDockBar(panelStyle)
    }
}

private fun resolvePreviewPanelBrush(panelStyle: ResolvedPanelStyle): Brush = if (panelStyle.panelAlpha <= 0f) {
    Brush.verticalGradient(listOf(Color.Transparent, Color.Transparent))
} else {
    Brush.verticalGradient(listOf(Color(panelStyle.panelBgTopArgb), Color(panelStyle.panelBgBottomArgb)))
}

@NonRestartableComposable
@Composable
private fun PreviewSampleCardsColumn(
    cardColor: Color,
    titleColor: Color,
    bodyColor: Color,
    cardRadius: androidx.compose.ui.unit.Dp,
    cardSpacing: androidx.compose.ui.unit.Dp,
    showLightRim: Boolean
) {
    val cardBorder = if (showLightRim) BorderStroke(0.5.dp, Color(LightOverlayChromeTokens.cardBorderArgb)) else null
    val elevation = if (showLightRim) 1.dp else 0.dp
    Column(verticalArrangement = Arrangement.spacedBy(cardSpacing)) {
        Surface(
            shape = RoundedCornerShape(cardRadius),
            color = cardColor,
            border = cardBorder,
            shadowElevation = elevation,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(7.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("示例卡片", fontSize = 10.5.sp, fontWeight = FontWeight.Bold, color = titleColor)
                Text("实时预览遮罩、底框与圆角", fontSize = 8.5.sp, color = bodyColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Surface(
            shape = RoundedCornerShape(cardRadius),
            color = cardColor,
            border = cardBorder,
            shadowElevation = elevation,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(Modifier.padding(7.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("快捷工具", fontSize = 9.sp, fontWeight = FontWeight.Medium, color = titleColor)
                Text("82%", fontSize = 9.sp, color = bodyColor)
            }
        }
    }
}

@NonRestartableComposable @Composable
private fun PreviewMiniDockBar(panelStyle: ResolvedPanelStyle) {
    val style = resolveDockVisualStyle(
        theme = panelStyle.effectiveTheme,
        fallbackSurfaceArgb = panelStyle.overlayTokens.elevatedSurfaceArgb,
        isDarkPanel = panelStyle.isDark,
        panelTextArgb = panelStyle.textPrimaryArgb
    )
    Surface(
        modifier = Modifier.fillMaxWidth().height(16.dp),
        shape = RoundedCornerShape((style.cornerRadiusDp / 2f).coerceIn(0f, 12f).dp),
        color = Color(style.surfaceArgb),
        border = if (style.showBorder) BorderStroke(0.6.dp, Color(style.borderArgb)) else null
    ) {
        Row(
            Modifier.fillMaxSize().padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Box(Modifier.size(8.dp, 4.dp).background(Color(style.textSecondaryArgb), RoundedCornerShape(2.dp)))
            Surface(shape = RoundedCornerShape(999.dp), color = Color(style.pillBgArgb)) {
                Text(
                    "1/2",
                    fontSize = 7.sp,
                    color = Color(style.textPrimaryArgb),
                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                )
            }
            Box(Modifier.size(8.dp, 4.dp).background(Color(style.textSecondaryArgb), RoundedCornerShape(2.dp)))
        }
    }
}

@NonRestartableComposable @Composable
private fun PreviewStatusBadgeRow(blurPx: Int, widthPct: Int, heightPct: Int, modifier: Modifier = Modifier) {
    Surface(modifier = modifier, shape = RoundedCornerShape(8.dp), color = Color.Black.copy(alpha = 0.45f)) {
        val blurText = if (blurPx > 0) " · 模糊 ${blurPx}px" else ""
        Text(
            "${widthPct}% × ${heightPct}%$blurText",
            style = GmoTypography.numericValueCompact,
            fontSize = 10.sp,
            color = Color.White,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
        )
    }
}

@Composable
internal fun AppearancePresetStrip(
    themeConfig: ThemeConfig,
    repository: MinusOneRepository,
    writeFeedback: SettingsWriteFeedback = rememberSettingsWriteFeedback(repository)
) {
    val colors = GmoTheme.colors
    val activePreset = findActiveAppearancePreset(themeConfig)
    val hintState = rememberLongPressHintState()
    val railItems = remember {
        APPEARANCE_PRESETS.map { preset ->
            GmoPresetChipItem(
                value = preset,
                label = preset.label,
                swatchColor = preset.swatchColor,
                hint = preset.hint
            )
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "视觉预设",
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = colors.textSecondary
            )
            Text(text = "长按看说明", fontSize = 10.sp, color = colors.textMuted)
        }
        GmoHorizontalPresetRail(
            items = railItems,
            selected = activePreset,
            onSelect = { preset ->
                writeFeedback.reportIfFailed(
                    repository.applyLightDarkPreset(preset.darkMode, preset.cardAlpha, preset.panelAlpha)
                )
            },
            onShowHint = hintState::show,
            colors = colors
        )
        SettingsMicroHintBanner(hintState = hintState)
    }
}
