package com.example.globalminusone.data.customcard

import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

internal data class StagedCustomCardPackage(
    val manifest: CustomCardManifest,
    val files: Map<String, ByteArray>,
    val declarativeSpec: DeclarativeCardSpec?
)

internal data class LoadedCustomCard(
    val record: CustomCardInstallRecord,
    val spec: DeclarativeCardSpec?,
    val cardDir: File? = null
)

internal object CustomCardStoreRegistry {
    private val _revision = MutableStateFlow(0L)
    val revision: StateFlow<Long> = _revision.asStateFlow()
    private val _cardRevisions = MutableStateFlow<Map<String, Long>>(emptyMap())
    val cardRevisions: StateFlow<Map<String, Long>> = _cardRevisions.asStateFlow()
    private val _errorRevision = MutableStateFlow(0L)
    val errorRevision: StateFlow<Long> = _errorRevision.asStateFlow()

    @Volatile
    var onCardsMutatedHook: (() -> Unit)? = null

    @Volatile
    var onCardStorageMutatedHook: (() -> Unit)? = null

    private val syncSuppressionDepth = AtomicInteger(0)

    fun isSyncSuppressed(): Boolean = syncSuppressionDepth.get() > 0

    inline fun <T> withSyncNotificationsSuppressed(block: () -> T): T {
        syncSuppressionDepth.incrementAndGet()
        return try {
            block()
        } finally {
            syncSuppressionDepth.decrementAndGet()
        }
    }

    fun notifyChanged(cardId: String? = null) {
        _revision.update { it + 1L }
        if (!cardId.isNullOrBlank()) {
            _cardRevisions.update { cur -> cur + (cardId to ((cur[cardId] ?: 0L) + 1L)) }
        }
        if (!isSyncSuppressed()) onCardsMutatedHook?.invoke()
    }

    fun notifyStorageMutated() {
        if (!isSyncSuppressed()) onCardStorageMutatedHook?.invoke()
    }

    fun notifyErrorChanged() {
        _errorRevision.update { it + 1L }
    }
}

