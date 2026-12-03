package com.example.globalminusone.data.agent

internal data class AiWindowGeometryState(
    val widthFraction: Float = 0.92f,
    val heightFraction: Float = 0.78f,
    val xFraction: Float = 0.04f,
    val yFraction: Float = 0.11f,
    val isExpanded: Boolean = false
)

internal object AiWindowGeometryPolicy {
    val DEFAULT = AiWindowGeometryState()
    val EXPANDED = AiWindowGeometryState(
        widthFraction = 0.96f,
        heightFraction = 0.88f,
        xFraction = 0.02f,
        yFraction = 0.06f,
        isExpanded = true
    )

    fun clamp(state: AiWindowGeometryState): AiWindowGeometryState {
        val w = finiteOr(state.widthFraction, DEFAULT.widthFraction).coerceIn(0.45f, 1f)
        val h = finiteOr(state.heightFraction, DEFAULT.heightFraction).coerceIn(0.35f, 0.95f)
        val x = finiteOr(state.xFraction, DEFAULT.xFraction).coerceIn(0f, (1f - w).coerceAtLeast(0f))
        val y = finiteOr(state.yFraction, DEFAULT.yFraction).coerceIn(0f, (1f - h).coerceAtLeast(0f))
        return AiWindowGeometryState(
            widthFraction = w,
            heightFraction = h,
            xFraction = x,
            yFraction = y,
            isExpanded = state.isExpanded
        )
    }

    private fun finiteOr(v: Float, fallback: Float): Float = if (v.isFinite()) v else fallback
}
