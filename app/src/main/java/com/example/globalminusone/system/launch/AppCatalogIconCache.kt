package com.example.globalminusone.system.launch

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.content.pm.PackageInfoCompat
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.system.BoundedMemoryLruCache
import com.example.globalminusone.system.InstalledAppInfo
import com.example.globalminusone.system.SystemDiagnostics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.text.Collator
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * Owns installed-app catalog queries, bounded LRU memory caches, pinned panel/folder icon sets,
 * and version-keyed disk PNG/label caching independently from Intent launching.
 */
internal object AppCatalogIconCache {
    private const val MAX_DISK_ICON_BYTES = 512L * 1024L

    @Volatile
    private var cachedApps: List<InstalledAppInfo>? = null
    private val appListLock = Any()
    private val iconLoadStripes = Array(16) { Mutex() }
    private val iconLoadSemaphore = Semaphore(12)
    private val iconCache = BoundedMemoryLruCache<String, InstalledAppInfo>(1024)
    private val iconBitmapCache = BoundedMemoryLruCache<String, ImageBitmap>(1024)
    private val pinnedPackages = ConcurrentHashMap.newKeySet<String>()
    private val pinnedPanelApps = ConcurrentHashMap<String, InstalledAppInfo>()
    private val pinnedPanelBitmaps = ConcurrentHashMap<String, ImageBitmap>()
    @Volatile
    private var diskCacheDir: File? = null
    private val missingPackageCache = BoundedMemoryLruCache<String, Boolean>(512)
    private val diskCleanupExecutor = Executors.newSingleThreadExecutor { task ->
        Thread(task, "GmoIconCacheCleanup").apply { isDaemon = true }
    }

    private val _cacheGeneration = MutableStateFlow(0)
    val cacheGeneration: StateFlow<Int> = _cacheGeneration.asStateFlow()
    private val _appListGeneration = MutableStateFlow(0)
    val appListGeneration: StateFlow<Int> = _appListGeneration.asStateFlow()

    fun notifyCacheUpdated() {
        _cacheGeneration.update { it + 1 }
    }

    fun invalidateInstalledAppList() {
        synchronized(appListLock) {
            cachedApps = null
        }
        _appListGeneration.update { it + 1 }
    }

    fun onPackageChanged(packageName: String) {
        val key = packageName.trim()
        if (key.isNotEmpty()) {
            evictAppCache(key)
        }
        invalidateInstalledAppList()
    }

    /** Replace the active panel/folder pin set so drawer scrolling never evicts panel or folder icons. */
    fun syncPinnedPackages(packageNames: Collection<String>) {
        val nextKeys = packageNames.asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toSet()
        pinnedPackages.retainAll(nextKeys)
        pinnedPackages.addAll(nextKeys)
        pinnedPanelApps.keys.retainAll(nextKeys)
        pinnedPanelBitmaps.keys.retainAll(nextKeys)
        nextKeys.forEach { key ->
            iconCache.get(key)?.let { pinnedPanelApps.putIfAbsent(key, it) }
            iconBitmapCache.get(key)?.let { pinnedPanelBitmaps.putIfAbsent(key, it) }
        }
    }

    /** Pin additional packages (e.g. opened folder contents) in memory without evicting existing pins. */
    fun pinPackages(packageNames: Collection<String>) {
        packageNames.asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .forEach { key ->
                pinnedPackages.add(key)
                iconCache.get(key)?.let { pinnedPanelApps.putIfAbsent(key, it) }
                iconBitmapCache.get(key)?.let { pinnedPanelBitmaps.putIfAbsent(key, it) }
            }
    }

    /** Synchronous O(1) cache lookup to seed Compose state without 1-frame placeholder flash. */
    fun peekAppInfoCached(packageName: String): InstalledAppInfo? {
        val key = packageName.trim()
        if (key.isEmpty()) return null
        return pinnedPanelApps[key] ?: iconCache.get(key)
    }