internal class CustomCardPackageStore(private val rootDir: File) {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        prettyPrint = true
        encodeDefaults = true
    }

    private var recoveryAttempted = false

    fun inspectPackage(rawBytes: ByteArray, fileName: String): Result<StagedCustomCardPackage> = runCatching {
        require(rawBytes.isNotEmpty()) { "卡片文件为空" }
        require(rawBytes.size <= MAX_PACKAGE_BYTES) { "卡片包体积超过 5 MB 上限" }
        val isZip = CustomCardFileOps.hasZipMagic(rawBytes) ||
            fileName.endsWith(".zip", ignoreCase = true) ||
            fileName.endsWith(".gmocard", ignoreCase = true)
        if (isZip) return@runCatching parseZipCardBundle(rawBytes, json)
        val cleanedBytes = CustomCardInputNormalizer.stripMarkdownAndProse(rawBytes.toString(Charsets.UTF_8))
            .toByteArray(Charsets.UTF_8)
        require(cleanedBytes.isNotEmpty()) { "卡片代码内容为空" }
        val existingIds = if (rootDir.isDirectory) {
            rootDir.listFiles()?.filter { it.isDirectory }?.map { it.name }?.toSet().orEmpty()
        } else {
            emptySet()
        }
        if (CustomCardHtmlParser.looksLikeHtml(cleanedBytes, fileName)) {
            CustomCardHtmlParser.parseSingleHtml(cleanedBytes, fileName, json, existingIds)
        } else {
            parseSingleDeclarativeBundle(cleanedBytes, json, existingIds)
        }
    }

    fun commitImport(
        staged: StagedCustomCardPackage,
        overrideMeta: CustomCardInstallMeta? = null
    ): Result<CustomCardInstallRecord> = runCatching {
        synchronized(storeLock) {
            if (!rootDir.exists() && !rootDir.mkdirs() && !rootDir.isDirectory) {
                error("无法创建自定义卡片目录：${rootDir.path}")
            }
            if (!recoveryAttempted) {
                recoveryAttempted = true
                CustomCardFileOps.recoverOrphanedCardDirs(rootDir)
            }
            val cardId = staged.manifest.id
            require(CustomCardManifestValidator.ID_REGEX.matches(cardId)) { "非法卡片 id：$cardId" }
            val targetDir = File(rootDir, cardId)
            val previousStorage = File(targetDir, FILE_STORAGE).takeIf { it.isFile }?.readBytes()
            val previousMeta = readInstallRecordFromDir(targetDir, json)?.meta
            val preservedRevoked = (overrideMeta?.revokedPermissions ?: previousMeta?.revokedPermissions.orEmpty())
                .filter { CustomCardPermission.fromKey(it) != null }
                .distinct()
                .sorted()
            val stagingDir = File(rootDir, "$cardId.staging-${UUID.randomUUID()}")
            val backupDir = File(rootDir, "$cardId.backup-${UUID.randomUUID()}")
            var swapped = false
            var preserveBackup = false
            try {
                check(stagingDir.mkdirs()) { "无法创建临时安装目录" }
                CustomCardFileOps.writeStagingContents(stagingDir, staged.files, previousStorage)
                val meta = CustomCardInstallMeta(
                    enabled = overrideMeta?.enabled ?: previousMeta?.enabled ?: true,
                    installedAtMs = System.currentTimeMillis(),
                    lastError = "",
                    revokedPermissions = preservedRevoked
                )
                CustomCardFileOps.atomicWriteText(
                    File(stagingDir, FILE_META),
                    json.encodeToString(CustomCardInstallMeta.serializer(), meta)
                )
                CustomCardFileOps.swapDirectorySafely(stagingDir, targetDir, backupDir)
                swapped = true
                CustomCardStoreRegistry.notifyChanged(cardId)
                CustomCardInstallRecord(staged.manifest, meta)
            } catch (e: CustomCardFileOps.CustomCardSwapRollbackIncompleteException) {
                preserveBackup = true
                throw e
            } finally {
                if (!swapped) {
                    stagingDir.deleteRecursively()
                    if (!preserveBackup) backupDir.deleteRecursively()
                }
            }
        }
    }

    fun listInstalled(): List<CustomCardInstallRecord> = synchronized(storeLock) {
        if (!rootDir.isDirectory) return@synchronized emptyList()
        if (!recoveryAttempted) {
            recoveryAttempted = true
            CustomCardFileOps.recoverOrphanedCardDirs(rootDir)
        }
        rootDir.listFiles()
            ?.filter { it.isDirectory && CustomCardManifestValidator.ID_REGEX.matches(it.name) }
            ?.mapNotNull { dir -> readInstallRecordFromDir(dir, json) }
            ?.sortedByDescending { it.meta.installedAtMs }
            .orEmpty()
    }

    fun loadCard(cardId: String): LoadedCustomCard? = synchronized(storeLock) {
        val dir = safeCardDir(cardId) ?: return@synchronized null
        val record = readInstallRecordFromDir(dir, json) ?: return@synchronized null
        val entryFile = CustomCardFileOps.resolveContainedFile(dir, record.manifest.entry) ?: return@synchronized null
        if (!entryFile.isFile) return@synchronized null
        val spec = if (record.manifest.runtime == CustomCardRuntime.DECLARATIVE) {
            runCatching {
                json.decodeFromString(DeclarativeCardSpec.serializer(), entryFile.readText(Charsets.UTF_8))
            }.getOrNull() ?: return@synchronized null
        } else {
            null
        }
        LoadedCustomCard(record, spec, dir)
    }

    fun readEntrySource(cardId: String, maxChars: Int = 8192): String = synchronized(storeLock) {
        val dir = safeCardDir(cardId) ?: return@synchronized ""
        val record = readInstallRecordFromDir(dir, json) ?: return@synchronized ""
        val entryFile = CustomCardFileOps.resolveContainedFile(dir, record.manifest.entry) ?: return@synchronized ""
        if (!entryFile.isFile) return@synchronized ""
        runCatching { entryFile.readText(Charsets.UTF_8).take(maxChars) }.getOrDefault("")
    }

    fun setEnabled(cardId: String, enabled: Boolean): Boolean =
        updateInstallMeta(cardId) { it.copy(enabled = enabled) }

    fun setPermissionRevoked(cardId: String, permissionKey: String, revoked: Boolean): Boolean {
        val perm = CustomCardPermission.fromKey(permissionKey) ?: return false
        return updateInstallMeta(cardId) { meta ->
            val next = meta.revokedPermissions.toMutableSet()
            if (revoked) next.add(perm.key) else next.remove(perm.key)
            meta.copy(revokedPermissions = next.sorted())
        }
    }

    fun updateInstallMeta(
        cardId: String,
        transform: (CustomCardInstallMeta) -> CustomCardInstallMeta
    ): Boolean = synchronized(storeLock) {
        val dir = safeCardDir(cardId) ?: return@synchronized false
        val record = readInstallRecordFromDir(dir, json) ?: return@synchronized false
        val updated = transform(record.meta)
        CustomCardFileOps.atomicWriteText(
            File(dir, FILE_META),
            json.encodeToString(CustomCardInstallMeta.serializer(), updated)
        )
        CustomCardStoreRegistry.notifyChanged(cardId)
        true
    }

    fun exportCardZipBytes(cardId: String): Result<ByteArray> = runCatching {
        synchronized(storeLock) {
            val dir = safeCardDir(cardId) ?: error("卡片不存在：$cardId")
            CustomCardFileOps.packCardDirectoryToZip(dir)
        }
    }

    fun recordError(cardId: String, message: String) {
        synchronized(storeLock) {
            val dir = safeCardDir(cardId) ?: return
            val record = readInstallRecordFromDir(dir, json) ?: return
            val trimmed = com.example.globalminusone.data.diagnostics.AgentLogRedactor.redact(message, maxChars = 500)
            if (record.meta.lastError == trimmed) return
            if (trimmed.isNotEmpty()) {
                com.example.globalminusone.data.diagnostics.AppRuntimeLogStore.warn(
                    com.example.globalminusone.data.diagnostics.RuntimeLogCategory.CUSTOM_CARD,
                    "CARD_RUNTIME_ERR",
                    trimmed,
                    refId = cardId
                )
            }
            val updated = record.meta.copy(lastError = trimmed)
            runCatching {
                CustomCardFileOps.atomicWriteText(
                    File(dir, FILE_META),
                    json.encodeToString(CustomCardInstallMeta.serializer(), updated)
                )
                CustomCardStoreRegistry.notifyErrorChanged()
            }
        }
    }

    fun deleteCard(cardId: String): Boolean = synchronized(storeLock) {
        val dir = safeCardDir(cardId) ?: return@synchronized false
        val removed = dir.deleteRecursively()
        if (removed) CustomCardStoreRegistry.notifyChanged(cardId)
        removed
    }

    fun readStorage(cardId: String): Map<String, String> = synchronized(storeLock) {
        readStorageFromCardDir(safeCardDir(cardId), json)
    }

    fun writeStorage(cardId: String, values: Map<String, String>): Result<Unit> =
        mutateStorage(cardId) { current ->
            current.clear()
            current.putAll(values)
        }.map { }

    fun mutateStorage(
        cardId: String,
        mutator: (MutableMap<String, String>) -> Unit
    ): Result<Map<String, String>> = runCatching {
        synchronized(storeLock) {
            val dir = safeCardDir(cardId) ?: error("卡片不存在：$cardId")
            val updated = readStorageFromCardDir(dir, json).toMutableMap()
            mutator(updated)
            val encoded = json.encodeToString(
                JsonObject.serializer(),
                JsonObject(updated.mapValues { (_, v) -> JsonPrimitive(v) })
            )
            require(encoded.toByteArray(Charsets.UTF_8).size <= MAX_STORAGE_BYTES) {
                "卡片私有存储超过 256 KB 上限"
            }
            CustomCardFileOps.atomicWriteText(File(dir, FILE_STORAGE), encoded)
            CustomCardStoreRegistry.notifyStorageMutated()
            updated.toMap()
        }
    }

    private fun safeCardDir(cardId: String): File? {
        if (!CustomCardManifestValidator.ID_REGEX.matches(cardId)) return null
        if (!recoveryAttempted && rootDir.isDirectory) {
            recoveryAttempted = true
            CustomCardFileOps.recoverOrphanedCardDirs(rootDir)
        }
        val dir = File(rootDir, cardId)
        return dir.takeIf { it.isDirectory }
    }

    companion object {
        private val storeLock = Any()
        const val MAX_PACKAGE_BYTES = 5 * 1024 * 1024
        const val MAX_EXTRACTED_BYTES = 16 * 1024 * 1024
        const val MAX_ZIP_ENTRIES = 64
        const val MAX_STORAGE_BYTES = 256 * 1024
        const val FILE_MANIFEST = "manifest.json"
        const val FILE_META = "meta.json"
        const val FILE_STORAGE = "storage.json"

        fun forAppFilesDir(filesDir: File): CustomCardPackageStore =
            CustomCardPackageStore(File(filesDir, "custom_cards"))
    }
}

