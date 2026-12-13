package com.example.globalminusone.data.backup

import android.content.Context
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * Pure `HttpURLConnection` GitHub REST + OAuth Device Flow client carrying `GMOE v1`
 * locally encrypted archives inside a dedicated private repository. Zero third-party SDKs.
 */
internal class GitHubSyncClient(
    private val accessToken: String,
    private val owner: String,
    private val repoName: String = GitHubAuthStore.DEFAULT_REPO_NAME,
    private val snapshotPath: String = GitHubAuthStore.DEFAULT_SNAPSHOT_PATH,
    private val apiBaseUrl: String = DEFAULT_API_BASE,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) : CloudBackupTransport {

    override val provider: CloudBackupProvider = CloudBackupProvider.GITHUB

    private val cleanOwner = owner.trim()
    private val cleanRepo = GitHubAuthStore.sanitizeRepoName(repoName)
    private val cleanPath = GitHubAuthStore.sanitizeSnapshotPath(snapshotPath)

    override suspend fun probe(): Result<CloudRemoteSnapshotMeta> =
        CloudBackupArchiveHelper.runCloudIo(ioDispatcher, "GitHub") {
            ensureValidTarget()
            probeSnapshotFile()
        }

    override suspend fun upload(encryptedBytes: ByteArray): Result<CloudRemoteSnapshotMeta> =
        CloudBackupArchiveHelper.runCloudIo(ioDispatcher, "GitHub") {
            val out = uploadCheckedBlocking(encryptedBytes, "", true, defaultCommitMessage())
            val ok = out as? GitHubUploadOutcome.Success ?: error((out as GitHubUploadOutcome.Conflict).reason)
            CloudRemoteSnapshotMeta(true, ok.remoteSha, encryptedBytes.size.toLong(), remoteId = ok.remoteSha)
        }

    suspend fun uploadChecked(
        encryptedBytes: ByteArray,
        expectedRemoteSha: String,
        forceOverwrite: Boolean = false,
        commitMessage: String = defaultCommitMessage()
    ): Result<GitHubUploadOutcome> = CloudBackupArchiveHelper.runCloudIo(ioDispatcher, "GitHub") {
        uploadCheckedBlocking(encryptedBytes, expectedRemoteSha, forceOverwrite, commitMessage)
    }

    override suspend fun download(): Result<Pair<ByteArray, CloudRemoteSnapshotMeta>> = downloadAtRef(null)

    suspend fun downloadAtRef(refSha: String? = null): Result<Pair<ByteArray, CloudRemoteSnapshotMeta>> =
        CloudBackupArchiveHelper.runCloudIo(ioDispatcher, "GitHub") {
            downloadAtRefBlocking(refSha)
        }

    suspend fun listHistoryCommits(limit: Int = 10): Result<List<GitHubCommitEntry>> =
        CloudBackupArchiveHelper.runCloudIo(ioDispatcher, "GitHub") {
            ensureValidTarget()
            val safeLimit = limit.coerceIn(1, 20)
            val url = "${apiBaseUrl.trimEnd('/')}/repos/${urlEnc(cleanOwner)}/${urlEnc(cleanRepo)}" +
                "/commits?path=${urlEnc(cleanPath)}&per_page=$safeLimit"
            val resp = executeGitHubRequest(url, "GET", accessToken)
            if (resp.status == 404 || resp.status == 409) return@runCloudIo emptyList()
            if (resp.status !in 200..299) {
                throw IOException(formatGitHubError("读取历史版本失败", resp.status, resp.body))
            }
            parseCommitEntries(resp.body)
        }

    internal fun uploadCheckedBlocking(
        encryptedBytes: ByteArray,
        expectedRemoteSha: String,
        forceOverwrite: Boolean,
        commitMessage: String
    ): GitHubUploadOutcome {
        require(encryptedBytes.isNotEmpty()) { "加密快照为空，无法上传" }
        require(encryptedBytes.size <= CloudBackupArchiveHelper.MAX_ENCRYPTED_BYTES) { "加密快照超出安全体积上限" }
        ensureValidTarget()
        ensurePrivateRepository()
        val remote = probeSnapshotFile()
        val expected = expectedRemoteSha.trim()
        if (!forceOverwrite && expected.isNotEmpty() && remote.exists && remote.remoteId != expected) {
            return GitHubUploadOutcome.Conflict(
                remoteSha = remote.remoteId,
                reason = "检测到 GitHub 远端快照已被其他设备更新，请先拉取对比或确认覆盖上传"
            )
        }
        return putSnapshotContent(encryptedBytes, remote.remoteId, commitMessage)
    }

    internal fun downloadAtRefBlocking(refSha: String?): Pair<ByteArray, CloudRemoteSnapshotMeta> {
        ensureValidTarget()
        val ref = refSha?.trim().orEmpty()
        val bytes = downloadRawSnapshot(ref.takeIf { it.isNotEmpty() })
        return bytes to CloudRemoteSnapshotMeta(true, ref, bytes.size.toLong(), remoteId = ref)
    }

    private fun ensureValidTarget() {
        require(accessToken.isNotBlank()) { "请先完成 GitHub 登录或填入访问令牌" }
        require(cleanOwner.isNotBlank()) { "缺少 GitHub 账号名，请重新连接" }
    }

    private fun ensurePrivateRepository() {
        val repoUrl = "${apiBaseUrl.trimEnd('/')}/repos/${urlEnc(cleanOwner)}/${urlEnc(cleanRepo)}"
        val existing = executeGitHubRequest(repoUrl, "GET", accessToken)
        if (existing.status in 200..299) {
            val obj = CloudBackupArchiveHelper.json.parseToJsonElement(existing.body).jsonObject
            val isPrivate = (obj["private"] as? JsonPrimitive)?.booleanOrNull == true
            check(isPrivate) { "仓库 $cleanOwner/$cleanRepo 是公开仓库，为保护隐私请改用私有仓库名" }
            return
        }
        if (existing.status != 404) {
            throw IOException(formatGitHubError("校验私有仓库失败", existing.status, existing.body))
        }
        val payload = buildJsonObject {
            put("name", cleanRepo); put("private", true); put("auto_init", false)
            put("description", "GlobalMinusOne end-to-end encrypted configuration sync")
        }.toString()
        val created = executeGitHubRequest("${apiBaseUrl.trimEnd('/')}/user/repos", "POST", accessToken, payload)
        if (created.status !in 200..299 && created.status != 422) {
            throw IOException(formatGitHubError("自动创建私有仓库失败", created.status, created.body))
        }
    }

    private fun probeSnapshotFile(): CloudRemoteSnapshotMeta {
        val resp = executeGitHubRequest(contentsUrl(null), "GET", accessToken)
        if (resp.status == 404) return CloudRemoteSnapshotMeta(exists = false)
        if (resp.status !in 200..299) {
            throw IOException(formatGitHubError("查询云端快照失败", resp.status, resp.body))
        }
        val obj = CloudBackupArchiveHelper.json.parseToJsonElement(resp.body).jsonObject
        val sha = CloudBackupArchiveHelper.optStr(obj, "sha")
        val size = (obj["size"] as? JsonPrimitive)?.longOrNull ?: -1L
        return CloudRemoteSnapshotMeta(sha.isNotEmpty(), sha, size, remoteId = sha)
    }

    private fun putSnapshotContent(
        encryptedBytes: ByteArray,
        currentRemoteSha: String,
        commitMessage: String
    ): GitHubUploadOutcome {
        val body = buildJsonObject {
            put("message", commitMessage)
            put("content", Base64.getEncoder().encodeToString(encryptedBytes))
            if (currentRemoteSha.isNotBlank()) put("sha", currentRemoteSha)
        }.toString()
        val resp = executeGitHubRequest(contentsUrl(null), "PUT", accessToken, body)
        if (resp.status == 409) {
            return GitHubUploadOutcome.Conflict(
                currentRemoteSha, "GitHub 远端快照存在并发更新冲突（HTTP 409），请先拉取远端或确认覆盖"
            )
        }
        if (resp.status !in 200..299) {
            throw IOException(formatGitHubError("上传加密快照失败", resp.status, resp.body))
        }
        val root = CloudBackupArchiveHelper.json.parseToJsonElement(resp.body).jsonObject
        val newSha = root["content"]?.jsonObject?.let { CloudBackupArchiveHelper.optStr(it, "sha") }.orEmpty()
        return GitHubUploadOutcome.Success(commitMessage, newSha)
    }

    private fun downloadRawSnapshot(refSha: String?): ByteArray {
        val url = contentsUrl(refSha)
        validateGitHubEndpoint(url)
        val conn = openGitHubConnection(url, "GET", accessToken, GITHUB_RAW_ACCEPT)
        return try {
            val status = conn.responseCode
            if (status == 404) throw IllegalStateException("GitHub 私有同步库中尚无加密快照")
            if (status !in 200..299) {
                throw IOException(formatGitHubError("下载加密快照失败", status, CloudBackupArchiveHelper.readErrorSnippet(conn)))
            }
            CloudBackupArchiveHelper.readBoundedBytes(conn)
        } finally {
            conn.disconnect()
        }
    }

    private fun contentsUrl(ref: String?): String {
        val encodedPath = cleanPath.split('/').joinToString("/") { urlEnc(it).replace("+", "%20") }
        val base = "${apiBaseUrl.trimEnd('/')}/repos/${urlEnc(cleanOwner)}/${urlEnc(cleanRepo)}/contents/$encodedPath"
        return if (ref.isNullOrBlank()) base else "$base?ref=${urlEnc(ref)}"
    }

    companion object {
        const val DEFAULT_GITHUB_BASE = "https://github.com"
        const val DEFAULT_API_BASE = "https://api.github.com"
        private val ALLOWED_HOSTS = setOf("github.com", "api.github.com")

        internal fun validateGitHubEndpoint(rawUrl: String) =
            CloudBackupArchiveHelper.validateHttpsHost(rawUrl, ALLOWED_HOSTS, "GitHub")

        suspend fun requestDeviceCode(
            clientId: String,
            scope: String = GitHubAuthStore.DEVICE_FLOW_SCOPE,
            githubBaseUrl: String = DEFAULT_GITHUB_BASE,
            ioDispatcher: CoroutineDispatcher = Dispatchers.IO
        ): Result<GitHubDeviceCodeResponse> = CloudBackupArchiveHelper.runCloudIo(ioDispatcher, "GitHub") {
            val cid = clientId.trim()
            require(cid.isNotEmpty()) { "未配置 GitHub OAuth Client ID，请先使用 Fine-grained PAT 登录" }
            val form = "client_id=${urlEnc(cid)}&scope=${urlEnc(scope)}"
            val obj = CloudBackupArchiveHelper.json.parseToJsonElement(
                postFormJson("${githubBaseUrl.trimEnd('/')}/login/device/code", form)
            ).jsonObject
            val err = CloudBackupArchiveHelper.optStr(obj, "error")
            if (err.isNotEmpty()) {
                throw IOException(CloudBackupArchiveHelper.optStr(obj, "error_description").ifEmpty { "设备授权失败：$err" })
            }
            val deviceCode = CloudBackupArchiveHelper.optStr(obj, "device_code")
            val userCode = CloudBackupArchiveHelper.optStr(obj, "user_code")
            val verifyUri = CloudBackupArchiveHelper.optStr(obj, "verification_uri").ifEmpty { "https://github.com/login/device" }
            require(deviceCode.isNotEmpty() && userCode.isNotEmpty()) { "GitHub 未返回设备验证码" }
            GitHubDeviceCodeResponse(
                deviceCode, userCode, verifyUri,
                ((obj["expires_in"] as? JsonPrimitive)?.intOrNull ?: 900).coerceAtLeast(60),
                ((obj["interval"] as? JsonPrimitive)?.intOrNull ?: 5).coerceIn(3, 30)
            )
        }

        suspend fun pollDeviceAccessToken(
            clientId: String,
            deviceCode: String,
            currentIntervalSeconds: Int = 5,
            githubBaseUrl: String = DEFAULT_GITHUB_BASE,
            ioDispatcher: CoroutineDispatcher = Dispatchers.IO
        ): Result<GitHubDevicePollOutcome> = CloudBackupArchiveHelper.runCloudIo(ioDispatcher, "GitHub") {
            val form = "client_id=${urlEnc(clientId.trim())}&device_code=${urlEnc(deviceCode.trim())}" +
                "&grant_type=${urlEnc("urn:ietf:params:oauth:grant-type:device_code")}"
            val obj = CloudBackupArchiveHelper.json.parseToJsonElement(
                postFormJson("${githubBaseUrl.trimEnd('/')}/login/oauth/access_token", form)
            ).jsonObject
            val token = CloudBackupArchiveHelper.optStr(obj, "access_token")
            if (token.isNotEmpty()) return@runCloudIo GitHubDevicePollOutcome.Authorized(token)
            when (val err = CloudBackupArchiveHelper.optStr(obj, "error")) {
                "authorization_pending" -> GitHubDevicePollOutcome.Pending
                "slow_down" -> {
                    val next = (obj["interval"] as? JsonPrimitive)?.intOrNull ?: (currentIntervalSeconds + 5)
                    GitHubDevicePollOutcome.SlowDown(next.coerceIn(5, 60))
                }
                "expired_token" -> GitHubDevicePollOutcome.Expired
                "access_denied" -> GitHubDevicePollOutcome.Denied
                else -> throw IOException(CloudBackupArchiveHelper.optStr(obj, "error_description").ifEmpty { "GitHub 授权失败：$err" })
            }
        }

        suspend fun fetchAuthenticatedLogin(
            accessToken: String,
            apiBaseUrl: String = DEFAULT_API_BASE,
            ioDispatcher: CoroutineDispatcher = Dispatchers.IO
        ): Result<String> = CloudBackupArchiveHelper.runCloudIo(ioDispatcher, "GitHub") {
            fetchAuthenticatedLoginBlocking(accessToken, apiBaseUrl)
        }

        internal fun fetchAuthenticatedLoginBlocking(accessToken: String, apiBaseUrl: String = DEFAULT_API_BASE): String {
            require(accessToken.isNotBlank()) { "请输入有效的 GitHub 访问令牌" }
            val resp = executeGitHubRequest("${apiBaseUrl.trimEnd('/')}/user", "GET", accessToken.trim())
            if (resp.status !in 200..299) {
                throw IOException(formatGitHubError("校验 GitHub 账号失败", resp.status, resp.body))
            }
            val login = CloudBackupArchiveHelper.optStr(
                CloudBackupArchiveHelper.json.parseToJsonElement(resp.body).jsonObject, "login"
            )
            require(login.isNotEmpty()) { "未能识别 GitHub 账号名" }
            return login
        }

        fun uploadEncryptedSnapshotBlocking(
            context: Context,
            repository: MinusOneRepository,
            config: GitHubSyncConfig,
            forceOverwrite: Boolean = false
        ): Result<GitHubUploadOutcome> {
            if (!config.isReadyForSync) {
                return Result.failure(IllegalArgumentException("请先登录 GitHub 并设置至少 6 位端到端加密口令"))
            }
            val result = runCatching {
                val (payload, encrypted) = CloudBackupArchiveHelper.captureAndEncryptSnapshot(
                    context, repository, config.encryptionPassphrase
                )
                val summary = CloudBackupArchiveHelper.formatUploadSummary(payload, encrypted.size)
                val client = GitHubSyncClient(config.accessToken, config.accountLogin, config.repoName, config.snapshotPath)
                client.uploadCheckedBlocking(encrypted, config.lastRemoteSha, forceOverwrite, "sync: $summary")
                    .also { out ->
                        if (out is GitHubUploadOutcome.Success) {
                            GitHubAuthStore.updateLastSyncMetadata(context, summary, out.remoteSha)
                            AppRuntimeLogStore.info(RuntimeLogCategory.WEBDAV, "GITHUB_UPLOAD_OK", summary)
                        }
                    }
            }
            result.exceptionOrNull()?.let { err ->
                AppRuntimeLogStore.error(RuntimeLogCategory.WEBDAV, "GITHUB_UPLOAD_FAIL", err.message ?: err.javaClass.simpleName)
            }
            return result
        }

        fun downloadAndPreviewSnapshotBlocking(
            config: GitHubSyncConfig,
            refSha: String? = null
        ): Result<CloudDownloadPreview> {
            if (!config.isReadyForSync) {
                return Result.failure(IllegalArgumentException("请先登录 GitHub 并输入端到端解密口令"))
            }
            return runCatching {
                val client = GitHubSyncClient(config.accessToken, config.accountLogin, config.repoName, config.snapshotPath)
                val (encryptedBytes, meta) = client.downloadAtRefBlocking(refSha)
                val decoded = CloudBackupArchiveHelper.decryptAndDecodeSnapshot(encryptedBytes, config.encryptionPassphrase)
                CloudDownloadPreview(CloudBackupProvider.GITHUB, decoded, meta)
            }
        }
    }
}

