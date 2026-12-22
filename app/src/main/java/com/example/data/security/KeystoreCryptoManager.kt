package com.example.data.security

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Uses the platform Android Keystore directly with AES-256-GCM authenticated encryption
 * to protect sensitive local settings and cached values at rest without silent data loss.
 */
@Singleton
open class KeystoreCryptoManager @Inject constructor() {

    companion object {
        private const val TAG = "KeystoreCrypto"
        private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        private const val KEY_ALIAS = "smartwatch_ai_companion_master_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128
        private const val IV_SEPARATOR = ":"
    }

    private fun getOrCreateSecretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        val existingKey = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existingKey != null) return existingKey

        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()

        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    open fun encryptResult(plainText: String): Result<String> {
        if (plainText.isEmpty()) return Result.success("")
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
            val iv = Base64.encodeToString(cipher.iv, Base64.NO_WRAP)
            val cipherBytes = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
            val encrypted = Base64.encodeToString(cipherBytes, Base64.NO_WRAP)
            Result.success("$iv$IV_SEPARATOR$encrypted")
        } catch (ex: Exception) {
            Log.e(TAG, "Encryption failed; refusing to persist blank ciphertext.", ex)
            Result.failure(ex)
        }
    }

    open fun decryptResult(payload: String): Result<String> {
        if (payload.isEmpty()) return Result.success("")
        if (!payload.contains(IV_SEPARATOR)) {
            val err = IllegalArgumentException("Encrypted payload missing IV separator.")
            Log.e(TAG, err.message ?: "Malformed encrypted payload.")
            return Result.failure(err)
        }
        return try {
            val parts = payload.split(IV_SEPARATOR, limit = 2)
            if (parts.size != 2) {
                return Result.failure(IllegalArgumentException("Malformed encrypted payload."))
            }
            val iv = Base64.decode(parts[0], Base64.NO_WRAP)
            val cipherBytes = Base64.decode(parts[1], Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            val spec = GCMParameterSpec(GCM_TAG_BITS, iv)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateSecretKey(), spec)
            Result.success(String(cipher.doFinal(cipherBytes), Charsets.UTF_8))
        } catch (ex: Exception) {
            Log.e(TAG, "Decryption failed for stored payload.", ex)
            Result.failure(ex)
        }
    }

    fun encrypt(plainText: String): String = encryptResult(plainText).getOrDefault("")

    fun decrypt(payload: String): String = decryptResult(payload).getOrDefault("")

    fun isKeystoreReady(): Boolean {
        return try {
            getOrCreateSecretKey()
            true
        } catch (ex: Exception) {
            Log.w(TAG, "Android Keystore unavailable.", ex)
            false
        }
    }
}
