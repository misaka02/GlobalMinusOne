package com.example.globalminusone.data.storage

import android.content.SharedPreferences
import com.example.globalminusone.data.CorruptStateBackup
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.data.operations.savedWidgetIds
import com.example.globalminusone.data.operations.withRemovedComponentWidgets
import com.example.globalminusone.data.state.PanelEditSessionStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File

/**
 * Domain 1 owner for configuration state publication, serialized write transactions,
 * revision-ordered async failure recovery, and atomic import/backup restore commits.
 *
 * Lock ordering is strictly unidirectional (`txLock -> configurationStore/ioLock -> errorLock`)
 * and never uses an externally reachable monitor (`synchronized(this)`).
 */
internal class StatePersistenceCoordinator(
    prefs: SharedPreferences,
    stateFile: File? = null,
    debounceMs: Long = AtomicStateFileStore.DEFAULT_DEBOUNCE_MS,
    private val onStatePersisted: () -> Unit = {}
) {
    private val txLock = Any()
    private val errorLock = Any()

    private val _persistedDiskRevision = MutableStateFlow(0L)
    val persistedDiskRevision: StateFlow<Long> = _persistedDiskRevision.asStateFlow()

    private val _corruptStateRecoveredNotice = MutableStateFlow(false)
    val corruptStateRecoveredNotice: StateFlow<Boolean> = _corruptStateRecoveredNotice.asStateFlow()

    private val _futureSchemaNoticeVersion = MutableStateFlow<Int?>(null)
    val futureSchemaNoticeVersion: StateFlow<Int?> = _futureSchemaNoticeVersion.asStateFlow()

    private val _configurationRestoreGeneration = MutableStateFlow(0L)
    val configurationRestoreGeneration: StateFlow<Long> = _configurationRestoreGeneration.asStateFlow()

    private val _persistenceError = MutableStateFlow<String?>(null)
    val persistenceError: StateFlow<String?> = _persistenceError.asStateFlow()

    private var persistenceNeedsRetry: Boolean = false
    private var lastFailureRef: Throwable? = null
    private var lastCommittedSuccessRevision: Long = 0L
    private var lastFailedRevision: Long = 0L

    val lastPersistenceFailure: Throwable?
        get() = synchronized(errorLock) { lastFailureRef }

    val needsRetry: Boolean
        get() = synchronized(errorLock) { persistenceNeedsRetry }

    private val configurationStore = ConfigurationStore(
        prefs = prefs,
        stateFile = stateFile,
        debounceMs = debounceMs,
        onAsyncWriteCommitted = { clearErrorForCommittedRevision(latestCommittedDiskRevision()) },
        onDiskRevisionCommitted = { rev ->
            _persistedDiskRevision.value = rev
            clearErrorForCommittedRevision(rev)
        },
        onRevisionWriteFailed = ::reportAsyncPersistenceFailure
    )

    private val _state = MutableStateFlow(loadInitialState())
    val state: StateFlow<GlobalMinusOneState> = _state.asStateFlow()

    private var stateRevision: Long = 0L
    private var lastPersistedState: GlobalMinusOneState? = null

    val isStartupConfigDegraded: Boolean
        get() = configurationStore.isStartupConfigDegraded

    fun <T> withTransactionLock(block: () -> T): T = synchronized(txLock, block)

    fun acknowledgeCorruptStateNotice() {
        _corruptStateRecoveredNotice.value = false
    }

    fun acknowledgeFutureSchemaNotice() {
        _futureSchemaNoticeVersion.value = null
    }

    fun acknowledgePersistenceError() {
        _persistenceError.value = null
    }

    fun currentStateSnapshot(): Pair<Long, GlobalMinusOneState> = synchronized(txLock) {
        stateRevision to _state.value
    }

    fun retainedWidgetIdsForHost(editSession: PanelEditSessionStore): Set<Int> = synchronized(txLock) {
        _state.value.savedWidgetIds() + editSession.baselineWidgetIdsLocked()
    }

    fun committedDiskWidgetIds(): Set<Int> = configurationStore.diskWidgetSnapshot.committedWidgetIds

    fun currentPersistenceRevision(): Long = configurationStore.diskWidgetSnapshot.acceptedRevision

    fun ensureCorruptStateBackup(): CorruptStateBackup? = synchronized(txLock) {
        configurationStore.ensureCorruptStateBackup()
    }

    fun flushPendingPersistence(): Boolean = configurationStore.flushBlocking()

    fun flushPendingPersistenceAsync(): Long = configurationStore.flushAsync()

    fun updateState(
        resolvePanelEdit: Boolean = false,
        flushSync: Boolean = false,
        editSession: PanelEditSessionStore,
        transform: (GlobalMinusOneState) -> GlobalMinusOneState
    ): Boolean {
        val committed = synchronized(txLock) {
            val current = _state.value
            val updated = transform(current).withRemovedComponentWidgets(current)
            if (updated == current && canSkipWrite(flushSync)) return@synchronized 0
            // Only finishEdit may resolve an active draft while a baseline is live.
            if (current.editMode && !updated.editMode && editSession.baselineLocked() != null && !resolvePanelEdit) {
                return@synchronized -1
            }
            val stored = (if (resolvePanelEdit) updated else editSession.baselineLocked()?.restore(updated) ?: updated)
                .copy(editMode = false, selectedComponentId = null)
            if (!persistLocked(stored, flushSync)) return@synchronized -1
            if (current.editMode && !updated.editMode) editSession.clearBaselineLocked()
            stateRevision++
            _state.value = updated
            editSession.syncFromPublishedStateLocked(updated)
            1
        }
        if (committed > 0) onStatePersisted()
        return committed >= 0
    }

    fun recordExternalFailure(failure: Throwable) {
        synchronized(errorLock) {
            if (lastFailureRef == null || failure.cause !== lastFailureRef) {
                lastFailureRef = failure
            }
        }
        reportSyncPersistenceFailure(failure)
    }

    fun commitImportedState(value: GlobalMinusOneState, editSession: PanelEditSessionStore): Boolean = synchronized(txLock) {
        configurationStore.checkWritableForRestore()
        configurationStore.ensureCorruptStateBackup()
        val previous = configurationStore.readRaw()
        val commitResult = runCatching { configurationStore.commitState(value) }
        if (commitResult.getOrDefault(false)) {
            publishCommittedReplacementLocked(value, editSession, incrementRestoreGen = true)
            return@synchronized true
        }
        val commitFailure = commitResult.exceptionOrNull() ?: lastPersistenceFailure
        reportSyncPersistenceFailure(commitFailure)
        val restoreResult = runCatching { configurationStore.restoreRaw(previous) }
        if (!restoreResult.getOrDefault(false)) {
            val restoreFailure = restoreResult.exceptionOrNull()
            val primaryCause = commitFailure ?: restoreFailure
            throw IllegalStateException("写入失败且回滚失败；请保留恢复备份并检查存储空间", primaryCause).apply {
                if (restoreFailure != null && restoreFailure !== primaryCause) {
                    addSuppressed(restoreFailure)
                }
            }
        }
        false
    }

    fun checkCanRestoreNativeBackup() {
        check(!_state.value.advancedConfig.layoutLocked) { "请先解锁布局，再恢复备份" }
        check(!_state.value.editMode) { "请先保存或取消当前编辑，再恢复备份" }
        configurationStore.checkWritableForRestore()
    }

    fun restoreNativeBackup(
        stateJson: String,
        commitCompanion: () -> Unit,
        rollbackCompanion: () -> Unit,
        expectedStateRevision: Long? = null,
        editSession: PanelEditSessionStore
    ) = synchronized(txLock) {
        checkCanRestoreNativeBackup()
        if (expectedStateRevision != null) {
            check(stateRevision == expectedStateRevision) {
                "恢复期间本地配置已发生变化，已中止提交以避免覆盖新修改，请重试"
            }
        }
        val parsed = ConfigurationCodec.decodeValidatedState(stateJson)
        ConfigurationStateValidator.validateFullState(parsed)
        configurationStore.ensureCorruptStateBackup()
        val oldRaw = configurationStore.readRaw()
        val commitResult = runCatching {
            commitCompanion()
            check(configurationStore.commitState(parsed)) { "配置写入失败" }
        }
        commitResult.exceptionOrNull()?.let { failure ->
            rollbackFailedRestoreLocked(oldRaw, rollbackCompanion, failure)
        }
        publishCommittedReplacementLocked(parsed, editSession, incrementRestoreGen = true)
    }

    private fun rollbackFailedRestoreLocked(
        oldRaw: String?,
        rollbackCompanion: () -> Unit,
        failure: Throwable
    ): Nothing {
        reportSyncPersistenceFailure(failure)
        val problems = mutableListOf<String>()
        runCatching { check(configurationStore.restoreRaw(oldRaw)) }.onFailure { problems += "配置回滚失败" }
        runCatching(rollbackCompanion).onFailure { problems += "浏览器设置回滚失败" }
        if (problems.isNotEmpty()) {
            throw IllegalStateException("${problems.joinToString()}；请使用恢复前备份", failure)
        }
        throw failure
    }

    private fun loadInitialState(): GlobalMinusOneState {
        val loaded = configurationStore.loadInitialState()
        _corruptStateRecoveredNotice.value = loaded.corruptRecovered
        _futureSchemaNoticeVersion.value = loaded.futureSchemaVersion
        return loaded.state
    }

    private fun canSkipWrite(flushSync: Boolean): Boolean =
        !needsRetry && (!flushSync || !configurationStore.hasPendingAsyncWrite)

    private fun persistLocked(newState: GlobalMinusOneState, flushSync: Boolean): Boolean {
        if (canSkipWrite(flushSync) && lastPersistedState == newState) {
            return true
        }
        val result = configurationStore.accept(newState, flushSync)
        if (result.isFailure) {
            reportSyncPersistenceFailure(result.exceptionOrNull())
            return false
        }
        lastPersistedState = newState
        if (flushSync) {
            clearErrorImmediately(committedRevision = latestCommittedDiskRevision())
        }
        return true
    }

    private fun publishCommittedReplacementLocked(
        value: GlobalMinusOneState,
        editSession: PanelEditSessionStore,
        incrementRestoreGen: Boolean
    ) {
        editSession.clearBaselineLocked()
        lastPersistedState = value
        clearErrorImmediately(committedRevision = latestCommittedDiskRevision())
        configurationStore.clearVerifiedCorruptBackup()
        _corruptStateRecoveredNotice.value = false
        _futureSchemaNoticeVersion.value = null
        stateRevision++
        _state.value = value
        editSession.syncFromPublishedStateLocked(value)
        if (incrementRestoreGen) {
            _configurationRestoreGeneration.update { it + 1L }
        }
    }

    private fun latestCommittedDiskRevision(): Long =
        configurationStore.diskWidgetSnapshot.committedRevision

    private fun clearErrorImmediately(committedRevision: Long) {
        synchronized(errorLock) {
            if (committedRevision > lastCommittedSuccessRevision) {
                lastCommittedSuccessRevision = committedRevision
            }
            persistenceNeedsRetry = false
            lastFailureRef = null
            _persistenceError.value = null
        }
    }

    private fun clearErrorForCommittedRevision(committedRevision: Long) {
        synchronized(errorLock) {
            if (committedRevision > lastCommittedSuccessRevision) {
                lastCommittedSuccessRevision = committedRevision
            }
            if (persistenceNeedsRetry && committedRevision >= lastFailedRevision) {
                persistenceNeedsRetry = false
                lastFailureRef = null
                _persistenceError.value = null
            }
        }
    }

    private fun reportSyncPersistenceFailure(failure: Throwable?) {
        val acceptedRevision = configurationStore.diskWidgetSnapshot.acceptedRevision
        val message = synchronized(errorLock) {
            if (failure != null) lastFailureRef = failure
            lastFailedRevision = maxOf(lastFailedRevision, acceptedRevision)
            persistenceNeedsRetry = true
            _persistenceError.value = ERROR_MESSAGE
            lastFailureRef?.message ?: "配置保存未接纳"
        }
        AppRuntimeLogStore.error(RuntimeLogCategory.STORAGE, "PERSIST_FAIL", message)
    }

    internal fun reportAsyncPersistenceFailure(failedRevision: Long, failure: Throwable) {
        val shouldLog = synchronized(errorLock) {
            // Ignore stale async failure callbacks superseded by a newer committed disk revision.
            if (failedRevision in 1..lastCommittedSuccessRevision) return@synchronized false
            lastFailedRevision = maxOf(lastFailedRevision, failedRevision)
            lastFailureRef = failure
            persistenceNeedsRetry = true
            _persistenceError.value = ERROR_MESSAGE
            true
        }
        if (shouldLog) {
            AppRuntimeLogStore.error(RuntimeLogCategory.STORAGE, "PERSIST_FAIL", failure.message ?: "配置保存未接纳")
        }
    }

    private companion object {
        const val ERROR_MESSAGE = "配置更改未应用，请重试"
    }
}