private data class GitHubHttpResult(val status: Int, val body: String)
private const val GITHUB_JSON_ACCEPT = "application/vnd.github+json"
private const val GITHUB_RAW_ACCEPT = "application/vnd.github.raw+json"
private const val GITHUB_CONNECT_TIMEOUT_MS = 15_000
private const val GITHUB_READ_TIMEOUT_MS = 30_000
private fun urlEnc(v: String): String = CloudBackupArchiveHelper.urlEncode(v)
private fun defaultCommitMessage(): String = "sync: ${SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).format(Date())}"

private fun openGitHubConnection(
    url: String, method: String, accessToken: String, accept: String = GITHUB_JSON_ACCEPT
): HttpURLConnection = (URL(url).openConnection() as HttpURLConnection).apply {
    requestMethod = method; connectTimeout = GITHUB_CONNECT_TIMEOUT_MS; readTimeout = GITHUB_READ_TIMEOUT_MS
    instanceFollowRedirects = false
    setRequestProperty("Authorization", "Bearer $accessToken")
    setRequestProperty("Accept", accept)
    setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
    setRequestProperty("User-Agent", "GlobalMinusOne-Android")
}

private fun executeGitHubRequest(
    url: String, method: String, accessToken: String, jsonBody: String? = null
): GitHubHttpResult {
    GitHubSyncClient.validateGitHubEndpoint(url)
    val conn = openGitHubConnection(url, method, accessToken)
    return try {
        if (jsonBody != null) {
            val bytes = jsonBody.toByteArray(StandardCharsets.UTF_8)
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            conn.setFixedLengthStreamingMode(bytes.size)
            conn.outputStream.use { it.write(bytes) }
        }
        val status = conn.responseCode
        val text = if (status in 200..299) {
            conn.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
        } else {
            CloudBackupArchiveHelper.readErrorSnippet(conn, 320)
        }
        GitHubHttpResult(status, text)
    } finally {
        conn.disconnect()
    }
}

