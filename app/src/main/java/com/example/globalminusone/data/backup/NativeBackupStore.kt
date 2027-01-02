package com.example.globalminusone.data.backup

import android.content.Context
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.graphics.BitmapFactory
import android.content.SharedPreferences
import android.net.Uri
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.WidgetHostContract
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.data.storage.AppPrefs
import kotlinx.serialization.encodeToString
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

/** Call from Dispatchers.IO. Reads only this app's configuration, browser preferences and images. */
class NativeBackupStore(context: Context, private val repository: MinusOneRepository) {
    private val context = context.applicationContext
    private val library = AppPrefs.open(this.context, AppPrefs.BROWSER_LIBRARY)
    private val settings = AppPrefs.open(this.context, AppPrefs.BROWSER_SETTINGS)

    companion object {
        private val restoreLock = Any()
    }

    fun capture(): DecodedNativeBackup = captureScoped(
        BackupExportMode.FULL,
        includeCustomCards = true,
        includeCustomCardStorage = true
    )

    fun captureStrictForSync(): DecodedNativeBackup = captureScoped(
        BackupExportMode.FULL,
        includeCustomCards = true,
        includeCustomCardStorage = true,
        failOnCardError = true
    ).also { snapshot ->
        val issue = snapshot.incompleteDataReasons.firstOrNull()
        check(issue == null) { "快照存在缺失或损坏项，已中止同步：$issue" }
    }

    fun captureScoped(
        mode: BackupExportMode,
        selectedPageIds: Set<String> = emptySet(),
        includeCustomCards: Boolean = mode != BackupExportMode.SETTINGS_ONLY,
        includeCustomCardStorage: Boolean = false,
        failOnCardError: Boolean = false
    ): DecodedNativeBackup {
        val corruptBackup = repository.ensureCorruptStateBackup()?.let {
            archiveCorruptStateRaw(File(context.filesDir, "native-backup-recovery"), it)
        }
        val state = scopeStateForExport(repository.state.value, mode, selectedPageIds)
        NativeBackupCodec.validateState(state)
        val warnings = mutableListOf<String>()
        val incompleteReasons = mutableListOf<String>()
        if (corruptBackup != null) {
            warnings += "原配置损坏：本备份保存当前回退后的面板，不是损坏原配置的恢复结果。原文已校验保存至应用恢复目录 ${corruptBackup.name}，请保留该文件。"
            incompleteReasons += "原配置损坏回退，当前配置非完整用户数据"
        }
        val (assets, refs, total) = if (mode == BackupExportMode.SETTINGS_ONLY) {
            if (repository.state.value.themeConfig.bgImageUri.isNotBlank()) {
                warnings += "设置模板不包含自定义背景图片，已自动移除本地壁纸引用。"
            }
            Triple(emptyMap(), emptyMap(), 0L)
        } else {
            collectImageAssets(state, warnings, failOnImageError = failOnCardError, incompleteReasons = incompleteReasons)
        }
        val customCardCapture = CustomCardBackupCodec.captureForBackup(
            filesDir = context.filesDir,
            mode = mode,
            scopedState = state,
            includeCustomCards = includeCustomCards,
            includeStorage = includeCustomCardStorage,
            warnings = warnings,
            failOnCardError = failOnCardError,
            incompleteReasons = incompleteReasons
        )
        val totalBinaryBytes = total + customCardCapture.archives.values.sumOf { it.size.toLong() }
        require(totalBinaryBytes <= 40L * 1024 * 1024) { "图片与自定义卡片包总量超过 40 MiB 安全上限" }
        warnings += "SAF 目录授权、权限、登录信息和系统小部件绑定不能迁移；恢复后需重新授权或绑定。"
        val includeBrowser = mode == BackupExportMode.FULL
        if (includeBrowser) warnings += "浏览器备份包含书签、历史和设置；不包含网页标签、Cookie、缓存或其它应用数据。"
        val hostMetrics = resolveHostScreenMetrics(context)
        val summary = buildBackupSourceSummary(state, mode, hostMetrics?.first, hostMetrics?.second ?: 0f)
        val companionPrefs = if (includeBrowser) CompanionBackupRegistry.captureCompanionPrefs(context) else emptyMap()
        val aiSessions = if (includeBrowser) CompanionBackupRegistry.captureAiSessionsJson(context) else ""
        return DecodedNativeBackup(
            NativeBackupPayload(
                state = state,
                browserLibrary = if (includeBrowser) snapshotPrefs(library) else emptyMap(),
                browserSettings = if (includeBrowser) snapshotPrefs(settings) else emptyMap(),
                assets = refs,
                warnings = warnings,
                installationId = installationId(),
                configurationOnly = mode == BackupExportMode.SETTINGS_ONLY,
                exportSummary = summary,
                customCardPackages = customCardCapture.packages,
                customCardStates = customCardCapture.states,
                companionPreferences = companionPrefs,
                aiSessionsJson = aiSessions
            ),
            assets = assets,
            customCardArchives = customCardCapture.archives,
            incompleteDataReasons = incompleteReasons.toList()
        ).also { NativeBackupCodec.validatePayload(it.payload) }
    }

