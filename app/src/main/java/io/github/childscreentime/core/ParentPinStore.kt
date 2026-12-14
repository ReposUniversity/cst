package io.github.childscreentime.core

import android.content.Context
import android.util.Base64
import java.security.MessageDigest
import java.security.SecureRandom

/** Stores a salted parent PIN. The first-run PIN is intentionally 5151 and can be changed in parent mode. */
class ParentPinStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)

    fun verify(pin: String): Boolean {
        val storedHash = preferences.getString(KEY_HASH, null) ?: return pin == INITIAL_PIN
        val salt = runCatching {
            Base64.decode(preferences.getString(KEY_SALT, ""), Base64.NO_WRAP)
        }.getOrNull() ?: return false
        val expectedHash = runCatching { Base64.decode(storedHash, Base64.NO_WRAP) }.getOrNull() ?: return false
        return MessageDigest.isEqual(expectedHash, hash(salt, pin))
    }

    fun change(pin: String): Boolean {
        if (pin.length !in MIN_PIN_LENGTH..MAX_PIN_LENGTH || pin.any { !it.isDigit() }) return false
        val salt = ByteArray(SALT_SIZE).also(SecureRandom()::nextBytes)
        preferences.edit()
            .putString(KEY_SALT, Base64.encodeToString(salt, Base64.NO_WRAP))
            .putString(KEY_HASH, Base64.encodeToString(hash(salt, pin), Base64.NO_WRAP))
            .apply()
        return true
    }

    private fun hash(salt: ByteArray, pin: String): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(salt + pin.toByteArray(Charsets.UTF_8))

    companion object {
        const val INITIAL_PIN = "5151"
        const val MIN_PIN_LENGTH = 4
        const val MAX_PIN_LENGTH = 8
        private const val PREFERENCES = "familyflow_parent_security"
        private const val KEY_SALT = "pin_salt"
        private const val KEY_HASH = "pin_hash"
        private const val SALT_SIZE = 16
    }
}
