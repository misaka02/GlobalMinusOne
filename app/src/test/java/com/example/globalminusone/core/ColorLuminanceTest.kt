package com.example.globalminusone.core

import com.example.globalminusone.core.color.DARK_SURFACE_LUMINANCE_THRESHOLD
import com.example.globalminusone.core.color.isDarkSurfaceRgb
import com.example.globalminusone.core.color.normalizeOpaqueRgbHex
import com.example.globalminusone.core.color.perceivedLuminance
import com.example.globalminusone.core.color.wcagContrastRatio
import com.example.globalminusone.core.color.withArgbAlpha
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ColorLuminanceTest {

    @Test
    fun pureBlackAndPureWhiteBoundaries_matchExactExpectedLuminanceAndPolarity() {
        assertEquals(0.48f, DARK_SURFACE_LUMINANCE_THRESHOLD, 0.0001f)
        assertEquals(0f, perceivedLuminance(0xFF000000L), 0.0001f)
        assertEquals(1f, perceivedLuminance(0xFFFFFFFFL), 0.0001f)
        assertTrue(isDarkSurfaceRgb(0xFF000000L))
        assertFalse(isDarkSurfaceRgb(0xFFFFFFFFL))
    }

    @Test
    fun midGraySplitInterval_045To048_isUnifiedAsDarkUnder048Threshold() {
        // 0x75 = 117 -> 117/255 = 0.4588 (historically split between 0.45f light vs 0.48f dark)
        val midGray75 = 0xFF757575L
        val lum75 = perceivedLuminance(midGray75)
        assertTrue("Expected 0.45..0.48, got $lum75", lum75 > 0.45f && lum75 < 0.48f)
        assertTrue("0x757575 must uniformly classify as dark under 0.48f threshold", isDarkSurfaceRgb(midGray75))
        assertTrue(isDarkSurfaceRgb(midGray75.toInt()))

        // 0x7A = 122 -> 122/255 = 0.4784 (< 0.48 -> dark)
        assertTrue(isDarkSurfaceRgb(0xFF7A7A7AL))
        // 0x7B = 123 -> 123/255 = 0.4824 (>= 0.48 -> light)
        assertFalse(isDarkSurfaceRgb(0xFF7B7B7BL))
    }

    @Test
    fun dirtyHighBitsAndAlphaResidualRgbInputs_maskCleanlyToPureRgb() {
        // Upper 40 bits polluted with junk & zero alpha on pure white RGB
        val dirtyWhite = 0x1234560000FFFFFFL
        assertEquals(0xFFFFFFFFL, normalizeOpaqueRgbHex(dirtyWhite))
        assertEquals(1f, perceivedLuminance(dirtyWhite), 0.0001f)
        assertFalse(isDarkSurfaceRgb(dirtyWhite))

        // Semi-transparent black and negative signed Int/Long bit patterns
        val dirtyBlack = 0x7F000000L
        assertEquals(0xFF000000L, normalizeOpaqueRgbHex(dirtyBlack))
        assertEquals(0f, perceivedLuminance(dirtyBlack), 0.0001f)
        assertTrue(isDarkSurfaceRgb(dirtyBlack))

        // Negative Long (-1L has 0xFFFFFF in lower 24 bits)
        assertEquals(0xFFFFFFFFL, normalizeOpaqueRgbHex(-1L))
        assertEquals(1f, perceivedLuminance(-1L), 0.0001f)

        // Alpha clamping handles NaN, negative, and > 1f safely
        assertEquals(0x00112233L, withArgbAlpha(0xFF112233L, Float.NaN))
        assertEquals(0x00112233L, withArgbAlpha(0xFF112233L, -0.5f))
        assertEquals(0xFF112233L, withArgbAlpha(0xFF112233L, 2.5f))
    }

    @Test
    fun wcagContrastRatio_computesExactStandardRangeAndSymmetry() {
        assertEquals(21f, wcagContrastRatio(0xFFFFFFFFL, 0xFF000000L), 0.01f)
        assertEquals(21f, wcagContrastRatio(0xFF000000L, 0xFFFFFFFFL), 0.01f)
        assertEquals(1f, wcagContrastRatio(0xFF336699L, 0xFF336699L), 0.0001f)

        // Contrast ratio ignores alpha residue in high bits and is symmetric
        val ab = wcagContrastRatio(0x10141619L, 0x80FFFFFFL)
        val ba = wcagContrastRatio(0xFFFFFFFFL, 0xFF141619L)
        assertEquals(ba, ab, 0.0001f)
        assertTrue("Dark text on white must exceed WCAG AAA (7.0), got $ab", ab >= 15f)
    }
}
