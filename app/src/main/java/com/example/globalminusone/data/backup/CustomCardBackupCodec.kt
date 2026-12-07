package com.example.globalminusone.data.backup

import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.customcard.CustomCardFileOps
import com.example.globalminusone.data.customcard.CustomCardInstallMeta
import com.example.globalminusone.data.customcard.CustomCardManifestValidator
import com.example.globalminusone.data.customcard.CustomCardPackageStore
import com.example.globalminusone.data.customcard.CustomCardPermission
import com.example.globalminusone.data.customcard.CustomCardStorageReadResult
import com.example.globalminusone.data.customcard.CustomCardStoreRegistry
import com.example.globalminusone.data.customcard.StagedCustomCardPackage
import java.io.File
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

@Serializable
data class CustomCardBackupState(
    val enabled: Boolean = true,
    val revokedPermissions: List<String> = emptyList(),
    val storage: Map<String, String> = emptyMap(),
    val storageIncluded: Boolean? = null
) {
    fun hasEffectiveStorageSnapshot(): Boolean = storageIncluded ?: storage.isNotEmpty()
}

internal data class CustomCardBackupCapture(
    val packages: Map<String, String> = emptyMap(),
    val states: Map<String, CustomCardBackupState> = emptyMap(),
    val archives: Map<String, ByteArray> = emptyMap()
)

internal data class StagedBackupCustomCard(
    val cardId: String,
    val staged: StagedCustomCardPackage,
    val state: CustomCardBackupState
)

private const val CARD_STORAGE_FILE = "storage.json"

internal data class PriorCustomCardSnapshot(
    val cardId: String,
    val existed: Boolean,
    val archiveBytes: ByteArray? = null,
    val meta: CustomCardInstallMeta? = null,
    val rawStorageBytes: ByteArray? = null
)

internal object CustomCardBackupCodec {
    const val MAX_CUSTOM_CARDS = 64
    const val MAX_CUSTOM_CARD_ARCHIVE_BYTES = CustomCardPackageStore.MAX_PACKAGE_BYTES
    val ENTRY_PATH_REGEX = Regex("custom_cards/[a-z0-9][a-z0-9._-]{1,63}\\.gmocard\\.zip")

    fun collectReferencedCardIds(state: GlobalMinusOneState): Set<String> {
        val ids = linkedSetOf<String>()
        fun walkItems(items: List<ComponentItem>) {
            items.forEach { item ->
                if (item.type == ComponentType.CUSTOM_CARD && item.customCardId.isNotBlank()) {
                    ids += item.customCardId
                }
                if (item.containerComponents.isNotEmpty()) walkItems(item.containerComponents)
            }
        }
        state.pages.forEach { walkItems(it.components) }
        state.subPanelLibrary.forEach { tpl -> tpl.pages.forEach { walkItems(it.components) } }
        state.profiles.forEach { profile ->
            if (profile.stateJson.isNotBlank()) {
                runCatching {
                    NativeBackupCodec.json.decodeFromString<GlobalMinusOneState>(profile.stateJson)
                }.getOrNull()?.let { snap -> ids += collectReferencedCardIds(snap) }
            }
        }
        return ids
    }

    @Suppress("LongParameterList")
    fun captureForBackup(
        filesDir: File,
        mode: BackupExportMode,
        scopedState: GlobalMinusOneState,
        includeCustomCards: Boolean,
        includeStorage: Boolean,
        warnings: MutableList<String>,
        failOnCardError: Boolean = false,
        incompleteReasons: MutableList<String>? = null
    ): CustomCardBackupCapture {
        if (!includeCustomCards || mode == BackupExportMode.SETTINGS_ONLY) return CustomCardBackupCapture()
        val store = CustomCardPackageStore.forAppFilesDir(filesDir)
        val installed = store.listInstalled()
        val selected = when (mode) {
            BackupExportMode.FULL -> installed
            BackupExportMode.SELECTED_PAGES -> {
                val wanted = collectReferencedCardIds(scopedState)
                val byId = installed.associateBy { it.manifest.id }
                wanted.filter { it !in byId }.forEach { missingId ->
                    val msg = "自定义卡片 $missingId 未在本机安装，无法写入备份包。"
                    warnings += msg
                    incompleteReasons?.add(msg)
                }
                wanted.mapNotNull { byId[it] }
            }
            BackupExportMode.SETTINGS_ONLY -> emptyList()
        }
        require(selected.size <= MAX_CUSTOM_CARDS) { "自定义卡片数量超过 $MAX_CUSTOM_CARDS 个上限" }
        val packages = linkedMapOf<String, String>()
        val states = linkedMapOf<String, CustomCardBackupState>()
        val archives = linkedMapOf<String, ByteArray>()
        selected.forEach { rec ->
            val cardId = rec.manifest.id
            store.exportCardZipBytes(cardId)
                .onSuccess { zipBytes ->
                    val entryPath = "custom_cards/$cardId.gmocard.zip"
                    val (storageMap, storageOk) = readCardStorageSnapshot(
                        store, cardId, includeStorage, failOnCardError, warnings, incompleteReasons
                    )
                    packages[cardId] = entryPath
                    archives[entryPath] = zipBytes
                    states[cardId] = CustomCardBackupState(
                        enabled = rec.meta.enabled,
                        revokedPermissions = rec.meta.revokedPermissions,
                        storage = storageMap,
                        storageIncluded = storageOk
                    )
                }
                .onFailure { err ->
                    if (failOnCardError) {
                        throw IllegalStateException("恢复前自定义卡片 $cardId 快照失败，已中止恢复：${err.message}", err)
                    }
                    val msg = "自定义卡片 $cardId 未打包：${err.message.orEmpty().take(120)}"
                    warnings += msg
                    incompleteReasons?.add(msg)
                }
        }
        return CustomCardBackupCapture(packages, states, archives)
    }

