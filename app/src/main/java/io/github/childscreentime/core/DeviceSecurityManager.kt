package io.github.childscreentime.core

import android.content.Context
import android.content.SharedPreferences
import android.util.Base64
import android.util.Log
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Manages device identification and encryption for parent-child communication. */
class DeviceSecurityManager(context: Context) {
    private val prefs: SharedPreferences = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    init {
        initializeSecurityCredentials()
    }

    private fun initializeSecurityCredentials() {
        try {
            if (!prefs.contains(KEY_DEVICE_ID)) {
                val deviceId = UUID.randomUUID().toString().replace("-", "").substring(0, 16).uppercase()
                prefs.edit().putString(KEY_DEVICE_ID, deviceId).apply()
            }
            if (!prefs.contains(KEY_ENCRYPTION_KEY)) {
                prefs.edit().putString(KEY_ENCRYPTION_KEY, generateEncryptionKey(getDeviceId())).apply()
            }
            validateEncryptionSetup()
        } catch (e: Exception) {
            Log.e(TAG, "Security initialization failed - parent discovery will be disabled", e)
            prefs.edit().remove(KEY_DEVICE_ID).remove(KEY_ENCRYPTION_KEY).apply()
            throw RuntimeException("Security initialization failed", e)
        }
    }

    private fun validateEncryptionSetup() {
        val testMessage = "SECURITY_TEST"
        check(decryptMessage(encryptMessage(testMessage)) == testMessage) {
            "Encryption validation failed"
        }
    }

    fun getDeviceId(): String = prefs.getString(KEY_DEVICE_ID, "") ?: ""

    fun isSecurityEnabled(): Boolean = try {
        if (getDeviceId().isEmpty() || prefs.getString(KEY_ENCRYPTION_KEY, "").isNullOrEmpty()) {
            false
        } else {
            validateEncryptionSetup()
            true
        }
    } catch (e: Exception) {
        Log.e(TAG, "Security check failed", e)
        false
    }

    private fun generateEncryptionKey(deviceId: String): String = try {
        val keyBytes = MessageDigest.getInstance("SHA-256").digest(deviceId.toByteArray(StandardCharsets.UTF_8))
        Base64.encodeToString(keyBytes.copyOfRange(0, 16), Base64.DEFAULT)
    } catch (e: Exception) {
        Log.e(TAG, "Failed to generate encryption key - parent discovery disabled", e)
        throw RuntimeException("Encryption key generation failed", e)
    }

    private fun getEncryptionKey(): SecretKeySpec = try {
        val keyString = prefs.getString(KEY_ENCRYPTION_KEY, "").orEmpty()
        check(keyString.isNotEmpty()) { "No encryption key found" }
        SecretKeySpec(Base64.decode(keyString, Base64.DEFAULT), ALGORITHM)
    } catch (e: Exception) {
        Log.e(TAG, "Failed to get encryption key - parent discovery disabled", e)
        throw RuntimeException("Encryption key retrieval failed", e)
    }

    fun encryptMessage(message: String): String = try {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        val iv = ByteArray(AES_BLOCK_SIZE).also(SecureRandom()::nextBytes)
        cipher.init(Cipher.ENCRYPT_MODE, getEncryptionKey(), IvParameterSpec(iv))
        val encryptedBytes = cipher.doFinal(message.toByteArray(StandardCharsets.UTF_8))
        Base64.encodeToString(iv + encryptedBytes, Base64.DEFAULT)
    } catch (e: Exception) {
        Log.e(TAG, "Failed to encrypt message - parent discovery disabled", e)
        throw RuntimeException("Message encryption failed", e)
    }

    fun decryptMessage(encryptedMessage: String): String = try {
        val encryptedWithIv = Base64.decode(encryptedMessage, Base64.DEFAULT)
        require(encryptedWithIv.size > AES_BLOCK_SIZE) { "Encrypted message is too short" }
        val iv = encryptedWithIv.copyOfRange(0, AES_BLOCK_SIZE)
        val encryptedBytes = encryptedWithIv.copyOfRange(AES_BLOCK_SIZE, encryptedWithIv.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getEncryptionKey(), IvParameterSpec(iv))
        String(cipher.doFinal(encryptedBytes), StandardCharsets.UTF_8)
    } catch (e: Exception) {
        Log.e(TAG, "Failed to decrypt message - parent discovery disabled", e)
        throw RuntimeException("Message decryption failed", e)
    }

    fun validateEncryptedMessage(encryptedMessage: String): Boolean = try {
        val testMessage = "TEST_VALIDATION"
        decryptMessage(encryptMessage(testMessage)) == testMessage
    } catch (_: Exception) {
        false
    }

    companion object {
        private const val TAG = "DeviceSecurityManager"
        private const val PREFS_NAME = "device_security"
        private const val KEY_DEVICE_ID = "device_id"
        private const val KEY_ENCRYPTION_KEY = "encryption_key"
        private const val ALGORITHM = "AES"
        private const val TRANSFORMATION = "AES/CBC/PKCS5Padding"
        private const val AES_BLOCK_SIZE = 16

        @JvmStatic
        fun createKeyFromDeviceId(deviceId: String): String = try {
            val keyBytes = MessageDigest.getInstance("SHA-256").digest(deviceId.toByteArray(StandardCharsets.UTF_8))
            Base64.encodeToString(keyBytes.copyOfRange(0, 16), Base64.DEFAULT)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to create key from device ID - parent discovery disabled", e)
            throw RuntimeException("Key creation from device ID failed", e)
        }
    }
}
