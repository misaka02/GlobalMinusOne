package com.example.globalminusone.core.color

import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Single source of truth for RGB luminance, dark-surface polarity, and WCAG 2.1 contrast.
 * Unifies the historical 0.45f vs 0.48f split onto [DARK_SURFACE_LUMINANCE_THRESHOLD].
 */
const val DARK_SURFACE_LUMINANCE_THRESHOLD: Float = 0.48f
const val LIGHT_TEXT_CLASH_LUMINANCE_THRESHOLD: Float = 0.55f

/**
 * Returns `true` when [textArgb] lacks contrast against a surface of [isDarkSurface] polarity.
 * Uses [DARK_SURFACE_LUMINANCE_THRESHOLD] for dark surfaces and [LIGHT_TEXT_CLASH_LUMINANCE_THRESHOLD]
 * for light surfaces so every card, container, and preview shares one contrast boundary.
 */
fun isTextClashingSurface(textArgb: Long, isDarkSurface: Boolean): Boolean {
    val lum = perceivedLuminance(textArgb)
    return (isDarkSurface && lum < DARK_SURFACE_LUMINANCE_THRESHOLD) ||
        (!isDarkSurface && lum > LIGHT_TEXT_CLASH_LUMINANCE_THRESHOLD)
}

fun normalizeOpaqueRgbHex(hex: Long): Long = (hex and 0x00FFFFFFL) or 0xFF000000L

fun withArgbAlpha(rgbOrArgb: Long, alphaFraction: Float): Long {
    val safeAlpha = if (alphaFraction.isFinite()) alphaFraction.coerceIn(0f, 1f) else 0f
    val a = (safeAlpha * 255f).roundToInt().coerceIn(0, 255).toLong()
    return (a shl 24) or (rgbOrArgb and 0x00FFFFFFL)
}

/**
 * BT.601 perceived luminance in `[0f, 1f]`.
 * Masks out upper/alpha bits so dirty or non-opaque ARGB inputs always evaluate pure RGB channels.
 */
fun perceivedLuminance(argb: Long): Float {
    val r = ((argb ushr 16) and 0xFFL) / 255f
    val g = ((argb ushr 8) and 0xFFL) / 255f
    val b = (argb and 0xFFL) / 255f
    return 0.299f * r + 0.587f * g + 0.114f * b
}

fun perceivedLuminance(argb: Int): Float = perceivedLuminance(argb.toLong() and 0xFFFFFFFFL)

fun isDarkSurfaceRgb(argb: Long): Boolean = perceivedLuminance(argb) < DARK_SURFACE_LUMINANCE_THRESHOLD

fun isDarkSurfaceRgb(argb: Int): Boolean = perceivedLuminance(argb) < DARK_SURFACE_LUMINANCE_THRESHOLD

/** WCAG 2.1 linearized sRGB relative luminance in `[0f, 1f]`. */
fun wcagRelativeLuminance(argb: Long): Float {
    val r = linearizeSrgbChannel(((argb ushr 16) and 0xFFL) / 255.0)
    val g = linearizeSrgbChannel(((argb ushr 8) and 0xFFL) / 255.0)
    val b = linearizeSrgbChannel((argb and 0xFFL) / 255.0)
    return (0.2126 * r + 0.7152 * g + 0.0722 * b).toFloat()
}

fun wcagRelativeLuminance(argb: Int): Float = wcagRelativeLuminance(argb.toLong() and 0xFFFFFFFFL)

/** WCAG 2.1 contrast ratio in `[1f, 21f]` between two opaque RGB colors. */
fun wcagContrastRatio(fgArgb: Long, bgArgb: Long): Float {
    val l1 = wcagRelativeLuminance(fgArgb)
    val l2 = wcagRelativeLuminance(bgArgb)
    val lighter = maxOf(l1, l2)
    val darker = minOf(l1, l2)
    return (lighter + 0.05f) / (darker + 0.05f)
}

fun wcagContrastRatio(fgArgb: Int, bgArgb: Int): Float =
    wcagContrastRatio(fgArgb.toLong() and 0xFFFFFFFFL, bgArgb.toLong() and 0xFFFFFFFFL)

/**
 * Picks whichever of [lightArgb] or [darkArgb] yields the higher WCAG 2.1 contrast ratio
 * against [backgroundArgb]. Ties favor [lightArgb] so mid-tone brand accents stay crisp.
 */
fun contrastForegroundArgb(
    backgroundArgb: Long,
    lightArgb: Long = 0xFFFFFFFFL,
    darkArgb: Long = 0xFF141619L
): Long {
    val bg = normalizeOpaqueRgbHex(backgroundArgb)
    val light = normalizeOpaqueRgbHex(lightArgb)
    val dark = normalizeOpaqueRgbHex(darkArgb)
    return if (wcagContrastRatio(light, bg) >= wcagContrastRatio(dark, bg)) light else dark
}

fun contrastForegroundArgb(
    backgroundArgb: Int,
    lightArgb: Long = 0xFFFFFFFFL,
    darkArgb: Long = 0xFF141619L
): Long = contrastForegroundArgb(backgroundArgb.toLong() and 0xFFFFFFFFL, lightArgb, darkArgb)

private fun linearizeSrgbChannel(channel: Double): Double =
    if (channel <= 0.03928) channel / 12.92 else ((channel + 0.055) / 1.055).pow(2.4)
