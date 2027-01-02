package com.example.globalminusone.browser

import android.content.SharedPreferences
import com.example.globalminusone.core.async.runCatchingCancellable

/**
 * Rendering backend for standalone floating `小窗` output:
 * - [SURFACE_VIEW]: Zero-copy hardware `SurfaceView` fed directly into `VirtualDisplay` (lower frame
 *   latency & GPU overhead on 90/120Hz displays); automatically yields to [TEXTURE_VIEW] while
 *   content zoom > 100% so matrix zoom/pan stays intact.
 * - [TEXTURE_VIEW]: In-hierarchy `TextureView` compatibility path supporting arbitrary matrix transforms.
 */
enum class EmbeddedRenderSurfaceMode {
    SURFACE_VIEW,
    TEXTURE_VIEW
}

/**
 * User-configurable experimental small-window rendering & presentation preferences stored in
 * `AppPrefs.EMBEDDED_APP_WINDOW` (`BACKUP_NON_SECRET`, zero impact on `state_json_v5`).
 */
data class EmbeddedWindowRenderConfig(
    val surfaceMode: EmbeddedRenderSurfaceMode = EmbeddedRenderSurfaceMode.SURFACE_VIEW,
    val renderScale: Float = DEFAULT_RENDER_SCALE,
    val windowAlpha: Float = DEFAULT_WINDOW_ALPHA
) {
    fun sanitized(): EmbeddedWindowRenderConfig = EmbeddedWindowRenderConfig(
        surfaceMode = surfaceMode,
        renderScale = sanitizeRenderScale(renderScale),
        windowAlpha = sanitizeWindowAlpha(windowAlpha)
    )

    /**
     * `SurfaceView` does not support in-place matrix zoom/pan without overflowing parent bounds;
     * transparently fall back to [EmbeddedRenderSurfaceMode.TEXTURE_VIEW] whenever zoomed in.
     */
    fun effectiveSurfaceMode(contentZoom: Float): EmbeddedRenderSurfaceMode {
        val safeZoom = contentZoom.takeIf { it.isFinite() } ?: 1f
        return if (safeZoom > ZOOM_COMPAT_THRESHOLD) EmbeddedRenderSurfaceMode.TEXTURE_VIEW else surfaceMode
    }

    companion object {
        const val MIN_RENDER_SCALE = 0.50f
        const val MAX_RENDER_SCALE = 1.00f
        const val DEFAULT_RENDER_SCALE = 0.75f
        const val MIN_WINDOW_ALPHA = 0.45f
        const val MAX_WINDOW_ALPHA = 1.00f
        const val DEFAULT_WINDOW_ALPHA = 1.00f
        private const val ZOOM_COMPAT_THRESHOLD = 1.001f

        val RENDER_SCALE_PRESETS = floatArrayOf(0.60f, 0.75f, 1.00f)
        val WINDOW_ALPHA_PRESETS = floatArrayOf(0.55f, 0.70f, 0.85f, 1.00f)

        fun sanitizeRenderScale(value: Float): Float =
            value.takeIf { it.isFinite() }?.coerceIn(MIN_RENDER_SCALE, MAX_RENDER_SCALE) ?: DEFAULT_RENDER_SCALE

        fun sanitizeWindowAlpha(value: Float): Float =
            value.takeIf { it.isFinite() }?.coerceIn(MIN_WINDOW_ALPHA, MAX_WINDOW_ALPHA) ?: DEFAULT_WINDOW_ALPHA

        fun encode(config: EmbeddedWindowRenderConfig): String {
            val safe = config.sanitized()
            return "${safe.surfaceMode.name},${safe.renderScale},${safe.windowAlpha}"
        }

        fun decode(raw: String?): EmbeddedWindowRenderConfig {
            if (raw.isNullOrBlank()) return EmbeddedWindowRenderConfig()
            val parts = raw.split(',')
            val mode = EmbeddedRenderSurfaceMode.entries.firstOrNull { it.name == parts.getOrNull(0)?.trim() }
                ?: EmbeddedRenderSurfaceMode.SURFACE_VIEW
            val scale = parts.getOrNull(1)?.trim()?.toFloatOrNull()?.let(::sanitizeRenderScale)
                ?: DEFAULT_RENDER_SCALE
            val alpha = parts.getOrNull(2)?.trim()?.toFloatOrNull()?.let(::sanitizeWindowAlpha)
                ?: DEFAULT_WINDOW_ALPHA
            return EmbeddedWindowRenderConfig(mode, scale, alpha)
        }
    }
}

internal class EmbeddedWindowRenderConfigStore(private val prefs: SharedPreferences?) {
    @Volatile
    private var cached: EmbeddedWindowRenderConfig? = null

    fun load(): EmbeddedWindowRenderConfig {
        cached?.let { return it }
        val raw = runCatchingCancellable { prefs?.getString(KEY_RENDER_CONFIG, null) }.getOrNull()
        return EmbeddedWindowRenderConfig.decode(raw).also { cached = it }
    }

    fun save(config: EmbeddedWindowRenderConfig): EmbeddedWindowRenderConfig {
        val safe = config.sanitized()
        cached = safe
        runCatchingCancellable {
            prefs?.edit()?.putString(KEY_RENDER_CONFIG, EmbeddedWindowRenderConfig.encode(safe))?.apply()
        }
        return safe
    }

    companion object {
        private const val KEY_RENDER_CONFIG = "embedded_render_config_v1"
    }
}
