package com.example.globalminusone.data.customcard

import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

internal sealed interface CustomCardStorageReadResult {
    data object Missing : CustomCardStorageReadResult
    data class Available(val values: Map<String, String>) : CustomCardStorageReadResult
    data class Corrupt(val reason: String) : CustomCardStorageReadResult
}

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
    private val _storageRevisions = MutableStateFlow<Map<String, Long>>(emptyMap())
    val storageRevisions: StateFlow<Map<String, Long>> = _storageRevisions.asStateFlow()
    private val _errorRevision = MutableStateFlow(0L)
    val errorRevision: StateFlow<Long> = _errorRevision.asStateFlow()

    fun currentCardRevision(cardId: String): Long = _cardRevisions.value[cardId] ?: 0L

    @Volatile
    var onCardsMutatedHook: (() -> Unit)? = null

    @Volatile
    var onCardStorageMutatedHook: (() -> Unit)? = null

    private val syncSuppressionDepth: ThreadLocal<Int> = ThreadLocal.withInitial { 0 }

    fun isSyncSuppressed(): Boolean = (syncSuppressionDepth.get() ?: 0) > 0

    @PublishedApi
    internal fun adjustSyncSuppression(delta: Int) {
        val next = ((syncSuppressionDepth.get() ?: 0) + delta).coerceAtLeast(0)
        if (next == 0) syncSuppressionDepth.remove() else syncSuppressionDepth.set(next)
    }

    inline fun <T> withSyncNotificationsSuppressed(block: () -> T): T {
        adjustSyncSuppression(1)
        return try {
            block()
        } finally {
            adjustSyncSuppression(-1)
        }
    }

    fun notifyChanged(cardId: String? = null) {
        _revision.update { it + 1L }
        if (!cardId.isNullOrBlank()) {
            _cardRevisions.update { cur -> cur + (cardId to ((cur[cardId] ?: 0L) + 1L)) }
        }
        if (!isSyncSuppressed()) onCardsMutatedHook?.invoke()
    }

    fun notifyStorageMutated(cardId: String? = null) {
        if (!cardId.isNullOrBlank()) {
            _storageRevisions.update { cur -> cur + (cardId to ((cur[cardId] ?: 0L) + 1L)) }
        }
        if (!isSyncSuppressed()) onCardStorageMutatedHook?.invoke()
    }

    fun notifyErrorChanged() {
        _errorRevision.update { it + 1L }
    }
}

