package com.example.globalminusone.testsupport

import android.content.SharedPreferences

/** Thread-safe in-memory SharedPreferences for unit tests without Android runtime calls. */
internal class MemoryPreferences(initial: Map<String, Any?> = emptyMap()) : SharedPreferences {
    private val lock = Any()
    private val values = initial.toMutableMap()

    @Volatile
    var writeCount = 0
        private set

    override fun getAll(): MutableMap<String, *> = synchronized(lock) { values.toMutableMap() }

    override fun getString(key: String?, defValue: String?): String? = synchronized(lock) {
        if (key == null) defValue else values[key] as? String ?: defValue
    }

    override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = synchronized(lock) {
        if (key == null) return defValues
        @Suppress("UNCHECKED_CAST")
        (values[key] as? Set<String>)?.toMutableSet() ?: defValues
    }

    override fun getInt(key: String?, defValue: Int): Int = synchronized(lock) {
        if (key == null) defValue else values[key] as? Int ?: defValue
    }

    override fun getLong(key: String?, defValue: Long): Long = synchronized(lock) {
        if (key == null) defValue else values[key] as? Long ?: defValue
    }

    override fun getFloat(key: String?, defValue: Float): Float = synchronized(lock) {
        if (key == null) defValue else values[key] as? Float ?: defValue
    }

    override fun getBoolean(key: String?, defValue: Boolean): Boolean = synchronized(lock) {
        if (key == null) defValue else values[key] as? Boolean ?: defValue
    }

    override fun contains(key: String?): Boolean = synchronized(lock) {
        key != null && values.containsKey(key)
    }

    override fun registerOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?
    ) = Unit

    override fun unregisterOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?
    ) = Unit

    override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
        private val changes = LinkedHashMap<String, Any?>()
        private var clearRequested = false

        override fun putString(key: String?, value: String?): SharedPreferences.Editor = put(key, value)
        override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor =
            put(key, values?.toSet())
        override fun putInt(key: String?, value: Int): SharedPreferences.Editor = put(key, value)
        override fun putLong(key: String?, value: Long): SharedPreferences.Editor = put(key, value)
        override fun putFloat(key: String?, value: Float): SharedPreferences.Editor = put(key, value)
        override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor = put(key, value)
        override fun remove(key: String?): SharedPreferences.Editor = put(key, null)
        override fun clear(): SharedPreferences.Editor = apply {
            clearRequested = true
            changes.clear()
        }

        override fun commit(): Boolean {
            apply()
            return true
        }

        override fun apply() {
            synchronized(lock) {
                if (clearRequested) values.clear()
                changes.forEach { (key, value) ->
                    if (value == null) values.remove(key) else values[key] = value
                }
                writeCount++
            }
        }

        private fun put(key: String?, value: Any?): SharedPreferences.Editor = apply {
            changes[requireNotNull(key)] = value
        }
    }
}
