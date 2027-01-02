package com.example.globalminusone.system.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import com.example.globalminusone.BuildConfig
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.backup.GitHubAuthStore
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.data.storage.AppPrefs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

data class AppUpdatePreferences(
    val channel: AppUpdateChannel = AppUpdateChannel.STABLE,
    val autoCheckDaily: Boolean = false,
    val mirrorPrefix: String = "",
    val lastCheckMs: Long = 0L,
    val cachedLatestVersion: String = "",
    val cachedLatestTag: String = ""
)

sealed interface AppUpdateCheckResult {
    data class UpdateAvailable(val release: AppUpdateRelease) : AppUpdateCheckResult
    data class UpToDate(val currentVersion: String) : AppUpdateCheckResult
}

/**
 * Lightweight GitHub Releases update manager sharing [GitHubReleaseApiClient] and [FileProvider].
 * Enforces HTTPS, <= 25 MB cap, SHA-256 verification, package/versionCode anti-downgrade, and signer match.
 */
object AppUpdateManager {
    private const val KEY_CHANNEL = "update_channel"
    private const val KEY_AUTO_CHECK = "auto_check_daily"
    private const val KEY_MIRROR_PREFIX = "update_mirror_prefix"
    internal const val KEY_LAST_CHECK_MS = "last_check_ms"
    internal const val KEY_CACHED_VERSION = "cached_latest_version"
    internal const val KEY_CACHED_TAG = "cached_latest_tag"
    private const val DAILY_CHECK_INTERVAL_MS = 24L * 60L * 60L * 1000L
    internal const val STALE_APK_MIN_AGE_MS = 2L * 60L * 60L * 1000L
    internal const val STALE_APK_FUTURE_SKEW_TOLERANCE_MS = 60_000L
    private const val UPDATE_CACHE_SUBDIR = "app-updates"
    private val downloadMutex = Mutex()
    private val prefsWriteMutex = Mutex()
    internal val channelEpoch = java.util.concurrent.atomic.AtomicLong(0L)

    fun loadPreferences(context: Context): AppUpdatePreferences {
        val sp = AppPrefs.open(context, AppPrefs.APP_UPDATE_PREFS)
        val rawCh = sp.getString(KEY_CHANNEL, AppUpdateChannel.STABLE.name).orEmpty()
        val channel = AppUpdateChannel.entries.firstOrNull { it.name == rawCh } ?: AppUpdateChannel.STABLE
        val mirror = runCatchingCancellable {
            GitHubReleaseApiClient.normalizeMirrorPrefix(sp.getString(KEY_MIRROR_PREFIX, "").orEmpty())
        }.getOrDefault("")
        return AppUpdatePreferences(
            channel = channel,
            autoCheckDaily = sp.getBoolean(KEY_AUTO_CHECK, false),
            mirrorPrefix = mirror,
            lastCheckMs = sp.getLong(KEY_LAST_CHECK_MS, 0L),
            cachedLatestVersion = sp.getString(KEY_CACHED_VERSION, "").orEmpty(),
            cachedLatestTag = sp.getString(KEY_CACHED_TAG, "").orEmpty()
        )
    }

    fun savePreferences(
        context: Context,
        channel: AppUpdateChannel? = null,
        autoCheckDaily: Boolean? = null,
        rawMirrorPrefix: String? = null
    ): AppUpdatePreferences {
        val normalizedMirror = rawMirrorPrefix?.let { GitHubReleaseApiClient.normalizeMirrorPrefix(it) }
        val editor = AppPrefs.open(context, AppPrefs.APP_UPDATE_PREFS).edit()
        channel?.let {
            channelEpoch.incrementAndGet()
            editor.putString(KEY_CHANNEL, it.name)
                .remove(KEY_CACHED_VERSION)
                .remove(KEY_CACHED_TAG)
                .remove(KEY_LAST_CHECK_MS)
        }
        autoCheckDaily?.let { editor.putBoolean(KEY_AUTO_CHECK, it) }
        normalizedMirror?.let { editor.putString(KEY_MIRROR_PREFIX, it) }
        if (!editor.commit()) {
            AppRuntimeLogStore.warn(
                RuntimeLogCategory.UPDATE,
                "UPDATE_PREFS_COMMIT_FAIL",
                "应用更新偏好设置同步写盘失败"
            )
            throw IOException("更新配置保存失败，请重试")
        }
        return loadPreferences(context)
    }