    @Suppress("LongParameterList")
    private fun readCardStorageSnapshot(
        store: CustomCardPackageStore,
        cardId: String,
        includeStorage: Boolean,
        failOnCardError: Boolean,
        warnings: MutableList<String>,
        incompleteReasons: MutableList<String>?
    ): Pair<Map<String, String>, Boolean> {
        if (!includeStorage) return emptyMap<String, String>() to false
        return when (val read = store.readStorageResult(cardId)) {
            CustomCardStorageReadResult.Missing -> emptyMap<String, String>() to true
            is CustomCardStorageReadResult.Available -> read.values to true
            is CustomCardStorageReadResult.Corrupt -> {
                if (failOnCardError) {
                    error("恢复前自定义卡片 $cardId 私有存储损坏，已中止快照：${read.reason}")
                }
                val msg = "自定义卡片 $cardId 私有存储损坏（${read.reason}），已跳过该卡存储以免误覆为空。"
                warnings += msg
                incompleteReasons?.add(msg)
                emptyMap<String, String>() to false
            }
        }
    }

    fun validatePayloadSection(payload: NativeBackupPayload) {
        require(payload.customCardPackages.size <= MAX_CUSTOM_CARDS) { "备份中自定义卡片数量超过上限" }
        payload.customCardPackages.forEach { (id, entryPath) ->
            require(CustomCardManifestValidator.ID_REGEX.matches(id)) { "备份中卡片 ID 非法：$id" }
            require(entryPath == "custom_cards/$id.gmocard.zip" && ENTRY_PATH_REGEX.matches(entryPath)) {
                "备份中卡片归档路径无效：$entryPath"
            }
        }
        require(payload.customCardStates.keys.all { it in payload.customCardPackages }) {
            "自定义卡片状态与安装包清单不一致"
        }
        payload.customCardStates.forEach { (_, st) ->
            require(st.revokedPermissions.size <= 64 && st.revokedPermissions.all { CustomCardPermission.fromKey(it) != null }) {
                "自定义卡片撤销权限列表无效"
            }
            require(st.storage.size <= 512) { "自定义卡片存储条目过多" }
            val encodedSize = NativeBackupCodec.json.encodeToString(
                JsonObject.serializer(),
                JsonObject(st.storage.mapValues { (_, v) -> JsonPrimitive(v) })
            ).toByteArray(Charsets.UTF_8).size
            require(encodedSize <= CustomCardPackageStore.MAX_STORAGE_BYTES) { "自定义卡片存储超过 256 KB 上限" }
        }
    }

    fun stageForRestore(
        filesDir: File,
        backup: DecodedNativeBackup,
        allowedCardIds: Set<String>? = null
    ): List<StagedBackupCustomCard> {
        val store = CustomCardPackageStore.forAppFilesDir(filesDir)
        val filteredPackages = backup.payload.customCardPackages.filterKeys {
            allowedCardIds == null || it in allowedCardIds
        }
        return filteredPackages.map { (cardId, entryPath) ->
            val zipBytes = requireNotNull(backup.customCardArchives[entryPath]) { "缺少自定义卡片包：$cardId" }
            require(CustomCardFileOps.hasZipMagic(zipBytes) && zipBytes.size <= MAX_CUSTOM_CARD_ARCHIVE_BYTES) {
                "自定义卡片包无效：$cardId"
            }
            val staged = store.inspectPackage(zipBytes, "$cardId.gmocard.zip").getOrElse { err ->
                throw IllegalArgumentException("自定义卡片 $cardId 校验失败：${err.message}", err)
            }
            require(staged.manifest.id == cardId) { "自定义卡片包 ID 不匹配：$cardId" }
            val st = backup.payload.customCardStates[cardId] ?: CustomCardBackupState()
            StagedBackupCustomCard(cardId = cardId, staged = staged, state = st)
        }
    }

