package com.example.globalminusone.screenassistant

import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import androidx.core.content.pm.PackageInfoCompat
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.data.storage.GitHubMirrorPrefixStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.util.Locale
import java.util.zip.ZipFile

/**
 * Single unified OCR asset store & ARM64 native ORT runtime manager.
 * Zero models and zero native binaries are packaged into the main APK.
 */
internal class OcrModelStore(private val context: Context) {

    private val modelDir = File(context.noBackupFilesDir, "ocr-models-v1")
    private val legacyModelDir = File(context.noBackupFilesDir, "ocr-wasm-v1")
    private val nativeDir = File(context.noBackupFilesDir, "ocr-native-arm64-v1")
    private val appVersionCode: Long = runCatchingCancellable {
        PackageInfoCompat.getLongVersionCode(context.packageManager.getPackageInfo(context.packageName, 0))
    }.getOrDefault(100L)
    private val nativeOnline by lazy {
        NativeOcrPublishedCatalog(nativeDir, appVersionCode, mirrorPrefixProvider = { GitHubMirrorPrefixStore.getMirrorPrefix(context) })
    }
    private val mirrorPrefix: String
        get() = GitHubMirrorPrefixStore.getMirrorPrefix(context)

    @Serializable
    internal data class NativeInstalledRecord(
        val version: String,
        val ortVersion: String,
        val revision: Long,
        val members: List<NativeOcrMember>
    )

    internal data class VerifiedNativeBinaries(
        val execFile: File,
        val ortLibFile: File,
        val record: NativeInstalledRecord,
        val execSha256: String,
        val ortSha256: String
    )

    internal class NativeInventory(
        val arm64Supported: Boolean,
        val installed: Boolean,
        val installedVersion: String,
        val ortVersion: String,
        val revoked: Boolean,
        val remoteCatalog: NativeOcrCatalog?,
        val expectedArchiveBytes: Long
    )

    internal data class ModelRoutes(val pack: OcrModelPack, val detFile: File, val recFile: File, val dictFile: File?)

    fun allModels(): List<OcrModelPack> = (CURATED_PACKS + customModels()).distinctBy { it.id }

    fun modelById(id: String): OcrModelPack? = allModels().firstOrNull { it.id == id }

    private fun readCustomModelsFile(file: File): List<OcrModelPack> {
        if (!file.exists()) return emptyList()
        return runCatchingCancellable {
            json.decodeFromString<List<OcrModelPack>>(readMetadata(file))
        }.getOrElse { err ->
            AppRuntimeLogStore.warn(
                RuntimeLogCategory.OCR,
                "OCR_CUSTOM_META_CORRUPT",
                "${file.name}: ${err.message ?: err.javaClass.simpleName}"
            )
            emptyList()
        }
    }

    fun customModels(): List<OcrModelPack> =
        (readCustomModelsFile(customModelsRecord) + readCustomModelsFile(legacyCustomModelsRecord))
            .distinctBy { it.id }

    private fun findVerifiedModelFile(asset: OcrFileAsset): File? =
        OcrAssetStorageSupport.checkedAssetFile(modelDir, asset)
            ?: OcrAssetStorageSupport.checkedAssetFile(legacyModelDir, asset)

    fun isModelReady(id: String): Boolean = resolveModelRoutes(id) != null

    fun firstReadyModelId(preferredIds: List<String> = listOf("v6_small", "ch_v5", "v6_tiny", "en_v5")): String? =
        preferredIds.firstOrNull(::isModelReady) ?: allModels().firstOrNull { isModelReady(it.id) }?.id

    fun resolveModelRoutes(id: String): ModelRoutes? {
        if (!validModelId(id)) return null
        val pack = modelById(id) ?: return null
        val det = findVerifiedModelFile(pack.detAsset) ?: return null
        val rec = findVerifiedModelFile(pack.recAsset) ?: return null
        val dict = pack.dictAsset?.let { d ->
            findVerifiedModelFile(d) ?: return null
        }
        return ModelRoutes(pack, det, rec, dict)
    }

