package com.example.globalminusone.data.security

import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.util.Log
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.ProviderException
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/** Minimal encrypt/decrypt boundary so stores can share [AndroidKeyStoreSecretBox] and remain JVM-testable. */
internal interface SecretBox {
    fun encryptOrNull(raw: String): String?
    fun decryptResult(stored: String): Result<String>
}

/**
 * Shared AndroidKeyStore AES-256-GCM secret helper used by credential and API key stores.
 * Each store supplies its own stable [alias] so existing encrypted fields stay readable.
 */
internal class AndroidKeyStoreSecretBox(
    internal val alias: String,
    private val logTag: String,
    private val logCategory: RuntimeLogCategory = RuntimeLogCategory.WEBDAV
) : SecretBox {
    private val keyLock = Any()

    private fun generateFreshKeyLocked(): SecretKey {
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        val spec = KeyGenParameterSpec.Builder(
            alias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        gen.init(spec)
        return gen.generateKey()
    }

    private fun getOrCreateKey(): SecretKey = synchronized(keyLock) {
        val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        val existing = ks.getKey(alias, null) as? SecretKey
        existing ?: generateFreshKeyLocked()
    }

    private fun recreateKey(): SecretKey = synchronized(keyLock) {
        val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        runCatching { if (ks.containsAlias(alias)) ks.deleteEntry(alias) }
        generateFreshKeyLocked()
    }

    override fun encryptOrNull(raw: String): String? {
        if (raw.isEmpty()) return ""
        val first = runSecretOp("encrypt") { SecretCipherEnvelope.encryptWithKey(raw, getOrCreateKey()) }
        if (first.isSuccess) return first.getOrNull()
        val err = first.exceptionOrNull()
        // Only delete and regenerate the alias when the existing key is permanently unusable;
        // transient Keystore/IO errors must never wipe a valid key that protects other fields.
        if (err == null || !isTerminalKeystoreInvalidation(err)) return null
        return runSecretOp("encrypt_recreate") { SecretCipherEnvelope.encryptWithKey(raw, recreateKey()) }.getOrNull()
    }

    override fun decryptResult(stored: String): Result<String> {
        if (stored.isBlank()) return Result.success("")
        if (!SecretCipherEnvelope.isEncrypted(stored)) {
            return Result.failure(IllegalArgumentException("Malformed encrypted envelope"))
        }
        return runSecretOp("decrypt") { SecretCipherEnvelope.decryptWithKey(stored, getOrCreateKey()) }
    }

    fun decryptOrEmpty(stored: String): String {
        if (stored.isBlank() || !SecretCipherEnvelope.isEncrypted(stored)) return ""
        return decryptResult(stored).getOrNull().orEmpty()
    }

    private fun runSecretOp(op: String, block: () -> String): Result<String> = try {
        Result.success(block())
    } catch (e: GeneralSecurityException) {
        reportFailure(op, e); Result.failure(e)
    } catch (e: IllegalArgumentException) {
        reportFailure(op, e); Result.failure(e)
    } catch (e: IllegalStateException) {
        reportFailure(op, e); Result.failure(e)
    } catch (e: IOException) {
        reportFailure(op, e); Result.failure(e)
    } catch (e: ProviderException) {
        reportFailure(op, e); Result.failure(e)
    }

    private fun reportFailure(op: String, err: Throwable) {
        runCatching { Log.w(logTag, "Keystore $op failed for $alias", err) }
        val detail = "$logTag $op ($alias): ${err.javaClass.simpleName}"
        AppRuntimeLogStore.warn(logCategory, "KEYSTORE_${op.uppercase()}_FAIL", detail)
    }

    companion object {
        private const val KEYSTORE_PROVIDER = "AndroidKeyStore"

        fun putOrRemove(editor: SharedPreferences.Editor, key: String, value: String) {
            if (value.isEmpty()) editor.remove(key) else editor.putString(key, value)
        }
    }
}

internal fun isTerminalKeystoreInvalidation(err: Throwable): Boolean {
    var cur: Throwable? = err
    var depth = 0
    while (cur != null && depth < 4) {
        if (cur is KeyPermanentlyInvalidatedException) return true
        cur = cur.cause
        depth++
    }
    return false
}
