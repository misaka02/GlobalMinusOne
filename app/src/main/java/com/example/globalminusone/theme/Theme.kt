package com.example.globalminusone.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

@Composable
fun GlobalMinusOneTheme(
  darkTheme: Boolean = isSystemInDarkTheme(),
  dynamicColor: Boolean = false,
  content: @Composable () -> Unit,
) {
  val colorScheme =
    when {
      dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
        val context = LocalContext.current
        if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
      }
      else -> settingsColorScheme(darkTheme)
    }

  MaterialTheme(colorScheme = colorScheme, typography = Typography, content = content)
}

internal fun settingsColorScheme(darkTheme: Boolean): ColorScheme =
  if (darkTheme) SettingsDarkColorScheme else SettingsLightColorScheme

private val SettingsLightColorScheme = lightColorScheme(
  primary = BrandTealLight, onPrimary = Color.White,
  primaryContainer = Color(0xFFD6F0F5), onPrimaryContainer = Color(0xFF083344),
  inversePrimary = BrandTealDark,
  secondary = Color(0xFF475569), onSecondary = Color.White,
  secondaryContainer = Color(0xFFE6EAE7), onSecondaryContainer = Color(0xFF1E293B),
  tertiary = Color(0xFF0F766E), onTertiary = Color.White,
  tertiaryContainer = Color(0xFFCCFBF1), onTertiaryContainer = Color(0xFF042F2E),
  background = SlateBgLight, onBackground = SlateTextLight,
  surface = SlateBgLight, onSurface = SlateTextLight,
  surfaceVariant = Color(0xFFE6E8E2), onSurfaceVariant = Color(0xFF525A65),
  surfaceTint = BrandTealLight,
  inverseSurface = Color(0xFF1A1E24), inverseOnSurface = Color(0xFFF2F4F7),
  error = Color(0xFFB01C1C), onError = Color.White,
  errorContainer = Color(0xFFFEE2E2), onErrorContainer = Color(0xFF7F1D1D),
  outline = Color(0xFF6B7280), outlineVariant = Color(0xFFDFE2DA), scrim = Color.Black,
  surfaceBright = SlateBgLight, surfaceDim = Color(0xFFE6E8E2),
  surfaceContainerLowest = Color.White, surfaceContainerLow = Color.White,
  surfaceContainer = Color(0xFFECEEE9), surfaceContainerHigh = Color(0xFFE6E8E2),
  surfaceContainerHighest = Color(0xFFDFE2DA)
)

private val SettingsDarkColorScheme = darkColorScheme(
  primary = BrandTealDark, onPrimary = Color(0xFF06283D),
  primaryContainer = Color(0xFF13364B), onPrimaryContainer = Color(0xFFD6F0F5),
  inversePrimary = BrandTealLight,
  secondary = Color(0xFF98A2B0), onSecondary = Color(0xFF151A21),
  secondaryContainer = Color(0xFF232B36), onSecondaryContainer = Color(0xFFE5E9F0),
  tertiary = Color(0xFF2DD4BF), onTertiary = Color(0xFF042F2E),
  tertiaryContainer = Color(0xFF134E4A), onTertiaryContainer = Color(0xFFCCFBF1),
  background = SlateBgDark, onBackground = SlateTextDark,
  surface = SlateBgDark, onSurface = SlateTextDark,
  surfaceVariant = Color(0xFF2A3340), onSurfaceVariant = Color(0xFF98A2B0),
  surfaceTint = BrandTealDark,
  inverseSurface = SlateTextDark, inverseOnSurface = Color(0xFF1A1E24),
  error = Color(0xFFFCA5A5), onError = Color(0xFF5B0B0B),
  errorContainer = Color(0xFF5C1919), onErrorContainer = Color(0xFFFEE2E2),
  outline = Color(0xFF818D9D), outlineVariant = Color(0xFF2A3340), scrim = Color.Black,
  surfaceBright = Color(0xFF232B36), surfaceDim = SlateBgDark,
  surfaceContainerLowest = Color(0xFF12161C), surfaceContainerLow = Color(0xFF151A21),
  surfaceContainer = Color(0xFF1B222B), surfaceContainerHigh = Color(0xFF232B36),
  surfaceContainerHighest = Color(0xFF2A3340)
)

@Composable
fun SettingsTheme(darkTheme: Boolean, dynamicColor: Boolean = false, content: @Composable () -> Unit) {
  GlobalMinusOneTheme(darkTheme = darkTheme, dynamicColor = dynamicColor, content = content)
}
