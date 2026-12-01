package com.example.globalminusone.data.backup

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Log
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.ProviderException
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal data class WebDavSyncConfig(
    val serverUrl: String = "",
    val username: String = "",
    val password: String = "",
    val remotePath: String = "GlobalMinusOne/snapshot-v1.gmo.enc",
    val encryptionPassphrase: String = "",
    val lastSyncSummary: String = "",
    val lastRemoteValidator: String = ""
)

/**
 * Isolated credential storage for optional WebDAV sync. Never written to `GlobalMinusOneState`
 * or backup snapshots; password & passphrase are encrypted via AndroidKeyStore AES-256-GCM.
 */
internal object WebDavSyncCredentialsStore {
    private const val TAG = "WebDavSyncStore"
    private const val PREFS_NAME = "gmo_webdav_sync_v1"
    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val KEY_ALIAS = "gmo_webdav_sync_secret_v1"
    private const val ENC_PREFIX = "enc_v1:"
    private const val GCM_IV_BYTES = 12
    private const val GCM_TAG_BITS = 128

    private const val KEY_SERVER_URL = "server_url"
    private const val KEY_USERNAME = "username"
    private const val KEY_PASSWORD = "password_enc"
    private const val KEY_REMOTE_PATH = "remote_path"
    private const val KEY_PASSPHRASE = "passphrase_enc"
    private const val KEY_LAST_SYNC = "last_sync_summary"
    private const val KEY_LAST_VALIDATOR = "last_remote_validator"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    @Synchronized
    private fun getOrCreateKey(): SecretKey {
        val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        val existing = ks.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        gen.init(spec)
        return gen.generateKey()
    }

    fun load(context: Context): WebDavSyncConfig {
        val p = prefs(context)
        return WebDavSyncConfig(
            serverUrl = p.getString(KEY_SERVER_URL, "").orEmpty(),
            username = p.getString(KEY_USERNAME, "").orEmpty(),
            password = decryptField(p.getString(KEY_PASSWORD, "").orEmpty()),
            remotePath = p.getString(KEY_REMOTE_PATH, "GlobalMinusOne/snapshot-v1.gmo.enc").orEmpty(),
            encryptionPassphrase = decryptField(p.getString(KEY_PASSPHRASE, "").orEmpty()),
            lastSyncSummary = p.getString(KEY_LAST_SYNC, "").orEmpty(),
            lastRemoteValidator = p.getString(KEY_LAST_VALIDATOR, "").orEmpty()
        )
    }

    fun save(context: Context, config: WebDavSyncConfig): Boolean {
        val encPass = encryptOrNull(config.password) ?: return false
        val encPhrase = encryptOrNull(config.encryptionPassphrase) ?: return false
        prefs(context).edit()
            .putString(KEY_SERVER_URL, config.serverUrl.trim())
            .putString(KEY_USERNAME, config.username.trim())
            .putString(KEY_REMOTE_PATH, config.remotePath.trim().ifBlank { "GlobalMinusOne/snapshot-v1.gmo.enc" })
            .apply {
                if (encPass.isEmpty()) remove(KEY_PASSWORD) else putString(KEY_PASSWORD, encPass)
                if (encPhrase.isEmpty()) remove(KEY_PASSPHRASE) else putString(KEY_PASSPHRASE, encPhrase)
            }
            .apply()
        return true
    }

    fun updateLastSyncMetadata(context: Context, summary: String? = null, remoteValidator: String? = null) {
        prefs(context).edit().apply {
            summary?.let { putString(KEY_LAST_SYNC, it) }
            remoteValidator?.let { putString(KEY_LAST_VALIDATOR, it) }
        }.apply()
    }

    private fun encryptOrNull(raw: String): String? {
        if (raw.isEmpty()) return ""
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(Cipher.ENCRYPT_MODE, getOrCreateKey())
            }
            val iv = cipher.iv
            require(iv != null && iv.size == GCM_IV_BYTES) { "Invalid provider GCM IV length" }
            val bytes = cipher.doFinal(raw.toByteArray(Charsets.UTF_8))
            val enc = Base64.getEncoder()
            "$ENC_PREFIX${enc.encodeToString(iv)}:${enc.encodeToString(bytes)}"
        } catch (e: GeneralSecurityException) {
            Log.w(TAG, "Failed encrypting WebDAV secret", e)
            null
        } catch (e: IllegalStateException) {
            Log.w(TAG, "Keystore unavailable", e)
            null
        } catch (e: IOException) {
            Log.w(TAG, "Keystore I/O failed", e)
            null
        } catch (e: ProviderException) {
            Log.w(TAG, "Keystore provider error", e)
            null
        }
    }

    private fun decryptField(stored: String): String {
        if (stored.isBlank() || !stored.startsWith(ENC_PREFIX)) return ""
        return try {
            val body = stored.removePrefix(ENC_PREFIX)
            val sep = body.indexOf(':')
            require(sep > 0 && sep < body.length - 1) { "Malformed WebDAV secret" }
            val dec = Base64.getDecoder()
            val iv = dec.decode(body.substring(0, sep))
            val data = dec.decode(body.substring(sep + 1))
            val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
            }
            String(cipher.doFinal(data), Charsets.UTF_8)
        } catch (e: GeneralSecurityException) {
            Log.w(TAG, "Failed decrypting WebDAV secret", e)
            ""
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "Corrupt WebDAV secret envelope", e)
            ""
        } catch (e: IOException) {
            Log.w(TAG, "Keystore I/O decrypt error", e)
            ""
        } catch (e: ProviderException) {
            Log.w(TAG, "Keystore provider error", e)
            ""
        }
    }
}
