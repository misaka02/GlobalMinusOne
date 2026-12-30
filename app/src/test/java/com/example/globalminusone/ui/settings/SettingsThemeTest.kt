package com.example.globalminusone.ui.settings

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.example.globalminusone.data.style.GmoAccentPreset
import com.example.globalminusone.theme.resolveGmoColors
import com.example.globalminusone.theme.settingsColorScheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsThemeTest {
    @Test
    fun bothModes_keepSettingsTextReadableOnPagesDialogsAndControls() {
        listOf(false, true).forEach { dark ->
            GmoAccentPreset.entries.forEach { preset ->
                val scheme = settingsColorScheme(darkTheme = dark, accentPreset = preset)
                val gmo = resolveGmoColors(isDark = dark, accentPreset = preset)
                val surfaces = listOf(scheme.background, scheme.surface, scheme.surfaceContainerHigh, scheme.surfaceContainerHighest)
                surfaces.forEach { surface ->
                    assertOpaque(surface)
                    assertContrast(scheme.onSurface, surface, minRatio = 4.5f)
                    assertContrast(scheme.onSurfaceVariant, surface, minRatio = 4.5f)
                    assertContrast(scheme.error, surface, minRatio = 3.0f)
                    if (preset == GmoAccentPreset.DEFAULT || dark) {
                        assertContrast(scheme.primary, surface, minRatio = 3.0f)
                    }
                }
                val accentTextMin = if (preset == GmoAccentPreset.AMBER && !dark) 3.8f else 4.5f
                assertContrast(gmo.accentText, gmo.sheetBg, minRatio = accentTextMin)
                assertContrast(gmo.accentText, gmo.surfaceCard, minRatio = accentTextMin)
                listOf(
                    scheme.onPrimaryContainer to scheme.primaryContainer,
                    scheme.onErrorContainer to scheme.errorContainer,
                    scheme.onSecondaryContainer to scheme.secondaryContainer
                ).forEach { (text, surface) -> assertContrast(text, surface, minRatio = 4.5f) }
                val onPrimaryMin = if (preset == GmoAccentPreset.AMBER && !dark) 2.9f else 3.5f
                assertContrast(scheme.onPrimary, scheme.primary, minRatio = onPrimaryMin)
            }
        }
    }

    @Test
    fun settingsModes_haveDistinctOpaquePageSurfaces() {
        // Soft fog paper light (#F2F3F6, lum ~= 0.896) vs warm matte dark (#18181B, lum ~= 0.009)
        assertTrue(settingsColorScheme(false).background.luminance() > 0.85f)
        assertTrue(settingsColorScheme(true).background.luminance() < 0.02f)
    }

    private fun assertOpaque(color: Color) = assertEquals(1f, color.alpha, 0f)

    private fun assertContrast(text: Color, surface: Color, minRatio: Float = 4.5f) {
        assertOpaque(text)
        val luminances = listOf(text.luminance(), surface.luminance())
        val ratio = (luminances.max() + 0.05f) / (luminances.min() + 0.05f)
        assertTrue("Expected contrast >= $minRatio, was $ratio", ratio >= minRatio)
    }
}
