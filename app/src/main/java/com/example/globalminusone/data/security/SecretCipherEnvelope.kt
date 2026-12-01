package com.example.globalminusone.data.security

import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Shared AES-GCM cipher envelope helper (minSdk 26+ `java.util.Base64`) kept pure for host JVM tests.
 * Uses AndroidKeyStore-generated 12-byte random IVs and validates 16-byte GCM authentication tags.
 */
internal object SecretCipherEnvelope {
    const val ENCRYPTED_PREFIX = "enc_v1:"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_IV_BYTES = 12
    private const val GCM_TAG_BITS = 128
    private const val GCM_MIN_CIPHER_BYTES = GCM_TAG_BITS / 8

    fun isEncrypted(stored: String): Boolean {
        if (!stored.startsWith(ENCRYPTED_PREFIX)) return false
        val payload = stored.removePrefix(ENCRYPTED_PREFIX)
        val sep = payload.indexOf(':')
        if (sep <= 0 || sep >= payload.length - 1 || payload.indexOf(':', sep + 1) >= 0) return false
        return try {
            val decoder = Base64.getDecoder()
            val iv = decoder.decode(payload.substring(0, sep))
            val cipherBytes = decoder.decode(payload.substring(sep + 1))
            iv.size == GCM_IV_BYTES && cipherBytes.size >= GCM_MIN_CIPHER_BYTES
        } catch (_: IllegalArgumentException) {
            false
        }
    }

    fun encryptWithKey(plain: String, secretKey: SecretKey): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey)
        val iv = cipher.iv
        require(iv != null && iv.size == GCM_IV_BYTES) { "Invalid provider GCM IV length" }
        val cipherBytes = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        val encoder = Base64.getEncoder()
        return "$ENCRYPTED_PREFIX${encoder.encodeToString(iv)}:${encoder.encodeToString(cipherBytes)}"
    }

    fun decryptWithKey(stored: String, secretKey: SecretKey): String {
        require(isEncrypted(stored)) { "Missing or invalid encrypted envelope" }
        val payload = stored.removePrefix(ENCRYPTED_PREFIX)
        val sep = payload.indexOf(':')
        val decoder = Base64.getDecoder()
        val iv = decoder.decode(payload.substring(0, sep))
        val cipherBytes = decoder.decode(payload.substring(sep + 1))
        require(iv.size == GCM_IV_BYTES && cipherBytes.size >= GCM_MIN_CIPHER_BYTES) {
            "Invalid GCM envelope length"
        }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_BITS, iv))
        return String(cipher.doFinal(cipherBytes), Charsets.UTF_8)
    }
}
