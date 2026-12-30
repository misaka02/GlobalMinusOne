package com.example.globalminusone.data

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import com.example.globalminusone.data.TriggerConfig
import com.example.globalminusone.data.TriggerPosition
import com.example.globalminusone.data.TriggerSide
import com.example.globalminusone.data.TriggerStyle
import com.example.globalminusone.data.TriggerWay
import com.example.globalminusone.data.backup.CompanionBackupRegistry
import com.example.globalminusone.data.policy.TriggerModeProfilePolicy
import com.example.globalminusone.data.storage.AppPrefs
import com.example.globalminusone.data.storage.AppPrefsPolicy
import com.example.globalminusone.service.overlay.TriggerGesturePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AppPrefsSeparationAndTriggerMirrorTest {

    @Test
    fun `AppPrefs separates secrets and runtime stores from backup companion specs`() {
        assertEquals(AppPrefs.backupCompanionSpecs.keys, CompanionBackupRegistry.COMPANION_PREFS_SPECS.keys)
        AppPrefs.allSpecs.forEach { spec ->
            when (spec.policy) {
                AppPrefsPolicy.BACKUP_NON_SECRET -> {
                    assertTrue(spec.name in CompanionBackupRegistry.COMPANION_PREFS_SPECS)
                }
                AppPrefsPolicy.SECRET_NEVER_BACKUP, AppPrefsPolicy.EXCLUDE_RUNTIME, AppPrefsPolicy.CORE_STATE -> {
                    assertFalse(spec.name in CompanionBackupRegistry.COMPANION_PREFS_SPECS)
                }
            }
        }
        assertThrows(IllegalArgumentException::class.java) {
            AppPrefs.openByRegisteredName(NullAppContextWrapper(), "unregistered_store_name")
        }
        assertNotNull(AppPrefs.open(NullAppContextWrapper(), AppPrefs.AI_AGENT_PRIVACY))
    }

    @Test
    fun `TriggerGesturePolicy axis-agnostic helpers handle all four edges and velocities`() {
        assertEquals(
            0.5f,
            TriggerGesturePolicy.computeDragFollowProgress(TriggerPosition.LEFT, 150f, 10f, 300f),
            0.001f
        )
        assertEquals(
            0.5f,
            TriggerGesturePolicy.computeDragFollowProgress(TriggerPosition.RIGHT, -150f, 10f, 300f),
            0.001f
        )
        assertEquals(
            0.25f,
            TriggerGesturePolicy.computeDragFollowProgress(TriggerPosition.TOP, 0f, 100f, 400f),
            0.001f
        )
        assertEquals(
            0.75f,
            TriggerGesturePolicy.computeDragFollowProgress(TriggerPosition.BOTTOM, 0f, -300f, 400f),
            0.001f
        )
        assertEquals(
            0f,
            TriggerGesturePolicy.computeDragFollowProgress(TriggerPosition.BOTTOM, 0f, -100f, 0f),
            0.001f
        )

        assertTrue(TriggerGesturePolicy.shouldCommitDragOpen(TriggerPosition.BOTTOM, 0.1f, 0f, -900f, 800f))
        assertFalse(TriggerGesturePolicy.shouldCommitDragOpen(TriggerPosition.BOTTOM, 0.9f, 0f, 900f, 800f))
        assertTrue(TriggerGesturePolicy.shouldCommitDragOpen(TriggerPosition.BOTTOM, 0.45f, 0f, 0f, 800f))
        assertFalse(TriggerGesturePolicy.shouldCommitDragOpen(TriggerPosition.RIGHT, 0.35f, 0f, 0f, 800f))
        assertTrue(TriggerGesturePolicy.shouldCommitDragOpen(TriggerPosition.RIGHT, 0.1f, -850f, 0f, 800f))
    }

    @Test
    fun `TriggerConfig syncs legacy mirror fields automatically from canonical values`() {
        val raw = TriggerConfig(
            serviceEnabled = false,
            triggerWay = TriggerWay.SUSPENSION_BALL,
            triggerPosition = TriggerPosition.RIGHT,
            touchOffsetPercent = 35,
            touchAlpha = 0.65f,
            touchColorHex = 0xFF12AB34,
            vibrate = false
        )
        val synced = TriggerModeProfilePolicy.normalizeTriggerConfig(raw)
        assertFalse(synced.enabled)
        assertEquals(TriggerSide.RIGHT, synced.side)
        assertEquals(TriggerStyle.FLOATING_BALL, synced.style)
        assertEquals(0.35f, synced.verticalPositionPercent, 0.001f)
        assertEquals(0.65f, synced.indicatorAlpha, 0.001f)
        assertEquals("#12AB34", synced.indicatorColorHex)
        assertFalse(synced.vibrateOnTrigger)

        val positioned = synced.withPosition(TriggerPosition.BOTH).withTouchGeometry(offsetPercent = 80)
        assertEquals(TriggerSide.BOTH, positioned.side)
        assertEquals(0.80f, positioned.verticalPositionPercent, 0.001f)
    }

    private class NullAppContextWrapper : ContextWrapper(null) {
        private val prefs = mutableMapOf<String, SharedPreferences>()
        override fun getApplicationContext(): Context? = null
        override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences =
            prefs.getOrPut(name ?: "default") { SimpleStubPrefs() }
    }

    private class SimpleStubPrefs : SharedPreferences {
        private val map = linkedMapOf<String, Any?>()
        override fun getAll(): MutableMap<String, *> = map.toMutableMap()
        override fun getString(key: String?, defValue: String?): String? = map[key] as? String ?: defValue
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = defValues
        override fun getInt(key: String?, defValue: Int): Int = map[key] as? Int ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = map[key] as? Long ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = map[key] as? Float ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = map[key] as? Boolean ?: defValue
        override fun contains(key: String?): Boolean = key != null && key in map
        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            override fun putString(k: String?, v: String?) = apply { if (k != null) map[k] = v }
            override fun putStringSet(k: String?, v: MutableSet<String>?) = apply { if (k != null) map[k] = v }
            override fun putInt(k: String?, v: Int) = apply { if (k != null) map[k] = v }
            override fun putLong(k: String?, v: Long) = apply { if (k != null) map[k] = v }
            override fun putFloat(k: String?, v: Float) = apply { if (k != null) map[k] = v }
            override fun putBoolean(k: String?, v: Boolean) = apply { if (k != null) map[k] = v }
            override fun remove(k: String?) = apply { if (k != null) map.remove(k) }
            override fun clear() = apply { map.clear() }
            override fun commit(): Boolean = true
            override fun apply() = Unit
        }
        override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    }
}
