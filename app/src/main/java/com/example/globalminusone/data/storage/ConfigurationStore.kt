package com.example.globalminusone.data.storage

import android.content.SharedPreferences
import java.io.File
import java.util.UUID
import com.example.globalminusone.data.CorruptStateBackup
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.operations.savedWidgetIds

internal data class LoadedConfiguration(
    val state: GlobalMinusOneState,
    val corruptRecovered: Boolean,
    val futureSchemaVersion: Int? = null
)

/** Existing v5 configuration adapter (AtomicFile + 300ms IO debounce when [stateFile] is provided,
 * or legacy SharedPreferences when [stateFile] is null in unit tests). The repository still owns
 * transaction serialization and state publication.
 */
internal data class DiskWidgetRevisionSnapshot(
    val acceptedRevision: Long,
    val committedRevision: Long,
    val committedWidgetIds: Set<Int>
)

internal class ConfigurationStore(
    private val prefs: SharedPreferences,
    private val sectionEncoder: ConfigurationSectionEncoder = ConfigurationSectionEncoder(),
    stateFile: File? = null,
    debounceMs: Long = AtomicStateFileStore.DEFAULT_DEBOUNCE_MS,
    private val onAsyncWriteCommitted: () -> Unit = {},
    private val onDiskRevisionCommitted: (Long) -> Unit = {},
    private val onAsyncWriteFailed: (Throwable) -> Unit = {},
    private val onRevisionWriteFailed: (Long, Throwable) -> Unit = { _, err -> onAsyncWriteFailed(err) }
) {
    private val revisionLock = Any()
    private var latestAcceptedRevision = 0L
    private var lastCommittedRevision = 0L
    private var lastCommittedWidgetIds: Set<Int> = emptySet()
    private val pendingRevisionWidgetIds = LinkedHashMap<Long, Set<Int>>()
    private var pendingCorruptRawBackup: String? = null
    private var verifiedCorruptBackup: CorruptStateBackup? = null
    @Volatile
    private var futureSchemaReadOnlyVersion: Int? = null
    @Volatile
    private var startupStateDegraded: Boolean = false

    val isStartupConfigDegraded: Boolean
        get() = startupStateDegraded
    val hasPendingAsyncWrite: Boolean
        get() = synchronized(revisionLock) { latestAcceptedRevision > lastCommittedRevision }
    @Volatile
    private var fileMigratedMarked = stateFile != null && prefs.getBoolean(KEY_FILE_MIGRATED, false)
    private val configurationWrites = ConfigurationWriteAcceptance(prefs, KEY_STATE_JSON)
    private val atomicStore = stateFile?.let {
        AtomicStateFileStore(
            targetFile = it,
            debounceMs = debounceMs,
            onWriteCommitted = {
                markFileMigrated()
                onAsyncWriteCommitted()
            },
            onRevisionCommitted = { revision ->
                val emit = synchronized(revisionLock) {
                    if (revision > lastCommittedRevision) {
                        lastCommittedRevision = revision
                        pendingRevisionWidgetIds[revision]?.let { lastCommittedWidgetIds = it }
                        val iter = pendingRevisionWidgetIds.entries.iterator()
                        while (iter.hasNext()) {
                            if (iter.next().key <= revision) iter.remove()
                        }
                        true
                    } else false
                }
                if (emit) onDiskRevisionCommitted(revision)
            },
            onWriteFailed = onAsyncWriteFailed,
            onRevisionWriteFailed = onRevisionWriteFailed
        )
    }

    fun readRaw(): String? = if (atomicStore != null) {
        atomicStore.readRaw()
            ?: if (!prefs.getBoolean(KEY_FILE_MIGRATED, false)) prefs.getString(KEY_STATE_JSON, null) else null
    } else {
        prefs.getString(KEY_STATE_JSON, null)
    }

    fun loadInitialState(): LoadedConfiguration {
        sectionEncoder.clear()
        val loaded = if (atomicStore != null) {
            loadFromFileBackedStore(atomicStore)
        } else {
            decodeOrRecover(prefs.getString(KEY_STATE_JSON, null))
        }
        startupStateDegraded = loaded.corruptRecovered || loaded.futureSchemaVersion != null
        synchronized(revisionLock) {
            lastCommittedWidgetIds = loaded.state.savedWidgetIds()
            pendingRevisionWidgetIds.clear()
        }
        return loaded
    }

    private fun loadFromFileBackedStore(store: AtomicStateFileStore): LoadedConfiguration {
        val fileRaw = store.readRaw() ?: return migrateFromLegacyPreferences(store)
        val decoded = try {
            ConfigurationCodec.decodeValidatedState(fileRaw)
        } catch (future: UnsupportedFutureSchemaException) {
            pendingCorruptRawBackup = fileRaw
            futureSchemaReadOnlyVersion = future.schemaVersion
            return LoadedConfiguration(
                GlobalMinusOneState(),
                corruptRecovered = false,
                futureSchemaVersion = future.schemaVersion
            )
        } catch (_: Exception) {
            if (!prefs.getBoolean(KEY_FILE_MIGRATED, false) && prefs.getString(KEY_STATE_JSON, null) != null) {
                return migrateFromLegacyPreferences(store)
            }
            pendingCorruptRawBackup = fileRaw
            return LoadedConfiguration(GlobalMinusOneState(), corruptRecovered = true)
        }
        return LoadedConfiguration(decoded, corruptRecovered = false)
    }

    private fun migrateFromLegacyPreferences(store: AtomicStateFileStore): LoadedConfiguration {
        val legacyRaw = prefs.getString(KEY_STATE_JSON, null)
            ?: return LoadedConfiguration(GlobalMinusOneState(), corruptRecovered = false)
        val decoded = try {
            ConfigurationCodec.decodeValidatedState(legacyRaw)
        } catch (future: UnsupportedFutureSchemaException) {
            pendingCorruptRawBackup = legacyRaw
            futureSchemaReadOnlyVersion = future.schemaVersion
            return LoadedConfiguration(
                GlobalMinusOneState(),
                corruptRecovered = false,
                futureSchemaVersion = future.schemaVersion
            )
        } catch (_: Exception) {
            pendingCorruptRawBackup = legacyRaw
            return LoadedConfiguration(GlobalMinusOneState(), corruptRecovered = true)
        }
        if (store.writeSync(legacyRaw, notifyCommitted = false) && store.readDiskRawDirectly() == legacyRaw) {
            markFileMigrated()
        }
        return LoadedConfiguration(decoded, corruptRecovered = false)
    }

    private fun decodeOrRecover(raw: String?): LoadedConfiguration {
        if (raw == null) return LoadedConfiguration(GlobalMinusOneState(), corruptRecovered = false)
        val state = try {
            ConfigurationCodec.decodeValidatedState(raw)
        } catch (future: UnsupportedFutureSchemaException) {
            pendingCorruptRawBackup = raw
            futureSchemaReadOnlyVersion = future.schemaVersion
            return LoadedConfiguration(
                GlobalMinusOneState(),
                corruptRecovered = false,
                futureSchemaVersion = future.schemaVersion
            )
        } catch (_: Exception) {
            pendingCorruptRawBackup = raw
            return LoadedConfiguration(GlobalMinusOneState(), corruptRecovered = true)
        }
        return LoadedConfiguration(state, corruptRecovered = false)
    }

    fun ensureCorruptStateBackup(): CorruptStateBackup? {
        val raw = pendingCorruptRawBackup ?: return verifiedCorruptBackup
        val key = "${KEY_STATE_JSON}_corrupt_${System.currentTimeMillis()}_${UUID.randomUUID()}"
        check(prefs.edit().putString(key, raw).commit()) { "损坏配置原文备份写入失败，未覆盖原配置" }
        check(prefs.getString(key, null) == raw) { "损坏配置原文备份回读不一致，未覆盖原配置" }
        return CorruptStateBackup(key, raw).also {
            verifiedCorruptBackup = it
            pendingCorruptRawBackup = null
        }
    }

    fun accept(state: GlobalMinusOneState, flushSync: Boolean = false): Result<Unit> = runCatching {
        futureSchemaReadOnlyVersion?.let { ver ->
            error("当前配置由更高版本（v$ver）生成，已只读保护原文件，请升级应用后再修改")
        }
        val prepared = sectionEncoder.prepare(state)
        if (atomicStore != null) {
            ensureCorruptStateBackup()
            if (flushSync) {
                check(atomicStore.writeSync(prepared.encoded, notifyCommitted = false)) {
                    "配置保存落盘失败，请检查存储空间后重试"
                }
                val syncRev = synchronized(revisionLock) {
                    val rev = atomicStore.committedDiskRevision.takeIf { it > lastCommittedRevision }
                        ?: (latestAcceptedRevision + 1L)
                    latestAcceptedRevision = maxOf(latestAcceptedRevision, rev)
                    lastCommittedRevision = rev
                    lastCommittedWidgetIds = state.savedWidgetIds()
                    pendingRevisionWidgetIds.clear()
                    rev
                }
                onDiskRevisionCommitted(syncRev)
                markFileMigrated()
                onAsyncWriteCommitted()
            } else {
                val widgetIds = state.savedWidgetIds()
                atomicStore.scheduleWriteWithRevision(prepared.encoded) { rev ->
                    synchronized(revisionLock) {
                        latestAcceptedRevision = maxOf(latestAcceptedRevision, rev)
                        pendingRevisionWidgetIds[rev] = widgetIds
                    }
                }
            }
        } else {
            configurationWrites.accept(
                serialize = { prepared.encoded },
                protectOriginal = { ensureCorruptStateBackup() }
            ).getOrThrow()
            val committedRev = synchronized(revisionLock) {
                val rev = ++latestAcceptedRevision
                lastCommittedRevision = rev
                lastCommittedWidgetIds = state.savedWidgetIds()
                pendingRevisionWidgetIds.clear()
                rev
            }
            onDiskRevisionCommitted(committedRev)
        }
        sectionEncoder.accept(prepared)
        startupStateDegraded = false
    }

    fun checkWritableForRestore() {
        futureSchemaReadOnlyVersion?.let { ver ->
            error("当前配置由更高版本（v$ver）生成，已只读保护原文件，无法恢复备份")
        }
    }

    // Preserve edit-before-encode evaluation order and let the owning transaction classify failures.
    fun commitState(state: GlobalMinusOneState): Boolean {
        if (futureSchemaReadOnlyVersion != null) return false
        sectionEncoder.clear()
        val encoded = ConfigurationCodec.encode(state)
        val ok = atomicStore?.writeSync(encoded) ?: prefs.edit().putString(KEY_STATE_JSON, encoded).commit()
        if (ok) {
            pendingCorruptRawBackup = null
            startupStateDegraded = false
            val syncRev = synchronized(revisionLock) {
                val rev = atomicStore?.committedDiskRevision?.takeIf { it > lastCommittedRevision }
                    ?: (latestAcceptedRevision + 1L)
                latestAcceptedRevision = maxOf(latestAcceptedRevision, rev)
                lastCommittedRevision = rev
                lastCommittedWidgetIds = state.savedWidgetIds()
                pendingRevisionWidgetIds.clear()
                rev
            }
            onDiskRevisionCommitted(syncRev)
        }
        return ok
    }

    fun restoreRaw(raw: String?): Boolean {
        sectionEncoder.clear()
        val ok = if (atomicStore != null) {
            if (raw != null) atomicStore.writeSync(raw, notifyCommitted = false)
            else atomicStore.deleteSync().also { deleted ->
                if (deleted) {
                    fileMigratedMarked = false
                    prefs.edit().putBoolean(KEY_FILE_MIGRATED, false).commit()
                }
            }
        } else if (raw == null) {
            prefs.edit().remove(KEY_STATE_JSON).commit()
        } else {
            prefs.edit().putString(KEY_STATE_JSON, raw).commit()
        }
        if (ok && futureSchemaReadOnlyVersion == null) {
            pendingCorruptRawBackup = null
        }
        return ok
    }

    fun flushBlocking(): Boolean = atomicStore?.flushBlocking() ?: true

    fun flushAsync(): Long = atomicStore?.flushAsync() ?: synchronized(revisionLock) { latestAcceptedRevision }

    val diskWidgetSnapshot: DiskWidgetRevisionSnapshot
        get() = synchronized(revisionLock) {
            DiskWidgetRevisionSnapshot(latestAcceptedRevision, lastCommittedRevision, lastCommittedWidgetIds)
        }

    internal fun diskWriteCount(): Long = atomicStore?.diskWriteCount ?: 0L

    fun clearVerifiedCorruptBackup() {
        verifiedCorruptBackup = null
    }

    @Synchronized
    private fun markFileMigrated() {
        if (fileMigratedMarked) return
        if (prefs.edit().putBoolean(KEY_FILE_MIGRATED, true).commit()) {
            fileMigratedMarked = true
        }
    }

    private companion object {
        const val KEY_STATE_JSON = "state_json_v5"
        const val KEY_FILE_MIGRATED = "state_v5_file_migrated"
    }
}
