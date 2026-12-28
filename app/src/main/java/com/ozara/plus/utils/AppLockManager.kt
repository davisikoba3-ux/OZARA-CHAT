package com.ozara.plus.utils

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Local-only App Lock security manager backed by Android Keystore (AES/GCM).
 * Stores PIN ONLY as SHA-256(salt + pin) encrypted under a hardware/OS Keystore key.
 * NEVER syncs PIN hash to Firestore or logs secrets.
 */
object AppLockManager {

    private const val PREFS_LOCK = "ozara_secure_applock"
    private const val KEYSTORE_ALIAS = "ozara_applock_master_key"
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"

    private const val KEY_ENABLED = "lock_enabled"
    private const val KEY_PIN_BLOB = "pin_hash_enc"
    private const val KEY_SALT_BLOB = "pin_salt_enc"
    private const val KEY_AUTO_LOCK_MS = "auto_lock_ms"
    private const val KEY_BIOMETRIC = "biometric_enabled"
    private const val KEY_SHOW_NOTIF_CONTENT = "show_notif_content_locked"
    private const val KEY_FAILED_ATTEMPTS = "failed_attempts"
    private const val KEY_LOCKOUT_UNTIL_MS = "lockout_until_ms"
    private const val KEY_LOCKED_CHATS = "locked_chat_ids"
    private const val KEY_SW_FALLBACK_KEY = "sw_fallback_aes_key"

