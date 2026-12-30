package com.example.globalminusone.ui.panel.layout

import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TransformOrigin
import com.example.globalminusone.data.PageTransition
import kotlin.math.abs

internal class PageTransitionSpec(
    val translationX: Float = 0f,
    val translationY: Float = 0f,
    val scaleX: Float = 1f,
    val scaleY: Float = 1f,
    val alpha: Float = 1f,
    val rotationX: Float = 0f,
    val rotationY: Float = 0f,
    val rotationZ: Float = 0f,
    val pivotFractionX: Float = 0.5f,
    val pivotFractionY: Float = 0.5f,
    val cameraDistance: Float
)

internal fun computePageTransitionSpec(
    transition: PageTransition,
    pageOffset: Float,
    width: Float,
    height: Float,
    density: Float,
    isRtl: Boolean = false
): PageTransitionSpec {
    val safeDensity = density.takeIf { it.isFinite() && it > 0f } ?: 1f
    val safeOffset = if (pageOffset.isFinite()) pageOffset else 0f
    val safeWidth = width.takeIf { it.isFinite() && it >= 0f } ?: 0f
    val safeHeight = height.takeIf { it.isFinite() && it >= 0f } ?: 0f
    val defaultCamera = 8f * safeDensity.coerceAtLeast(1f)
    val perspectiveCamera = 16f * safeDensity.coerceAtLeast(1f)
    val absOffset = abs(safeOffset)
    val clampedOffset = safeOffset.coerceIn(-1f, 1f)
    val base = when (transition) {
        PageTransition.TRANSLATION -> PageTransitionSpec(
            alpha = 1f,
            cameraDistance = defaultCamera
        )
        PageTransition.STACK -> PageTransitionSpec(
            translationX = if (safeOffset > 0f) safeOffset * safeWidth else 0f,
            alpha = if (safeOffset > 0f) (1f - safeOffset).coerceIn(0f, 1f) else 1f,
            cameraDistance = defaultCamera
        )
        PageTransition.STACK_SCALE -> {
            val scale = if (safeOffset > 0f) (1f - 0.16f * safeOffset).coerceIn(0.84f, 1f) else 1f
            PageTransitionSpec(
                translationX = if (safeOffset > 0f) safeOffset * safeWidth else 0f,
                scaleX = scale,
                scaleY = scale,
                alpha = if (safeOffset > 0f) (1f - safeOffset).coerceIn(0f, 1f) else 1f,
                cameraDistance = defaultCamera
            )
        }
        PageTransition.SCALE -> {
            val scale = (1f - 0.22f * absOffset).coerceIn(0.78f, 1f)
            PageTransitionSpec(
                scaleX = scale,
                scaleY = scale,
                alpha = if (absOffset >= 1f) 0f else (1f - 0.35f * absOffset).coerceIn(0.45f, 1f),
                cameraDistance = defaultCamera
            )
        }
        PageTransition.PAGE -> if (safeOffset > 0f) {
            PageTransitionSpec(
                translationX = safeOffset * safeWidth,
                pivotFractionX = 0f,
                pivotFractionY = 0.5f,
                rotationY = (-65f * safeOffset).coerceIn(-65f, 0f),
                alpha = (1f - safeOffset).coerceIn(0f, 1f),
                cameraDistance = perspectiveCamera
            )
        } else {
            PageTransitionSpec(cameraDistance = perspectiveCamera)
        }
        PageTransition.TURN_TABLE -> PageTransitionSpec(
            rotationZ = -22f * clampedOffset,
            pivotFractionX = 0.5f,
            pivotFractionY = 1.6f,
            alpha = if (absOffset >= 1f) 0f else (1f - 0.35f * absOffset).coerceIn(0.45f, 1f),
            cameraDistance = defaultCamera
        )
        PageTransition.ROTATION -> PageTransitionSpec(
            rotationY = -45f * clampedOffset,
            alpha = if (absOffset >= 1f) 0f else (1f - 0.3f * absOffset).coerceIn(0.5f, 1f),
            cameraDistance = perspectiveCamera
        )
        PageTransition.COMPRESS -> PageTransitionSpec(
            scaleX = (1f - 0.4f * absOffset).coerceIn(0.6f, 1f),
            alpha = if (absOffset >= 1f) 0f else (1f - 0.3f * absOffset).coerceIn(0.5f, 1f),
            cameraDistance = defaultCamera
        )
        PageTransition.UP -> PageTransitionSpec(
            translationY = -safeOffset * safeHeight * 0.45f,
            alpha = (1f - absOffset).coerceIn(0f, 1f),
            cameraDistance = defaultCamera
        )
        PageTransition.DOWN -> PageTransitionSpec(
            translationY = safeOffset * safeHeight * 0.45f,
            alpha = (1f - absOffset).coerceIn(0f, 1f),
            cameraDistance = defaultCamera
        )
        PageTransition.OUT_CUBE -> PageTransitionSpec(
            pivotFractionX = if (safeOffset > 0f) 1f else 0f,
            pivotFractionY = 0.5f,
            rotationY = -90f * clampedOffset,
            alpha = if (absOffset >= 1f) 0f else (1f - 0.35f * absOffset).coerceIn(0f, 1f),
            cameraDistance = perspectiveCamera
        )
        PageTransition.IN_CUBE -> PageTransitionSpec(
            pivotFractionX = if (safeOffset > 0f) 1f else 0f,
            pivotFractionY = 0.5f,
            rotationY = 90f * clampedOffset,
            alpha = if (absOffset >= 1f) 0f else (1f - 0.35f * absOffset).coerceIn(0f, 1f),
            cameraDistance = perspectiveCamera
        )
    }
    if (!isRtl) return base
    return PageTransitionSpec(
        translationX = -base.translationX,
        translationY = base.translationY,
        scaleX = base.scaleX,
        scaleY = base.scaleY,
        alpha = base.alpha,
        rotationX = base.rotationX,
        rotationY = -base.rotationY,
        rotationZ = -base.rotationZ,
        pivotFractionX = 1f - base.pivotFractionX,
        pivotFractionY = base.pivotFractionY,
        cameraDistance = base.cameraDistance
    )
}

