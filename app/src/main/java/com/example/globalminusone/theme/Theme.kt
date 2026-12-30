package com.example.globalminusone.theme

import android.app.WallpaperManager
import android.content.ComponentCallbacks
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.storage.UiAppearanceStore
import com.example.globalminusone.data.style.GmoAccentPreset

internal data class ThemeColorSchemeCacheKey(
    val darkTheme: Boolean,
    val useDynamicNow: Boolean,
    val accentPreset: GmoAccentPreset?,
    val dynamicColorVersion: Int,
    val dynamicSeedSignature: Long
)

internal fun resolveColorSchemeCacheKey(
    darkTheme: Boolean,
    useDynamicNow: Boolean,
    effectiveAccent: GmoAccentPreset,
    dynamicColorVersion: Int,
    dynamicSeedSignature: Long
): ThemeColorSchemeCacheKey = if (useDynamicNow) {
    ThemeColorSchemeCacheKey(
        darkTheme = darkTheme,
        useDynamicNow = true,
        accentPreset = null,
        dynamicColorVersion = dynamicColorVersion,
        dynamicSeedSignature = dynamicSeedSignature
    )
} else {
    ThemeColorSchemeCacheKey(
        darkTheme = darkTheme,
        useDynamicNow = false,
        accentPreset = effectiveAccent,
        dynamicColorVersion = 0,
        dynamicSeedSignature = 0L
    )
}

private fun readSystemDynamicSeedSignature(context: Context): Long {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return 0L
    return runCatchingCancellable {
        val accent500 = context.getColor(android.R.color.system_accent1_500).toLong() and 0xFFFFFFFFL
        val accent200 = context.getColor(android.R.color.system_accent1_200).toLong() and 0xFFFFFFFFL
        (accent500 shl 32) or accent200
    }.getOrDefault(0L)
}

private fun registerDynamicConfigObserver(appCtx: Context, onChanged: () -> Unit): () -> Unit {
    val callbacks = object : ComponentCallbacks {
        override fun onConfigurationChanged(newConfig: Configuration) = onChanged()
        override fun onLowMemory() = Unit
    }
    val registered = runCatchingCancellable {
        appCtx.registerComponentCallbacks(callbacks)
        true
    }.getOrDefault(false)
    return {
        if (registered) {
            runCatchingCancellable { appCtx.unregisterComponentCallbacks(callbacks) }
        }
    }
}

private fun registerWallpaperColorObserver(appCtx: Context, onChanged: () -> Unit): () -> Unit {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O_MR1) return {}
    val pair = runCatchingCancellable {
        val manager = WallpaperManager.getInstance(appCtx)
        val listener = WallpaperManager.OnColorsChangedListener { _, _ -> onChanged() }
        manager.addOnColorsChangedListener(listener, Handler(Looper.getMainLooper()))
        manager to listener
    }.getOrNull() ?: return {}
    return {
        runCatchingCancellable { pair.first.removeOnColorsChangedListener(pair.second) }
    }
}

@Composable
private fun rememberDynamicColorVersion(context: Context, enabled: Boolean): Int {
    var version by remember(context) { mutableIntStateOf(0) }
    val configuration = LocalConfiguration.current
    DisposableEffect(context, enabled) {
        if (!enabled) {
            onDispose {}
        } else {
            val appCtx = context.applicationContext ?: context
            val unregisterConfig = registerDynamicConfigObserver(appCtx) { version++ }
            val unregisterWallpaper = registerWallpaperColorObserver(appCtx) { version++ }
            onDispose {
                unregisterConfig()
                unregisterWallpaper()
            }
        }
    }
    return version * 31 + configuration.uiMode
}

