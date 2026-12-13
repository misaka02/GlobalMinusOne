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
import com.example.globalminusone.data.storage.AppPrefs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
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
    private const val UPDATE_CACHE_SUBDIR = "app-updates"
    internal val channelEpoch = java.util.concurrent.atomic.AtomicLong(0L)

    fun loadPreferences(context: Context): AppUpdatePreferences {
        val sp = AppPrefs.open(context, AppPrefs.APP_UPDATE_PREFS)
        val rawCh = sp.getString(KEY_CHANNEL, AppUpdateChannel.STABLE.name).orEmpty()
        val channel = AppUpdateChannel.entries.firstOrNull { it.name == rawCh } ?: AppUpdateChannel.STABLE
        val mirror = runCatching {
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
        val editor = AppPrefs.open(context, AppPrefs.APP_UPDATE_PREFS).edit()
        channel?.let {
            channelEpoch.incrementAndGet()
            editor.putString(KEY_CHANNEL, it.name)
                .remove(KEY_CACHED_VERSION)
                .remove(KEY_CACHED_TAG)
                .remove(KEY_LAST_CHECK_MS)
        }
        autoCheckDaily?.let { editor.putBoolean(KEY_AUTO_CHECK, it) }
        rawMirrorPrefix?.let { editor.putString(KEY_MIRROR_PREFIX, GitHubReleaseApiClient.normalizeMirrorPrefix(it)) }
        editor.apply()
        return loadPreferences(context)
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

    fun cleanupStaleUpdateApks(context: Context) {
        val dir = File(context.cacheDir, UPDATE_CACHE_SUBDIR)
        if (!dir.isDirectory) return
        dir.listFiles()?.forEach { file -> if (file.isFile) runCatching { file.delete() } }
    }

    internal suspend fun checkSilentlyIfDue(
        context: Context,
        nowMs: Long = System.currentTimeMillis(),
        http: GitHubHttpClient = GitHubReleaseApiClient
    ): String? {
        val prefs = loadPreferences(context)
        if (!prefs.autoCheckDaily || (nowMs - prefs.lastCheckMs) < DAILY_CHECK_INTERVAL_MS) {
            return hasCachedNewerVersion(context)
        }
        return runCatching {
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
        http: GitHubHttpClient = GitHubReleaseApiClient
    ): AppUpdateCheckResult = withContext(Dispatchers.IO) {
        val startEpoch = channelEpoch.get()
        val prefs = loadPreferences(context)
        val parsed = fetchLatestMatchingRelease(prefs.channel, currentVersion, currentIsPrerelease, http)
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
            runCatching { GitHubReleaseApiClient.applyMirrorPrefix(officialUrl, clean) }
                .getOrNull()?.takeIf { it != officialUrl }?.let(::add)
        }
        add(officialUrl)
    }.distinct()

    suspend fun downloadAndVerifyApk(
        context: Context,
        release: AppUpdateRelease,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> }
    ): File = withContext(Dispatchers.IO) {
        cleanupStaleUpdateApks(context)
        val dir = File(context.cacheDir, UPDATE_CACHE_SUBDIR).apply { mkdirs() }
        val target = File(dir, release.apkAssetName)
        val urls = buildCandidateDownloadUrls(release.apkDownloadUrl, loadPreferences(context).mirrorPrefix)
        var actualSha = ""
        var lastError: IOException? = null
        for (url in urls) {
            currentCoroutineContext().ensureActive()
            try {
                actualSha = streamApkAttempt(url, target, release, onProgress)
                lastError = null
                break
            } catch (c: CancellationException) {
                runCatching { target.delete() }; throw c
            } catch (e: IOException) {
                runCatching { target.delete() }; lastError = e
            }
        }
        if (lastError != null) throw lastError
        try {
            verifyDownloadedApkFile(context, target, actualSha, release.expectedSha256)
            target
        } catch (e: IllegalArgumentException) {
            runCatching { target.delete() }; throw e
        } catch (e: IllegalStateException) {
            runCatching { target.delete() }; throw e
        }
    }

    private suspend fun streamApkAttempt(
        url: String,
        target: File,
        release: AppUpdateRelease,
        onProgress: (Long, Long) -> Unit
    ): String = GitHubReleaseApiClient.runCancellableHttps(url, 15_000, 30_000) { conn, cancel ->
        if (conn.responseCode != 200) throw IOException("安装包下载失败（HTTP ${conn.responseCode}）")
        conn.inputStream.use { input ->
            GitHubReleaseApiClient.copyStreamWithSha256(
                input = input, dest = target, maxBytes = AppUpdatePolicy.MAX_APK_BYTES,
                exactBytes = release.apkSizeBytes.takeIf { it > 0L }, label = release.apkAssetName,
                onProgress = { count ->
                    if (cancel.get()) throw CancellationException("Download cancelled")
                    onProgress(count, release.apkSizeBytes)
                }
            ).second
        }
    }

    @Suppress("DEPRECATION")
    private fun verifyDownloadedApkFile(
        context: Context,
        apkFile: File,
        actualSha256: String,
        expectedSha256: String
    ) {
        val pm = context.packageManager
        val sigFlags = PackageManager.GET_SIGNING_CERTIFICATES
        val archiveInfo = when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU ->
                pm.getPackageArchiveInfo(apkFile.absolutePath, PackageManager.PackageInfoFlags.of(sigFlags.toLong()))
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.P ->
                pm.getPackageArchiveInfo(apkFile.absolutePath, sigFlags)
            else -> pm.getPackageArchiveInfo(apkFile.absolutePath, PackageManager.GET_SIGNATURES)
        } ?: error("无法解析下载的安装包，文件可能已损坏")
        val selfInfo = runCatching {
            when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU ->
                    pm.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(sigFlags.toLong()))
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.P ->
                    pm.getPackageInfo(context.packageName, sigFlags)
                else -> pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES)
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
            expectedCertSha256 = expectedCert
        )
    }

    @Suppress("DEPRECATION")
    private fun extractSignerSha256Set(info: PackageInfo): Set<String> {
        val sigs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.signingInfo?.let { if (it.hasMultipleSigners()) it.apkContentsSigners else it.signingCertificateHistory }
        } else info.signatures
        return sigs?.map { GitHubReleaseApiClient.sha256Hex(it.toByteArray()) }?.toSet().orEmpty()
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

