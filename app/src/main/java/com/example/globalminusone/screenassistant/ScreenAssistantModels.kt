package com.example.globalminusone.screenassistant

import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round
import kotlin.math.sqrt

data class TextCharSpan(
    val startIndex: Int,
    val endIndex: Int,
    val leftPx: Int,
    val topPx: Int,
    val rightPx: Int,
    val bottomPx: Int
)

data class ScreenTextBlock(
    val id: String,
    val text: String,
    val leftPx: Int,
    val topPx: Int,
    val rightPx: Int,
    val bottomPx: Int,
    val translatedText: String? = null,
    val bgColorArgb: Int = 0xEE1F2329.toInt(),
    val textColorArgb: Int = 0xFFFFFFFF.toInt(),
    val sourceTag: String = "",
    val bgBottomColorArgb: Int = bgColorArgb,
    val uniformBg: Boolean = true,
    val renderLeftPx: Int = leftPx,
    val renderTopPx: Int = topPx,
    val renderRightPx: Int = rightPx,
    val renderBottomPx: Int = bottomPx,
    val charSpans: List<TextCharSpan> = emptyList(),
    val isBoldHint: Boolean = false,
    val alignmentHint: Int = 0,
    val inkHeightPx: Int = 0,
    val sourceLineCount: Int = 1,
    val isDirectRenderedText: Boolean = false
) {
    val widthPx: Int get() = (rightPx - leftPx).coerceAtLeast(1)
    val heightPx: Int get() = (bottomPx - topPx).coerceAtLeast(1)
}

data class ExtractedSubImageCandidate(
    val id: String,
    val leftPx: Int,
    val topPx: Int,
    val rightPx: Int,
    val bottomPx: Int,
    val sourceTag: String,
    val confidence: Float = 0.8f
) {
    val widthPx: Int get() = (rightPx - leftPx).coerceAtLeast(1)
    val heightPx: Int get() = (bottomPx - topPx).coerceAtLeast(1)
    val areaPx: Long get() = widthPx.toLong() * heightPx.toLong()
}

data class LexiconEntry(val source: String, val target: String)

data class BreenoCandidateTarget(val packageName: String, val className: String?, val label: String)

internal object OcrExtensionGeometry {
    data class ScaledRect(val left: Int, val top: Int, val right: Int, val bottom: Int)

    fun computeScaledDimensions(
        width: Int,
        height: Int,
        maxDimension: Int = 3200,
        maxPixels: Long = 8_000_000L
    ): Pair<Int, Int> {
        if (width <= 0 || height <= 0) return 1 to 1
        val cap = maxDimension.coerceAtLeast(1)
        val dimScale = min(1.0, cap.toDouble() / max(width, height))
        val pixels = width.toDouble() * height
        val pxCap = maxPixels.coerceAtLeast(1L)
        val pxScale = if (pixels > pxCap) sqrt(pxCap / pixels) else 1.0
        val scale = min(dimScale, pxScale)
        return if (scale >= 1.0) {
            width to height
        } else {
            floor(width * scale).toInt().coerceIn(1, cap) to floor(height * scale).toInt().coerceIn(1, cap)
        }
    }

    fun rescaleRect(
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
        sourceWidth: Int,
        sourceHeight: Int,
        targetWidth: Int,
        targetHeight: Int
    ): ScaledRect? {
        if (sourceWidth <= 0 || sourceHeight <= 0 || targetWidth <= 0 || targetHeight <= 0) {
            return null
        }
        if (right <= left || bottom <= top) {
            return null
        }
        val cl = left.coerceIn(0, sourceWidth)
        val ct = top.coerceIn(0, sourceHeight)
        val cr = right.coerceIn(0, sourceWidth)
        val cb = bottom.coerceIn(0, sourceHeight)
        if (cr <= cl || cb <= ct) return null
        val rl = round(cl.toDouble() * targetWidth / sourceWidth).toInt().coerceIn(0, targetWidth)
        val rt = round(ct.toDouble() * targetHeight / sourceHeight).toInt().coerceIn(0, targetHeight)
        val rr = round(cr.toDouble() * targetWidth / sourceWidth).toInt().coerceIn(0, targetWidth)
        val rb = round(cb.toDouble() * targetHeight / sourceHeight).toInt().coerceIn(0, targetHeight)
        return if (rr <= rl || rb <= rt) null else ScaledRect(rl, rt, rr, rb)
    }
}