    suspend fun savePreferencesAsync(
        context: Context,
        channel: AppUpdateChannel? = null,
        autoCheckDaily: Boolean? = null,
        rawMirrorPrefix: String? = null,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO
    ): AppUpdatePreferences = withContext(ioDispatcher) {
        val appCtx = context.applicationContext ?: context
        prefsWriteMutex.withLock {
            savePreferences(appCtx, channel, autoCheckDaily, rawMirrorPrefix)
        }
    }

    fun hasCachedNewerVersion(
        context: Context,
        currentVersion: String = BuildConfig.VERSION_NAME,
        currentIsPrerelease: Boolean = AppUpdatePolicy.isPrereleaseVersionName(currentVersion)
    ): String? {
        val prefs = loadPreferences(context)
        val cached = prefs.cachedLatestVersion.trim()
        if (cached.isEmpty()) return null
        val cachedPre = prefs.cachedLatestTag.startsWith("pre-")
        return cached.takeIf {
            AppUpdatePolicy.isNewerVersion(it, cachedPre, currentVersion, currentIsPrerelease)
        }
    }

    internal fun isStaleUpdateApk(
        lastModifiedMs: Long,
        minAgeMs: Long,
        nowMs: Long
    ): Boolean {
        if (minAgeMs <= 0L) return true
        if (lastModifiedMs <= 0L) return true
        if (lastModifiedMs - nowMs > STALE_APK_FUTURE_SKEW_TOLERANCE_MS) return true
        return (nowMs - lastModifiedMs) >= minAgeMs
    }

    fun cleanupStaleUpdateApks(
        context: Context,
        minAgeMs: Long = STALE_APK_MIN_AGE_MS,
        nowMs: Long = System.currentTimeMillis()
    ) {
        val dir = File(context.cacheDir, UPDATE_CACHE_SUBDIR)
        if (!dir.isDirectory) return
        dir.listFiles()?.forEach { file ->
            if (file.isFile && isStaleUpdateApk(file.lastModified(), minAgeMs, nowMs)) {
                runCatchingCancellable { file.delete() }
            }
        }
    }

    internal suspend fun checkSilentlyIfDue(
        context: Context,
        nowMs: Long = System.currentTimeMillis(),
        http: GitHubHttpClient = GitHubReleaseApiClient
    ): String? {
        val prefs = loadPreferences(context)
        val withinDailyWindow = prefs.lastCheckMs > 0L &&
            nowMs >= prefs.lastCheckMs &&
            (nowMs - prefs.lastCheckMs) < DAILY_CHECK_INTERVAL_MS
        if (!prefs.autoCheckDaily || withinDailyWindow) {
            return hasCachedNewerVersion(context)
        }
        return runCatchingCancellable {
            when (val res = checkForUpdate(context, http = http)) {
                is AppUpdateCheckResult.UpdateAvailable -> res.release.versionName
                is AppUpdateCheckResult.UpToDate -> null
            }
        }.getOrElse { hasCachedNewerVersion(context) }
    }

    internal suspend fun checkForUpdate(
        context: Context,
        currentVersion: String = BuildConfig.VERSION_NAME,
        currentIsPrerelease: Boolean = AppUpdatePolicy.isPrereleaseVersionName(currentVersion),
        http: GitHubHttpClient = GitHubReleaseApiClient,
        authToken: String? = null
    ): AppUpdateCheckResult = withContext(Dispatchers.IO) {
        val startEpoch = channelEpoch.get()
        val prefs = loadPreferences(context)
        val token = authToken?.trim().orEmpty().ifBlank {
            runCatchingCancellable { GitHubAuthStore.load(context).accessToken.trim() }.getOrDefault("")
        }
        val authHeader = token.takeIf { it.isNotEmpty() }?.let { "Bearer $it" }
        val parsed = fetchReleaseWithFallback(
            channel = prefs.channel,
            currentVersion = currentVersion,
            currentIsPrerelease = currentIsPrerelease,
            mirrorPrefix = prefs.mirrorPrefix,
            http = http,
            authHeader = authHeader
        )
        if (parsed == null) {
            writeCacheIfChannelUnchanged(context, startEpoch, prefs.channel, null)
            return@withContext AppUpdateCheckResult.UpToDate(currentVersion)
        }
        val resolvedSha = parsed.expectedSha256.ifBlank { resolveShaFromSums(parsed, prefs.mirrorPrefix, http) }
        check(resolvedSha.isNotBlank()) { "官方发布 ${parsed.tagName} 缺少 SHA-256 校验文件，已阻止自动下载" }
        val verifiedRelease = parsed.copy(expectedSha256 = resolvedSha)
        writeCacheIfChannelUnchanged(context, startEpoch, prefs.channel, verifiedRelease)
        AppUpdateCheckResult.UpdateAvailable(verifiedRelease)
    }