    private fun collectImageAssets(
        state: GlobalMinusOneState,
        warnings: MutableList<String>,
        failOnImageError: Boolean = false,
        incompleteReasons: MutableList<String>? = null
    ): Triple<Map<String, ByteArray>, Map<String, String>, Long> {
        val assets = linkedMapOf<String, ByteArray>()
        val refs = linkedMapOf<String, String>()
        var total = 0L
        val imageRefs = NativeBackupCodec.collectImageReferences(state)
        require(imageRefs.size <= 256) { "图片引用超过 256 个，无法创建完整备份" }
        imageRefs.forEachIndexed { index, ref ->
            runCatching {
                val uri = Uri.parse(ref)
                val input: InputStream? = when (uri.scheme) {
                    "content" -> context.contentResolver.openInputStream(uri)
                    "file", null -> {
                        val file = File(if (uri.scheme == "file") requireNotNull(uri.path) else ref).canonicalFile
                        require(file.toPath().startsWith(context.filesDir.canonicalFile.toPath())) { "图片不在应用管理目录内" }
                        file.inputStream()
                    }
                    else -> error("外部或网络图片不包含在备份中")
                }
                val bytes = requireNotNull(input) { "图片无法读取" }
                    .use { NativeBackupCodec.readBounded(it, NativeBackupCodec.MAX_ASSET_BYTES) }
                validateImageDimensions(bytes)
                val path = "assets/${NativeBackupCodec.sha256(bytes)}.bin"
                if (path !in assets) {
                    require(total + bytes.size <= 32L * 1024 * 1024) { "图片总量超过 32 MiB" }
                    total += bytes.size
                    assets[path] = bytes
                }
                refs[ref] = path
            }.onFailure { err ->
                if (failOnImageError && isLocalAssetReference(ref)) {
                    throw IllegalStateException("恢复前图片 ${index + 1} 校验或读取失败：${err.message}", err)
                }
                val msg = "图片 ${index + 1} 未打包：${err.message.orEmpty().take(180)}"
                warnings += msg
                incompleteReasons?.add(msg)
            }
        }
        return Triple(assets, refs, total)
    }

    fun export(output: OutputStream): NativeBackupPayload = exportScoped(
        output = output,
        mode = BackupExportMode.FULL,
        includeCustomCards = true,
        includeCustomCardStorage = true
    )

    fun exportScoped(
        output: OutputStream,
        mode: BackupExportMode,
        selectedPageIds: Set<String> = emptySet(),
        includeCustomCards: Boolean = mode != BackupExportMode.SETTINGS_ONLY,
        includeCustomCardStorage: Boolean = false
    ): NativeBackupPayload =
        captureScoped(mode, selectedPageIds, includeCustomCards, includeCustomCardStorage).let {
            NativeBackupCodec.write(output, it)
            it.payload
        }

    fun preview(input: InputStream): DecodedNativeBackup =
        NativeBackupCodec.readCompatible(input, snapshotPrefs(library), snapshotPrefs(settings))

    fun latestRecoveryFile(): File? {
        val zips = File(context.filesDir, "native-backup-recovery").listFiles()
            ?.filter { it.isFile && it.name.startsWith("before-") && it.extension == "zip" }
            ?.sortedWith(compareByDescending<File> { it.lastModified() }.thenByDescending { it.name })
            .orEmpty()
        return zips.firstOrNull(BackupRecoveryCleanup::isReadableRecoveryZip)
    }