private fun readStorageFromCardDir(dir: File?, json: Json): Map<String, String> {
    val safeDir = dir ?: return emptyMap()
    val file = File(safeDir, CustomCardPackageStore.FILE_STORAGE)
    if (!file.isFile) return emptyMap()
    val parsed = runCatching {
        json.parseToJsonElement(file.readText(Charsets.UTF_8)).jsonObject
    }.getOrNull() ?: return emptyMap()
    return parsed.entries.mapNotNull { (k, v) ->
        val primitive = v as? JsonPrimitive ?: return@mapNotNull null
        k to (primitive.contentOrNull ?: primitive.toString())
    }.toMap()
}

private fun parseSingleDeclarativeBundle(
    rawBytes: ByteArray,
    json: Json,
    existingIds: Set<String>
): StagedCustomCardPackage {
    val normalizedText = CustomCardInputNormalizer.normalizeDeclarativeBundleJson(
        rawBytes.toString(Charsets.UTF_8),
        json,
        rawBytes,
        existingIds
    )
    val bundle = json.decodeFromString(SingleFileCustomCardBundle.serializer(), normalizedText)
    val errors = CustomCardManifestValidator.validate(bundle.manifest)
    require(errors.isEmpty()) { errors.joinToString("\n") }
    require(bundle.manifest.runtime == CustomCardRuntime.DECLARATIVE) {
        "单文件 JSON 仅支持 DECLARATIVE 运行时"
    }
    val spec = bundle.spec ?: error("单文件声明式卡片缺少 spec 定义")
    DeclarativeSpecValidator.validate(spec)
    val entryPath = bundle.manifest.entry.trim()
    val files = mapOf(
        CustomCardPackageStore.FILE_MANIFEST to json.encodeToString(CustomCardManifest.serializer(), bundle.manifest)
            .toByteArray(Charsets.UTF_8),
        entryPath to json.encodeToString(DeclarativeCardSpec.serializer(), spec).toByteArray(Charsets.UTF_8)
    )
    return StagedCustomCardPackage(bundle.manifest.copy(entry = entryPath), files, spec)
}