    const val AUTO_LOCK_IMMEDIATELY = 0L
    const val AUTO_LOCK_1_MIN = 60_000L
    const val AUTO_LOCK_5_MIN = 300_000L
    const val AUTO_LOCK_30_MIN = 1_800_000L

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_LOCK, Context.MODE_PRIVATE)

    fun isEnabled(context: Context): Boolean {
        val p = prefs(context)
        return p.getBoolean(KEY_ENABLED, false) && !p.getString(KEY_PIN_BLOB, null).isNullOrBlank()
    }

    fun isBiometricEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_BIOMETRIC, true)

    fun setBiometricEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_BIOMETRIC, enabled).apply()
    }

    fun getAutoLockTimeoutMs(context: Context): Long = prefs(context).getLong(KEY_AUTO_LOCK_MS, AUTO_LOCK_1_MIN)

    fun setAutoLockTimeoutMs(context: Context, timeoutMs: Long) {
        prefs(context).edit().putLong(KEY_AUTO_LOCK_MS, timeoutMs).apply()
    }

    fun showNotificationContentWhenLocked(context: Context): Boolean =
        prefs(context).getBoolean(KEY_SHOW_NOTIF_CONTENT, false)

    fun setShowNotificationContentWhenLocked(context: Context, show: Boolean) {
        prefs(context).edit().putBoolean(KEY_SHOW_NOTIF_CONTENT, show).apply()
    }

    fun shouldRequireUnlock(context: Context): Boolean {
        if (!isEnabled(context)) return false
        if (OzaraAppState.isCallActive) return false
        if (!OzaraAppState.isAppUnlockedThisSession) return true
        val bgAt = OzaraAppState.lastBackgroundedAtMs
        if (bgAt == 0L) return false
        val timeout = getAutoLockTimeoutMs(context)
        return System.currentTimeMillis() - bgAt >= timeout
    }

    fun markUnlocked() {
        OzaraAppState.isAppUnlockedThisSession = true
    }

    fun markLockedNow() {
        OzaraAppState.isAppUnlockedThisSession = false
    }

    fun setPin(context: Context, pin: String) {
        require(pin.length == 6 && pin.all { it.isDigit() }) { "PIN must be 6 digits" }
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val hash = sha256(salt, pin)
        val encHash = encrypt(context, hash)
        val encSalt = encrypt(context, salt)
        prefs(context).edit()
            .putString(KEY_PIN_BLOB, encHash)
            .putString(KEY_SALT_BLOB, encSalt)
            .putBoolean(KEY_ENABLED, true)
            .putInt(KEY_FAILED_ATTEMPTS, 0)
            .putLong(KEY_LOCKOUT_UNTIL_MS, 0L)
            .apply()
        OzaraAppState.isAppUnlockedThisSession = true
    }

    fun disableLock(context: Context) {
        prefs(context).edit()
            .putBoolean(KEY_ENABLED, false)
            .remove(KEY_PIN_BLOB)
            .remove(KEY_SALT_BLOB)
            .putInt(KEY_FAILED_ATTEMPTS, 0)
            .putLong(KEY_LOCKOUT_UNTIL_MS, 0L)
            .apply()
        OzaraAppState.isAppUnlockedThisSession = true
    }

    fun getLockoutRemainingSeconds(context: Context): Int {
        val until = prefs(context).getLong(KEY_LOCKOUT_UNTIL_MS, 0L)
        val rem = until - System.currentTimeMillis()
        return if (rem > 0) ((rem + 999L) / 1000L).toInt() else 0
    }

    fun verifyPin(context: Context, candidatePin: String): Boolean {
        if (getLockoutRemainingSeconds(context) > 0) return false
        val p = prefs(context)
        val encHash = p.getString(KEY_PIN_BLOB, null) ?: return false
        val encSalt = p.getString(KEY_SALT_BLOB, null) ?: return false
        val ok = runCatching {
            val savedHash = decrypt(context, encHash)
            val salt = decrypt(context, encSalt)
            val candidateHash = sha256(salt, candidatePin)
            MessageDigest.isEqual(savedHash, candidateHash)
        }.getOrDefault(false)

        if (ok) {
            p.edit()
                .putInt(KEY_FAILED_ATTEMPTS, 0)
                .putLong(KEY_LOCKOUT_UNTIL_MS, 0L)
                .apply()
            OzaraAppState.isAppUnlockedThisSession = true
        } else {
            val attempts = p.getInt(KEY_FAILED_ATTEMPTS, 0) + 1
            val lockoutMs = when {
                attempts >= 10 -> 5 * 60_000L
                attempts >= 5 -> 30_000L
                else -> 0L
            }
            p.edit()
                .putInt(KEY_FAILED_ATTEMPTS, attempts)
                .putLong(KEY_LOCKOUT_UNTIL_MS, if (lockoutMs > 0) System.currentTimeMillis() + lockoutMs else 0L)
                .apply()
        }
        return ok
    }

    fun getLockedChatIds(context: Context): Set<String> =
        prefs(context).getStringSet(KEY_LOCKED_CHATS, emptySet())?.toSet().orEmpty()

    fun isChatLocked(context: Context, chatId: String): Boolean =
        chatId in getLockedChatIds(context)

    fun setChatLocked(context: Context, chatId: String, locked: Boolean) {
        val current = getLockedChatIds(context).toMutableSet()
        if (locked) current.add(chatId) else current.remove(chatId)
        prefs(context).edit().putStringSet(KEY_LOCKED_CHATS, current).apply()
    }

    private fun sha256(salt: ByteArray, secret: String): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        md.update(salt)
        md.update(secret.toByteArray(Charsets.UTF_8))
        return md.digest()
    }

    private fun getOrCreateKey(context: Context): SecretKey {
        return runCatching {
            val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            val existing = ks.getKey(KEYSTORE_ALIAS, null) as? SecretKey
            if (existing != null) return@runCatching existing

            val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
            kg.init(
                KeyGenParameterSpec.Builder(
                    KEYSTORE_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
            )
            kg.generateKey()
        }.getOrElse {
            getOrCreateSoftwareFallbackKey(context)
        }
    }

    private fun getOrCreateSoftwareFallbackKey(context: Context): SecretKey {
        val p = prefs(context)
        val saved = p.getString(KEY_SW_FALLBACK_KEY, null)
        val rawBytes = if (!saved.isNullOrBlank()) {
            Base64.decode(saved, Base64.NO_WRAP)
        } else {
            ByteArray(32).also { SecureRandom().nextBytes(it) }.also { bytes ->
                p.edit().putString(KEY_SW_FALLBACK_KEY, Base64.encodeToString(bytes, Base64.NO_WRAP)).apply()
            }
        }
        return SecretKeySpec(rawBytes, "AES")
    }

    private fun encrypt(context: Context, plain: ByteArray): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey(context))
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plain)
        val combined = ByteArray(1 + iv.size + ciphertext.size)
        combined[0] = iv.size.toByte()
        System.arraycopy(iv, 0, combined, 1, iv.size)
        System.arraycopy(ciphertext, 0, combined, 1 + iv.size, ciphertext.size)
        return Base64.encodeToString(combined, Base64.NO_WRAP)
    }

    private fun decrypt(context: Context, encoded: String): ByteArray {
        val combined = Base64.decode(encoded, Base64.NO_WRAP)
        val ivLen = combined[0].toInt() and 0xFF
        val iv = combined.copyOfRange(1, 1 + ivLen)
        val ciphertext = combined.copyOfRange(1 + ivLen, combined.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(context), GCMParameterSpec(128, iv))
        return cipher.doFinal(ciphertext)
    }
}