    /** Recovery archive is complete and closed before any replacement. Keep it on any error. */
    fun restore(
        backup: DecodedNativeBackup,
        crossFormFactorModeOverride: BackupCrossFormFactorMode? = null
    ): File {
        val settingsOnly = backup.payload.isSettingsOnlyExport()
        val autoCrossMode = crossFormFactorModeOverride ?: resolveHostScreenMetrics(context)?.let { (profile, _) ->
            val assess = CrossFormFactorBackupAdapter.assess(backup.payload.state, backup.payload.exportSummary, profile)
            if (assess.isCrossFormFactor || (profile.isLargeScreen && !assess.hasExplicitSourceMetrics)) {
                BackupCrossFormFactorMode.SMART_ADAPT
            } else {
                BackupCrossFormFactorMode.EXACT_CLONE
            }
        } ?: BackupCrossFormFactorMode.EXACT_CLONE
        return restoreSelective(
            backup,
            BackupImportSelection(
                importThemeAndPanel = true,
                importTriggersAndBall = true,
                importBrowserData = backup.payload.includesBrowserData(),
                importProfiles = backup.payload.includesProfiles(),
                selectedPageIds = if (settingsOnly) emptySet() else backup.payload.state.pages.map { it.id }.toSet(),
                pageImportMode = if (settingsOnly) PageImportMode.APPEND else PageImportMode.REPLACE_ALL,
                applySourcePanelGeometry = true,
                restoreFullUserData = backup.payload.isFullBackupExport(),
                importCompanionSettings = backup.payload.companionPreferences.isNotEmpty(),
                importAiSessions = backup.payload.aiSessionsJson.isNotBlank(),
                crossFormFactorMode = autoCrossMode
            )
        )
    }

    fun restoreSelective(backup: DecodedNativeBackup, selection: BackupImportSelection): File = synchronized(restoreLock) {
        repository.checkCanRestoreNativeBackup()
        RestoreTransactionJournal.listUnresolved(context.filesDir).firstOrNull()?.let { head ->
            error("存在未决恢复事务（${head.phase} · ${head.recoveryFileName}），请先导出或确认清除后再恢复")
        }
        verifyRestoreArchiveAssets(backup)
        val safeSelection = selection.sanitizeForPayload(backup.payload)
        val filterIds = safeSelection.customCardIdsFilter
        val hasMatchingArchiveCards = backup.customCardArchives.isNotEmpty() &&
            (filterIds == null || backup.payload.customCardPackages.keys.any { it in filterIds })
        val willRestoreCards =
            safeSelection.importCustomCards && !backup.payload.configurationOnly && hasMatchingArchiveCards
        val recovery = createPreRestoreRecoveryFile(includeCustomCards = willRestoreCards)
        val (baselineRevision, baselineState) = repository.currentStateSnapshot()
        val assetDir = File(context.filesDir, "native-backup-assets/${UUID.randomUUID()}")
        check(assetDir.mkdirs()) { "不能创建图片恢复目录" }
        var enteredTransaction = false
        var journalEntry: RestoreTransactionJournal.Entry? = null
        try {
            val replacements = writeRestoredImageAssets(backup, assetDir)
            val state = buildSafeMergedBackupState(baselineState, backup, safeSelection, replacements)
            NativeBackupCodec.validateState(state)
            val canRestoreCards = safeSelection.importCustomCards && !backup.payload.configurationOnly
            val stagedCustomCards = if (canRestoreCards && backup.customCardArchives.isNotEmpty()) {
                CustomCardBackupCodec.stageForRestore(context.filesDir, backup, safeSelection.customCardIdsFilter)
            } else emptyList()
            val priorCustomCards = if (stagedCustomCards.isNotEmpty()) {
                CustomCardBackupCodec.snapshotPriorCards(context.filesDir, stagedCustomCards.map { it.cardId })
            } else emptyList()
            val restoreBrowser = safeSelection.importBrowserData && backup.payload.includesBrowserData()
            journalEntry = RestoreTransactionJournal.begin(context.filesDir, recovery.name, assetDir.name)
            enteredTransaction = true
            commitRestoreTransaction(
                state, baselineRevision, backup, safeSelection, restoreBrowser, stagedCustomCards, priorCustomCards
            )
            CompanionBackupRegistry.notifyPostRestore(context)
            val cleared = RestoreTransactionJournal.completeAndClear(context.filesDir, journalEntry.txId)
            if (cleared) {
                runCatching {
                    BackupRecoveryCleanup.pruneOldRecoveryArtifacts(
                        context.filesDir, repository.state.value, protectedAssetDirs = setOf(assetDir.name)
                    )
                }.onFailure { err ->
                    AppRuntimeLogStore.warn(
                        RuntimeLogCategory.BACKUP,
                        "POST_RESTORE_PRUNE_WARN",
                        "恢复后清理历史恢复产物失败：${err.message ?: err.javaClass.simpleName}"
                    )
                }
            }
            return@synchronized recovery
        } catch (failure: Exception) {
            handleRestoreFailure(assetDir, enteredTransaction, journalEntry, recovery.name, failure)
        }
    }