    internal fun buildCandidateDownloadUrls(officialUrl: String, mirrorPrefix: String): List<String> = buildList {
        val clean = mirrorPrefix.trim()
        if (clean.isNotEmpty() && officialUrl.startsWith("https://github.com/")) {
            runCatchingCancellable { GitHubReleaseApiClient.applyMirrorPrefix(officialUrl, clean) }
                .getOrNull()?.takeIf { it != officialUrl }?.let(::add)
        }
        add(officialUrl)
    }.distinct()

    internal fun resolveSafeUpdateApkTarget(cacheDir: File, apkAssetName: String): File {
        val name = apkAssetName.trim()
        require(
            name.isNotEmpty() &&
                name.endsWith(".apk", ignoreCase = true) &&
                name !in setOf(".", "..") &&
                '/' !in name &&
                '\\' !in name &&
                !name.contains("..") &&
                name.none { it.code < 32 || it.code == 127 }
        ) { "非法的更新包文件名" }
        val dir = File(cacheDir, UPDATE_CACHE_SUBDIR).apply { mkdirs() }
        val target = File(dir, name)
        require(target.canonicalFile.parentFile == dir.canonicalFile) { "更新包路径越界，已拒绝写入" }
        return target
    }

    suspend fun downloadAndVerifyApk(
        context: Context,
        release: AppUpdateRelease,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> }
    ): File = withContext(Dispatchers.IO) {
        val urls = buildCandidateDownloadUrls(release.apkDownloadUrl, loadPreferences(context).mirrorPrefix)
        downloadAndVerifyApkWithRunner(
            cacheDir = context.cacheDir,
            release = release,
            candidateUrls = urls,
            cleanupStale = { cleanupStaleUpdateApks(context, minAgeMs = 0L) },
            downloadAttempt = { url, target -> streamApkAttempt(url, target, release, onProgress) },
            verifyTarget = { target, actualSha ->
                verifyDownloadedApkFile(context, target, actualSha, release.expectedSha256)
            }
        )
    }

    internal suspend fun downloadAndVerifyApkWithRunner(
        cacheDir: File,
        release: AppUpdateRelease,
        candidateUrls: List<String>,
        cleanupStale: () -> Unit = {},
        downloadAttempt: suspend (url: String, target: File) -> String,
        verifyTarget: (target: File, actualSha256: String) -> Unit
    ): File = downloadMutex.withLock {
        val target = resolveSafeUpdateApkTarget(cacheDir, release.apkAssetName)
        cleanupStale()
        require(candidateUrls.isNotEmpty()) { "缺少可用的更新包下载地址" }
        var lastError: Throwable? = null
        for ((index, url) in candidateUrls.withIndex()) {
            currentCoroutineContext().ensureActive()
            val error = runSingleDownloadAndVerifyAttempt(url, target, downloadAttempt, verifyTarget)
                ?: return@withLock target
            lastError = error
            if (index < candidateUrls.lastIndex) logMirrorCandidateFallback(error)
        }
        val finalError = lastError ?: IOException("下载更新包 ${release.apkAssetName} 失败")
        val logCode = if (finalError is IOException) "UPDATE_DOWNLOAD_FAIL" else "UPDATE_VERIFY_FAIL"
        AppRuntimeLogStore.error(
            RuntimeLogCategory.UPDATE,
            logCode,
            "下载或校验更新包 ${release.apkAssetName} 失败：${finalError.message.orEmpty()}"
        )
        throw finalError
    }

    private suspend fun runSingleDownloadAndVerifyAttempt(
        url: String,
        target: File,
        downloadAttempt: suspend (url: String, target: File) -> String,
        verifyTarget: (target: File, actualSha256: String) -> Unit
    ): Throwable? {
        var verified = false
        return try {
            val actualSha = downloadAttempt(url, target)
            verifyTarget(target, actualSha)
            verified = true
            null
        } catch (e: IOException) {
            e
        } catch (e: IllegalArgumentException) {
            e
        } catch (e: IllegalStateException) {
            e
        } finally {
            if (!verified) runCatchingCancellable { target.delete() }
        }
    }

    private fun logMirrorCandidateFallback(error: Throwable) {
        val (code, reason) = if (error is IOException) {
            "UPDATE_MIRROR_DOWNLOAD_FALLBACK" to "镜像下载失败（${error.message.orEmpty().take(120)}），自动回退下一候选源"
        } else {
            "UPDATE_MIRROR_VERIFY_FALLBACK" to "镜像安装包校验未通过（${error.message.orEmpty().take(120)}），自动回退官方源"
        }
        AppRuntimeLogStore.warn(RuntimeLogCategory.UPDATE, code, reason)
    }

    private suspend fun streamApkAttempt(
        url: String,
        target: File,
        release: AppUpdateRelease,
        onProgress: (Long, Long) -> Unit
    ): String = GitHubReleaseApiClient.runCancellableHttps(url, 15_000, 30_000) { conn, cancel ->
        if (conn.responseCode != 200) throw IOException("安装包下载失败（HTTP ${conn.responseCode}）")
        val totalForProgress = when {
            release.apkSizeBytes > 0L -> release.apkSizeBytes
            conn.contentLengthLong > 0L -> conn.contentLengthLong
            else -> 0L
        }
        conn.inputStream.use { input ->
            GitHubReleaseApiClient.copyStreamWithSha256(
                input = input, dest = target, maxBytes = AppUpdatePolicy.MAX_APK_BYTES,
                exactBytes = release.apkSizeBytes.takeIf { it > 0L }, label = release.apkAssetName,
                isCancelled = { cancel.get() },
                onProgress = { count ->
                    if (cancel.get()) throw CancellationException("Download cancelled")
                    onProgress(count, totalForProgress)
                }
            ).second
        }
    }

    @Suppress("DEPRECATION")
    internal fun archiveSigningFlagsForSdk(sdkInt: Int): Int =
        if (sdkInt >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_SIGNATURES
        } else {
            PackageManager.GET_SIGNATURES
        }

    @Suppress("DEPRECATION")
    private fun verifyDownloadedApkFile(
        context: Context,
        apkFile: File,
        actualSha256: String,
        expectedSha256: String
    ) {
        val pm = context.packageManager
        val sigFlags = archiveSigningFlagsForSdk(Build.VERSION.SDK_INT)
        val archiveInfo = when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU ->
                pm.getPackageArchiveInfo(apkFile.absolutePath, PackageManager.PackageInfoFlags.of(sigFlags.toLong()))
            else -> pm.getPackageArchiveInfo(apkFile.absolutePath, sigFlags)
        } ?: error("无法解析下载的安装包，文件可能已损坏")
        val selfInfo = runCatchingCancellable {
            when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU ->
                    pm.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(sigFlags.toLong()))
                else -> pm.getPackageInfo(context.packageName, sigFlags)
            }
        }.getOrNull()
        val expectedCert = selfInfo?.let(::extractSignerSha256Set)?.singleOrNull()
            ?: AppUpdatePolicy.EXPECTED_SIGNING_CERT_SHA256
        AppUpdatePolicy.validateDownloadedApkMetadata(
            actualSha256 = actualSha256,
            expectedSha256 = expectedSha256,
            archivePackageName = archiveInfo.packageName,
            archiveVersionCode = PackageInfoCompat.getLongVersionCode(archiveInfo),
            currentVersionCode = BuildConfig.VERSION_CODE.toLong(),
            archiveSignerSha256s = extractSignerSha256Set(archiveInfo),
            expectedCertSha256 = expectedCert,
            expectedPackageName = context.packageName
        )
    }

    @Suppress("DEPRECATION")
    private fun extractSignerSha256Set(info: PackageInfo): Set<String> {
        val modernSigs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.signingInfo?.let { if (it.hasMultipleSigners()) it.apkContentsSigners else it.signingCertificateHistory }
        } else null
        return resolveEffectiveSignerSha256s(
            modernCertBytes = modernSigs?.map { it.toByteArray() },
            legacyCertBytes = info.signatures?.map { it.toByteArray() }
        )
    }

    fun canRequestPackageInstalls(context: Context): Boolean = context.packageManager.canRequestPackageInstalls()

    fun createUnknownSourcesSettingsIntent(context: Context): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun createInstallApkIntent(context: Context, apkFile: File): Intent {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", apkFile)
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }
}