    suspend fun downloadModel(id: String, onProgress: (String, Long, Long) -> Unit) = withContext(Dispatchers.IO) {
        downloadGate.withLock {
            val pack = modelById(id) ?: error("未找到指定 OCR 模型: $id")
            val missing = pack.files.filter { findVerifiedModelFile(it) == null }
            if (missing.isNotEmpty()) {
                OcrAssetStorageSupport.installFiles(modelDir, missing, onProgress, mirrorPrefix)
            }
        }
    }

    suspend fun importLocalPaddleModel(
        recUri: Uri,
        detUri: Uri?,
        dictUri: Uri?,
        title: String
    ): OcrModelPack = withContext(Dispatchers.IO) {
        downloadGate.withLock {
            val recName = resolveUriName(recUri) ?: "custom_rec.onnx"
            require(recName.endsWith(".onnx", true)) { "PP-OCR 识别模型需为 .onnx 文件" }
            val recAsset = requireNotNull(context.contentResolver.openInputStream(recUri)) { "无法读取识别模型文件" }
                .use { OcrAssetStorageSupport.importLocalFile(modelDir, recName, it, 112L * 1024 * 1024) }
            val detAsset = if (detUri != null) {
                val detName = resolveUriName(detUri) ?: "custom_det.onnx"
                require(detName.endsWith(".onnx", true)) { "检测模型需为 .onnx 文件" }
                requireNotNull(context.contentResolver.openInputStream(detUri)) { "无法读取检测模型文件" }
                    .use { OcrAssetStorageSupport.importLocalFile(modelDir, detName, it, 112L * 1024 * 1024) }
            } else {
                val baseDet = SHARED_DET_V5
                if (findVerifiedModelFile(baseDet) == null) {
                    OcrAssetStorageSupport.installFiles(modelDir, listOf(baseDet), { _, _, _ -> }, mirrorPrefix)
                }
                baseDet
            }
            val dictAsset = dictUri?.let { u ->
                requireNotNull(context.contentResolver.openInputStream(u)) { "无法读取字典文件" }.use {
                    OcrAssetStorageSupport.importLocalFile(modelDir, resolveUriName(u) ?: "dict.txt", it, 2L * 1024 * 1024)
                }
            }
            val cleanId = ("custom_" + recName.removeSuffix(".onnx").lowercase(Locale.US)
                .replace(Regex("[^a-z0-9_]"), "_").replace(Regex("_+"), "_").trim('_')).take(40) +
                "_" + recAsset.sha256.take(6)
            val pack = OcrModelPack(
                id = cleanId,
                title = title.trim().ifBlank { "自定义 ONNX (${recName.removeSuffix(".onnx")})" },
                detAsset = detAsset,
                recAsset = recAsset,
                dictAsset = dictAsset,
                isCustom = true
            )
            val updated = customModels().filterNot { it.id == pack.id } + pack
            writeMetadata(customModelsRecord, json.encodeToString(updated))
            pack
        }
    }

    suspend fun deleteModel(id: String) = withContext(Dispatchers.IO) {
        downloadGate.withLock {
            val pack = modelById(id) ?: return@withLock
            val remaining = allModels().filterNot { it.id == id }
            val stillNeededShas = remaining.flatMapTo(HashSet()) { it.files.map { f -> f.sha256 } }
            pack.files.forEach { f ->
                if (f.sha256 !in stillNeededShas) {
                    File(modelDir, f.sha256).delete()
                    File(legacyModelDir, f.sha256).delete()
                    OcrAssetStorageSupport.evictStamp(f.sha256)
                }
            }
            if (pack.isCustom) {
                val nextPrimary = readCustomModelsFile(customModelsRecord).filterNot { it.id == id }
                if (nextPrimary.isEmpty()) customModelsRecord.delete()
                else writeMetadata(customModelsRecord, json.encodeToString(nextPrimary))
                val nextLegacy = readCustomModelsFile(legacyCustomModelsRecord).filterNot { it.id == id }
                if (nextLegacy.isEmpty()) legacyCustomModelsRecord.delete()
                else writeMetadata(legacyCustomModelsRecord, json.encodeToString(nextLegacy))
            }
        }
    }

    fun isDeviceArm64(): Boolean = isAbiListArm64(Build.SUPPORTED_ABIS)

    fun cachedNativeCatalog(): NativeOcrCatalog? = nativeOnline.cached()

    suspend fun refreshNative(): NativeOcrCatalog? = nativeOnline.refresh()