    fun snapshotPriorCards(filesDir: File, cardIds: List<String>): List<PriorCustomCardSnapshot> {
        val store = CustomCardPackageStore.forAppFilesDir(filesDir)
        val installed = store.listInstalled().associateBy { it.manifest.id }
        val customCardsRoot = File(filesDir, "custom_cards")
        return cardIds.map { id ->
            val cardDir = File(customCardsRoot, id)
            if (!cardDir.exists()) {
                PriorCustomCardSnapshot(cardId = id, existed = false)
            } else {
                val rec = installed[id]
                    ?: throw IllegalStateException("无法读取现有自定义卡片 $id 元数据，已取消恢复以保护现有卡片")
                val zip = store.exportCardZipBytes(id).getOrElse { err ->
                    throw IllegalStateException("无法快照现有自定义卡片 $id：${err.message}", err)
                }
                val storageFile = File(cardDir, CARD_STORAGE_FILE)
                val rawStorage = if (storageFile.isFile) storageFile.readBytes() else null
                PriorCustomCardSnapshot(
                    cardId = id,
                    existed = true,
                    archiveBytes = zip,
                    meta = rec.meta,
                    rawStorageBytes = rawStorage
                )
            }
        }
    }

    fun commitStagedCards(
        filesDir: File,
        cards: List<StagedBackupCustomCard>,
        includeStorage: Boolean
    ) {
        val store = CustomCardPackageStore.forAppFilesDir(filesDir)
        val existingById = store.listInstalled().associateBy { it.manifest.id }
        CustomCardStoreRegistry.withSyncNotificationsSuppressed {
            cards.forEach { item ->
                val localMeta = existingById[item.cardId]?.meta
                val mergedEnabled = if (localMeta != null) localMeta.enabled && item.state.enabled else item.state.enabled
                val mergedRevoked = (localMeta?.revokedPermissions.orEmpty() + item.state.revokedPermissions)
                    .distinct()
                    .sorted()
                val meta = CustomCardInstallMeta(
                    enabled = mergedEnabled,
                    revokedPermissions = mergedRevoked
                )
                store.commitImport(item.staged, overrideMeta = meta).getOrThrow()
                if (includeStorage && item.state.hasEffectiveStorageSnapshot()) {
                    store.writeStorage(item.cardId, item.state.storage).getOrThrow()
                }
            }
        }
    }

    fun rollbackCards(filesDir: File, priors: List<PriorCustomCardSnapshot>): Boolean {
        val store = CustomCardPackageStore.forAppFilesDir(filesDir)
        val customCardsRoot = File(filesDir, "custom_cards")
        var allOk = true
        CustomCardStoreRegistry.withSyncNotificationsSuppressed {
            priors.forEach { prior ->
                if (!prior.existed) {
                    if (File(customCardsRoot, prior.cardId).exists() && !store.deleteCard(prior.cardId)) {
                        allOk = false
                    }
                } else if (!restorePriorSnapshot(store, customCardsRoot, prior)) {
                    allOk = false
                }
            }
        }
        return allOk
    }

    private fun restorePriorSnapshot(
        store: CustomCardPackageStore,
        customCardsRoot: File,
        prior: PriorCustomCardSnapshot
    ): Boolean = runCatching {
        val zip = requireNotNull(prior.archiveBytes) { "缺少卡片快照" }
        val staged = store.inspectPackage(zip, "${prior.cardId}.gmocard.zip").getOrThrow()
        store.commitImport(staged, overrideMeta = prior.meta).getOrThrow()
        val storageTarget = File(File(customCardsRoot, prior.cardId), CARD_STORAGE_FILE)
        val rawStorage = prior.rawStorageBytes
        if (rawStorage != null) {
            CustomCardFileOps.atomicWriteBytes(storageTarget, rawStorage)
        } else if (storageTarget.exists() && !storageTarget.delete()) {
            error("无法清理旧存储快照：${prior.cardId}")
        }
    }.isSuccess
}