private const val RELEASES_PAGE_SIZE = 30
private const val MAX_RELEASE_PAGES = 4
private const val MAX_ATOM_CANDIDATES_TO_PROBE = 3

internal fun resolveEffectiveSignerSha256s(
    modernCertBytes: List<ByteArray>?,
    legacyCertBytes: List<ByteArray>?
): Set<String> {
    val effective = modernCertBytes?.takeIf { it.isNotEmpty() } ?: legacyCertBytes.orEmpty()
    return effective.map { GitHubReleaseApiClient.sha256Hex(it) }.toSet()
}

internal fun fetchReleaseWithFallback(
    channel: AppUpdateChannel,
    currentVersion: String,
    currentIsPrerelease: Boolean,
    mirrorPrefix: String,
    http: GitHubHttpClient,
    authHeader: String? = null
): AppUpdateRelease? {
    val apiResult = runCatchingCancellable {
        fetchLatestMatchingRelease(channel, currentVersion, currentIsPrerelease, http, authHeader)
    }
    if (apiResult.isSuccess) return apiResult.getOrNull()
    val apiError = apiResult.exceptionOrNull()!!
    AppRuntimeLogStore.warn(
        RuntimeLogCategory.UPDATE,
        "UPDATE_API_FALLBACK",
        "GitHub API 查询失败（${apiError.message.orEmpty()}），自动降级为 releases.atom"
    )
    return try {
        fetchLatestFromAtom(channel, currentVersion, currentIsPrerelease, mirrorPrefix, http)
    } catch (fallbackErr: IOException) {
        AppRuntimeLogStore.error(
            RuntimeLogCategory.UPDATE,
            "UPDATE_CHECK_FAIL",
            "在线检查更新失败：API(${apiError.message.orEmpty()}) / Atom(${fallbackErr.message.orEmpty()})"
        )
        throw IOException(
            "检查更新失败：${apiError.message ?: "API 不可用"}；备用通道也失败（${fallbackErr.message ?: "网络不可达"}）",
            fallbackErr
        )
    }
}

