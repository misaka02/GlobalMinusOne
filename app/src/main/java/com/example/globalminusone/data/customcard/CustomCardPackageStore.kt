package com.example.globalminusone.data.customcard

import java.io.File
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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
    val spec: DeclarativeCardSpec?
)

internal object CustomCardStoreRegistry {
    private val _revision = MutableStateFlow(0L)
    val revision: StateFlow<Long> = _revision.asStateFlow()

    fun notifyChanged() {
        _revision.value = _revision.value + 1L
    }
}

internal class CustomCardPackageStore(private val rootDir: File) {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        prettyPrint = true
        encodeDefaults = true
    }

    fun inspectPackage(rawBytes: ByteArray, fileName: String): Result<StagedCustomCardPackage> = runCatching {
        require(rawBytes.isNotEmpty()) { "卡片文件为空" }
        require(rawBytes.size <= MAX_PACKAGE_BYTES) { "卡片包体积超过 5 MB 上限" }
        val isZip = CustomCardFileOps.hasZipMagic(rawBytes) ||
            fileName.endsWith(".zip", ignoreCase = true) ||
            fileName.endsWith(".gmocard", ignoreCase = true)
        if (isZip) inspectZipBundle(rawBytes) else inspectSingleJson(rawBytes)
    }

    fun commitImport(staged: StagedCustomCardPackage): Result<CustomCardInstallRecord> = runCatching {
        synchronized(storeLock) {
            ensureRootDir()
            val cardId = staged.manifest.id
            require(CustomCardManifestValidator.ID_REGEX.matches(cardId)) { "非法卡片 id：$cardId" }
            val targetDir = File(rootDir, cardId)
            val previousStorage = File(targetDir, FILE_STORAGE).takeIf { it.isFile }?.readBytes()
            val stagingDir = File(rootDir, "$cardId.staging-${UUID.randomUUID()}")
            val backupDir = File(rootDir, "$cardId.backup-${UUID.randomUUID()}")
            var swapped = false
            try {
                check(stagingDir.mkdirs()) { "无法创建临时安装目录" }
                writeStagingContents(stagingDir, staged, previousStorage)
                val meta = CustomCardInstallMeta(
                    enabled = true,
                    installedAtMs = System.currentTimeMillis(),
                    lastError = ""
                )
                CustomCardFileOps.atomicWriteText(
                    File(stagingDir, FILE_META),
                    json.encodeToString(CustomCardInstallMeta.serializer(), meta)
                )
                CustomCardFileOps.swapDirectorySafely(stagingDir, targetDir, backupDir)
                swapped = true
                CustomCardStoreRegistry.notifyChanged()
                CustomCardInstallRecord(staged.manifest, meta)
            } finally {
                if (!swapped) {
                    stagingDir.deleteRecursively()
                    backupDir.deleteRecursively()
                }
            }
        }
    }

    fun listInstalled(): List<CustomCardInstallRecord> = synchronized(storeLock) {
        if (!rootDir.isDirectory) return@synchronized emptyList()
        rootDir.listFiles()
            ?.filter { it.isDirectory && CustomCardManifestValidator.ID_REGEX.matches(it.name) }
            ?.mapNotNull { dir -> readRecord(dir) }
            ?.sortedByDescending { it.meta.installedAtMs }
            .orEmpty()
    }

    fun loadCard(cardId: String): LoadedCustomCard? = synchronized(storeLock) {
        val dir = safeCardDir(cardId) ?: return@synchronized null
        val record = readRecord(dir) ?: return@synchronized null
        val spec = if (record.manifest.runtime == CustomCardRuntime.DECLARATIVE) {
            val entryFile = CustomCardFileOps.resolveContainedFile(dir, record.manifest.entry) ?: return@synchronized null
            if (!entryFile.isFile) return@synchronized null
            runCatching {
                json.decodeFromString(DeclarativeCardSpec.serializer(), entryFile.readText(Charsets.UTF_8))
            }.getOrNull()
        } else {
            null
        }
        LoadedCustomCard(record, spec)
    }

    fun setEnabled(cardId: String, enabled: Boolean): Boolean = synchronized(storeLock) {
        val dir = safeCardDir(cardId) ?: return@synchronized false
        val record = readRecord(dir) ?: return@synchronized false
        val updated = record.meta.copy(enabled = enabled)
        CustomCardFileOps.atomicWriteText(
            File(dir, FILE_META),
            json.encodeToString(CustomCardInstallMeta.serializer(), updated)
        )
        CustomCardStoreRegistry.notifyChanged()
        true
    }

    fun recordError(cardId: String, message: String) {
        synchronized(storeLock) {
            val dir = safeCardDir(cardId) ?: return
            val record = readRecord(dir) ?: return
            val trimmed = message.trim().take(500)
            if (record.meta.lastError == trimmed) return
            val updated = record.meta.copy(lastError = trimmed)
            runCatching {
                CustomCardFileOps.atomicWriteText(
                    File(dir, FILE_META),
                    json.encodeToString(CustomCardInstallMeta.serializer(), updated)
                )
                CustomCardStoreRegistry.notifyChanged()
            }
        }
    }

    fun deleteCard(cardId: String): Boolean = synchronized(storeLock) {
        val dir = safeCardDir(cardId) ?: return@synchronized false
        val removed = dir.deleteRecursively()
        if (removed) CustomCardStoreRegistry.notifyChanged()
        removed
    }

    fun readStorage(cardId: String): Map<String, String> = synchronized(storeLock) {
        val dir = safeCardDir(cardId) ?: return@synchronized emptyMap()
        val file = File(dir, FILE_STORAGE)
        if (!file.isFile) return@synchronized emptyMap()
        val parsed = runCatching {
            json.parseToJsonElement(file.readText(Charsets.UTF_8)).jsonObject
        }.getOrNull() ?: return@synchronized emptyMap()
        parsed.entries.mapNotNull { (k, v) ->
            val primitive = v as? JsonPrimitive ?: return@mapNotNull null
            k to (primitive.contentOrNull ?: primitive.toString())
        }.toMap()
    }

    fun writeStorage(cardId: String, values: Map<String, String>): Result<Unit> = runCatching {
        synchronized(storeLock) {
            val dir = safeCardDir(cardId) ?: error("卡片不存在：$cardId")
            val encoded = json.encodeToString(
                JsonObject.serializer(),
                JsonObject(values.mapValues { (_, v) -> JsonPrimitive(v) })
            )
            require(encoded.toByteArray(Charsets.UTF_8).size <= MAX_STORAGE_BYTES) {
                "卡片私有存储超过 256 KB 上限"
            }
            CustomCardFileOps.atomicWriteText(File(dir, FILE_STORAGE), encoded)
        }
    }

    private fun inspectSingleJson(rawBytes: ByteArray): StagedCustomCardPackage {
        val bundle = json.decodeFromString(SingleFileCustomCardBundle.serializer(), rawBytes.toString(Charsets.UTF_8))
        val errors = CustomCardManifestValidator.validate(bundle.manifest)
        require(errors.isEmpty()) { errors.joinToString("\n") }
        require(bundle.manifest.runtime == CustomCardRuntime.DECLARATIVE) {
            "单文件 JSON 仅支持 DECLARATIVE 运行时"
        }
        val spec = bundle.spec ?: error("单文件声明式卡片缺少 spec 定义")
        DeclarativeSpecValidator.validate(spec)
        val entryPath = bundle.manifest.entry.trim()
        val files = mapOf(
            FILE_MANIFEST to json.encodeToString(CustomCardManifest.serializer(), bundle.manifest).toByteArray(Charsets.UTF_8),
            entryPath to json.encodeToString(DeclarativeCardSpec.serializer(), spec).toByteArray(Charsets.UTF_8)
        )
        return StagedCustomCardPackage(bundle.manifest.copy(entry = entryPath), files, spec)
    }

    private fun inspectZipBundle(rawBytes: ByteArray): StagedCustomCardPackage {
        val files = CustomCardFileOps.extractZipEntriesSafely(rawBytes)
        require(FILE_META !in files.keys.map { it.lowercase() } && FILE_STORAGE !in files.keys.map { it.lowercase() }) {
            "压缩包不允许包含保留文件 meta.json 或 storage.json"
        }
        val manifestRaw = files[FILE_MANIFEST]?.toString(Charsets.UTF_8) ?: error("压缩包缺少 $FILE_MANIFEST")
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

    private fun writeStagingContents(
        stagingDir: File,
        staged: StagedCustomCardPackage,
        previousStorage: ByteArray?
    ) {
        val stagingCanonical = stagingDir.canonicalPath
        for ((relPath, bytes) in staged.files) {
            val target = CustomCardFileOps.resolveContainedFile(stagingDir, relPath)
                ?: error("路径越界：$relPath")
            check(target.canonicalPath.startsWith(stagingCanonical + File.separator)) { "路径越界：$relPath" }
            target.parentFile?.mkdirs()
            CustomCardFileOps.atomicWriteBytes(target, bytes)
        }
        if (previousStorage != null) {
            CustomCardFileOps.atomicWriteBytes(File(stagingDir, FILE_STORAGE), previousStorage)
        }
    }

    private fun readRecord(dir: File): CustomCardInstallRecord? {
        val manifestFile = File(dir, FILE_MANIFEST)
        if (!manifestFile.isFile) return null
        val manifest = runCatching {
            json.decodeFromString(CustomCardManifest.serializer(), manifestFile.readText(Charsets.UTF_8))
        }.getOrNull() ?: return null
        val meta = File(dir, FILE_META).takeIf { it.isFile }?.let { f ->
            runCatching { json.decodeFromString(CustomCardInstallMeta.serializer(), f.readText(Charsets.UTF_8)) }.getOrNull()
        } ?: CustomCardInstallMeta(enabled = true)
        return CustomCardInstallRecord(manifest, meta)
    }

    private fun safeCardDir(cardId: String): File? {
        if (!CustomCardManifestValidator.ID_REGEX.matches(cardId)) return null
        val dir = File(rootDir, cardId)
        return dir.takeIf { it.isDirectory }
    }

    private fun ensureRootDir() {
        if (!rootDir.exists() && !rootDir.mkdirs() && !rootDir.isDirectory) {
            error("无法创建自定义卡片目录：${rootDir.path}")
        }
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
