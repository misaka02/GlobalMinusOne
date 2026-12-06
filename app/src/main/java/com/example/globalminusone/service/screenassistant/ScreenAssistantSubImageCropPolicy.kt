package com.example.globalminusone.service.screenassistant

import com.example.globalminusone.screenassistant.ExtractedSubImageCandidate

internal object ScreenAssistantSubImageCropPolicy {
    internal data class ResolvedSubImageCrop(
        val index: Int,
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int
    )

    fun resolve(
        candidates: List<ExtractedSubImageCandidate>,
        candidateId: String?,
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
        bitmapWidth: Int,
        bitmapHeight: Int
    ): ResolvedSubImageCrop? {
        if (candidateId.isNullOrBlank() || bitmapWidth < 2 || bitmapHeight < 2) return null
        val idx = candidates.indexOfFirst { it.id == candidateId }
        if (idx < 0) return null
        val cl = left.coerceIn(0, bitmapWidth - 2)
        val ct = top.coerceIn(0, bitmapHeight - 2)
        val cr = right.coerceIn(cl + 2, bitmapWidth)
        val cb = bottom.coerceIn(ct + 2, bitmapHeight)
        return ResolvedSubImageCrop(index = idx, left = cl, top = ct, right = cr, bottom = cb)
    }
}