private fun fetchLatestMatchingRelease(
    channel: AppUpdateChannel,
    currentVersion: String,
    currentIsPrerelease: Boolean,
    http: GitHubHttpClient,
    authHeader: String?
): AppUpdateRelease? {
    var totalEligible = 0
    var sawEndOfList = false
    var page = 1
    var bestFound: AppUpdateRelease? = null
    while (page <= MAX_RELEASE_PAGES && !sawEndOfList) {
        val resp = http.getWithAuth(
            "$GITHUB_REPO_API_BASE/releases?per_page=$RELEASES_PAGE_SIZE&page=$page",
            "application/vnd.github+json",
            AppUpdatePolicy.MAX_RELEASES_JSON_BYTES,
            authHeader
        )
        if (resp.code != 200) throw GitHubHttpException(resp.code, "检查更新失败（HTTP ${resp.code}）")
        val result = AppUpdatePolicy.parseReleasesPage(
            resp.body.decodeToString(throwOnInvalidSequence = true),
            channel,
            currentVersion,
            currentIsPrerelease
        )
        totalEligible += result.eligibleReleaseCount
        val pageBest = result.bestNewerRelease
        if (pageBest != null && (bestFound == null || isHigherRelease(pageBest, bestFound))) {
            bestFound = pageBest
        }
        if (result.rawItemCount < RELEASES_PAGE_SIZE) sawEndOfList = true
        page++
    }
    if (bestFound != null) return bestFound
    check(totalEligible > 0 || sawEndOfList) {
        "最近 ${RELEASES_PAGE_SIZE * MAX_RELEASE_PAGES} 条发布记录中未找到当前频道版本，请稍后或前往 GitHub Releases 查看"
    }
    return null
}