    fun nativeInventory(): NativeInventory {
        val remote = cachedNativeCatalog()
        val revoked = remote?.revoked == true
        val verified = if (revoked) null else resolveVerifiedNativeBinaries()
        return NativeInventory(
            arm64Supported = isDeviceArm64(),
            installed = verified != null,
            installedVersion = verified?.record?.version.orEmpty(),
            ortVersion = verified?.record?.ortVersion ?: remote?.ortVersion ?: "1.22.0",
            revoked = revoked,
            remoteCatalog = remote,
            expectedArchiveBytes = remote?.archive?.bytes ?: 18_750_000L
        )
    }

    fun resolveVerifiedNativeBinaries(): VerifiedNativeBinaries? {
        if (!isDeviceArm64() || cachedNativeCatalog()?.revoked == true) return null
        val rec = readInstalledNativeRecord() ?: return null
        val ex = rec.members.firstOrNull { it.name == "gmo-ocr-native" && it.executable } ?: return null
        val ort = rec.members.firstOrNull { it.name == "libonnxruntime.so" } ?: return null
        val exFile = OcrAssetStorageSupport.checkedAssetFile(
            nativeDir,
            OcrFileAsset(ex.name, OcrAssetStorageSupport.LOCAL_IMPORT_ORIGIN + ex.name, ex.sha256, ex.bytes)
        ) ?: return null
        val ortFile = OcrAssetStorageSupport.checkedAssetFile(
            nativeDir,
            OcrFileAsset(ort.name, OcrAssetStorageSupport.LOCAL_IMPORT_ORIGIN + ort.name, ort.sha256, ort.bytes)
        ) ?: return null
        return if (hasValidElf64AArch64Header(exFile) && hasValidElf64AArch64Header(ortFile)) {
            VerifiedNativeBinaries(exFile, ortFile, rec, ex.sha256, ort.sha256)
        } else {
            null
        }
    }

    suspend fun downloadNativeRuntime(onProgress: (String, Long, Long) -> Unit): NativeInstalledRecord =
        withContext(Dispatchers.IO) {
            downloadGate.withLock {
                check(isDeviceArm64()) { "当前设备不是 arm64-v8a 架构" }
                val cat = nativeOnline.refresh() ?: error("尚未发现已发布的原生 ARM64 OCR 资源版本，可导入本地 ZIP 包")
                check(!cat.revoked) { "该原生 OCR 资源版本已被在线目录撤回" }
                val prevHashes = readInstalledNativeRecord()?.members?.map { it.sha256 }?.toSet().orEmpty()
                val tmpZip = OcrAssetStorageSupport.createTempFileIn(nativeDir)
                try {
                    OcrAssetStorageSupport.downloadAsset(requireNotNull(cat.archive), tmpZip, onProgress, mirrorPrefix)
                    val asAssets = cat.files.map {
                        OcrFileAsset(it.name, OcrAssetStorageSupport.LOCAL_IMPORT_ORIGIN + it.name, it.sha256, it.bytes)
                    }
                    OcrAssetStorageSupport.installArchive(nativeDir, tmpZip, asAssets)
                    val exF = requireNotNull(OcrAssetStorageSupport.checkedAssetFile(nativeDir, asAssets.first { it.name == "gmo-ocr-native" }))
                    val ortF = requireNotNull(OcrAssetStorageSupport.checkedAssetFile(nativeDir, asAssets.first { it.name == "libonnxruntime.so" }))
                    check(hasValidElf64AArch64Header(exF) && hasValidElf64AArch64Header(ortF)) { "原生引擎二进制 ELF 头部无效" }
                    NativeInstalledRecord(cat.version, cat.ortVersion, cat.revision, cat.files).also { rec ->
                        writeMetadata(nativeRecordFile, json.encodeToString(rec))
                        val nextHashes = rec.members.map { it.sha256 }.toSet()
                        cleanupOrphanNativeHashes(nativeDir, prevHashes - nextHashes)
                    }
                } finally {
                    tmpZip.delete()
                }
            }
        }