internal fun resolveTransitionCompositingStrategy(alpha: Float): CompositingStrategy =
    if (alpha.isFinite() && alpha < 0.999f) CompositingStrategy.ModulateAlpha else CompositingStrategy.Auto

fun androidx.compose.ui.graphics.GraphicsLayerScope.applyPageTransitionAnimation(
    transition: PageTransition,
    pageOffset: Float,
    width: Float,
    height: Float,
    density: Float,
    isRtl: Boolean = false
) {
    val safeOffset = if (pageOffset.isFinite()) pageOffset else 0f
    if (transition == PageTransition.TRANSLATION || abs(safeOffset) < 0.0005f) {
        translationX = 0f
        translationY = 0f
        scaleX = 1f
        scaleY = 1f
        alpha = 1f
        rotationX = 0f
        rotationY = 0f
        rotationZ = 0f
        transformOrigin = TransformOrigin.Center
        clip = false
        compositingStrategy = CompositingStrategy.Auto
        return
    }
    val spec = computePageTransitionSpec(transition, pageOffset, width, height, density, isRtl = isRtl)
    translationX = spec.translationX
    translationY = spec.translationY
    scaleX = spec.scaleX
    scaleY = spec.scaleY
    alpha = spec.alpha
    rotationX = spec.rotationX
    rotationY = spec.rotationY
    rotationZ = spec.rotationZ
    cameraDistance = spec.cameraDistance
    transformOrigin = TransformOrigin(spec.pivotFractionX, spec.pivotFractionY)
    clip = true
    compositingStrategy = resolveTransitionCompositingStrategy(spec.alpha)
}