    /** Synchronous O(1) pre-wrapped ImageBitmap lookup so reopened folders never re-allocate bitmaps. */
    fun peekAppIconBitmap(packageName: String): ImageBitmap? {
        val key = packageName.trim()
        if (key.isEmpty()) return null
        pinnedPanelBitmaps[key]?.let { return it }
        iconBitmapCache.get(key)?.let { return it }
        val bmp = (peekAppInfoCached(key)?.icon as? BitmapDrawable)?.bitmap ?: return null
        return runCatchingCancellable { bmp.asImageBitmap() }.getOrNull()?.also { img ->
            iconBitmapCache.put(key, img)
            if (key in pinnedPackages) {
                pinnedPanelBitmaps[key] = img
            }
        }
    }

    fun isKnownMissingPackage(packageName: String): Boolean {
        val key = packageName.trim()
        return key.isNotEmpty() && missingPackageCache.get(key) == true
    }

    fun evictAppCache(packageName: String) {
        val key = packageName.trim()
        if (key.isEmpty()) return
        iconCache.remove(key)
        iconBitmapCache.remove(key)
        pinnedPanelApps.remove(key)
        pinnedPanelBitmaps.remove(key)
        missingPackageCache.remove(key)
        val dir = diskCacheDir
        val safeKey = sanitizePackageKey(key)
        if (dir != null) {
            runCatchingCancellable {
                diskCleanupExecutor.execute {
                    deleteStaleDiskIcons(dir, safeKey, keepBaseName = null)
                }
            }
        }
        notifyCacheUpdated()
    }

    /**
     * Releases memory under pressure:
     * - `severe = true`: evicts all icon/bitmap/negative/pinned caches and installed-app snapshot,
     *   then bumps [cacheGeneration] so resumed UI reloads cleanly.
     * - `severe = false`: preserves pinned panel icons and trims unpinned LRU caches by half
     *   (keeping at least 1 warm entry when non-empty) without bumping [cacheGeneration], avoiding
     *   foreground recomposition storms and immediate re-decoding of evicted entries.
     */
    fun trimMemoryCaches(severe: Boolean) {
        if (severe) {
            iconCache.evictAll()
            iconBitmapCache.evictAll()
            missingPackageCache.evictAll()
            pinnedPanelApps.clear()
            pinnedPanelBitmaps.clear()
            synchronized(appListLock) {
                cachedApps = null
            }
            notifyCacheUpdated()
        } else {
            trimHalfPreservingLatest(iconCache)
            trimHalfPreservingLatest(iconBitmapCache)
            trimHalfPreservingLatest(missingPackageCache)
        }
    }

    private fun trimHalfPreservingLatest(cache: BoundedMemoryLruCache<*, *>) {
        val currentSize = cache.size()
        if (currentSize > 1) {
            cache.trimToSize((currentSize / 2).coerceAtLeast(1))
        }
    }

    internal fun seedCacheForTest(
        packageName: String,
        app: InstalledAppInfo? = null,
        bitmap: ImageBitmap? = null,
        missing: Boolean = false
    ) {
        val key = packageName.trim()
        if (key.isEmpty()) return
        if (missing) {
            missingPackageCache.put(key, true)
            return
        }
        if (app != null) {
            storeCachedApp(key, app, bitmap)
        } else if (bitmap != null) {
            iconBitmapCache.put(key, bitmap)
            if (key in pinnedPackages) {
                pinnedPanelBitmaps[key] = bitmap
            }
        }
    }

    internal fun cacheSizesForTest(): Triple<Int, Int, Int> =
        Triple(iconCache.size(), iconBitmapCache.size(), missingPackageCache.size())

