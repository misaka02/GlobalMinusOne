package com.example.globalminusone.service.overlay

import android.content.Context

internal data class ScenarioDimensionOwnership(
    val baseline: Int,
    val lastApplied: Int,
    val lastRequested: Int = lastApplied,
    val transitionTarget: Int = -1
)

internal data class ScenarioPendingRestore(
    val volume: ScenarioDimensionOwnership? = null,
    val brightness: ScenarioDimensionOwnership? = null
)

internal interface ScenarioRestorePersistence {
    fun save(snapshot: ScenarioPendingRestore)
    fun load(): ScenarioPendingRestore?
    fun clear()
    fun saveSync(snapshot: ScenarioPendingRestore): Boolean {
        save(snapshot)
        return true
    }
    fun clearSync(): Boolean {
        clear()
        return true
    }
}

internal class SharedPreferencesScenarioRestorePersistence(
    context: Context
) : ScenarioRestorePersistence {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun save(snapshot: ScenarioPendingRestore) {
        saveSync(snapshot)
    }

    override fun saveSync(snapshot: ScenarioPendingRestore): Boolean {
        if (snapshot.volume == null && snapshot.brightness == null) return clearSync()
        return prefs.edit()
            .putInt(KEY_VOL_BASE, snapshot.volume?.baseline ?: UNSET)
            .putInt(KEY_VOL_APPLIED, snapshot.volume?.lastApplied ?: UNSET)
            .putInt(KEY_VOL_TRANS, snapshot.volume?.transitionTarget ?: UNSET)
            .putInt(KEY_BRI_BASE, snapshot.brightness?.baseline ?: UNSET)
            .putInt(KEY_BRI_APPLIED, snapshot.brightness?.lastApplied ?: UNSET)
            .putInt(KEY_BRI_TRANS, snapshot.brightness?.transitionTarget ?: UNSET)
            .commit()
    }

    override fun load(): ScenarioPendingRestore? {
        val vol = readDimension(KEY_VOL_BASE, KEY_VOL_APPLIED, KEY_VOL_TRANS)
        val bri = readDimension(KEY_BRI_BASE, KEY_BRI_APPLIED, KEY_BRI_TRANS)
        return if (vol == null && bri == null) null else ScenarioPendingRestore(vol, bri)
    }

    override fun clear() {
        clearSync()
    }

    override fun clearSync(): Boolean = prefs.edit().clear().commit()

    private fun readDimension(baseKey: String, appliedKey: String, transKey: String): ScenarioDimensionOwnership? {
        val base = prefs.getInt(baseKey, UNSET)
        val applied = prefs.getInt(appliedKey, UNSET)
        val trans = prefs.getInt(transKey, UNSET)
        return if (base in 0..100 && applied in 0..100) {
            ScenarioDimensionOwnership(
                baseline = base,
                lastApplied = applied,
                transitionTarget = if (trans in 0..100) trans else UNSET
            )
        } else {
            null
        }
    }

    private companion object {
        const val PREFS_NAME = "scenario_pending_restore"
        const val KEY_VOL_BASE = "vol_base"
        const val KEY_VOL_APPLIED = "vol_applied"
        const val KEY_VOL_TRANS = "vol_trans"
        const val KEY_BRI_BASE = "bri_base"
        const val KEY_BRI_APPLIED = "bri_applied"
        const val KEY_BRI_TRANS = "bri_trans"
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
    private var hasAdoptedOwnership: Boolean = false

    fun hasPendingPersistedRestore(): Boolean = persistence?.load() != null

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
        val volOutcome = applyDimension(
            target = volumeTarget,
            owned = ownedVolume,
            read = readVolume,
            write = writeVolume
        ) { provisionalVol ->
            persistence?.saveSync(ScenarioPendingRestore(provisionalVol, ownedBrightness)) ?: true
        }
        ownedVolume = volOutcome.first
        val briOutcome = applyDimension(
            target = brightnessTarget,
            owned = ownedBrightness,
            read = readBrightness,
            write = writeBrightness
        ) { provisionalBri ->
            persistence?.saveSync(ScenarioPendingRestore(ownedVolume, provisionalBri)) ?: true
        }
        ownedBrightness = briOutcome.first
        if (ownedVolume != null || ownedBrightness != null) hasAdoptedOwnership = true
        lastRestoreFailed = volOutcome.second || briOutcome.second
        activePackage = if (ownedVolume != null || ownedBrightness != null) pkg else null
        syncPersistence()
    }

    @Suppress("ReturnCount")
    private fun applyDimension(
        target: Int,
        owned: ScenarioDimensionOwnership?,
        read: () -> Int?,
        write: (Int) -> Boolean,
        commitProvisional: (ScenarioDimensionOwnership) -> Boolean
    ): Pair<ScenarioDimensionOwnership?, Boolean> {
        if (target !in 0..100) return restoreDimension(owned, read, write)
        if (owned == null) {
            val prior = read()?.takeIf { it in 0..100 } ?: return null to false
            return acquireOwnership(prior, prior, target, read, write, commitProvisional) to false
        }
        val current = read()?.takeIf { it in 0..100 } ?: return owned to false
        val userOverrode = current != owned.lastApplied
        if (owned.lastRequested == target || owned.lastApplied == target) {
            return (if (userOverrode) null else owned) to false
        }
        if (userOverrode && current == target) return null to false
        val effectiveBaseline = if (userOverrode) current else owned.baseline
        val previousApplied = if (userOverrode) current else owned.lastApplied
        val fallbackOnFail = if (userOverrode) null else owned
        val updated = acquireOwnership(
            effectiveBaseline, previousApplied, target, read, write, commitProvisional
        )
        return (updated ?: fallbackOnFail) to false
    }

    @Suppress("LongParameterList")
    private fun acquireOwnership(
        baseline: Int,
        previousApplied: Int,
        target: Int,
        read: () -> Int?,
        write: (Int) -> Boolean,
        commitProvisional: (ScenarioDimensionOwnership) -> Boolean
    ): ScenarioDimensionOwnership? {
        val provisional = ScenarioDimensionOwnership(
            baseline = baseline, lastApplied = previousApplied, lastRequested = target, transitionTarget = target
        )
        if (!commitProvisional(provisional) || !write(target)) return null
        val actualApplied = read()?.takeIf { it in 0..100 } ?: target
        return provisional.copy(lastApplied = actualApplied, transitionTarget = -1)
    }

    fun restoreAll(
        writeVolume: (Int) -> Boolean,
        writeBrightness: (Int) -> Boolean,
        readVolume: (() -> Int?)? = null,
        readBrightness: (() -> Int?)? = null
    ): Boolean {
        if (ownedVolume == null && ownedBrightness == null && !hasAdoptedOwnership) {
            lastRestoreFailed = false
            activePackage = null
            return true
        }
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
        hasAdoptedOwnership = true
        if (ownedVolume == null) ownedVolume = saved.volume
        if (ownedBrightness == null) ownedBrightness = saved.brightness
        return restoreAll(writeVolume, writeBrightness, readVolume, readBrightness)
    }

    @Suppress("ReturnCount")
    private fun restoreDimension(
        owned: ScenarioDimensionOwnership?,
        read: (() -> Int?)?,
        write: (Int) -> Boolean
    ): Pair<ScenarioDimensionOwnership?, Boolean> {
        if (owned == null || owned.baseline !in 0..100) return null to false
        if (read != null) {
            val current = read()?.takeIf { it in 0..100 } ?: return owned to true
            val matchesApplied = current == owned.lastApplied ||
                (owned.transitionTarget in 0..100 && current == owned.transitionTarget)
            // User manually adjusted this dimension while scenario was active; keep user's value.
            if (!matchesApplied) return null to false
        }
        return if (write(owned.baseline)) null to false else owned to true
    }

    private fun syncPersistence() {
        val store = persistence ?: return
        if (ownedVolume == null && ownedBrightness == null) {
            if (hasAdoptedOwnership) store.clearSync()
        } else {
            store.saveSync(ScenarioPendingRestore(ownedVolume, ownedBrightness))
        }
    }
}
