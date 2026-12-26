package com.monsterrom.updater.data

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

class ChannelAuthException(message: String) : Exception(message)

object ChannelCrypto {
    private const val DEFAULT_ITERATIONS = 120_000
    private const val KEY_LENGTH_BITS = 256
    private const val GCM_TAG_BITS = 128
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val KEYSTORE_ALIAS = "monsterrom_internal_channel_pw_v1"

    fun isEncryptedPayload(rawBody: String): Boolean {
        val trimmed = rawBody.trim()
        if (!trimmed.startsWith("{")) return false
        return try {
            val obj = JSONObject(trimmed)
            obj.optString("enc") == "aes-256-gcm" &&
                obj.has("salt") &&
                obj.has("iv") &&
                obj.has("ct")
        } catch (_: Exception) {
            false
        }
    }

    fun deriveKey(password: CharArray, saltBase64: String, iterations: Int = DEFAULT_ITERATIONS): ByteArray {
        val salt = Base64.decode(saltBase64, Base64.DEFAULT)
        val spec = PBEKeySpec(password, salt, iterations, KEY_LENGTH_BITS)
        return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(spec)
            .encoded
    }

    fun decryptPayloadWithPassword(rawBody: String, password: String): Pair<String, String> {
        val obj = JSONObject(rawBody.trim())
        val saltB64 = obj.getString("salt")
        val iterations = obj.optInt("iter", DEFAULT_ITERATIONS).coerceAtLeast(10_000)
        val keyBytes = deriveKey(password.toCharArray(), saltB64, iterations)
        val plain = decryptWithKey(obj, keyBytes)
        val keyB64 = Base64.encodeToString(keyBytes, Base64.NO_WRAP)
        return plain to keyB64
    }

    fun decryptPayloadWithStoredKey(rawBody: String, keyBase64: String): String {
        val obj = JSONObject(rawBody.trim())
        val keyBytes = Base64.decode(keyBase64, Base64.NO_WRAP)
        return decryptWithKey(obj, keyBytes)
    }

    fun encryptPasswordForStorage(password: String): String? {
        return try {
            val secretKey = getOrCreateKeystoreKey()
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, secretKey)
            val iv = cipher.iv
            val ct = cipher.doFinal(password.toByteArray(Charsets.UTF_8))
            val combined = ByteArray(1 + iv.size + ct.size)
            combined[0] = iv.size.toByte()
            System.arraycopy(iv, 0, combined, 1, iv.size)
            System.arraycopy(ct, 0, combined, 1 + iv.size, ct.size)
            Base64.encodeToString(combined, Base64.NO_WRAP)
        } catch (_: Exception) {
            null
        }
    }

    fun decryptPasswordFromStorage(blobBase64: String): String? {
        return try {
            val combined = Base64.decode(blobBase64, Base64.NO_WRAP)
            if (combined.size < 2) return null
            val ivLen = combined[0].toInt() and 0xFF
            if (combined.size <= 1 + ivLen) return null
            val iv = combined.copyOfRange(1, 1 + ivLen)
            val ct = combined.copyOfRange(1 + ivLen, combined.size)
            val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            val secretKey = keyStore.getKey(KEYSTORE_ALIAS, null) as? SecretKey ?: return null
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_BITS, iv))
            String(cipher.doFinal(ct), Charsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }

    private fun getOrCreateKeystoreKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(KEYSTORE_ALIAS, null) as? SecretKey
        if (existing != null) return existing
        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEYSTORE_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    private fun decryptWithKey(obj: JSONObject, keyBytes: ByteArray): String {
        val iv = Base64.decode(obj.getString("iv"), Base64.DEFAULT)
        val ct = Base64.decode(obj.getString("ct"), Base64.DEFAULT)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
        val plainBytes = cipher.doFinal(ct)
        return String(plainBytes, Charsets.UTF_8)
    }
}
