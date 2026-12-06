package com.example.globalminusone.data.storage

import java.io.File

internal object StashSharePolicy {
    fun isAcceptableShareUri(
        scheme: String?,
        authority: String?,
        hasExplicitReadGrant: Boolean
    ): Boolean = scheme == "content" && !authority.isNullOrBlank() && hasExplicitReadGrant

    fun isCacheFileStillReferenced(
        remaining: List<TransferStashItem>,
        candidate: File
    ): Boolean = remaining.any { item ->
        item.localCachePath.isNotBlank() &&
            runCatching { File(item.localCachePath).canonicalFile == candidate }.getOrDefault(false)
    }

    fun isExternalUriStillReferenced(
        remaining: List<TransferStashItem>,
        uriString: String
    ): Boolean = uriString.isNotBlank() && remaining.any {
        it.kind == TransferStashKind.URI && it.uriString == uriString
    }
}
