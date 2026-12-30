package com.example.globalminusone.ui.panel.cards

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ThemeConfig
import com.example.globalminusone.data.style.ResolvedCardStyle
import com.example.globalminusone.data.style.ThemeStyleResolver
import com.example.globalminusone.ui.AppIcons as Icons

/**
 * High-contrast per-card color tokens resolved through [ThemeStyleResolver].
 */
@Immutable
data class CardColorPalette(
    val textPrimary: Color = Color(0xFF1D2026),
    val textSecondary: Color = Color(0xFF5F6675),
    val titleColor: Color = Color(0xFF1D2026),
    val textPlaceholder: Color = Color(0xFF8A92A2),
    val iconBackground: Color = Color(0xFFECEEF2),
    val trackColor: Color = Color(0xFFD5DAE3),
    val accent: Color = Color(0xFF4E82D6)
)

val LocalCardColors = staticCompositionLocalOf {
    CardColorPalette()
}

internal val LocalResolvedCardStyle = compositionLocalOf<ResolvedCardStyle?> { null }

val LocalIsEditMode = compositionLocalOf {
    false
}

internal val LocalLayoutLocked = compositionLocalOf { false }
internal val LocalCloseContainerPopup = staticCompositionLocalOf<() -> Unit> { {} }

/** Display treatment only. Menus and property editors always receive the saved item. */
internal val LocalContainerGridIconCell = staticCompositionLocalOf { false }

fun ResolvedCardStyle.toCardColorPalette(): CardColorPalette = CardColorPalette(
    textPrimary = Color(textPrimaryArgb),
    textSecondary = Color(textSecondaryArgb),
    titleColor = Color(titleArgb),
    textPlaceholder = Color(textPlaceholderArgb),
    iconBackground = Color(iconBackgroundArgb),
    trackColor = Color(trackColorArgb),
    accent = Color(accentArgb)
)

/**
 * Compatibility facade delegating 100% to [ThemeStyleResolver] so standalone callers and tests
 * share the exact same luminance threshold and backdrop resolution pipeline as live panel cards.
 */
fun resolveCardPalette(
    item: ComponentItem,
    theme: ThemeConfig
): CardColorPalette {
    val panelStyle = ThemeStyleResolver.resolvePanelStyle(theme)
    val pageStyle = ThemeStyleResolver.resolvePageStyle(panelStyle, page = null)
    return ThemeStyleResolver.resolveCardStyle(item, pageStyle).toCardColorPalette()
}

private val QUICK_ACTION_ICON_MAP: Map<String, ImageVector> = mapOf(
    "qr_code_scanner" to Icons.Rounded.QrCodeScanner,
    "qrcode" to Icons.Rounded.QrCodeScanner,
    "scan" to Icons.Rounded.QrCodeScanner,
    "payments" to Icons.Rounded.Payments,
    "payment" to Icons.Rounded.Payments,
    "pay" to Icons.Rounded.Payments,
    "directions_bus" to Icons.Rounded.DirectionsBus,
    "bus" to Icons.Rounded.DirectionsBus,
    "center_focus_strong" to Icons.Rounded.CenterFocusStrong,
    "wechat_scan" to Icons.Rounded.CenterFocusStrong,
    "chat" to Icons.Rounded.Chat,
    "wechat" to Icons.Rounded.Chat,
    "explore" to Icons.Rounded.Explore,
    "coolapk" to Icons.Rounded.Explore,
    "settings" to Icons.Rounded.Settings,
    "calculate" to Icons.Rounded.Calculate,
    "bolt" to Icons.Rounded.Bolt,
    "flash" to Icons.Rounded.Bolt,
    "storage" to Icons.Rounded.Storage,
    "dashboard" to Icons.Rounded.Dashboard,
    "play_arrow" to Icons.Rounded.PlayArrow,
    "mic" to Icons.Rounded.Mic,
    "search" to Icons.Rounded.Search,
    "check_circle" to Icons.Rounded.CheckCircle,
    "access_time" to Icons.Rounded.AccessTime,
    "home" to Icons.Rounded.Home,
    "flashlight_on" to Icons.Rounded.FlashlightOn,
    "lock" to Icons.Rounded.Lock,
    "screenshot" to Icons.Rounded.Screenshot,
    "crop_free" to Icons.Rounded.CropFree,
    "translate" to Icons.Rounded.Translate,
    "auto_awesome" to Icons.Rounded.AutoAwesome,
    "visibility" to Icons.Rounded.Visibility,
    "person" to Icons.Rounded.Person,
    "photo_library" to Icons.Rounded.PhotoLibrary,
    "content_paste" to Icons.Rounded.ContentPaste,
    "volume_up" to Icons.Rounded.VolumeUp
)

fun getQuickActionIcon(iconName: String): ImageVector =
    QUICK_ACTION_ICON_MAP[iconName.lowercase().removePrefix("custom:")] ?: Icons.Rounded.TouchApp