@Composable
fun GlobalMinusOneTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    accentPreset: GmoAccentPreset? = null,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val storedAccent by UiAppearanceStore.accentPreset.collectAsState()
    val useStoreAccent = accentPreset == null
    LaunchedEffect(context, useStoreAccent) {
        if (useStoreAccent) UiAppearanceStore.awaitLoaded(context)
    }
    val effectiveAccent = accentPreset ?: storedAccent
    val useDynamicNow = dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val dynamicColorVersion = rememberDynamicColorVersion(context, useDynamicNow)
    val dynamicSeedSignature = if (useDynamicNow) readSystemDynamicSeedSignature(context) else 0L
    val schemeCacheKey = resolveColorSchemeCacheKey(
        darkTheme = darkTheme,
        useDynamicNow = useDynamicNow,
        effectiveAccent = effectiveAccent,
        dynamicColorVersion = dynamicColorVersion,
        dynamicSeedSignature = dynamicSeedSignature
    )
    val colorScheme = remember(context, schemeCacheKey) {
        when {
            useDynamicNow -> if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            else -> gmoColorScheme(darkTheme = darkTheme, accentPreset = effectiveAccent)
        }
    }
    val gmoColors = remember(darkTheme, effectiveAccent, useDynamicNow, colorScheme.primary, colorScheme.onPrimary) {
        val base = resolveGmoColors(isDark = darkTheme, accentPreset = effectiveAccent)
        if (useDynamicNow) {
            harmonizeGmoColorsWithDynamicAccent(base, colorScheme.primary, colorScheme.onPrimary)
        } else {
            base
        }
    }

    CompositionLocalProvider(LocalGmoColors provides gmoColors) {
        MaterialTheme(colorScheme = colorScheme, typography = Typography, content = content)
    }
}

@Composable
fun SettingsTheme(
    darkTheme: Boolean,
    dynamicColor: Boolean = false,
    accentPreset: GmoAccentPreset? = null,
    content: @Composable () -> Unit
) {
    GlobalMinusOneTheme(
        darkTheme = darkTheme,
        dynamicColor = dynamicColor,
        accentPreset = accentPreset,
        content = content
    )
}

fun gmoColorScheme(
    darkTheme: Boolean,
    accentPreset: GmoAccentPreset = GmoAccentPreset.DEFAULT
): ColorScheme = if (darkTheme) {
    DarkColorSchemesByPreset.getValue(accentPreset)
} else {
    LightColorSchemesByPreset.getValue(accentPreset)
}

internal fun settingsColorScheme(
    darkTheme: Boolean,
    accentPreset: GmoAccentPreset = GmoAccentPreset.DEFAULT
): ColorScheme = gmoColorScheme(darkTheme = darkTheme, accentPreset = accentPreset)

private fun buildDarkColorScheme(preset: GmoAccentPreset): ColorScheme {
    val gmo = resolveGmoColors(isDark = true, accentPreset = preset)
    val lightGmo = resolveGmoColors(isDark = false, accentPreset = preset)
    val onPrimary = when (preset) {
        GmoAccentPreset.MIST_BLUE -> Color(0xFF0C1A30)
        GmoAccentPreset.SAGE -> gmo.accentFg
        GmoAccentPreset.AMBER -> gmo.accentFg
    }
    val primaryContainer = when (preset) {
        GmoAccentPreset.MIST_BLUE -> Color(0xFF2B3647)
        GmoAccentPreset.SAGE -> Color(0xFF263937)
        GmoAccentPreset.AMBER -> Color(0xFF3B3227)
    }
    return darkColorScheme(
        primary = gmo.accent,
        onPrimary = onPrimary,
        primaryContainer = primaryContainer,
        onPrimaryContainer = gmo.accentText,
        inversePrimary = lightGmo.accent,
        secondary = gmo.textSecondary,
        onSecondary = gmo.sheetBg,
        secondaryContainer = gmo.surfaceControl,
        onSecondaryContainer = gmo.textPrimary,
        tertiary = gmo.accentText,
        onTertiary = gmo.sheetBg,
        tertiaryContainer = gmo.surfaceCard,
        onTertiaryContainer = gmo.textPrimary,
        background = gmo.sheetBg,
        onBackground = gmo.textPrimary,
        surface = gmo.sheetBg,
        onSurface = gmo.textPrimary,
        surfaceVariant = gmo.surfaceControl,
        onSurfaceVariant = gmo.textSecondary,
        surfaceTint = gmo.accent,
        inverseSurface = gmo.textPrimary,
        inverseOnSurface = gmo.sheetBg,
        error = gmo.destructive,
        onError = Color(0xFF2A0C0B),
        errorContainer = Color(0xFF3E2223),
        onErrorContainer = Color(0xFFFAD2CF),
        outline = gmo.textMuted,
        outlineVariant = Color(0xFF2E2E33),
        scrim = Color.Black,
        surfaceBright = gmo.surfaceControl,
        surfaceDim = gmo.sheetBg,
        surfaceContainerLowest = gmo.sheetBg,
        surfaceContainerLow = gmo.surfaceWell,
        surfaceContainer = gmo.surfaceCard,
        surfaceContainerHigh = Color(0xFF2B2B30),
        surfaceContainerHighest = gmo.surfaceControl
    )
}