    suspend fun importNativeRuntimeArchive(uri: Uri): NativeInstalledRecord = withContext(Dispatchers.IO) {
        downloadGate.withLock {
            check(isDeviceArm64()) { "当前设备不是 arm64-v8a 架构" }
            val cached = cachedNativeCatalog()
            check(cached?.revoked != true) { "在线目录已撤回当前原生 OCR 版本" }
            val tmpZip = OcrAssetStorageSupport.createTempFileIn(nativeDir)
            try {
                OcrAssetStorageSupport.copyUriBoundedToTemp(
                    context, uri, tmpZip, 64L * 1024 * 1024, "无法读取所选 ZIP 包", "原生 OCR ZIP 包超出安全大小"
                )
                importNativeRuntimeArchiveFile(
                    nativeDir = nativeDir,
                    recordFile = nativeRecordFile,
                    zipFile = tmpZip,
                    cachedCatalog = cached
                )
            } finally {
                tmpZip.delete()
            }
        }
    }

    suspend fun deleteNativeRuntime() = withContext(Dispatchers.IO) {
        downloadGate.withLock {
            readInstalledNativeRecord()?.members?.forEach {
                File(nativeDir, it.sha256).delete()
                OcrAssetStorageSupport.evictStamp(it.sha256)
            }
            nativeRecordFile.delete()
        }
    }

    private fun readInstalledNativeRecord(): NativeInstalledRecord? {
        if (!nativeRecordFile.exists()) return null
        return runCatchingCancellable {
            json.decodeFromString<NativeInstalledRecord>(readMetadata(nativeRecordFile))
        }.getOrElse { err ->
            AppRuntimeLogStore.warn(
                RuntimeLogCategory.OCR,
                "OCR_NATIVE_META_CORRUPT",
                err.message ?: err.javaClass.simpleName
            )
            null
        }
    }

    private fun hasValidElf64AArch64Header(file: File): Boolean = runCatchingCancellable {
        FileInputStream(file).use { val b = ByteArray(24); it.read(b) >= 20 && isElf64AArch64Header(b) }
    }.getOrDefault(false)

