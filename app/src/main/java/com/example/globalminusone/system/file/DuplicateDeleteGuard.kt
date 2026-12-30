package com.example.globalminusone.system.file

import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.InputStream
import java.security.MessageDigest
import java.util.Locale

internal class DuplicateStaleException(message: String) : IllegalStateException(message)

internal sealed interface DuplicateDeleteCheckResult {
    data class VerifiedDuplicate(val sha256: String, val survivorKey: String) : DuplicateDeleteCheckResult
    data class ChangedNeedsManualConfirm(val reason: String) : DuplicateDeleteCheckResult
}

internal object DuplicateDeleteGuard {
    fun computePrefixSha256(
        stream: InputStream,
        prefixBytes: Int,
        checkCancelled: () -> Unit = {}
    ): String {
        require(prefixBytes > 0) { "前缀长度必须大于 0" }
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(minOf(prefixBytes, 8 * 1024))
        var remaining = prefixBytes
        while (remaining > 0) {
            checkCancelled()
            val n = stream.read(buf, 0, minOf(buf.size, remaining))
            if (n < 0) break
            if (n > 0) {
                digest.update(buf, 0, n)
                remaining -= n
            }
        }
        return digest.digest().joinToString("") { "%02x".format(Locale.ROOT, it) }
    }

    fun computeBoundedSha256OrThrow(
        stream: InputStream,
        maxFileBytes: Long,
        checkCancelled: () -> Unit = {}
    ): Pair<Long, String> = stream.use { src ->
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            checkCancelled()
            val n = src.read(buf)
            if (n < 0) break
            if (n > 0) {
                total += n
                check(total <= maxFileBytes) { "超过单文件校验上限" }
                digest.update(buf, 0, n)
            }
        }
        val hex = digest.digest().joinToString("") { "%02x".format(Locale.ROOT, it) }
        total to hex
    }

    fun computeBoundedSha256(
        stream: InputStream,
        maxFileBytes: Long,
        checkCancelled: () -> Unit = {}
    ): Pair<Long, String>? = runCatchingCancellable {
        computeBoundedSha256OrThrow(stream, maxFileBytes, checkCancelled)
    }.onFailure { err ->
        AppRuntimeLogStore.warn(
            RuntimeLogCategory.FILE,
            "DUP_GUARD_HASH_FAIL",
            "${err.javaClass.simpleName}: ${err.message.orEmpty().take(80)}"
        )
    }.getOrNull()

    suspend fun verifyDuplicateHasIdenticalSurvivor(
        target: BrowserEntry,
        survivingPeers: List<BrowserEntry>,
        expectedSha256: String,
        expectedSize: Long,
        maxFileBytes: Long = 128L * 1024 * 1024,
        openStream: suspend (BrowserLocation) -> InputStream
    ): DuplicateDeleteCheckResult {
        val ctx = currentCoroutineContext()
        val targetCheck = readEntryDigestCancellable(target, maxFileBytes, openStream) { ctx.ensureActive() }
            ?: return DuplicateDeleteCheckResult.ChangedNeedsManualConfirm("无法重新读取待删文件「${target.name}」")
        val (actualTargetSize, actualTargetSha) = targetCheck
        if (actualTargetSize != expectedSize || actualTargetSha != expectedSha256) {
            return DuplicateDeleteCheckResult.ChangedNeedsManualConfirm(
                "文件「${target.name}」自上次扫描后内容已变化"
            )
        }
        val survivor = findIdenticalSurvivor(target, survivingPeers, expectedSize, expectedSha256, maxFileBytes, openStream)
        return if (survivor != null) {
            DuplicateDeleteCheckResult.VerifiedDuplicate(actualTargetSha, survivor.location.key)
        } else {
            DuplicateDeleteCheckResult.ChangedNeedsManualConfirm(
                "同组保留副本已修改、移走或不可读，删除「${target.name}」可能丢失唯一内容"
            )
        }
    }

    private suspend fun findIdenticalSurvivor(
        target: BrowserEntry,
        survivingPeers: List<BrowserEntry>,
        expectedSize: Long,
        expectedSha256: String,
        maxFileBytes: Long,
        openStream: suspend (BrowserLocation) -> InputStream
    ): BrowserEntry? {
        val ctx = currentCoroutineContext()
        for (peer in survivingPeers) {
            ctx.ensureActive()
            if (peer.location.key == target.location.key) continue
            val peerCheck = readEntryDigestCancellable(peer, maxFileBytes, openStream) { ctx.ensureActive() }
                ?: continue
            if (peerCheck.first == expectedSize && peerCheck.second == expectedSha256) return peer
        }
        return null
    }

    private suspend fun readEntryDigestCancellable(
        entry: BrowserEntry,
        maxFileBytes: Long,
        openStream: suspend (BrowserLocation) -> InputStream,
        checkCancelled: () -> Unit
    ): Pair<Long, String>? = runCatchingCancellable {
        checkCancelled()
        computeBoundedSha256OrThrow(openStream(entry.location), maxFileBytes, checkCancelled)
    }.onFailure { err ->
        AppRuntimeLogStore.warn(
            RuntimeLogCategory.FILE,
            "DUP_VERIFY_READ_FAIL",
            "${entry.name}: ${err.javaClass.simpleName}: ${err.message.orEmpty().take(80)}"
        )
    }.getOrNull()
}