private fun buildLightColorScheme(preset: GmoAccentPreset): ColorScheme {
    val gmo = resolveGmoColors(isDark = false, accentPreset = preset)
    val darkGmo = resolveGmoColors(isDark = true, accentPreset = preset)
    val primaryContainer = when (preset) {
        GmoAccentPreset.MIST_BLUE -> Color(0xFFE7EFFA)
        GmoAccentPreset.SAGE -> Color(0xFFE5F1EF)
        GmoAccentPreset.AMBER -> Color(0xFFF7EFE4)
    }
    val onPrimaryContainer = when (preset) {
        GmoAccentPreset.MIST_BLUE -> Color(0xFF1D3E78)
        GmoAccentPreset.SAGE -> Color(0xFF184A41)
        GmoAccentPreset.AMBER -> Color(0xFF5E3B11)
    }
    return lightColorScheme(
        primary = gmo.accent,
        onPrimary = gmo.accentFg,
        primaryContainer = primaryContainer,
        onPrimaryContainer = onPrimaryContainer,
        inversePrimary = darkGmo.accent,
        secondary = gmo.textSecondary,
        onSecondary = Color.White,
        secondaryContainer = gmo.surfaceWell,
        onSecondaryContainer = gmo.textPrimary,
        tertiary = gmo.accentText,
        onTertiary = Color.White,
        tertiaryContainer = gmo.surfaceControl,
        onTertiaryContainer = gmo.textPrimary,
        background = gmo.sheetBg,
        onBackground = gmo.textPrimary,
        surface = gmo.sheetBg,
        onSurface = gmo.textPrimary,
        surfaceVariant = gmo.surfaceWell,
        onSurfaceVariant = gmo.textSecondary,
        surfaceTint = gmo.accent,
        inverseSurface = gmo.ctaPrimaryBg,
        inverseOnSurface = gmo.ctaPrimaryFg,
        error = gmo.destructive,
        onError = Color.White,
        errorContainer = Color(0xFFF9E6E5),
        onErrorContainer = Color(0xFF7D221D),
        outline = gmo.textMuted,
        outlineVariant = Color(0xFFE2E5EC),
        scrim = Color.Black,
        surfaceBright = gmo.surfaceCard,
        surfaceDim = gmo.surfaceControl,
        surfaceContainerLowest = gmo.surfaceCard,
        surfaceContainerLow = gmo.surfaceCard,
        surfaceContainer = gmo.surfaceWell,
        surfaceContainerHigh = gmo.surfaceControl,
        surfaceContainerHighest = gmo.surfaceControl
    )
}

private val DarkColorSchemesByPreset: Map<GmoAccentPreset, ColorScheme> =
    GmoAccentPreset.entries.associateWith(::buildDarkColorScheme)

private val LightColorSchemesByPreset: Map<GmoAccentPreset, ColorScheme> =
    GmoAccentPreset.entries.associateWith(::buildLightColorScheme)
