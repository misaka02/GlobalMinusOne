package com.example.globalminusone.ui.panel

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.example.globalminusone.core.color.contrastForegroundArgb
import com.example.globalminusone.data.ThemeConfig
import com.example.globalminusone.data.style.ResolvedContainerStyle
import com.example.globalminusone.data.style.ResolvedPageStyle
import com.example.globalminusone.data.style.ResolvedPanelStyle
import com.example.globalminusone.data.style.ThemeStyleResolver

@Immutable
data class PanelPalette(
    val panelBackgroundBrush: Brush,
    val cardBackground: Color,
    val cardBorder: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val accent: Color,
    val isDark: Boolean,
    val themeConfig: ThemeConfig = ThemeConfig(),
    val resolvedStyle: ResolvedPanelStyle = ThemeStyleResolver.resolvePanelStyle(themeConfig),
    val onAccent: Color = Color(resolvedStyle.onAccentArgb)
)

val LocalPanelPalette = staticCompositionLocalOf<PanelPalette> {
    error("LocalPanelPalette not provided")
}

internal val LocalResolvedPageStyle = compositionLocalOf<ResolvedPageStyle?> { null }
internal val LocalResolvedContainerStyle = compositionLocalOf<ResolvedContainerStyle?> { null }

@Composable
internal fun currentResolvedPageStyle(): ResolvedPageStyle {
    LocalResolvedPageStyle.current?.let { return it }
    val panelStyle = LocalPanelPalette.current.resolvedStyle
    return remember(panelStyle) { ThemeStyleResolver.resolvePageStyle(panelStyle, null) }
}

fun ResolvedPanelStyle.toPanelPalette(): PanelPalette = PanelPalette(
    panelBackgroundBrush = if (panelAlpha <= 0f) {
        Brush.verticalGradient(listOf(Color.Transparent, Color.Transparent))
    } else {
        Brush.verticalGradient(
            colors = listOf(Color(panelBgTopArgb), Color(panelBgBottomArgb))
        )
    },
    cardBackground = Color(cardBackgroundArgb),
    cardBorder = Color(cardBorderArgb),
    textPrimary = Color(textPrimaryArgb),
    textSecondary = Color(textSecondaryArgb),
    accent = Color(accentArgb),
    isDark = isDark,
    themeConfig = effectiveTheme,
    resolvedStyle = this,
    onAccent = Color(onAccentArgb)
)

fun calculatePanelPalette(theme: ThemeConfig): PanelPalette =
    ThemeStyleResolver.resolvePanelStyle(theme).toPanelPalette()

internal fun contrastForegroundColor(background: Color): Color =
    Color(contrastForegroundArgb(background.toArgb()))