private fun parseZipCardBundle(rawBytes: ByteArray, json: Json): StagedCustomCardPackage {
    val files = CustomCardFileOps.extractZipEntriesSafely(rawBytes)
    val lowerNames = files.keys.map { it.lowercase(java.util.Locale.ROOT) }
    require(
        CustomCardPackageStore.FILE_META !in lowerNames &&
            CustomCardPackageStore.FILE_STORAGE !in lowerNames
    ) {
        "压缩包不允许包含保留文件 meta.json 或 storage.json"
    }
    val manifestRaw = files[CustomCardPackageStore.FILE_MANIFEST]?.toString(Charsets.UTF_8)
        ?: error("压缩包缺少 ${CustomCardPackageStore.FILE_MANIFEST}")
    val manifest = json.decodeFromString(CustomCardManifest.serializer(), manifestRaw)
    val errors = CustomCardManifestValidator.validate(manifest)
    require(errors.isEmpty()) { errors.joinToString("\n") }
    val entryPath = manifest.entry.trim()
    val entryBytes = files[entryPath] ?: error("压缩包缺少入口文件：$entryPath")
    val spec = if (manifest.runtime == CustomCardRuntime.DECLARATIVE) {
        json.decodeFromString(DeclarativeCardSpec.serializer(), entryBytes.toString(Charsets.UTF_8)).also {
            DeclarativeSpecValidator.validate(it)
        }
    } else {
        null
    }
    return StagedCustomCardPackage(manifest.copy(entry = entryPath), files, spec)
}

private fun readInstallRecordFromDir(dir: File, json: Json): CustomCardInstallRecord? {
    val manifestFile = File(dir, CustomCardPackageStore.FILE_MANIFEST)
    if (!manifestFile.isFile) return null
    val manifest = runCatching {
        json.decodeFromString(CustomCardManifest.serializer(), manifestFile.readText(Charsets.UTF_8))
    }.getOrNull() ?: return null
    val meta = File(dir, CustomCardPackageStore.FILE_META).takeIf { it.isFile }?.let { f ->
        runCatching { json.decodeFromString(CustomCardInstallMeta.serializer(), f.readText(Charsets.UTF_8)) }.getOrNull()
    } ?: CustomCardInstallMeta(enabled = true)
    return CustomCardInstallRecord(manifest, meta)
}