private fun fetchLatestMatchingRelease(
    channel: AppUpdateChannel,
    currentVersion: String,
    currentIsPrerelease: Boolean,
    http: GitHubHttpClient
): AppUpdateRelease? {
    var totalEligible = 0
    var sawEndOfList = false
    var page = 1
    var bestFound: AppUpdateRelease? = null
    while (page <= MAX_RELEASE_PAGES && !sawEndOfList) {
        val resp = http.get(
            "$GITHUB_REPO_API_BASE/releases?per_page=$RELEASES_PAGE_SIZE&page=$page",
            "application/vnd.github+json",
            AppUpdatePolicy.MAX_RELEASES_JSON_BYTES
        )
        check(resp.code == 200) { "检查更新失败（HTTP ${resp.code}）" }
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
    editor.apply()
}

private fun resolveShaFromSums(
    release: AppUpdateRelease,
    mirrorPrefix: String,
    http: GitHubHttpClient
): String {
    if (release.sha256SumsUrl.isBlank()) return ""
    for (url in AppUpdateManager.buildCandidateDownloadUrls(release.sha256SumsUrl, mirrorPrefix)) {
        val text = runCatching {
            val r = http.get(url, "text/plain", AppUpdatePolicy.MAX_SHA256SUMS_BYTES)
            if (r.code == 200) r.body.decodeToString(throwOnInvalidSequence = true) else null
        }.getOrNull() ?: continue
        AppUpdatePolicy.parseSha256Sums(text, release.apkAssetName)?.let { return it }
    }
    return ""
}
