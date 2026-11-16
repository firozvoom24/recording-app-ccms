package com.example.security

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

data class EncryptedPayload(
    val iv: ByteArray,
    val ciphertextWithTag: ByteArray,
) {
    fun toFramedBytes(): ByteArray {
        // Format: [1 byte ivLen][iv bytes][ciphertext+GCM tag]
        val out = ByteArray(1 + iv.size + ciphertextWithTag.size)
        out[0] = iv.size.toByte()
        System.arraycopy(iv, 0, out, 1, iv.size)
        System.arraycopy(ciphertextWithTag, 0, out, 1 + iv.size, ciphertextWithTag.size)
        return out
    }

    companion object {
        fun fromFramedBytes(bytes: ByteArray): EncryptedPayload {
            require(bytes.size > 13) { "Corrupted encrypted payload: header too short" }
            val ivLen = bytes[0].toInt() and 0xFF
            require(ivLen in 12..16 && bytes.size > 1 + ivLen + 16) {
                "Corrupted encrypted payload: invalid IV length $ivLen"
            }
            val iv = bytes.copyOfRange(1, 1 + ivLen)
            val cipherBytes = bytes.copyOfRange(1 + ivLen, bytes.size)
            return EncryptedPayload(iv = iv, ciphertextWithTag = cipherBytes)
        }
    }
}

interface CryptoProvider {
    val keyAlias: String
    val algorithmName: String
    fun encrypt(plaintext: ByteArray): EncryptedPayload
    fun decrypt(payload: EncryptedPayload): ByteArray
}

class AndroidKeystoreCryptoProvider(
    override val keyAlias: String = "ccms_audio_aes256_gcm_key",
) : CryptoProvider {
    override val algorithmName: String = "AES-256-GCM (AndroidKeyStore)"

    private fun getOrCreateSecretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existingKey = keyStore.getKey(keyAlias, null) as? SecretKey
        if (existingKey != null) return existingKey

        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            keyAlias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    override fun encrypt(plaintext: ByteArray): EncryptedPayload {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
        val encrypted = cipher.doFinal(plaintext)
        return EncryptedPayload(iv = cipher.iv, ciphertextWithTag = encrypted)
    }

    override fun decrypt(payload: EncryptedPayload): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        val spec = GCMParameterSpec(GCM_TAG_LENGTH_BITS, payload.iv)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateSecretKey(), spec)
        return cipher.doFinal(payload.ciphertextWithTag)
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_LENGTH_BITS = 128

        fun createBestAvailable(keyAlias: String = "ccms_audio_aes256_gcm_key"): CryptoProvider {
            return try {
                val ks = KeyStore.getInstance(ANDROID_KEYSTORE)
                ks.load(null)
                AndroidKeystoreCryptoProvider(keyAlias)
            } catch (_: Exception) {
                // Only used in non-TEE JVM test environments (e.g., Robolectric)
                SoftwareAesGcmCryptoProvider(keyAlias = "${keyAlias}_jvm_test")
            }
        }
    }
}

class SoftwareAesGcmCryptoProvider(
    override val keyAlias: String = "ccms_software_test_aes256",
    rawKeyBytes: ByteArray? = null,
) : CryptoProvider {
    override val algorithmName: String = "AES-256-GCM (JVM Test)"
    private val random = SecureRandom()
    private val secretKey: SecretKey = if (rawKeyBytes != null) {
        SecretKeySpec(rawKeyBytes, "AES")
    } else {
        KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    }

    override fun encrypt(plaintext: ByteArray): EncryptedPayload {
        val iv = ByteArray(12).also { random.nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secretKey, GCMParameterSpec(128, iv))
        val ciphertext = cipher.doFinal(plaintext)
        return EncryptedPayload(iv = iv, ciphertextWithTag = ciphertext)
    }

    override fun decrypt(payload: EncryptedPayload): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(128, payload.iv))
        return cipher.doFinal(payload.ciphertextWithTag)
    }
}
