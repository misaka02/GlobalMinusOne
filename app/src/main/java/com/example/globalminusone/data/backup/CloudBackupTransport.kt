package com.example.globalminusone.data.backup

import android.content.Context
import com.example.globalminusone.data.MinusOneRepository
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

internal enum class CloudBackupProvider(val displayName: String) {
    WEBDAV("WebDAV"),
    GOOGLE_DRIVE("Google Drive")
}

internal data class CloudRemoteSnapshotMeta(
    val exists: Boolean,
    val validator: String = "",
    val sizeBytes: Long = -1L,
    val modifiedTime: String = "",
    val remoteId: String = ""
)

internal data class CloudDownloadPreview(
    val provider: CloudBackupProvider,
    val backup: DecodedNativeBackup,
    val remoteMeta: CloudRemoteSnapshotMeta
)

/**
 * Unified encrypted cloud backup transport abstraction shared across WebDAV and Google Drive.
 * Both transports exclusively carry local `GMOE v1` AES-256-GCM encrypted archives produced by
 * [WebDavEncryptedArchiveCodec], so cloud providers never see plaintext configurations.
 */
internal interface CloudBackupTransport {
    val provider: CloudBackupProvider
    suspend fun probe(): Result<CloudRemoteSnapshotMeta>
    suspend fun upload(encryptedBytes: ByteArray): Result<CloudRemoteSnapshotMeta>
    suspend fun download(): Result<Pair<ByteArray, CloudRemoteSnapshotMeta>>
}

internal object CloudBackupArchiveHelper {
    const val MIN_PASSPHRASE_LENGTH = 6
    const val MAX_ENCRYPTED_BYTES = NativeBackupCodec.MAX_ARCHIVE_BYTES + 1024 * 1024

    fun captureAndEncryptSnapshot(
        context: Context,
        repository: MinusOneRepository,
        passphrase: String
    ): Pair<NativeBackupPayload, ByteArray> {
        require(passphrase.length >= MIN_PASSPHRASE_LENGTH) {
            "请先设置至少 $MIN_PASSPHRASE_LENGTH 位端到端加密口令"
        }
        val backup = NativeBackupStore(context, repository).captureStrictForSync()
        val rawOut = ByteArrayOutputStream()
        NativeBackupCodec.write(rawOut, backup)
        val encrypted = WebDavEncryptedArchiveCodec.encryptSnapshot(rawOut.toByteArray(), passphrase)
        return backup.payload to encrypted
    }

    fun decryptAndDecodeSnapshot(
        encryptedBytes: ByteArray,
        passphrase: String
    ): DecodedNativeBackup {
        require(encryptedBytes.size <= MAX_ENCRYPTED_BYTES) {
            "远端备份体积超过安全上限（${MAX_ENCRYPTED_BYTES / (1024 * 1024)} MB）"
        }
        val plainZip = WebDavEncryptedArchiveCodec.decryptSnapshot(encryptedBytes, passphrase)
        return NativeBackupCodec.read(ByteArrayInputStream(plainZip))
    }
}

/**
 * Lightweight [CloudBackupTransport] adapter for existing WebDAV configurations.
 */
internal class WebDavCloudTransport(
    private val context: Context,
    private val repository: MinusOneRepository,
    private val config: WebDavSyncConfig
) : CloudBackupTransport {
    override val provider: CloudBackupProvider = CloudBackupProvider.WEBDAV

    override suspend fun probe(): Result<CloudRemoteSnapshotMeta> =
        WebDavSyncClient.testConnection(config).map { summary ->
            CloudRemoteSnapshotMeta(
                exists = config.lastRemoteValidator.isNotBlank(),
                validator = config.lastRemoteValidator,
                modifiedTime = summary
            )
        }

    override suspend fun upload(encryptedBytes: ByteArray): Result<CloudRemoteSnapshotMeta> =
        WebDavSyncClient.uploadEncryptedSnapshot(context, repository, config).map { outcome ->
            val summary = when (outcome) {
                is WebDavUploadOutcome.Success -> outcome.summary
                is WebDavUploadOutcome.Conflict -> error("检测到远端冲突：${outcome.remoteValidator}")
                is WebDavUploadOutcome.StaleConfig -> error(outcome.reason)
            }
            CloudRemoteSnapshotMeta(
                exists = true,
                validator = WebDavSyncCredentialsStore.load(context).lastRemoteValidator,
                sizeBytes = encryptedBytes.size.toLong(),
                modifiedTime = summary
            )
        }

    override suspend fun download(): Result<Pair<ByteArray, CloudRemoteSnapshotMeta>> =
        WebDavSyncClient.downloadAndPreviewSnapshot(context, repository, config).map { preview ->
            val rawOut = ByteArrayOutputStream()
            NativeBackupCodec.write(rawOut, preview.backup)
            val reEncrypted = WebDavEncryptedArchiveCodec.encryptSnapshot(
                rawOut.toByteArray(),
                config.encryptionPassphrase
            )
            reEncrypted to CloudRemoteSnapshotMeta(
                exists = true,
                validator = preview.remoteValidator,
                sizeBytes = reEncrypted.size.toLong()
            )
        }
}