internal class CustomCardPackageStore(internal val rootDir: File) {
    internal val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        prettyPrint = true
        encodeDefaults = true
    }

    internal var recoveryAttempted = false

    fun inspectPackage(rawBytes: ByteArray, fileName: String): Result<StagedCustomCardPackage> = runCatchingCancellable {
        require(rawBytes.isNotEmpty()) { "卡片文件为空" }
        require(rawBytes.size <= MAX_PACKAGE_BYTES) { "卡片包体积超过 5 MB 上限" }
        val isZip = CustomCardFileOps.hasZipMagic(rawBytes) ||
            fileName.endsWith(".zip", ignoreCase = true) ||
            fileName.endsWith(".gmocard", ignoreCase = true)
        if (isZip) return@runCatchingCancellable parseZipCardBundle(rawBytes, json)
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
        overrideMeta: CustomCardInstallMeta? = null,
        sourceHint: String = "",
        preservePreviousStorageOnPublisherChange: Boolean = false
    ): Result<CustomCardInstallRecord> = runCatchingCancellable {
        val installed = synchronized(storeLock) {
            ensureRootReadyForImport(this, rootDir)
            val cardId = staged.manifest.id
            require(CustomCardManifestValidator.ID_REGEX.matches(cardId)) { "非法卡片 id：$cardId" }
            val targetDir = File(rootDir, cardId)
            val plan = buildImportCommitPlan(
                store = this, targetDir = targetDir, staged = staged,
                overrideMeta = overrideMeta, sourceHint = sourceHint,
                preserveStorageOnPublisherChange = preservePreviousStorageOnPublisherChange
            )
            commitPreparedImport(cardId, targetDir, rootDir, staged, plan, json)
        }
        CustomCardStoreRegistry.notifyChanged(installed.manifest.id)
        installed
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
        val dir = findSafeCardDir(this, rootDir, cardId) ?: return@synchronized null
        val record = readInstallRecordFromDir(dir, json) ?: return@synchronized null
        val entryFile = CustomCardFileOps.resolveContainedFile(dir, record.manifest.entry) ?: return@synchronized null
        if (!entryFile.isFile) return@synchronized null
        val spec = if (record.manifest.runtime == CustomCardRuntime.DECLARATIVE) {
            runCatchingCancellable {
                json.decodeFromString(DeclarativeCardSpec.serializer(), entryFile.readText(Charsets.UTF_8))
            }.onFailure { err ->
                AppRuntimeLogStore.warn(
                    RuntimeLogCategory.CUSTOM_CARD,
                    "CARD_SPEC_DECODE_FAIL",
                    "声明式卡片规范损坏(${err.javaClass.simpleName})",
                    refId = cardId
                )
            }.getOrNull() ?: return@synchronized null
        } else {
            null
        }
        LoadedCustomCard(record, spec, dir)
    }

    fun readEntrySource(cardId: String, maxChars: Int = 8192): String = synchronized(storeLock) {
        val dir = findSafeCardDir(this, rootDir, cardId) ?: return@synchronized ""
        val record = readInstallRecordFromDir(dir, json) ?: return@synchronized ""
        val entryFile = CustomCardFileOps.resolveContainedFile(dir, record.manifest.entry) ?: return@synchronized ""
        if (!entryFile.isFile) return@synchronized ""
        runCatchingCancellable { entryFile.readText(Charsets.UTF_8).take(maxChars) }.getOrDefault("")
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
    ): Boolean {
        val written = synchronized(storeLock) {
            val dir = findSafeCardDir(this, rootDir, cardId) ?: return@synchronized false
            val record = readInstallRecordFromDir(dir, json) ?: return@synchronized false
            val updated = transform(record.meta)
            runCatchingCancellable {
                CustomCardFileOps.atomicWriteText(
                    File(dir, FILE_META),
                    json.encodeToString(CustomCardInstallMeta.serializer(), updated)
                )
                true
            }.onFailure { err ->
                AppRuntimeLogStore.warn(
                    RuntimeLogCategory.CUSTOM_CARD,
                    "CARD_META_WRITE_FAIL",
                    "${err.javaClass.simpleName}: ${err.message.orEmpty().take(120)}",
                    refId = cardId
                )
            }.getOrDefault(false)
        }
        if (written) CustomCardStoreRegistry.notifyChanged(cardId)
        return written
    }

    fun exportCardZipBytes(cardId: String): Result<ByteArray> = runCatchingCancellable {
        synchronized(storeLock) {
            val dir = findSafeCardDir(this, rootDir, cardId) ?: error("卡片不存在：$cardId")
            CustomCardFileOps.packCardDirectoryToZip(dir)
        }
    }

    fun recordError(cardId: String, message: String) {
        val updatedError = synchronized(storeLock) {
            val dir = findSafeCardDir(this, rootDir, cardId) ?: return@synchronized false
            val record = readInstallRecordFromDir(dir, json) ?: return@synchronized false
            val trimmed = com.example.globalminusone.data.diagnostics.AgentLogRedactor.redact(message, maxChars = 500)
            if (record.meta.lastError == trimmed) return@synchronized false
            if (trimmed.isNotEmpty()) {
                AppRuntimeLogStore.warn(
                    RuntimeLogCategory.CUSTOM_CARD,
                    "CARD_RUNTIME_ERR",
                    trimmed,
                    refId = cardId
                )
            }
            val updated = record.meta.copy(lastError = trimmed)
            runCatchingCancellable {
                CustomCardFileOps.atomicWriteText(
                    File(dir, FILE_META),
                    json.encodeToString(CustomCardInstallMeta.serializer(), updated)
                )
                true
            }.onFailure { err ->
                AppRuntimeLogStore.warn(
                    RuntimeLogCategory.CUSTOM_CARD,
                    "CARD_META_WRITE_FAIL",
                    "${err.javaClass.simpleName}: ${err.message.orEmpty().take(120)}",
                    refId = cardId
                )
            }.getOrDefault(false)
        }
        if (updatedError) CustomCardStoreRegistry.notifyErrorChanged()
    }

    fun deleteCard(cardId: String): Boolean {
        val removed = synchronized(storeLock) {
            val dir = findSafeCardDir(this, rootDir, cardId) ?: return@synchronized false
            val ok = dir.deleteRecursively()
            if (!ok) {
                AppRuntimeLogStore.warn(
                    RuntimeLogCategory.CUSTOM_CARD,
                    "CARD_DELETE_FAIL",
                    "卸载自定义卡片目录未完全删除",
                    refId = cardId
                )
            }
            ok
        }
        if (removed) CustomCardStoreRegistry.notifyChanged(cardId)
        return removed
    }

    fun readStorageResult(cardId: String): CustomCardStorageReadResult = synchronized(storeLock) {
        readStorageResultFromCardDir(findSafeCardDir(this, rootDir, cardId), json)
    }

    fun readStorage(cardId: String): Map<String, String> =
        (readStorageResult(cardId) as? CustomCardStorageReadResult.Available)?.values.orEmpty()

    fun writeStorage(cardId: String, values: Map<String, String>): Result<Unit> =
        mutateStorage(cardId) { current ->
            current.clear()
            current.putAll(values)
        }.map { }

    fun mutateStorage(
        cardId: String,
        mutator: (MutableMap<String, String>) -> Unit
    ): Result<Map<String, String>> = runCatchingCancellable {
        val snapshot = synchronized(storeLock) {
            val dir = findSafeCardDir(this, rootDir, cardId) ?: error("卡片不存在：$cardId")
            val updated = when (val read = readStorageResultFromCardDir(dir, json)) {
                CustomCardStorageReadResult.Missing -> LinkedHashMap()
                is CustomCardStorageReadResult.Available -> read.values.toMutableMap()
                is CustomCardStorageReadResult.Corrupt ->
                    error("卡片私有存储损坏，已拒绝盲写覆盖：${read.reason}")
            }
            mutator(updated)
            val encoded = json.encodeToString(
                JsonObject.serializer(),
                JsonObject(updated.mapValues { (_, v) -> JsonPrimitive(v) })
            )
            require(encoded.toByteArray(Charsets.UTF_8).size <= MAX_STORAGE_BYTES) {
                "卡片私有存储超过 256 KB 上限"
            }
            CustomCardFileOps.atomicWriteText(File(dir, FILE_STORAGE), encoded)
            updated.toMap()
        }
        CustomCardStoreRegistry.notifyStorageMutated(cardId)
        snapshot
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

        fun computePublisherSignature(manifest: CustomCardManifest, sourceHint: String = ""): String {
            val cleanSource = sourceHint.trim().lowercase(java.util.Locale.ROOT)
            val cleanAuthor = manifest.author.trim().lowercase(java.util.Locale.ROOT)
            val material = when {
                cleanSource.isNotEmpty() -> "source:$cleanSource|author:$cleanAuthor"
                cleanAuthor.isNotEmpty() -> "author:$cleanAuthor"
                else -> "unsigned:${manifest.runtime.name}"
            }
            val digest = java.security.MessageDigest.getInstance("SHA-256")
                .digest(material.toByteArray(Charsets.UTF_8))
            return digest.joinToString("") { "%02x".format(java.util.Locale.ROOT, it) }.take(24)
        }
    }
}

