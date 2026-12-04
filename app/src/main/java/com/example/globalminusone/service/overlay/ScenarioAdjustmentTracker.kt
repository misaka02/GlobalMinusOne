package com.example.globalminusone.service.overlay

/**
 * Tracks temporary volume and brightness overrides applied by scenario rules and
 * restores each dimension individually when switching to a rule that no longer controls it.
 */
internal class ScenarioAdjustmentTracker {
    var activePackage: String? = null
        private set
    private var savedVolume: Int? = null
    private var savedBrightness: Int? = null

    @Suppress("LongParameterList")
    fun apply(
        pkg: String,
        volumeTarget: Int,
        brightnessTarget: Int,
        readVolume: () -> Int?,
        writeVolume: (Int) -> Boolean,
        readBrightness: () -> Int?,
        writeBrightness: (Int) -> Boolean
    ) {
        savedVolume = applyDimension(volumeTarget, savedVolume, readVolume, writeVolume)
        savedBrightness = applyDimension(brightnessTarget, savedBrightness, readBrightness, writeBrightness)
        activePackage = if (savedVolume != null || savedBrightness != null) pkg else null
    }

    private fun applyDimension(
        target: Int,
        saved: Int?,
        read: () -> Int?,
        write: (Int) -> Boolean
    ): Int? {
        if (target !in 0..100) {
            return if (saved != null && write(saved)) null else saved
        }
        if (saved != null) {
            write(target)
            return saved
        }
        val prior = read()?.takeIf { it in 0..100 } ?: return null
        return if (write(target)) prior else null
    }

    fun restoreAll(
        writeVolume: (Int) -> Boolean,
        writeBrightness: (Int) -> Boolean
    ) {
        val vol = savedVolume?.takeIf { it in 0..100 }
        if (vol == null || writeVolume(vol)) savedVolume = null
        val bri = savedBrightness?.takeIf { it in 0..100 }
        if (bri == null || writeBrightness(bri)) savedBrightness = null
        if (savedVolume == null && savedBrightness == null) activePackage = null
    }
}