    suspend fun getAppInfoCached(
        context: Context,
        packageName: String,
        notify: Boolean = true
    ): InstalledAppInfo? {
        val key = packageName.trim()
        if (key.isEmpty()) return null
        peekAppInfoCached(key)?.let { existing ->
            ensurePinnedSnapshot(key, existing)
            return existing
        }
        if (missingPackageCache.get(key) == true) return null
        return withContext(Dispatchers.IO) {
            peekAppInfoCached(key)?.let { return@withContext it }
            if (missingPackageCache.get(key) == true) return@withContext null
            val stripe = iconLoadStripes[(key.hashCode() and 0x7fffffff) % iconLoadStripes.size]
            stripe.withLock {
                peekAppInfoCached(key)?.let { return@withLock it }
                if (missingPackageCache.get(key) == true) return@withLock null
                iconLoadSemaphore.withPermit {
                    loadAndCacheAppInfo(context, key, notify)
                }
            }
        }
    }

    /** Pre-warm app icons across all pages and closed folders in the background. */
    suspend fun prewarmPackages(context: Context, packageNames: Collection<String>) {
        val appContext = context.applicationContext ?: context
        val pending = packageNames
            .asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && peekAppInfoCached(it) == null && missingPackageCache.get(it) != true }
            .distinct()
            .toList()
        if (pending.isEmpty()) return
        val loadedCount = AtomicInteger(0)
        withContext(Dispatchers.IO) {
            resolveDiskCacheDir(appContext)
            coroutineScope {
                pending.forEach { pkg ->
                    launch {
                        val loaded = getAppInfoCached(appContext, pkg, notify = false)
                        if (loaded != null && loadedCount.incrementAndGet() % 8 == 0) {
                            notifyCacheUpdated()
                        }
                    }
                }
            }
        }
        if (loadedCount.get() > 0) {
            notifyCacheUpdated()
        }
    }

    fun getInstalledAppsSync(context: Context, forceRefresh: Boolean = false): List<InstalledAppInfo> =
        getInstalledAppsSyncWithQuery(forceRefresh) { queryInstalledAppsOrNull(context) }

    internal fun getInstalledAppsSyncWithQuery(
        forceRefresh: Boolean = false,
        query: () -> List<InstalledAppInfo>?
    ): List<InstalledAppInfo> {
        if (!forceRefresh) {
            cachedApps?.let { return it }
        }
        return synchronized(appListLock) {
            if (!forceRefresh) cachedApps?.let { return@synchronized it }
            if (forceRefresh) {
                // Only clear negative cache; preserve pinned and warm icon bitmaps so folders never reload.
                missingPackageCache.evictAll()
            }
            val queried = query()
            if (queried != null) {
                cachedApps = queried
                if (forceRefresh) {
                    _appListGeneration.update { gen -> gen + 1 }
                }
                queried
            } else {
                // Never poison cachedApps with an empty list on transient PackageManager failures.
                cachedApps ?: emptyList()
            }
        }
    }

    suspend fun getInstalledApps(context: Context, forceRefresh: Boolean = false): List<InstalledAppInfo> {
        if (!forceRefresh) {
            cachedApps?.let { return it }
        }
        return withContext(Dispatchers.IO) {
            getInstalledAppsSync(context, forceRefresh)
        }
    }

    fun getAppInfo(context: Context, packageName: String): InstalledAppInfo? {
        val key = packageName.trim()
        if (key.isEmpty()) return null
        peekAppInfoCached(key)?.let { return it }
        if (missingPackageCache.get(key) == true) return null
        return loadAndCacheAppInfo(context, key, notify = false)
    }

    internal sealed interface PackageInfoLookupResult {
        data class Found(val info: PackageInfo) : PackageInfoLookupResult
        data object NotFound : PackageInfoLookupResult
        data object TransientFailure : PackageInfoLookupResult
    }

    private sealed interface AppIconLoadOutcome {
        data class Loaded(val app: InstalledAppInfo, val bitmap: ImageBitmap?) : AppIconLoadOutcome
        data object MissingPackage : AppIconLoadOutcome
        data object TransientError : AppIconLoadOutcome
    }

    private fun loadAndCacheAppInfo(context: Context, key: String, notify: Boolean): InstalledAppInfo? =
        when (val outcome = loadFromDiskOrPackageManager(context, key)) {
            is AppIconLoadOutcome.MissingPackage -> {
                missingPackageCache.put(key, true)
                null
            }
            is AppIconLoadOutcome.TransientError -> null
            is AppIconLoadOutcome.Loaded -> {
                missingPackageCache.remove(key)
                storeCachedApp(key, outcome.app, outcome.bitmap)
                if (notify) notifyCacheUpdated()
                outcome.app
            }
        }

    private fun ensurePinnedSnapshot(key: String, existing: InstalledAppInfo) {
        if (key in pinnedPackages) {
            pinnedPanelApps.putIfAbsent(key, existing)
            peekAppIconBitmap(key)?.let { pinnedPanelBitmaps.putIfAbsent(key, it) }
        }
    }

    private fun storeCachedApp(key: String, app: InstalledAppInfo, bitmap: ImageBitmap?) {
        iconCache.put(key, app)
        if (bitmap != null) {
            iconBitmapCache.put(key, bitmap)
        }
        if (key in pinnedPackages) {
            pinnedPanelApps[key] = app
            if (bitmap != null) {
                pinnedPanelBitmaps[key] = bitmap
            }
        }
    }

    private fun sanitizePackageKey(pkg: String): String {
        val safe = pkg.replace(Regex("[^A-Za-z0-9._-]"), "_").take(80)
        val hash = (pkg.hashCode().toLong() and 0xffffffffL).toString(16)
        return "${safe}_$hash"
    }

    private fun resolveDiskCacheDir(context: Context): File? = runCatchingCancellable {
        val existing = diskCacheDir
        if (existing != null) {
            if (!existing.exists()) existing.mkdirs()
            return@runCatchingCancellable existing
        }
        val base = (context.applicationContext ?: context).filesDir ?: return@runCatchingCancellable null
        File(base, "app-icon-cache").also { dir ->
            if (!dir.exists()) dir.mkdirs()
            diskCacheDir = dir
        }
    }.getOrNull()

    private fun deleteStaleDiskIcons(dir: File?, safeKey: String, keepBaseName: String?) {
        if (dir == null || !dir.isDirectory) return
        val prefix = "${safeKey}_"
        runCatchingCancellable {
            dir.listFiles()?.forEach { file ->
                val name = file.name
                val isIconArtifact = name.endsWith(".png") || name.endsWith(".label")
                val isStaleTmp = name.endsWith(".tmp") &&
                    (keepBaseName == null || !name.startsWith("$keepBaseName."))
                val matches = name.startsWith(prefix) && (isIconArtifact || isStaleTmp)
                val keep = keepBaseName != null &&
                    (name == "$keepBaseName.png" || name == "$keepBaseName.label")
                if (matches && !keep) {
                    file.delete()
                }
            }
        }
    }

    private fun rasterizeAppIconBitmap(context: Context, drawable: Drawable): Bitmap? =
        runCatchingCancellable {
            val pixels = (64 * context.resources.displayMetrics.density).toInt().coerceIn(64, 256)
            val bitmap = Bitmap.createBitmap(pixels, pixels, Bitmap.Config.ARGB_8888)
            drawable.setBounds(0, 0, pixels, pixels)
            drawable.draw(Canvas(bitmap))
            bitmap
        }.getOrNull()

    internal fun lookupPackageInfo(pm: PackageManager, key: String): PackageInfoLookupResult {
        val result = runCatchingCancellable {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(key, PackageManager.PackageInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(key, 0)
            }
        }
        if (result.isSuccess) return PackageInfoLookupResult.Found(result.getOrThrow())
        val failure = result.exceptionOrNull()
        if (failure is PackageManager.NameNotFoundException) return PackageInfoLookupResult.NotFound
        com.example.globalminusone.data.diagnostics.AppRuntimeLogStore.warn(
            com.example.globalminusone.data.diagnostics.RuntimeLogCategory.OVERLAY,
            "APP_ICON_PKG_LOOKUP_TRANSIENT",
            "$key: ${failure?.javaClass?.simpleName ?: "Unknown"}"
        )
        return PackageInfoLookupResult.TransientFailure
    }

    private fun tryLoadCachedDiskEntry(
        appContext: Context,
        pm: PackageManager,
        pkgInfo: PackageInfo,
        key: String,
        cacheDir: File?,
        safeKey: String,
        baseName: String
    ): Pair<InstalledAppInfo, ImageBitmap?>? {
        val pngFile = cacheDir?.let { File(it, "$baseName.png") } ?: return null
        if (!pngFile.isFile || pngFile.length() !in 1L..MAX_DISK_ICON_BYTES) return null
        val diskBitmap = runCatchingCancellable { BitmapFactory.decodeFile(pngFile.absolutePath) }.getOrNull()
            ?: return null
        val labelFile = File(cacheDir, "$baseName.label")
        val cachedLabel = readOrRepairCachedLabel(pm, pkgInfo, key, labelFile)
        deleteStaleDiskIcons(cacheDir, safeKey, keepBaseName = baseName)
        val img = runCatchingCancellable { diskBitmap.asImageBitmap() }.getOrNull()
        val app = InstalledAppInfo(
            packageName = key,
            label = cachedLabel,
            icon = BitmapDrawable(appContext.resources, diskBitmap)
        )
        return app to img
    }

    private fun readOrRepairCachedLabel(
        pm: PackageManager,
        pkgInfo: PackageInfo,
        key: String,
        labelFile: File
    ): String {
        val fromDisk = runCatchingCancellable {
            if (labelFile.isFile) labelFile.readText(Charsets.UTF_8).trim().takeIf { it.isNotEmpty() } else null
        }.getOrNull()
        if (fromDisk != null) return fromDisk
        val resolved = runCatchingCancellable {
            pkgInfo.applicationInfo?.let { pm.getApplicationLabel(it).toString() }
        }.getOrNull().orEmpty().ifBlank { key }
        runCatchingCancellable { labelFile.writeText(resolved, Charsets.UTF_8) }
        return resolved
    }

    private fun persistDiskIcon(
        cacheDir: File,
        safeKey: String,
        baseName: String,
        rasterized: Bitmap,
        label: String
    ) {
        runCatchingCancellable {
            deleteStaleDiskIcons(cacheDir, safeKey, keepBaseName = baseName)
            val pngFile = File(cacheDir, "$baseName.png")
            val tmpFile = File(cacheDir, "$baseName.${UUID.randomUUID()}.png.tmp")
            var compressed = false
            try {
                compressed = tmpFile.outputStream().use { out ->
                    rasterized.compress(Bitmap.CompressFormat.PNG, 100, out)
                } && tmpFile.length() > 0L
            } finally {
                if (!compressed) tmpFile.delete()
            }
            if (!compressed) return@runCatchingCancellable
            if (!tmpFile.renameTo(pngFile)) {
                val fallbackOk = runCatchingCancellable {
                    pngFile.outputStream().use { out ->
                        rasterized.compress(Bitmap.CompressFormat.PNG, 100, out)
                    }
                }.getOrDefault(false)
                tmpFile.delete()
                if (!fallbackOk) {
                    pngFile.delete()
                    return@runCatchingCancellable
                }
            }
            File(cacheDir, "$baseName.label").writeText(label, Charsets.UTF_8)
        }
    }

    private fun loadFromDiskOrPackageManager(context: Context, key: String): AppIconLoadOutcome {
        val appContext = context.applicationContext ?: context
        val pm = appContext.packageManager
        val safeKey = sanitizePackageKey(key)
        val cacheDir = resolveDiskCacheDir(appContext)
        val pkgInfo = when (val lookup = lookupPackageInfo(pm, key)) {
            is PackageInfoLookupResult.Found -> lookup.info
            is PackageInfoLookupResult.NotFound -> {
                deleteStaleDiskIcons(cacheDir, safeKey, keepBaseName = null)
                return AppIconLoadOutcome.MissingPackage
            }
            is PackageInfoLookupResult.TransientFailure -> return AppIconLoadOutcome.TransientError
        }

        val versionCode = PackageInfoCompat.getLongVersionCode(pkgInfo)
        val baseName = "${safeKey}_$versionCode"
        tryLoadCachedDiskEntry(appContext, pm, pkgInfo, key, cacheDir, safeKey, baseName)?.let { (app, img) ->
            return AppIconLoadOutcome.Loaded(app, img)
        }

        val raw = loadAppInfoRaw(appContext, key) ?: return AppIconLoadOutcome.TransientError
        val rasterized = raw.icon?.let { rasterizeAppIconBitmap(appContext, it) }
            ?: return AppIconLoadOutcome.Loaded(raw, null)
        if (cacheDir != null) {
            persistDiskIcon(cacheDir, safeKey, baseName, rasterized, raw.label)
        }
        val img = runCatchingCancellable { rasterized.asImageBitmap() }.getOrNull()
        return AppIconLoadOutcome.Loaded(raw.copy(icon = BitmapDrawable(appContext.resources, rasterized)), img)
    }

    internal fun buildInstalledAppCatalog(
        resolveInfos: List<ResolveInfo>,
        labelLoader: (ResolveInfo) -> CharSequence?
    ): List<InstalledAppInfo> {
        val collator = Collator.getInstance(Locale.getDefault()).apply {
            strength = Collator.PRIMARY
        }
        return resolveInfos
            .mapNotNull { resolveInfo ->
                val pkg = resolveInfo.activityInfo?.packageName?.trim()?.takeIf { it.isNotEmpty() }
                    ?: return@mapNotNull null
                val label = runCatchingCancellable { labelLoader(resolveInfo)?.toString() }
                    .onFailure { failure ->
                        SystemDiagnostics.warnThrottled(
                            RuntimeLogCategory.OVERLAY,
                            "APP_LABEL_LOAD_FAIL",
                            "读取应用名称失败($pkg)，已回退包名",
                            failure
                        )
                    }
                    .getOrNull()
                    .orEmpty()
                    .ifBlank { pkg }
                // Keep the list lightweight; visible tiles load icons on IO into a bounded cache.
                InstalledAppInfo(packageName = pkg, label = label, icon = null)
            }
            .distinctBy { it.packageName }
            .sortedWith { a, b -> collator.compare(a.label, b.label) }
    }

    private fun queryInstalledAppsOrNull(context: Context): List<InstalledAppInfo>? = runCatchingCancellable {
        val pm = context.packageManager
        val mainIntent = Intent(Intent.ACTION_MAIN, null).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        val resolveInfos: List<ResolveInfo> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(mainIntent, PackageManager.ResolveInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(mainIntent, 0)
        }
        buildInstalledAppCatalog(resolveInfos) { info -> info.loadLabel(pm) }
    }.onFailure { failure ->
        SystemDiagnostics.error(RuntimeLogCategory.OVERLAY, "APP_LIST_QUERY_FAIL", "查询已安装应用列表失败", failure)
    }.getOrNull()

    private fun loadAppInfoRaw(context: Context, packageName: String): InstalledAppInfo? =
        runCatchingCancellable {
            val pm = context.packageManager
            val appInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.getApplicationInfo(packageName, 0)
            }
            val label = pm.getApplicationLabel(appInfo).toString()
            val icon = pm.getApplicationIcon(appInfo)
            InstalledAppInfo(packageName = packageName, label = label, icon = icon)
        }.getOrNull()
}
