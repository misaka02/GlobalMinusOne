package com.example.globalminusone.system.privilege

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.yield

/**
 * Shared coordination gate for privileged Root / Shizuku authorization dialogs
 * launched outside [com.example.globalminusone.system.SystemController]
 * (such as file browser root entry or shell command cards).
 */
internal object ExternalAuthorizationGate {
    private val lock = Any()
    private var activeCount = 0
    private val mutablePending = MutableStateFlow(false)
    val pending: StateFlow<Boolean> = mutablePending.asStateFlow()

    fun begin() {
        synchronized(lock) {
            activeCount++
            mutablePending.value = true
        }
    }

    fun end() {
        synchronized(lock) {
            activeCount = (activeCount - 1).coerceAtLeast(0)
            mutablePending.value = activeCount > 0
        }
    }

    suspend fun <T> runWithPrompt(needsPrompt: Boolean, block: suspend () -> T): T {
        if (!needsPrompt) return block()
        begin()
        return try {
            yield()
            block()
        } finally {
            end()
        }
    }

    internal fun resetForTests() {
        synchronized(lock) {
            activeCount = 0
            mutablePending.value = false
        }
    }
}
