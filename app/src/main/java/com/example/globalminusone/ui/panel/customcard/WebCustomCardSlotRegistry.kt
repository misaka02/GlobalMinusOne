package com.example.globalminusone.ui.panel.customcard

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

internal object WebCustomCardSlotRegistry {
    const val MAX_ACTIVE_WEB_CARDS = 2

    private val lock = Any()
    private val activeOrder = LinkedHashMap<String, Long>(4, 0.75f, true)
    private var seq = 0L
    private val _activeSlots = MutableStateFlow<Set<String>>(emptySet())
    val activeSlots: StateFlow<Set<String>> = _activeSlots.asStateFlow()

    fun tryAcquire(slotKey: String): Boolean = synchronized(lock) {
        if (slotKey in activeOrder) {
            activeOrder[slotKey] = ++seq
            return@synchronized true
        }
        if (activeOrder.size < MAX_ACTIVE_WEB_CARDS) {
            activeOrder[slotKey] = ++seq
            _activeSlots.value = activeOrder.keys.toSet()
            return@synchronized true
        }
        false
    }

    fun promote(slotKey: String) {
        synchronized(lock) {
            if (slotKey !in activeOrder) {
                while (activeOrder.size >= MAX_ACTIVE_WEB_CARDS) {
                    val iter = activeOrder.entries.iterator()
                    if (!iter.hasNext()) break
                    iter.next()
                    iter.remove()
                }
            }
            activeOrder[slotKey] = ++seq
            _activeSlots.value = activeOrder.keys.toSet()
        }
    }

    fun release(slotKey: String) {
        synchronized(lock) {
            if (activeOrder.remove(slotKey) != null) {
                _activeSlots.value = activeOrder.keys.toSet()
            }
        }
    }

    fun resetForTest() {
        synchronized(lock) {
            activeOrder.clear()
            seq = 0L
            _activeSlots.value = emptySet()
        }
    }
}
