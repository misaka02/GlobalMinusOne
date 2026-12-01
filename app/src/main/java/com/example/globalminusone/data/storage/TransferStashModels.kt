package com.example.globalminusone.data.storage

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID

@Serializable
enum class TransferStashKind { TEXT, URI }

@Serializable
data class TransferStashItem(
    val id: String,
    val kind: TransferStashKind,
    val title: String,
    val textPayload: String = "",
    val uriString: String = "",
    val mimeType: String = "",
    val createdAtMs: Long = 0L,
    val pinned: Boolean = false,
    val localCachePath: String = ""
)

internal object TransferStashOperations {
    const val MAX_ITEMS = 30
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun encode(items: List<TransferStashItem>): String = json.encodeToString(items)

    fun decode(raw: String?): List<TransferStashItem> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching { json.decodeFromString<List<TransferStashItem>>(raw) }.getOrDefault(emptyList())
    }

    fun addText(
        list: List<TransferStashItem>,
        text: String,
        nowMs: Long = System.currentTimeMillis(),
        id: String = UUID.randomUUID().toString()
    ): List<TransferStashItem> {
        val clean = text.trim()
        if (clean.isEmpty()) return list
        val existingPinned = list.any { it.kind == TransferStashKind.TEXT && it.textPayload == clean && it.pinned }
        val filtered = list.filterNot { it.kind == TransferStashKind.TEXT && it.textPayload == clean }
        val entry = TransferStashItem(
            id = id,
            kind = TransferStashKind.TEXT,
            title = clean.replace('\n', ' ').take(48),
            textPayload = clean,
            createdAtMs = nowMs,
            pinned = existingPinned
        )
        return trimToLimit(listOf(entry) + filtered)
    }

    fun addUri(
        list: List<TransferStashItem>,
        uriString: String,
        title: String,
        mimeType: String = "",
        nowMs: Long = System.currentTimeMillis(),
        id: String = UUID.randomUUID().toString(),
        localCachePath: String = ""
    ): List<TransferStashItem> {
        val cleanUri = uriString.trim()
        if (cleanUri.isEmpty()) return list
        val existingPinned = list.any { it.kind == TransferStashKind.URI && it.uriString == cleanUri && it.pinned }
        val filtered = list.filterNot { it.kind == TransferStashKind.URI && it.uriString == cleanUri }
        val entry = TransferStashItem(
            id = id,
            kind = TransferStashKind.URI,
            title = title.trim().ifEmpty { cleanUri.substringAfterLast('/').ifEmpty { "分享文件" } }.take(48),
            uriString = cleanUri,
            mimeType = mimeType.trim(),
            createdAtMs = nowMs,
            pinned = existingPinned,
            localCachePath = localCachePath
        )
        return trimToLimit(listOf(entry) + filtered)
    }

    fun togglePin(list: List<TransferStashItem>, id: String): List<TransferStashItem> =
        list.map { if (it.id == id) it.copy(pinned = !it.pinned) else it }

    fun remove(list: List<TransferStashItem>, id: String): List<TransferStashItem> =
        list.filterNot { it.id == id }

    fun clearUnpinned(list: List<TransferStashItem>): List<TransferStashItem> =
        list.filter { it.pinned }

    fun consumeItem(list: List<TransferStashItem>, id: String, burnAfterRead: Boolean): List<TransferStashItem> {
        if (!burnAfterRead) return list
        val target = list.firstOrNull { it.id == id } ?: return list
        return if (target.pinned) list else list.filterNot { it.id == id }
    }

    fun pruneExpiredUnpinned(
        list: List<TransferStashItem>,
        maxAgeDays: Int,
        nowMs: Long = System.currentTimeMillis()
    ): List<TransferStashItem> {
        if (maxAgeDays <= 0 || list.isEmpty()) return list
        val maxAgeMs = maxAgeDays.toLong() * 24L * 60L * 60L * 1000L
        return list.filter { item -> item.pinned || item.createdAtMs <= 0L || (nowMs - item.createdAtMs) <= maxAgeMs }
    }

    fun droppedItems(before: List<TransferStashItem>, after: List<TransferStashItem>): List<TransferStashItem> {
        val retainedIds = after.mapTo(HashSet(after.size * 2)) { it.id }
        val retainedCaches = after.mapNotNull { it.localCachePath.takeIf(String::isNotBlank) }.toHashSet()
        val retainedUris = after.mapNotNull { it.uriString.takeIf(String::isNotBlank) }.toHashSet()
        return before.filter {
            it.id !in retainedIds &&
                (it.localCachePath.isBlank() || it.localCachePath !in retainedCaches) &&
                (it.uriString.isBlank() || it.uriString !in retainedUris)
        }
    }

    private fun trimToLimit(list: List<TransferStashItem>): List<TransferStashItem> {
        if (list.size <= MAX_ITEMS) return list
        val pinnedIds = list.filter { it.pinned }.map { it.id }.toSet()
        val keptUnpinnedIds = list.filterNot { it.id in pinnedIds }
            .take((MAX_ITEMS - pinnedIds.size).coerceAtLeast(0))
            .map { it.id }.toSet()
        return list.filter { it.id in pinnedIds || it.id in keptUnpinnedIds }
    }
}
