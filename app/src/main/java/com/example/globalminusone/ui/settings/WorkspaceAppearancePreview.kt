@file:Suppress("MatchingDeclarationName")

package com.example.globalminusone.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonRestartableComposable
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
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.ThemeConfig
import com.example.globalminusone.data.policy.resolveDockVisualStyle
import kotlin.math.roundToInt

internal enum class AppearanceStudioSection(val label: String) {
    STYLE("风格色彩"),
    CANVAS("画布尺寸"),
    MOTION("动效与界面")
}

private data class AppearancePresetOption(
    val label: String,
    val darkMode: Boolean,
    val cardAlpha: Int,
    val panelAlpha: Int
)

private val APPEARANCE_PRESETS = listOf(
    AppearancePresetOption("极简亮白", darkMode = false, cardAlpha = 100, panelAlpha = 0),
    AppearancePresetOption("石墨暗夜", darkMode = true, cardAlpha = 100, panelAlpha = 0),
    AppearancePresetOption("轻透亮卡片", darkMode = false, cardAlpha = 75, panelAlpha = 0),
    AppearancePresetOption("雾透暗卡片", darkMode = true, cardAlpha = 72, panelAlpha = 0),
    AppearancePresetOption("无底悬浮", darkMode = true, cardAlpha = 0, panelAlpha = 0)
)

@NonRestartableComposable @Composable
internal fun AppearanceLivePreviewCard(
    themeConfig: ThemeConfig,
    modifier: Modifier = Modifier,
    panelOnRight: Boolean = false
) {
    val maskColor = Color((themeConfig.maskColorHex and 0x00FFFFFFL) or 0xFF000000L)
        .copy(alpha = (themeConfig.maskAlphaPercent / 100f).coerceIn(0f, 0.9f))
    Surface(
        modifier = modifier.fillMaxWidth().height(166.dp),
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .background(Brush.linearGradient(listOf(Color(0xFF284B63), Color(0xFF3C6E71), Color(0xFFD9E4EC))))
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
    val previewTheme = com.example.globalminusone.data.policy.resolveEffectiveThemeConfig(
        themeConfig,
        androidx.compose.foundation.isSystemInDarkTheme()
    )
    val panelBg = Color((previewTheme.panelBgColorHex and 0x00FFFFFFL) or 0xFF000000L)
        .copy(alpha = (previewTheme.panelBgAlphaPercent / 100f).coerceIn(0f, 1f))
    val cardAlpha = if (previewTheme.cardBackground) (previewTheme.cardBgAlphaPercent / 100f).coerceIn(0f, 1f) else 0f
    val cardColor = Color((previewTheme.defaultCardBgColorHex and 0x00FFFFFFL) or 0xFF000000L)
        .copy(alpha = cardAlpha)
    val titleColor = Color(((previewTheme.titleColorHex ?: previewTheme.defaultTextColorHex) and 0x00FFFFFFL) or 0xFF000000L)
        .copy(alpha = (previewTheme.titleAlphaPercent / 100f).coerceIn(0.1f, 1f))
    val bodyColor = Color((previewTheme.defaultTextColorHex and 0x00FFFFFFL) or 0xFF000000L)
        .copy(alpha = (previewTheme.textAlphaPercent / 100f).coerceIn(0.1f, 1f))
    val cardRadius = (themeConfig.cardCornerRadiusDp / 2f).coerceIn(2f, 14f).dp
    Column(
        Modifier
            .offset { IntOffset(xPx.roundToInt(), yPx.roundToInt()) }
            .fillMaxWidth(panelWFrac)
            .fillMaxHeight(panelHFrac)
            .clip(panelShape)
            .background(panelBg)
            .border(0.8.dp, Color.White.copy(alpha = 0.28f), panelShape)
            .padding(8.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Column(verticalArrangement = Arrangement.spacedBy((themeConfig.cardSpacingDp / 2f).coerceIn(3f, 12f).dp)) {
            Surface(shape = RoundedCornerShape(cardRadius), color = cardColor, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(7.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("示例卡片", fontSize = 10.5.sp, fontWeight = FontWeight.Bold, color = titleColor)
                    Text("实时预览遮罩、底框与圆角", fontSize = 8.5.sp, color = bodyColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Surface(shape = RoundedCornerShape(cardRadius), color = cardColor, modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(7.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("快捷工具", fontSize = 9.sp, fontWeight = FontWeight.Medium, color = titleColor)
                    Text("82%", fontSize = 9.sp, color = bodyColor)
                }
            }
        }
        PreviewMiniDockBar(themeConfig)
    }
}

@NonRestartableComposable @Composable
private fun PreviewMiniDockBar(themeConfig: ThemeConfig) {
    val fallback = if (themeConfig.isDarkMode) 0xFF181E27L else 0xFFF6F7F5L
    val style = resolveDockVisualStyle(
        theme = themeConfig,
        fallbackSurfaceArgb = fallback,
        isDarkPanel = themeConfig.isDarkMode,
        panelTextArgb = (themeConfig.defaultTextColorHex and 0x00FFFFFFL) or 0xFF000000L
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
        Text("${widthPct}% × ${heightPct}%$blurText", fontSize = 10.sp, color = Color.White,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@NonRestartableComposable @Composable
internal fun AppearancePresetStrip(themeConfig: ThemeConfig, repository: MinusOneRepository) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("视觉预设", fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            APPEARANCE_PRESETS.forEach { preset ->
                val active = !themeConfig.followSystemDark &&
                    themeConfig.isDarkMode == preset.darkMode &&
                    themeConfig.cardBgAlphaPercent == preset.cardAlpha &&
                    themeConfig.panelBgAlphaPercent == preset.panelAlpha
                AppearancePresetChip(preset.label, active) {
                    repository.applyLightDarkPreset(preset.darkMode, preset.cardAlpha, preset.panelAlpha)
                }
            }
        }
    }
}

@Composable
private fun AppearancePresetChip(label: String, active: Boolean, onClick: () -> Unit) {
    val bg = if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer
    val border = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
    val fg = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        color = bg,
        border = BorderStroke(if (active) 1.2.dp else 0.6.dp, border)
    ) {
        Text(
            label,
            fontSize = 12.sp,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
            color = fg,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
        )
    }
}
