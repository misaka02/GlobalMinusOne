package com.example.globalminusone.system.file

import java.io.InputStream
import java.security.MessageDigest
import java.util.Locale

internal class DuplicateStaleException(message: String) : IllegalStateException(message)

internal sealed interface DuplicateDeleteCheckResult {
    data class VerifiedDuplicate(val sha256: String, val survivorKey: String) : DuplicateDeleteCheckResult
    data class ChangedNeedsManualConfirm(val reason: String) : DuplicateDeleteCheckResult
}

internal object DuplicateDeleteGuard {
    fun computeBoundedSha256(stream: InputStream, maxFileBytes: Long): Pair<Long, String>? = runCatching {
        stream.use { src ->
            val digest = MessageDigest.getInstance("SHA-256")
            val buf = ByteArray(64 * 1024)
            var total = 0L
            while (true) {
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
    }.getOrNull()

    suspend fun verifyDuplicateHasIdenticalSurvivor(
        target: BrowserEntry,
        survivingPeers: List<BrowserEntry>,
        expectedSha256: String,
        expectedSize: Long,
        maxFileBytes: Long = 128L * 1024 * 1024,
        openStream: suspend (BrowserLocation) -> InputStream
    ): DuplicateDeleteCheckResult {
        val targetCheck = runCatching { openStream(target.location) }.getOrNull()?.let {
            computeBoundedSha256(it, maxFileBytes)
        }
        if (targetCheck == null) {
            return DuplicateDeleteCheckResult.ChangedNeedsManualConfirm("无法重新读取待删文件「${target.name}」")
        }
        val (actualTargetSize, actualTargetSha) = targetCheck
        if (actualTargetSize != expectedSize || actualTargetSha != expectedSha256) {
            return DuplicateDeleteCheckResult.ChangedNeedsManualConfirm(
                "文件「${target.name}」自上次扫描后内容已变化"
            )
        }
        val survivor = survivingPeers
            .asSequence()
            .filter { it.location.key != target.location.key }
            .firstOrNull { peer ->
                val peerCheck = runCatching { openStream(peer.location) }.getOrNull()?.let {
                    computeBoundedSha256(it, maxFileBytes)
                } ?: return@firstOrNull false
                peerCheck.first == expectedSize && peerCheck.second == expectedSha256
            }
        return if (survivor != null) {
            DuplicateDeleteCheckResult.VerifiedDuplicate(actualTargetSha, survivor.location.key)
        } else {
            DuplicateDeleteCheckResult.ChangedNeedsManualConfirm(
                "同组保留副本已修改、移走或不可读，删除「${target.name}」可能丢失唯一内容"
            )
        }
    }
}
