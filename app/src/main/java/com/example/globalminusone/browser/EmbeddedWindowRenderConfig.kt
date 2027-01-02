package com.example.globalminusone.browser

import android.content.SharedPreferences
import com.example.globalminusone.core.async.runCatchingCancellable

/**
 * Rendering backend for standalone floating `小窗` output:
 * - [TEXTURE_VIEW]: Default in-hierarchy hardware-accelerated `TextureView` path — avoids
 *   `SurfaceView` punch-hole `SurfaceControl` creation/destruction in `TYPE_APPLICATION_OVERLAY`
 *   windows (preventing SurfaceFlinger HWC layer switches and LTPO fullscreen flicker) while
 *   natively preserving window alpha, rounded outline clipping, and matrix zoom/pan.
 * - [SURFACE_VIEW]: Optional experimental zero-copy hardware `SurfaceView` fed directly into
 *   `VirtualDisplay`; automatically yields to [TEXTURE_VIEW] whenever content zoom > 100% or
 *   window opacity < 100%.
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
    val surfaceMode: EmbeddedRenderSurfaceMode = DEFAULT_SURFACE_MODE,
    val renderScale: Float = DEFAULT_RENDER_SCALE,
    val windowAlpha: Float = DEFAULT_WINDOW_ALPHA
) {
    fun sanitized(): EmbeddedWindowRenderConfig = EmbeddedWindowRenderConfig(
        surfaceMode = surfaceMode,
        renderScale = sanitizeRenderScale(renderScale),
        windowAlpha = sanitizeWindowAlpha(windowAlpha)
    )

    /**
     * `SurfaceView` does not support in-place matrix zoom/pan without overflowing parent bounds
     * and can produce punch-hole / compositing artifacts when translucent (`windowAlpha < 1f`);
     * transparently fall back to [EmbeddedRenderSurfaceMode.TEXTURE_VIEW] in both cases.
     */
    fun effectiveSurfaceMode(contentZoom: Float): EmbeddedRenderSurfaceMode {
        val safeZoom = contentZoom.takeIf { it.isFinite() } ?: 1f
        val safeAlpha = sanitizeWindowAlpha(windowAlpha)
        return if (safeZoom > ZOOM_COMPAT_THRESHOLD || safeAlpha < OPAQUE_ALPHA_THRESHOLD) {
            EmbeddedRenderSurfaceMode.TEXTURE_VIEW
        } else {
            surfaceMode
        }
    }

    companion object {
        val DEFAULT_SURFACE_MODE = EmbeddedRenderSurfaceMode.TEXTURE_VIEW
        const val MIN_RENDER_SCALE = 0.50f
        const val MAX_RENDER_SCALE = 1.00f
        const val DEFAULT_RENDER_SCALE = 0.75f
        const val MIN_WINDOW_ALPHA = 0.45f
        const val MAX_WINDOW_ALPHA = 1.00f
        const val DEFAULT_WINDOW_ALPHA = 1.00f
        private const val ZOOM_COMPAT_THRESHOLD = 1.001f
        private const val OPAQUE_ALPHA_THRESHOLD = 0.999f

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
            val rawMode = parts.getOrNull(0)?.trim()
            val mode = EmbeddedRenderSurfaceMode.entries.firstOrNull { it.name.equals(rawMode, ignoreCase = true) }
                ?: DEFAULT_SURFACE_MODE
            val scale = parts.getOrNull(1)?.trim()?.toFloatOrNull()?.let(::sanitizeRenderScale)
                ?: DEFAULT_RENDER_SCALE
            val alpha = parts.getOrNull(2)?.trim()?.toFloatOrNull()?.let(::sanitizeWindowAlpha)
                ?: DEFAULT_WINDOW_ALPHA
            return EmbeddedWindowRenderConfig(mode, scale, alpha)
        }
    }
}

internal class EmbeddedWindowRenderConfigStore(private val prefs: SharedPreferences?) {
    private val lock = Any()
    @Volatile
    private var cached: EmbeddedWindowRenderConfig? = null

    fun load(): EmbeddedWindowRenderConfig = synchronized(lock) {
        cached?.let { return it }
        val v2Raw = runCatchingCancellable { prefs?.getString(KEY_RENDER_CONFIG_V2, null) }.getOrNull()
        val resolved = if (!v2Raw.isNullOrBlank()) {
            EmbeddedWindowRenderConfig.decode(v2Raw)
        } else {
            val v1Raw = runCatchingCancellable { prefs?.getString(KEY_RENDER_CONFIG_V1, null) }.getOrNull()
            if (!v1Raw.isNullOrBlank()) {
                // Migrate v3.0.3 configs preserving scale/opacity while resetting the old
                // implicit SURFACE_VIEW default back to flicker-free TEXTURE_VIEW.
                val migrated = EmbeddedWindowRenderConfig.decode(v1Raw).copy(
                    surfaceMode = EmbeddedWindowRenderConfig.DEFAULT_SURFACE_MODE
                )
                persistLocked(migrated)
                migrated
            } else {
                EmbeddedWindowRenderConfig()
            }
        }
        cached = resolved
        resolved
    }

    fun save(config: EmbeddedWindowRenderConfig): EmbeddedWindowRenderConfig = synchronized(lock) {
        val safe = config.sanitized()
        if (cached == safe) return safe
        cached = safe
        persistLocked(safe)
        safe
    }

    private fun persistLocked(safe: EmbeddedWindowRenderConfig) {
        runCatchingCancellable {
            prefs?.edit()?.putString(KEY_RENDER_CONFIG_V2, EmbeddedWindowRenderConfig.encode(safe))?.apply()
        }
    }

    companion object {
        private const val KEY_RENDER_CONFIG_V1 = "embedded_render_config_v1"
        private const val KEY_RENDER_CONFIG_V2 = "embedded_render_config_v2"
    }
}