    private fun handleRestoreFailure(
        assetDir: File,
        enteredTransaction: Boolean,
        journalEntry: RestoreTransactionJournal.Entry?,
        recoveryName: String,
        failure: Exception
    ): Nothing {
        if (!enteredTransaction) {
            assetDir.deleteRecursively()
        } else if (journalEntry != null) {
            val rollbackFailed = failure.message?.contains("回滚失败") == true
            if (rollbackFailed) {
                runCatching {
                    RestoreTransactionJournal.markRollbackFailed(
                        context.filesDir, journalEntry, failure.message.orEmpty()
                    )
                }.onFailure { journalErr ->
                    AppRuntimeLogStore.error(
                        RuntimeLogCategory.BACKUP,
                        "ROLLBACK_JOURNAL_WRITE_FAIL",
                        "写入回滚失败事务日志异常（recovery=$recoveryName）：${journalErr.message ?: journalErr.javaClass.simpleName}"
                    )
                }
            } else {
                runCatching { RestoreTransactionJournal.completeAndClear(context.filesDir, journalEntry.txId) }
                    .onFailure { clearErr ->
                        AppRuntimeLogStore.warn(
                            RuntimeLogCategory.BACKUP,
                            "RESTORE_JOURNAL_CLEAR_WARN",
                            "清理失败恢复事务日志异常：${clearErr.message ?: clearErr.javaClass.simpleName}"
                        )
                    }
                runCatching { assetDir.deleteRecursively() }
                    .onFailure { cleanErr ->
                        AppRuntimeLogStore.warn(
                            RuntimeLogCategory.BACKUP,
                            "RESTORE_ASSET_ROLLBACK_CLEAN_WARN",
                            "清理未提交图片目录 ${assetDir.name} 失败：${cleanErr.message ?: cleanErr.javaClass.simpleName}"
                        )
                    }
            }
        }
        throw IllegalStateException("恢复失败：${failure.message}。恢复前备份保留在 $recoveryName", failure)
    }

