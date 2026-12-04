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
        activePackage = pkg
        if (volumeTarget in 0..100) {
            if (savedVolume == null) savedVolume = readVolume()?.takeIf { it in 0..100 }
            writeVolume(volumeTarget)
        } else {
            savedVolume?.let { prior ->
                if (writeVolume(prior)) savedVolume = null
            }
        }
        if (brightnessTarget in 0..100) {
            if (savedBrightness == null) savedBrightness = readBrightness()?.takeIf { it in 0..100 }
            writeBrightness(brightnessTarget)
        } else {
            savedBrightness?.let { prior ->
                if (writeBrightness(prior)) savedBrightness = null
            }
        }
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