private fun postFormJson(url: String, formBody: String): String {
    GitHubSyncClient.validateGitHubEndpoint(url)
    val bytes = formBody.toByteArray(StandardCharsets.UTF_8)
    val conn = (URL(url).openConnection() as HttpURLConnection).apply {
        requestMethod = "POST"; connectTimeout = GITHUB_CONNECT_TIMEOUT_MS; readTimeout = GITHUB_READ_TIMEOUT_MS
        instanceFollowRedirects = false; doOutput = true
        setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        setRequestProperty("Accept", "application/json")
        setRequestProperty("User-Agent", "GlobalMinusOne-Android")
        setFixedLengthStreamingMode(bytes.size)
    }
    return try {
        conn.outputStream.use { it.write(bytes) }
        val status = conn.responseCode
        if (status !in 200..299) {
            throw IOException(formatGitHubError("OAuth 请求失败", status, CloudBackupArchiveHelper.readErrorSnippet(conn)))
        }
        conn.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
    } finally {
        conn.disconnect()
    }
}

private fun parseCommitEntries(rawJson: String): List<GitHubCommitEntry> =
    CloudBackupArchiveHelper.json.parseToJsonElement(rawJson).jsonArray.mapNotNull { el ->
        val obj = el.jsonObject
        val sha = CloudBackupArchiveHelper.optStr(obj, "sha")
        if (sha.isEmpty()) return@mapNotNull null
        val commitObj = obj["commit"]?.jsonObject
        val msg = commitObj?.let { CloudBackupArchiveHelper.optStr(it, "message") }
            .orEmpty().lineSequence().firstOrNull().orEmpty()
        val date = commitObj?.get("committer")?.jsonObject
            ?.let { CloudBackupArchiveHelper.optStr(it, "date") }.orEmpty()
        GitHubCommitEntry(sha, sha.take(7), msg, date)
    }

internal fun formatGitHubError(action: String, status: Int, snippet: String): String {
    val clean = snippet.replace('\n', ' ').trim()
    return when (status) {
        401 -> "GitHub 令牌无效或已撤销（HTTP 401），请重新登录"
        403 -> "GitHub 权限不足或触发频率限制（HTTP 403），请检查令牌权限"
        404 -> "GitHub 仓库或快照路径不存在（HTTP 404）"
        409 -> "GitHub 远端存在并发更新冲突（HTTP 409）"
        else -> if (clean.isNotEmpty()) "GitHub $action（HTTP $status）：${clean.take(120)}"
        else "GitHub $action（HTTP $status）"
    }
}