    private fun createPreRestoreRecoveryFile(includeCustomCards: Boolean): File {
        val recoveryDir = File(context.filesDir, "native-backup-recovery").apply { check(isDirectory || mkdirs()) }
        val baseName = "before-${System.currentTimeMillis()}-${UUID.randomUUID()}.zip"
        val tmp = File(recoveryDir, "$baseName.tmp")
        val recovery = File(recoveryDir, baseName)
        try {
            val snapshot = captureScoped(
                mode = BackupExportMode.FULL,
                includeCustomCards = includeCustomCards,
                includeCustomCardStorage = includeCustomCards,
                failOnCardError = includeCustomCards
            )
            tmp.outputStream().use { NativeBackupCodec.write(it, snapshot) }
            check(BackupRecoveryCleanup.isReadableRecoveryZip(tmp)) { "恢复前备份校验失败" }
            try {
                Files.move(tmp.toPath(), recovery.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(tmp.toPath(), recovery.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
            runCatching { BackupRecoveryCleanup.pruneOldRecoveryZips(context.filesDir) }
                .onFailure { err ->
                    AppRuntimeLogStore.warn(
                        RuntimeLogCategory.BACKUP,
                        "PRE_RESTORE_PRUNE_WARN",
                        "清理过期恢复前快照失败：${err.message ?: err.javaClass.simpleName}"
                    )
                }
        } catch (failure: Exception) {
            runCatching { tmp.delete() }.onFailure { err ->
                AppRuntimeLogStore.warn(RuntimeLogCategory.BACKUP, "RECOVERY_TMP_CLEAN_WARN", "清理临时恢复文件失败：${err.message}")
            }
            runCatching { recovery.delete() }.onFailure { err ->
                AppRuntimeLogStore.warn(RuntimeLogCategory.BACKUP, "RECOVERY_PARTIAL_CLEAN_WARN", "清理未完成恢复包失败：${err.message}")
            }
            throw failure
        }
        return recovery
    }

    private fun commitRestoreTransaction(
        state: GlobalMinusOneState,
        expectedStateRevision: Long,
        backup: DecodedNativeBackup,
        selection: BackupImportSelection,
        restoreBrowser: Boolean,
        stagedCustomCards: List<StagedBackupCustomCard>,
        priorCustomCards: List<PriorCustomCardSnapshot>
    ) {
        var oldLibrary: Map<String, BackupPreference> = emptyMap()
        var oldSettings: Map<String, BackupPreference> = emptyMap()
        var browserSnapshotted = false
        val hostMetrics = resolveHostScreenMetrics(context)
        val adaptedPrefs = if (hostMetrics == null) {
            backup.payload.companionPreferences
        } else {
            CrossFormFactorBackupAdapter.adaptCompanionPreferences(
                backup.payload.companionPreferences,
                hostMetrics.first,
                backup.payload.exportSummary,
                selection.crossFormFactorMode
            )
        }
        val adaptedPayload = if (adaptedPrefs === backup.payload.companionPreferences) {
            backup.payload
        } else {
            backup.payload.copy(companionPreferences = adaptedPrefs)
        }
        val (commitCompanionExtras, rollbackCompanionExtras) =
            CompanionBackupRegistry.applyTransaction(context, adaptedPayload, selection)
        repository.restoreNativeBackup(
            NativeBackupCodec.json.encodeToString(state),
            commitCompanion = {
                if (restoreBrowser) {
                    oldLibrary = snapshotPrefs(library)
                    oldSettings = snapshotPrefs(settings)
                    browserSnapshotted = true
                    check(replacePrefs(library, backup.payload.browserLibrary)) { "书签/历史写入失败" }
                    check(replacePrefs(settings, backup.payload.browserSettings)) { "浏览器设置写入失败" }
                }
                if (stagedCustomCards.isNotEmpty()) {
                    CustomCardBackupCodec.commitStagedCards(
                        context.filesDir, stagedCustomCards, selection.includeCustomCardStorage
                    )
                }
                commitCompanionExtras()
            },
            rollbackCompanion = {
                val libraryOk = !browserSnapshotted || replacePrefs(library, oldLibrary)
                val settingsOk = !browserSnapshotted || replacePrefs(settings, oldSettings)
                val cardsOk = priorCustomCards.isEmpty() ||
                    CustomCardBackupCodec.rollbackCards(context.filesDir, priorCustomCards)
                val extrasOk = rollbackCompanionExtras()
                check(libraryOk && settingsOk && cardsOk && extrasOk) { "浏览器设置或自定义卡片回滚失败" }
            },
            expectedStateRevision = expectedStateRevision
        )
    }

    private fun buildSafeMergedBackupState(
        currentState: GlobalMinusOneState,
        backup: DecodedNativeBackup,
        selection: BackupImportSelection,
        replacements: Map<String, String>
    ): GlobalMinusOneState {
        val sameInstallation = backup.payload.installationId.isNotBlank() && backup.payload.installationId == installationId()
        val ownWidgetIds = if (sameInstallation) runCatching {
            AppWidgetHost(context, WidgetHostContract.HOST_ID).appWidgetIds.toSet()
        }.getOrDefault(emptySet()) else emptySet()
        val manager = AppWidgetManager.getInstance(context)
        val mappedIncoming = NativeBackupCodec.verifiedWidgetBindings(
            NativeBackupCodec.mapImages(backup.payload.state) { ref ->
                backup.payload.assets[ref]?.let { requireNotNull(replacements[it]) } ?: ref
            }
        ) { binding ->
            binding.appWidgetId in ownWidgetIds && runCatching {
                val provider = manager.getAppWidgetInfo(binding.appWidgetId)?.provider
                provider != null && provider.packageName == binding.providerPackage && provider.className == binding.providerClass
            }.getOrDefault(false)
        }
        val safeIncoming = sanitizeExternalBackupShellCards(mappedIncoming)
        val effectiveSelection = selection.sanitizeForPayload(backup.payload)
        val hostMetrics = resolveHostScreenMetrics(context)
        val adaptedIncoming = if (hostMetrics == null) {
            safeIncoming
        } else {
            val installedPkgs = if (effectiveSelection.skipMissingApps) resolveInstalledPackageNames(context) else emptySet()
            CrossFormFactorBackupAdapter.adaptBackupForHostDevice(
                incoming = safeIncoming,
                current = currentState,
                sourceSummary = backup.payload.exportSummary,
                hostProfile = hostMetrics.first,
                installedPackages = installedPkgs,
                mode = effectiveSelection.crossFormFactorMode,
                skipMissingApps = effectiveSelection.skipMissingApps,
                skipInvalidWidgets = effectiveSelection.skipInvalidWidgets,
                useCurrentHostPanelWidth = !effectiveSelection.importThemeAndPanel
            ).state
        }
        val mergeSelection = when (effectiveSelection.crossFormFactorMode) {
            BackupCrossFormFactorMode.SMART_ADAPT ->
                if (hostMetrics != null && effectiveSelection.importThemeAndPanel) {
                    effectiveSelection.copy(applySourcePanelGeometry = true)
                } else {
                    effectiveSelection
                }
            BackupCrossFormFactorMode.CONTENT_ONLY_KEEP_HOST_LAYOUT ->
                effectiveSelection.copy(applySourcePanelGeometry = false, importTriggersAndBall = false)
            BackupCrossFormFactorMode.EXACT_CLONE -> effectiveSelection
        }
        return mergeSelectedBackupState(currentState, adaptedIncoming, mergeSelection)
    }

    private fun installationId(): String {
        val prefs = AppPrefs.open(context, AppPrefs.NATIVE_BACKUP_IDENTITY)
        return prefs.getString("installation_id", null) ?: UUID.randomUUID().toString().also {
            check(prefs.edit().putString("installation_id", it).commit()) { "不能保存备份安装标识" }
        }
    }
}

private fun isLocalAssetReference(ref: String): Boolean {
    val scheme = runCatching { Uri.parse(ref).scheme }.getOrNull()
    return scheme == "file" || scheme == null
}

private fun verifyRestoreArchiveAssets(backup: DecodedNativeBackup) {
    NativeBackupCodec.validatePayload(backup.payload)
    require(backup.assets.keys == backup.payload.assets.values.toSet()) { "资源缺失" }
    backup.assets.forEach { (name, bytes) ->
        require(
            bytes.size <= NativeBackupCodec.MAX_ASSET_BYTES &&
                name == "assets/${NativeBackupCodec.sha256(bytes)}.bin"
        ) { "资源校验失败" }
        validateImageDimensions(bytes)
    }
}

private fun writeRestoredImageAssets(backup: DecodedNativeBackup, assetDir: File): Map<String, String> =
    backup.assets.mapValues { (name, bytes) ->
        val target = File(assetDir, name.substringAfterLast('/'))
        target.outputStream().use { it.write(bytes) }
        val actualSha = NativeBackupCodec.sha256(target.readBytes())
        check(target.length() == bytes.size.toLong() && actualSha == NativeBackupCodec.sha256(bytes)) { "图片写入校验失败" }
        Uri.fromFile(target).toString()
    }

private fun validateImageDimensions(bytes: ByteArray) {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    require(
        bounds.outWidth in 1..8192 && bounds.outHeight in 1..8192 &&
            bounds.outWidth.toLong() * bounds.outHeight <= 32_000_000
    ) { "图片无效或像素尺寸超过安全上限" }
}

private fun snapshotPrefs(prefs: SharedPreferences): Map<String, BackupPreference> = prefs.all.mapValues { (_, value) ->
    toBackupPreference(value) ?: error("不支持的浏览器设置类型")
}

private fun replacePrefs(prefs: SharedPreferences, values: Map<String, BackupPreference>): Boolean {
    val editor = prefs.edit().clear()
    values.forEach { (key, value) -> writeBackupPreference(editor, key, value) }
    return editor.commit()
}
