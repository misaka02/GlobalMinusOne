package com.example.globalminusone.service.overlay

import android.content.Context

internal data class ScenarioDimensionOwnership(
    val baseline: Int,
    val lastApplied: Int,
    val lastRequested: Int = lastApplied
)

internal data class ScenarioPendingRestore(
    val volume: ScenarioDimensionOwnership? = null,
    val brightness: ScenarioDimensionOwnership? = null
)

internal interface ScenarioRestorePersistence {
    fun save(snapshot: ScenarioPendingRestore)
    fun load(): ScenarioPendingRestore?
    fun clear()
}

internal class SharedPreferencesScenarioRestorePersistence(
    context: Context
) : ScenarioRestorePersistence {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun save(snapshot: ScenarioPendingRestore) {
        if (snapshot.volume == null && snapshot.brightness == null) {
            clear()
            return
        }
        prefs.edit().apply {
            putInt(KEY_VOL_BASE, snapshot.volume?.baseline ?: UNSET)
            putInt(KEY_VOL_APPLIED, snapshot.volume?.lastApplied ?: UNSET)
            putInt(KEY_BRI_BASE, snapshot.brightness?.baseline ?: UNSET)
            putInt(KEY_BRI_APPLIED, snapshot.brightness?.lastApplied ?: UNSET)
            apply()
        }
    }

    override fun load(): ScenarioPendingRestore? {
        val vol = readDimension(KEY_VOL_BASE, KEY_VOL_APPLIED)
        val bri = readDimension(KEY_BRI_BASE, KEY_BRI_APPLIED)
        return if (vol == null && bri == null) null else ScenarioPendingRestore(vol, bri)
    }

    override fun clear() {
        prefs.edit().clear().apply()
    }

    private fun readDimension(baseKey: String, appliedKey: String): ScenarioDimensionOwnership? {
        val base = prefs.getInt(baseKey, UNSET)
        val applied = prefs.getInt(appliedKey, UNSET)
        return if (base in 0..100 && applied in 0..100) {
            ScenarioDimensionOwnership(baseline = base, lastApplied = applied)
        } else {
            null
        }
    }

    private companion object {
        const val PREFS_NAME = "scenario_pending_restore"
        const val KEY_VOL_BASE = "vol_base"
        const val KEY_VOL_APPLIED = "vol_applied"
        const val KEY_BRI_BASE = "bri_base"
        const val KEY_BRI_APPLIED = "bri_applied"
        const val UNSET = -1
    }
}

/**
 * Tracks temporary volume and brightness overrides owned by scenario rules.
 * Preserves subsequent manual user changes upon rule exit and persists pending
 * restores across service restarts when a restore write fails.
 */
internal class ScenarioAdjustmentTracker(
    private val persistence: ScenarioRestorePersistence? = null
) {
    var activePackage: String? = null
        private set
    var lastRestoreFailed: Boolean = false
        private set

    private var ownedVolume: ScenarioDimensionOwnership? = null
    private var ownedBrightness: ScenarioDimensionOwnership? = null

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
        val volOutcome = applyDimension(volumeTarget, ownedVolume, readVolume, writeVolume)
        val briOutcome = applyDimension(brightnessTarget, ownedBrightness, readBrightness, writeBrightness)
        ownedVolume = volOutcome.first
        ownedBrightness = briOutcome.first
        lastRestoreFailed = volOutcome.second || briOutcome.second
        activePackage = if (ownedVolume != null || ownedBrightness != null) pkg else null
        syncPersistence()
    }

    private fun applyDimension(
        target: Int,
        owned: ScenarioDimensionOwnership?,
        read: () -> Int?,
        write: (Int) -> Boolean
    ): Pair<ScenarioDimensionOwnership?, Boolean> {
        if (target !in 0..100) {
            return restoreDimension(owned, read, write)
        }
        if (owned != null) {
            if (owned.lastRequested == target || owned.lastApplied == target) return owned to false
            val nextOwned = if (write(target)) {
                val actualApplied = read()?.takeIf { it in 0..100 } ?: target
                owned.copy(lastApplied = actualApplied, lastRequested = target)
            } else {
                owned
            }
            return nextOwned to false
        }
        val prior = read()?.takeIf { it in 0..100 } ?: return null to false
        val acquired = if (write(target)) {
            val actualApplied = read()?.takeIf { it in 0..100 } ?: target
            ScenarioDimensionOwnership(baseline = prior, lastApplied = actualApplied, lastRequested = target)
        } else {
            null
        }
        return acquired to false
    }

    fun restoreAll(
        writeVolume: (Int) -> Boolean,
        writeBrightness: (Int) -> Boolean,
        readVolume: () -> Int? = { null },
        readBrightness: () -> Int? = { null }
    ): Boolean {
        val volOutcome = restoreDimension(ownedVolume, readVolume, writeVolume)
        val briOutcome = restoreDimension(ownedBrightness, readBrightness, writeBrightness)
        ownedVolume = volOutcome.first
        ownedBrightness = briOutcome.first
        lastRestoreFailed = volOutcome.second || briOutcome.second
        if (ownedVolume == null && ownedBrightness == null) activePackage = null
        syncPersistence()
        return !lastRestoreFailed
    }

    @Suppress("ReturnCount")
    fun recoverPendingOnStartup(
        readVolume: () -> Int?,
        writeVolume: (Int) -> Boolean,
        readBrightness: () -> Int?,
        writeBrightness: (Int) -> Boolean
    ): Boolean {
        val saved = persistence?.load() ?: return true
        if (ownedVolume == null) ownedVolume = saved.volume
        if (ownedBrightness == null) ownedBrightness = saved.brightness
        return restoreAll(writeVolume, writeBrightness, readVolume, readBrightness)
    }

    private fun restoreDimension(
        owned: ScenarioDimensionOwnership?,
        read: () -> Int?,
        write: (Int) -> Boolean
    ): Pair<ScenarioDimensionOwnership?, Boolean> {
        if (owned == null) return null to false
        if (owned.baseline !in 0..100) return null to false
        val current = read()?.takeIf { it in 0..100 }
        // User manually adjusted this dimension while scenario was active; keep user's value.
        if (current != null && current != owned.lastApplied) {
            return null to false
        }
        return if (write(owned.baseline)) {
            null to false
        } else {
            owned to true
        }
    }

    private fun syncPersistence() {
        val store = persistence ?: return
        if (ownedVolume == null && ownedBrightness == null) {
            store.clear()
        } else {
            store.save(ScenarioPendingRestore(ownedVolume, ownedBrightness))
        }
    }
}
