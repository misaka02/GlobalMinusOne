package com.example.globalminusone.system.file

import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.util.ArrayDeque
import java.util.EnumMap
import java.util.Locale

internal class FileStorageAnalyzerEngine(
    private val permissionKey: () -> String,
    private val checkRead: (BrowserLocation) -> Unit,
    private val listDirectory: suspend (BrowserLocation) -> List<BrowserEntry>,
    private val openStream: suspend (BrowserLocation) -> InputStream,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val scanCache: MutableMap<String, ScanCacheEntry> = sharedScans,
    private val duplicateCache: MutableMap<String, DuplicateCacheEntry> = sharedDuplicates
) {
    internal data class ScanCacheEntry(val permissions: String, val value: FileScanResult)
    internal data class DuplicateCacheEntry(val permissions: String, val value: DuplicateScanResult)

    fun clearCache() {
        synchronized(scanCache) { scanCache.clear() }
        synchronized(duplicateCache) { duplicateCache.clear() }
    }

    fun cachedScan(location: BrowserLocation): FileScanResult? {
        checkRead(location)
        val permissions = permissionKey()
        return synchronized(scanCache) {
            val cached = scanCache[location.key]
            if (cached == null || cached.permissions != permissions) {
                scanCache.remove(location.key)
                null
            } else {
                cached.value
            }
        }
    }

    fun cachedDuplicates(location: BrowserLocation): List<DuplicateFileGroup>? =
        cachedDuplicateScan(location)?.groups

    fun cachedDuplicateScan(location: BrowserLocation): DuplicateScanResult? {
        checkRead(location)
        val permissions = permissionKey()
        return synchronized(duplicateCache) {
            val cached = duplicateCache[location.key]
            if (cached == null || cached.permissions != permissions) {
                duplicateCache.remove(location.key)
                null
            } else {
                cached.value
            }
        }
    }

    fun applyDeleted(entry: BrowserEntry) {
        if (!entry.isDirectory) {
            synchronized(scanCache) {
                for (k in scanCache.keys.toList()) {
                    val c = scanCache[k] ?: continue
                    scanCache[k] = c.copy(value = c.value.withoutDeleted(listOf(entry)))
                }
            }
            val keySet = setOf(entry.location.key)
            synchronized(duplicateCache) {
                for (k in duplicateCache.keys.toList()) {
                    val c = duplicateCache[k] ?: continue
                    if (FileRenameRemapper.canRemapCacheKeyInPlace(k, entry)) {
                        duplicateCache[k] = c.copy(value = c.value.copy(groups = c.value.groups.withoutDeletedKeys(keySet)))
                    } else {
                        duplicateCache.remove(k)
                    }
                }
            }
            return
        }
        pruneOrEvictScanCacheForDirectory(entry)
        pruneOrEvictDuplicateCacheForDirectory(entry)
    }

    private fun pruneOrEvictScanCacheForDirectory(entry: BrowserEntry) {
        if (entry.location.path == null) {
            synchronized(scanCache) { scanCache.clear() }
            return
        }
        val deletedPrefix = normalizeLocationKey(entry.location.key)
        synchronized(scanCache) {
            for (k in scanCache.keys.toList()) {
                val c = scanCache[k] ?: continue
                if (isSameOrDescendantKey(k, deletedPrefix)) {
                    scanCache.remove(k)
                } else {
                    scanCache[k] = c.copy(value = c.value.withoutDeleted(listOf(entry)))
                }
            }
        }
    }

    private fun pruneOrEvictDuplicateCacheForDirectory(entry: BrowserEntry) {
        if (entry.location.path == null) {
            synchronized(duplicateCache) { duplicateCache.clear() }
            return
        }
        val deletedPrefix = normalizeLocationKey(entry.location.key)
        synchronized(duplicateCache) {
            for (k in duplicateCache.keys.toList()) {
                val c = duplicateCache[k] ?: continue
                if (!FileRenameRemapper.canRemapCacheKeyInPlace(k, entry) ||
                    isSameOrDescendantKey(k, deletedPrefix)
                ) {
                    duplicateCache.remove(k)
                    continue
                }
                val affectedKeys = collectKeysInDeletedDirectory(c.value.groups, deletedPrefix)
                if (affectedKeys.isNotEmpty()) {
                    duplicateCache[k] = c.copy(value = c.value.copy(groups = c.value.groups.withoutDeletedKeys(affectedKeys)))
                }
            }
        }
    }

    private fun collectKeysInDeletedDirectory(
        groups: List<DuplicateFileGroup>,
        deletedPrefix: String
    ): Set<String> {
        val affected = HashSet<String>()
        for (group in groups) {
            for (item in group.entries) {
                if (isEntryInDeletedDirectory(item, deletedPrefix)) {
                    affected.add(item.location.key)
                }
            }
        }
        return affected
    }

    fun applyEmptyDirectoryDeleted(dirLocation: BrowserLocation) {
        synchronized(scanCache) {
            for (k in scanCache.keys.toList()) {
                val c = scanCache[k] ?: continue
                scanCache[k] = c.copy(value = c.value.withoutDeleted(emptyList(), listOf(dirLocation)))
            }
        }
    }

    fun applyRenamed(oldEntry: BrowserEntry, updatedEntry: BrowserEntry) {
        if (!FileRenameRemapper.canRemapDirectoryCacheInPlace(oldEntry, updatedEntry.location)) {
            clearCache()
            return
        }
        FileRenameRemapper.remapOrEvictCacheMap(scanCache, oldEntry) { c ->
            c.copy(value = c.value.withRenamed(oldEntry, updatedEntry))
        }
        FileRenameRemapper.remapOrEvictCacheMap(duplicateCache, oldEntry) { c ->
            c.copy(value = c.value.copy(groups = c.value.groups.withRenamed(oldEntry, updatedEntry)))
        }
    }

    suspend fun scan(
        location: BrowserLocation,
        force: Boolean = false,
        onProgress: suspend (FileScanProgress) -> Unit
    ): FileScanResult = withContext(ioDispatcher) {
        if (!force) cachedScan(location)?.let { return@withContext it }
        else synchronized(duplicateCache) { duplicateCache.remove(location.key) }

        val permissions = permissionKey()
        val collector = ScanAccumulator()
        val queue = ArrayDeque<BrowserLocation>().apply { add(location) }
        val seen = HashSet<String>()

        while (queue.isNotEmpty()) {
            currentCoroutineContext().ensureActive()
            check(permissionKey() == permissions) { "权限发生变化，本次统计已废弃，请重新扫描" }
            val folder = queue.removeFirst()
            if (!seen.add(folder.key)) {
                collector.inaccessible++
                continue
            }
            collector.directories++
            onProgress(FileScanProgress(collector.visited, collector.directories, folder.title))
            val children = listChildrenForScan(location, folder, permissions, collector) ?: continue
            if (children.isEmpty() && folder.key != location.key && collector.emptyDirs.size < MAX_EMPTY_DIRS) {
                collector.emptyDirs.add(folder)
            }
            for (entry in children) {
                currentCoroutineContext().ensureActive()
                collector.recordEntry(folder, entry, queue)
            }
        }

        currentCoroutineContext().ensureActive()
        checkRead(location)
        check(permissionKey() == permissions) { "权限发生变化，本次统计已废弃" }
        val result = collector.buildResult()
        putScanCache(location.key, permissions, result)
        result
    }

    private suspend fun listChildrenForScan(
        root: BrowserLocation,
        folder: BrowserLocation,
        permissions: String,
        collector: ScanAccumulator
    ): List<BrowserEntry>? = runCatchingCancellable {
        listDirectory(folder)
    }.fold(
        onSuccess = { it },
        onFailure = { err ->
            checkRead(root)
            check(permissionKey() == permissions) { "权限变化，统计已废弃" }
            if (folder.key == root.key) throw err
            collector.inaccessible++
            null
        }
    )

    private fun putScanCache(key: String, permissions: String, result: FileScanResult) {
        synchronized(scanCache) {
            scanCache[key] = ScanCacheEntry(permissions, result)
            while (scanCache.size > MAX_CACHED_ROOTS) scanCache.remove(scanCache.keys.first())
        }
    }

    /** Calculates MD5, SHA-1, SHA-256 and CRC32 for a single readable file with streaming progress. */
    suspend fun calculateChecksums(
        entry: BrowserEntry,
        onProgress: suspend (Long) -> Unit = {}
    ): FileChecksums = withContext(ioDispatcher) {
        check(!entry.isDirectory && entry.blockedReason == null) {
            entry.blockedReason ?: "目录不支持计算文件哈希"
        }
        checkRead(entry.location)
        val ctx = currentCoroutineContext()
        val stream = openStream(entry.location)
        computeStreamChecksumsSuspend(
            stream = stream,
            checkCancelled = { ctx.ensureActive() },
            onProgress = onProgress
        )
    }

    /**
     * Duplicate detector:
     * 1) Groups readable files by exact byte size (> 0)
     * 2) For files > 64 KB, computes a 4 KB prefix fingerprint first to skip mismatched large files
     * 3) Computes bounded SHA-256 only for candidates sharing size + prefix fingerprint
     */
    suspend fun findDuplicateFiles(
        location: BrowserLocation,
        force: Boolean = false,
        maxFileBytes: Long = 128L * 1024 * 1024,
        onProgress: suspend (FileScanProgress) -> Unit = {}
    ): List<DuplicateFileGroup> = findDuplicateFilesDetailed(location, force, maxFileBytes, onProgress).groups

    suspend fun findDuplicateFilesDetailed(
        location: BrowserLocation,
        force: Boolean = false,
        maxFileBytes: Long = 128L * 1024 * 1024,
        onProgress: suspend (FileScanProgress) -> Unit = {}
    ): DuplicateScanResult = withContext(ioDispatcher) {
        if (!force) cachedDuplicateScan(location)?.let { return@withContext it }
        checkRead(location)
        val permissions = permissionKey()
        val walk = collectDuplicateSizeBuckets(location, permissions, maxFileBytes, onProgress)
        val truncationReasons = mutableListOf<String>()
        if (walk.visitedTruncated) {
            truncationReasons += "遍历文件数达到单次上限（$MAX_DUPLICATE_VISITED 项）"
        }
        val allEligibleBuckets = walk.bySize.entries
            .filter { it.value.size >= 2 }
            .sortedByDescending { it.key * (it.value.size - 1) }
        if (allEligibleBuckets.size > MAX_DUPLICATE_BUCKETS) {
            truncationReasons += "同体积候选分组超过上限（仅校验前 $MAX_DUPLICATE_BUCKETS 组）"
        }
        val candidateBuckets = allEligibleBuckets.take(MAX_DUPLICATE_BUCKETS)
        var bucketEntryTruncated = false
        val duplicateGroups = ArrayList<DuplicateFileGroup>()
        for ((sizeBytes, bucket) in candidateBuckets) {
            currentCoroutineContext().ensureActive()
            check(permissionKey() == permissions) { "权限发生变化，重复文件比对已中止" }
            if (bucket.size > MAX_FILES_PER_BUCKET) bucketEntryTruncated = true
            duplicateGroups.addAll(
                hashDuplicateBucket(sizeBytes, bucket.take(MAX_FILES_PER_BUCKET), maxFileBytes, walk, onProgress)
            )
        }
        if (bucketEntryTruncated) {
            truncationReasons += "单个同体积分组文件数超过上限（每组仅校验前 $MAX_FILES_PER_BUCKET 个）"
        }
        currentCoroutineContext().ensureActive()
        checkRead(location)
        check(permissionKey() == permissions) { "权限发生变化，重复文件比对已废弃" }
        val sorted = duplicateGroups.sortedByDescending { it.wastedBytes }
        val result = DuplicateScanResult(
            groups = sorted,
            truncated = truncationReasons.isNotEmpty(),
            truncationReasons = truncationReasons.toList()
        )
        synchronized(duplicateCache) {
            duplicateCache[location.key] = DuplicateCacheEntry(permissions, result)
            while (duplicateCache.size > MAX_CACHED_ROOTS) duplicateCache.remove(duplicateCache.keys.first())
        }
        result
    }

    private data class DuplicateWalkState(
        val bySize: Map<Long, MutableList<BrowserEntry>>,
        val visited: Int,
        val directories: Int,
        val visitedTruncated: Boolean
    )

    private suspend fun collectDuplicateSizeBuckets(
        location: BrowserLocation,
        permissions: String,
        maxFileBytes: Long,
        onProgress: suspend (FileScanProgress) -> Unit
    ): DuplicateWalkState {
        val queue = ArrayDeque<BrowserLocation>().apply { add(location) }
        val seen = HashSet<String>()
        val bySize = HashMap<Long, MutableList<BrowserEntry>>()
        var visited = 0
        var directories = 0
        while (queue.isNotEmpty() && visited < MAX_DUPLICATE_VISITED) {
            currentCoroutineContext().ensureActive()
            check(permissionKey() == permissions) { "权限发生变化，重复文件扫描已中止" }
            val folder = queue.removeFirst()
            if (!seen.add(folder.key)) continue
            directories++
            onProgress(FileScanProgress(visited, directories, folder.title))
            visited += recordDuplicateFolderChildren(
                folder = folder,
                children = listChildrenForDuplicates(location, folder),
                maxFileBytes = maxFileBytes,
                queue = queue,
                bySize = bySize
            )
        }
        val visitedTruncated = visited >= MAX_DUPLICATE_VISITED && queue.isNotEmpty()
        return DuplicateWalkState(bySize, visited, directories, visitedTruncated)
    }

    private suspend fun recordDuplicateFolderChildren(
        folder: BrowserLocation,
        children: List<BrowserEntry>,
        maxFileBytes: Long,
        queue: ArrayDeque<BrowserLocation>,
        bySize: MutableMap<Long, MutableList<BrowserEntry>>
    ): Int {
        var count = 0
        for (entry in children) {
            currentCoroutineContext().ensureActive()
            count++
            if (shouldSkipDuplicateCandidate(entry)) continue
            if (entry.isDirectory) {
                queue.add(entry.location)
                continue
            }
            val sz = entry.size ?: -1L
            if (sz in 1..maxFileBytes) {
                val withParent = if (entry.parentLocation == null) entry.copy(parentLocation = folder) else entry
                bySize.getOrPut(sz) { ArrayList() }.add(withParent)
            }
        }
        return count
    }

    private suspend fun listChildrenForDuplicates(
        root: BrowserLocation,
        folder: BrowserLocation
    ): List<BrowserEntry> = runCatchingCancellable {
        listDirectory(folder)
    }.fold(
        onSuccess = { it },
        onFailure = { err ->
            checkRead(root)
            if (folder.key == root.key) throw IllegalStateException("无法读取根目录", err)
            emptyList()
        }
    )

    private suspend fun hashDuplicateBucket(
        sizeBytes: Long,
        candidates: List<BrowserEntry>,
        maxFileBytes: Long,
        walk: DuplicateWalkState,
        onProgress: suspend (FileScanProgress) -> Unit
    ): List<DuplicateFileGroup> {
        val narrowed = if (sizeBytes > QUICK_PREFIX_THRESHOLD_BYTES) {
            filterByPrefixFingerprint(candidates)
        } else {
            candidates
        }
        if (narrowed.size < 2) return emptyList()

        val ctx = currentCoroutineContext()
        val byHash = LinkedHashMap<String, MutableList<BrowserEntry>>()
        for (entry in narrowed) {
            ctx.ensureActive()
            onProgress(FileScanProgress(walk.visited, walk.directories, "校验 ${entry.name}"))
            val sha256 = computeCandidateSha256(entry, maxFileBytes) ?: continue
            byHash.getOrPut(sha256) { ArrayList() }.add(entry)
        }
        return byHash.entries.mapNotNull { (hash, matches) ->
            if (matches.size >= 2) {
                DuplicateFileGroup(sizeBytes, hash, orderDuplicateEntriesKeepingOriginal(matches))
            } else {
                null
            }
        }
    }

    private suspend fun filterByPrefixFingerprint(candidates: List<BrowserEntry>): List<BrowserEntry> {
        val ctx = currentCoroutineContext()
        val byPrefix = LinkedHashMap<String, MutableList<BrowserEntry>>()
        for (entry in candidates) {
            ctx.ensureActive()
            val prefixHash = runCatchingCancellable {
                openStream(entry.location).use { stream ->
                    DuplicateDeleteGuard.computePrefixSha256(stream, QUICK_PREFIX_BYTES) { ctx.ensureActive() }
                }
            }.onFailure { err ->
                AppRuntimeLogStore.warn(
                    RuntimeLogCategory.FILE,
                    "DUP_PREFIX_READ_FAIL",
                    "${entry.name}: ${err.javaClass.simpleName}"
                )
            }.getOrNull() ?: continue
            byPrefix.getOrPut(prefixHash) { ArrayList() }.add(entry)
        }
        return byPrefix.values.filter { it.size >= 2 }.flatten()
    }

    private suspend fun computeCandidateSha256(entry: BrowserEntry, maxFileBytes: Long): String? {
        val ctx = currentCoroutineContext()
        return runCatchingCancellable {
            val stream = openStream(entry.location)
            DuplicateDeleteGuard.computeBoundedSha256OrThrow(stream, maxFileBytes) { ctx.ensureActive() }.second
        }.onFailure { err ->
            AppRuntimeLogStore.warn(
                RuntimeLogCategory.FILE,
                "DUP_HASH_FAIL",
                "${entry.name}: ${err.javaClass.simpleName}: ${err.message.orEmpty().take(80)}"
            )
        }.getOrNull()
    }

    private class ScanAccumulator {
        val groups = mutableMapOf<FileCategory, FileCategoryUsage>()
        val categoryBuckets = EnumMap<FileCategory, ArrayList<BrowserEntry>>(FileCategory::class.java)
        val largeFiles = ArrayList<BrowserEntry>()
        val apkFiles = ArrayList<BrowserEntry>()
        val emptyDirs = ArrayList<BrowserLocation>()
        var visited = 0
        var directories = 0
        var inaccessible = 0L

        fun recordEntry(folder: BrowserLocation, entry: BrowserEntry, queue: ArrayDeque<BrowserLocation>) {
            visited++
            if (entry.blockedReason != null) {
                inaccessible++
                return
            }
            if (entry.isDirectory) {
                queue.add(entry.location)
                return
            }
            val withParent = if (entry.parentLocation == null) entry.copy(parentLocation = folder) else entry
            val key = FileCategory.of(withParent)
            groups[key] = (groups[key] ?: FileCategoryUsage()).including(withParent.size)
            appendBounded(categoryBuckets.getOrPut(key) { ArrayList() }, withParent, MAX_CATEGORY_DETAIL_FILES, 120)
            if ((withParent.size ?: -1L) >= LARGE_FILE_THRESHOLD_BYTES) {
                appendBounded(largeFiles, withParent, MAX_LARGE_FILES, 40)
            }
            if (withParent.name.endsWith(".apk", ignoreCase = true)) {
                appendBounded(apkFiles, withParent, MAX_APK_FILES, 40)
            }
        }

        private fun appendBounded(list: ArrayList<BrowserEntry>, item: BrowserEntry, limit: Int, slack: Int) {
            list.add(item)
            if (list.size > limit + slack) {
                list.sortByDescending { it.size ?: -1L }
                while (list.size > limit) list.removeAt(list.lastIndex)
            }
        }

        fun buildResult(): FileScanResult {
            val sortedLarge = sortAnalyzerEntries(largeFiles, AnalyzerSortOrder.SIZE_DESC).take(MAX_LARGE_FILES)
            val sortedApks = sortAnalyzerEntries(apkFiles, AnalyzerSortOrder.SIZE_DESC).take(MAX_APK_FILES)
            val sortedCategoryFiles = categoryBuckets.entries.associate { (cat, list) ->
                cat to sortAnalyzerEntries(list, AnalyzerSortOrder.SIZE_DESC).take(MAX_CATEGORY_DETAIL_FILES)
            }.filterValues { it.isNotEmpty() }
            return FileScanResult(
                groups = groups,
                directories = directories.toLong(),
                completedAt = System.currentTimeMillis(),
                inaccessibleDirectories = inaccessible,
                largeFiles = sortedLarge,
                apkFiles = sortedApks,
                emptyDirectories = emptyDirs.toList(),
                categoryFiles = sortedCategoryFiles
            )
        }
    }

    companion object {
        private const val MAX_CACHED_ROOTS = 12
        private const val MAX_CATEGORY_DETAIL_FILES = 500
        private const val MAX_LARGE_FILES = 100
        private const val MAX_APK_FILES = 100
        private const val MAX_EMPTY_DIRS = 100
        private const val LARGE_FILE_THRESHOLD_BYTES = 10L * 1024 * 1024
        private const val MAX_DUPLICATE_VISITED = 12_000
        private const val MAX_DUPLICATE_BUCKETS = 50
        private const val MAX_FILES_PER_BUCKET = 20
        internal const val QUICK_PREFIX_THRESHOLD_BYTES = 64L * 1024
        internal const val QUICK_PREFIX_BYTES = 4 * 1024

        private val sharedScans = LinkedHashMap<String, ScanCacheEntry>(MAX_CACHED_ROOTS, 0.75f, true)
        private val sharedDuplicates = LinkedHashMap<String, DuplicateCacheEntry>(MAX_CACHED_ROOTS, 0.75f, true)

        private val PROTECTED_ANDROID_SUBPATH_REGEX =
            Regex("""(?:^|[/:])android/(?:data|obb)(?:$|/)""")

        internal fun normalizeLocationKey(raw: String): String {
            val normalized = raw.replace('\\', '/')
            val trimmed = normalized.trimEnd('/')
            return if (trimmed.isEmpty() && normalized.isNotEmpty()) "/" else trimmed
        }

        internal fun isSameOrDescendantKey(candidateKey: String, deletedDirKey: String): Boolean {
            val normCandidate = normalizeLocationKey(candidateKey)
            val normDeleted = normalizeLocationKey(deletedDirKey)
            if (normDeleted.isEmpty()) return false
            if (normDeleted == "/") return normCandidate.startsWith("/")
            return normCandidate == normDeleted || normCandidate.startsWith("$normDeleted/")
        }

        private fun isEntryInDeletedDirectory(item: BrowserEntry, deletedDirKey: String): Boolean {
            if (isSameOrDescendantKey(item.location.key, deletedDirKey)) return true
            val parentKey = item.parentLocation?.key ?: return false
            return isSameOrDescendantKey(parentKey, deletedDirKey)
        }

        internal fun shouldSkipDuplicateCandidate(entry: BrowserEntry): Boolean {
            if (entry.blockedReason != null || entry.name.startsWith('.')) return true
            val normPath = (entry.location.path ?: entry.location.documentId)
                .orEmpty()
                .replace('\\', '/')
                .lowercase(Locale.ROOT)
            return PROTECTED_ANDROID_SUBPATH_REGEX.containsMatchIn(normPath)
        }
    }
}
