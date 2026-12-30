package com.example.globalminusone.data.state

import com.example.globalminusone.data.OverlayLayerStatus
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.data.policy.MeasuredPanelLayoutMetrics
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Read-only view of Domain 3 runtime overlay telemetry.
 * Written exclusively by `OverlayService` (or its coordinators) and observed read-only across UI/settings.
 */
interface OverlayRuntimeStateReader {
    val overlayLayerStatus: StateFlow<OverlayLayerStatus>
    val currentForegroundPackage: StateFlow<String>
    val isOverlayServiceRunning: StateFlow<Boolean>
    val isPanelExpanded: StateFlow<Boolean>
    val panelCloseGeneration: StateFlow<Long>

    fun currentMeasuredPanelLayoutMetrics(): MeasuredPanelLayoutMetrics
}

/**
 * Mutable owner store for Domain 3 runtime overlay window telemetry and transient layout metrics.
 * Never persisted to `state_json_v5`; cleanly separated from persisted configuration and edit drafts.
 */
class OverlayRuntimeStateStore(
    initialWidthDp: Float = 320f,
    initialWidthPercent: Int = 70,
    initialFontScale: Float = 1f
) : OverlayRuntimeStateReader {
    private val _overlayLayerStatus = MutableStateFlow(OverlayLayerStatus())
    override val overlayLayerStatus: StateFlow<OverlayLayerStatus> = _overlayLayerStatus.asStateFlow()

    private val _currentForegroundPackage = MutableStateFlow("")
    override val currentForegroundPackage: StateFlow<String> = _currentForegroundPackage.asStateFlow()

    private val _isOverlayServiceRunning = MutableStateFlow(false)
    override val isOverlayServiceRunning: StateFlow<Boolean> = _isOverlayServiceRunning.asStateFlow()

    private val _isPanelExpanded = MutableStateFlow(false)
    override val isPanelExpanded: StateFlow<Boolean> = _isPanelExpanded.asStateFlow()

    private val _panelCloseGeneration = MutableStateFlow(0L)
    override val panelCloseGeneration: StateFlow<Long> = _panelCloseGeneration.asStateFlow()

    @Volatile
    private var measuredPanelWidthDp: Float = initialWidthDp.takeIf { it.isFinite() && it > 0f } ?: 320f

    @Volatile
    private var measuredPanelWidthPercent: Int = initialWidthPercent.coerceAtLeast(1)

    @Volatile
    private var measuredFontScale: Float = initialFontScale.takeIf { it.isFinite() && it > 0f } ?: 1f

    fun setOverlayServiceRunning(running: Boolean) {
        _isOverlayServiceRunning.value = running
    }

    fun setPanelExpanded(expanded: Boolean) {
        _isPanelExpanded.value = expanded
        if (!expanded) {
            _panelCloseGeneration.update { it + 1L }
        }
    }

    fun updateForegroundPackage(packageName: String) {
        _currentForegroundPackage.value = packageName
    }

    fun updateOverlayLayerStatus(status: OverlayLayerStatus) {
        _overlayLayerStatus.value = status
        status.lastError?.takeIf { it.isNotBlank() }?.let {
            AppRuntimeLogStore.warn(RuntimeLogCategory.OVERLAY, "LAYER_FALLBACK", it)
        }
    }

    fun updatePanelLayoutMetrics(widthDp: Float, fontScale: Float, panelWidthPercent: Int) {
        if (widthDp.isFinite() && widthDp > 0f) {
            measuredPanelWidthDp = widthDp
            measuredPanelWidthPercent = panelWidthPercent.coerceAtLeast(1)
        }
        if (fontScale.isFinite() && fontScale > 0f) {
            measuredFontScale = fontScale
        }
    }

    override fun currentMeasuredPanelLayoutMetrics(): MeasuredPanelLayoutMetrics =
        MeasuredPanelLayoutMetrics(
            widthDp = measuredPanelWidthDp,
            fontScale = measuredFontScale,
            widthPercent = measuredPanelWidthPercent
        )

    fun estimatedPageGridWidthDp(currentPanelWidthPercent: Int): Float =
        (measuredPanelWidthDp * currentPanelWidthPercent.coerceAtLeast(1) / measuredPanelWidthPercent - 20f)
            .coerceAtLeast(64f)
}