    private fun resolveUriName(uri: Uri): String? = runCatchingCancellable {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        } ?: uri.lastPathSegment?.substringAfterLast('/')
    }.getOrNull()

    private val customModelsRecord get() = File(modelDir, "custom-models-v1.json")
    private val legacyCustomModelsRecord get() = File(legacyModelDir, "custom-models-v1.json")
    private val nativeRecordFile get() = File(nativeDir, "installed-native-ocr-v1.json")

    private class PeekingInputStream(
        private val delegate: InputStream,
        private val buf: ByteArray,
        private val onCount: (Int) -> Unit
    ) : InputStream() {
        private var cap = 0
        override fun read(): Int = delegate.read().also { ch ->
            if (ch >= 0 && cap < buf.size) {
                buf[cap++] = ch.toByte()
                onCount(cap)
            }
        }
        override fun read(b: ByteArray, off: Int, len: Int): Int = delegate.read(b, off, len).also { n ->
            if (n > 0 && cap < buf.size) {
                val c = minOf(n, buf.size - cap)
                System.arraycopy(b, off, buf, cap, c)
                cap += c
                onCount(cap)
            }
        }
    }

    companion object {
        const val LOCAL_IMPORT_VERSION = "local"
        private const val MAX_NATIVE_MEMBER_BYTES = 64L * 1024 * 1024
        private val json = Json { ignoreUnknownKeys = true }
        private val downloadGate = Mutex()
        private val modelIdPattern = Regex("[a-z0-9_]{2,48}")

        private fun readNativeRecordFile(recordFile: File): NativeInstalledRecord? {
            if (!recordFile.exists()) return null
            return runCatchingCancellable {
                json.decodeFromString<NativeInstalledRecord>(readMetadata(recordFile))
            }.getOrNull()
        }

        private fun cleanupOrphanNativeHashes(nativeDir: File, hashes: Iterable<String>) {
            for (h in hashes) {
                File(nativeDir, h).delete()
                OcrAssetStorageSupport.evictStamp(h)
            }
        }

        internal fun isAcceptableZipEntrySize(size: Long): Boolean =
            size == -1L || size in 1L..MAX_NATIVE_MEMBER_BYTES

        internal fun resolveImportedNativeRecord(
            imported: List<NativeOcrMember>,
            cachedCatalog: NativeOcrCatalog?
        ): NativeInstalledRecord {
            val matchedCatalog = cachedCatalog?.takeIf { cat ->
                !cat.revoked &&
                    cat.files.size == imported.size &&
                    cat.files.associate { it.name to it.sha256 } == imported.associate { it.name to it.sha256 }
            }
            return if (matchedCatalog != null) {
                NativeInstalledRecord(matchedCatalog.version, matchedCatalog.ortVersion, matchedCatalog.revision, imported)
            } else {
                NativeInstalledRecord(LOCAL_IMPORT_VERSION, cachedCatalog?.ortVersion ?: "1.22.0", 0L, imported)
            }
        }

        internal suspend fun importNativeRuntimeArchiveFile(
            nativeDir: File,
            recordFile: File,
            zipFile: File,
            cachedCatalog: NativeOcrCatalog?
        ): NativeInstalledRecord {
            val keepHashes = readNativeRecordFile(recordFile)?.members?.map { it.sha256 }?.toSet().orEmpty()
            val stagedHashes = mutableListOf<String>()
            var committed = false
            try {
                val imported = mutableListOf<NativeOcrMember>()
                ZipFile(zipFile).use { zf ->
                    val entries = zf.entries().asSequence().toList()
                    check(entries.size == 2 && entries.map { it.name }.toSet() == NativeOcrMember.REQUIRED_MEMBERS) {
                        "原生 OCR 包须仅包含 gmo-ocr-native 与 libonnxruntime.so"
                    }
                    for (entry in entries) {
                        currentCoroutineContext().ensureActive()
                        check(!entry.isDirectory && isAcceptableZipEntrySize(entry.size)) {
                            "包内文件大小无效: ${entry.name}"
                        }
                        val peek = ByteArray(24)
                        var nPeek = 0
                        val asset = zf.getInputStream(entry).use { stream ->
                            OcrAssetStorageSupport.importLocalFile(
                                nativeDir,
                                entry.name,
                                PeekingInputStream(stream, peek) { nPeek = it },
                                MAX_NATIVE_MEMBER_BYTES
                            )
                        }
                        stagedHashes += asset.sha256
                        check(nPeek >= 20 && isElf64AArch64Header(peek)) { "${entry.name} 不是有效的 ARM64 ELF 文件" }
                        imported += NativeOcrMember(entry.name, entry.name == "gmo-ocr-native", asset.bytes, asset.sha256)
                    }
                }
                return resolveImportedNativeRecord(imported, cachedCatalog).also { rec ->
                    writeMetadata(recordFile, json.encodeToString(rec))
                    committed = true
                    val newHashes = rec.members.map { it.sha256 }.toSet()
                    cleanupOrphanNativeHashes(nativeDir, keepHashes - newHashes)
                }
            } finally {
                if (!committed) {
                    cleanupOrphanNativeHashes(nativeDir, stagedHashes.filter { it !in keepHashes })
                }
            }
        }

        val SHARED_DET_V5 = OcrFileAsset(
            "ch_PP-OCRv5_det_mobile.onnx",
            "https://www.modelscope.cn/models/RapidAI/RapidOCR/resolve/v3.10.0/onnx/PP-OCRv5/det/ch_PP-OCRv5_det_mobile.onnx",
            "4d97c44a20d30a81aad087d6a396b08f786c4635742afc391f6621f5c6ae78ae",
            4819576L
        )

        val CURATED_PACKS: List<OcrModelPack> = listOf(
            OcrModelPack(
                id = "v6_small",
                title = "PP-OCRv6 Small（50语统一新架构 · 推荐）",
                detAsset = OcrFileAsset(
                    "PP-OCRv6_det_small.onnx",
                    "https://www.modelscope.cn/models/RapidAI/RapidOCR/resolve/master/onnx/PP-OCRv6/det/PP-OCRv6_det_small.onnx",
                    "090f04abcd9d9a7498bc4ebf677e4cb9bdce1fe4197ddb7e529f1ef44e1ff94f",
                    9929594L
                ),
                recAsset = OcrFileAsset(
                    "PP-OCRv6_rec_small.onnx",
                    "https://www.modelscope.cn/models/RapidAI/RapidOCR/resolve/master/onnx/PP-OCRv6/rec/PP-OCRv6_rec_small.onnx",
                    "6f327246b50388f3c176ae304bd95767ea6dc0c9ae92153ef8cbe210b3c14884",
                    21234383L
                )
            ),
            OcrModelPack(
                id = "v6_tiny",
                title = "PP-OCRv6 Tiny（6.3 MB 极速轻巧版）",
                detAsset = OcrFileAsset(
                    "PP-OCRv6_det_tiny.onnx",
                    "https://www.modelscope.cn/models/RapidAI/RapidOCR/resolve/master/onnx/PP-OCRv6/det/PP-OCRv6_det_tiny.onnx",
                    "f42c0fbd294d95eac1a550e131b277dac97462c8025fa4b6c3cec1b7894bd3d5",
                    1829618L
                ),
                recAsset = OcrFileAsset(
                    "PP-OCRv6_rec_tiny.onnx",
                    "https://www.modelscope.cn/models/RapidAI/RapidOCR/resolve/master/onnx/PP-OCRv6/rec/PP-OCRv6_rec_tiny.onnx",
                    "e16e242de5937ad92609223f19bc2aff3727ee40b095f996907c24749bad251b",
                    4489813L
                )
            ),
            OcrModelPack(
                id = "ch_v5",
                title = "PP-OCRv5 中 / 英 / 日通用",
                detAsset = SHARED_DET_V5,
                recAsset = OcrFileAsset(
                    "ch_PP-OCRv5_rec_mobile.onnx",
                    "https://www.modelscope.cn/models/RapidAI/RapidOCR/resolve/v3.10.0/onnx/PP-OCRv5/rec/ch_PP-OCRv5_rec_mobile.onnx",
                    "5825fc7ebf84ae7a412be049820b4d86d77620f204a041697b0494669b1742c5",
                    16631306L
                )
            ),
            OcrModelPack(
                id = "en_v5",
                title = "PP-OCRv5 英文与数字",
                detAsset = SHARED_DET_V5,
                recAsset = OcrFileAsset(
                    "en_PP-OCRv5_rec_mobile.onnx",
                    "https://www.modelscope.cn/models/RapidAI/RapidOCR/resolve/v3.10.0/onnx/PP-OCRv5/rec/en_PP-OCRv5_rec_mobile.onnx",
                    "c3461add59bb4323ecba96a492ab75e06dda42467c9e3d0c18db5d1d21924be8",
                    7872351L
                )
            ),
            OcrModelPack(
                id = "latin_v5",
                title = "PP-OCRv5 欧洲拉丁文字",
                detAsset = SHARED_DET_V5,
                recAsset = OcrFileAsset(
                    "latin_PP-OCRv5_rec_mobile.onnx",
                    "https://www.modelscope.cn/models/RapidAI/RapidOCR/resolve/v3.10.0/onnx/PP-OCRv5/rec/latin_PP-OCRv5_rec_mobile.onnx",
                    "b20bd37c168a570f583afbc8cd7925603890efbcdc000a59e22c269d160b5f5a",
                    7904513L
                )
            ),
            OcrModelPack(
                id = "korean_v5",
                title = "PP-OCRv5 韩文与英文",
                detAsset = SHARED_DET_V5,
                recAsset = OcrFileAsset(
                    "korean_PP-OCRv5_rec_mobile.onnx",
                    "https://www.modelscope.cn/models/RapidAI/RapidOCR/resolve/v3.10.0/onnx/PP-OCRv5/rec/korean_PP-OCRv5_rec_mobile.onnx",
                    "cd6e2ea50f6943ca7271eb8c56a877a5a90720b7047fe9c41a2e541a25773c9b",
                    13488748L
                )
            )
        )

        fun validModelId(id: String): Boolean = modelIdPattern.matches(id)
        fun isAbiListArm64(abis: Array<String>): Boolean = abis.any { it.equals("arm64-v8a", ignoreCase = true) }
        fun isElf64AArch64Header(h: ByteArray): Boolean = OcrAssetStorageSupport.isElf64AArch64Header(h)
        internal fun sha256Hex(bytes: ByteArray): String = OcrAssetStorageSupport.sha256Hex(bytes)
        internal fun readMetadata(file: File): String = OcrAssetStorageSupport.readMetadata(file)
        internal fun writeMetadata(file: File, value: String) = OcrAssetStorageSupport.writeMetadata(file, value)
    }
}