private fun findSafeCardDir(
    store: CustomCardPackageStore,
    rootDir: File,
    cardId: String
): File? {
    if (!CustomCardManifestValidator.ID_REGEX.matches(cardId)) return null
    if (!store.recoveryAttempted && rootDir.isDirectory) {
        store.recoveryAttempted = true
        CustomCardFileOps.recoverOrphanedCardDirs(rootDir)
    }
    val dir = File(rootDir, cardId)
    return dir.takeIf { it.isDirectory }
}

private fun readStorageResultFromCardDir(dir: File?, json: Json): CustomCardStorageReadResult {
    val safeDir = dir ?: return CustomCardStorageReadResult.Missing
    val file = File(safeDir, CustomCardPackageStore.FILE_STORAGE)
    if (!file.isFile) return CustomCardStorageReadResult.Missing
    val parsed = try {
        json.parseToJsonElement(file.readText(Charsets.UTF_8)).jsonObject
    } catch (e: IOException) {
        return CustomCardStorageReadResult.Corrupt("读取失败：${e.message ?: "IO"}")
    } catch (e: SerializationException) {
        return CustomCardStorageReadResult.Corrupt("JSON 格式错误：${e.message ?: "parse"}")
    } catch (e: IllegalArgumentException) {
        return CustomCardStorageReadResult.Corrupt("JSON 结构非对象：${e.message ?: "object"}")
    }
    val out = LinkedHashMap<String, String>(parsed.size)
    for ((k, v) in parsed.entries) {
        val primitive = v as? JsonPrimitive
            ?: return CustomCardStorageReadResult.Corrupt("存储字段 $k 类型无效")
        out[k] = primitive.contentOrNull ?: primitive.toString()
    }
    return CustomCardStorageReadResult.Available(out)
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
    val manifest = runCatchingCancellable {
        json.decodeFromString(CustomCardManifest.serializer(), manifestFile.readText(Charsets.UTF_8))
    }.onFailure { err ->
        AppRuntimeLogStore.warn(
            RuntimeLogCategory.CUSTOM_CARD,
            "CARD_MANIFEST_DECODE_FAIL",
            "卡片清单损坏(${err.javaClass.simpleName})",
            refId = dir.name
        )
    }.getOrNull() ?: return null
    val metaFile = File(dir, CustomCardPackageStore.FILE_META)
    var metaCorrupt = false
    val rawMeta = if (!metaFile.isFile) {
        CustomCardInstallMeta(enabled = true)
    } else {
        runCatchingCancellable {
            json.decodeFromString(CustomCardInstallMeta.serializer(), metaFile.readText(Charsets.UTF_8))
        }.onFailure { err ->
            metaCorrupt = true
            AppRuntimeLogStore.warn(
                RuntimeLogCategory.CUSTOM_CARD,
                "CARD_META_DECODE_FAIL",
                "卡片元数据损坏(${err.javaClass.simpleName})，已自动停用并收回权限",
                refId = dir.name
            )
        }.getOrNull() ?: CustomCardInstallMeta(
            enabled = false,
            lastError = "卡片元数据损坏，已自动停用并收回权限",
            revokedPermissions = manifest.parsedPermissions().map { it.key }.sorted()
        )
    }
    val sanitizedError = com.example.globalminusone.data.diagnostics.AgentLogRedactor.redact(rawMeta.lastError, maxChars = 500)
    val meta = if (!metaCorrupt && sanitizedError != rawMeta.lastError) {
        val scrubbed = rawMeta.copy(lastError = sanitizedError)
        runCatchingCancellable {
            CustomCardFileOps.atomicWriteText(
                metaFile,
                json.encodeToString(CustomCardInstallMeta.serializer(), scrubbed)
            )
        }
        scrubbed
    } else rawMeta
    return CustomCardInstallRecord(manifest, meta)
}