private fun fetchLatestFromAtom(
    channel: AppUpdateChannel,
    currentVersion: String,
    currentIsPrerelease: Boolean,
    mirrorPrefix: String,
    http: GitHubHttpClient
): AppUpdateRelease? {
    val atomUrls = AppUpdateManager.buildCandidateDownloadUrls("$GITHUB_OFFICIAL_RELEASES_BASE.atom", mirrorPrefix)
    val atomXml = fetchFirstTextOrThrow(
        atomUrls,
        "application/atom+xml,application/xml,text/xml",
        AppUpdatePolicy.MAX_RELEASES_JSON_BYTES,
        http
    ) { it.contains("<feed", ignoreCase = true) }
    val candidates = AppUpdatePolicy.parseAtomReleasesXml(atomXml, channel, currentVersion, currentIsPrerelease)
    if (candidates.isEmpty()) return null
    for (cand in candidates.take(MAX_ATOM_CANDIDATES_TO_PROBE)) {
        val sumsUrl = "$GITHUB_OFFICIAL_RELEASES_BASE/download/${cand.tagName}/${AppUpdatePolicy.SHA256SUMS_ASSET_NAME}"
        val sumsText = runCatchingCancellable {
            fetchFirstTextOrThrow(
                AppUpdateManager.buildCandidateDownloadUrls(sumsUrl, mirrorPrefix),
                "text/plain",
                AppUpdatePolicy.MAX_SHA256SUMS_BYTES,
                http
            )
        }.getOrNull()
        val resolved = AppUpdatePolicy.findOfficialApkAndSha(cand.versionName, sumsText, cand.notes) ?: continue
        return AppUpdateRelease(
            tagName = cand.tagName,
            versionName = cand.versionName,
            isPrerelease = cand.isPrerelease,
            title = cand.title,
            notes = cand.notes,
            publishedAt = cand.publishedAt,
            apkAssetName = resolved.first,
            apkDownloadUrl = "$GITHUB_OFFICIAL_RELEASES_BASE/download/${cand.tagName}/${resolved.first}",
            apkSizeBytes = 0L,
            expectedSha256 = resolved.second,
            sha256SumsUrl = sumsUrl,
            htmlUrl = cand.htmlUrl
        )
    }
    error("发现新版本 ${candidates.first().tagName}，但未获取到官方 SHA-256 校验文件，已阻止下载")
}

private fun fetchFirstTextOrThrow(
    urls: List<String>,
    accept: String,
    maxBytes: Int,
    http: GitHubHttpClient,
    validator: (String) -> Boolean = { true }
): String {
    var lastError: IOException? = null
    for (url in urls) {
        try {
            val resp = http.get(url, accept, maxBytes)
            if (resp.code == 200) {
                val text = resp.body.decodeToString(throwOnInvalidSequence = true)
                if (validator(text)) return text
                lastError = IOException("响应内容格式无效")
            } else {
                lastError = GitHubHttpException(resp.code, "HTTP ${resp.code}")
            }
        } catch (e: IOException) {
            lastError = e
        }
    }
    throw lastError ?: IOException("请求失败")
}

private fun isHigherRelease(candidate: AppUpdateRelease, currentBest: AppUpdateRelease): Boolean {
    val cmp = AppUpdatePolicy.compareSemVer(candidate.versionName, currentBest.versionName)
    return cmp > 0 || (cmp == 0 && !candidate.isPrerelease && currentBest.isPrerelease)
}

private fun writeCacheIfChannelUnchanged(
    context: Context,
    expectedEpoch: Long,
    expectedChannel: AppUpdateChannel,
    release: AppUpdateRelease?
) {
    if (AppUpdateManager.channelEpoch.get() != expectedEpoch) return
    if (AppUpdateManager.loadPreferences(context).channel != expectedChannel) return
    val editor = AppPrefs.open(context, AppPrefs.APP_UPDATE_PREFS).edit()
        .putLong(AppUpdateManager.KEY_LAST_CHECK_MS, System.currentTimeMillis())
    if (release == null) {
        editor.remove(AppUpdateManager.KEY_CACHED_VERSION).remove(AppUpdateManager.KEY_CACHED_TAG)
    } else {
        editor.putString(AppUpdateManager.KEY_CACHED_VERSION, release.versionName)
            .putString(AppUpdateManager.KEY_CACHED_TAG, release.tagName)
    }
    if (!editor.commit()) {
        AppRuntimeLogStore.warn(
            RuntimeLogCategory.UPDATE,
            "UPDATE_CACHE_COMMIT_FAIL",
            "更新检查缓存同步写盘失败"
        )
    }
}

private fun resolveShaFromSums(release: AppUpdateRelease, mirrorPrefix: String, http: GitHubHttpClient): String {
    if (release.sha256SumsUrl.isBlank()) return ""
    val urls = AppUpdateManager.buildCandidateDownloadUrls(release.sha256SumsUrl, mirrorPrefix)
    val text = runCatchingCancellable {
        fetchFirstTextOrThrow(urls, "text/plain", AppUpdatePolicy.MAX_SHA256SUMS_BYTES, http)
    }.getOrNull() ?: return ""
    return AppUpdatePolicy.parseSha256Sums(text, release.apkAssetName).orEmpty()
}
