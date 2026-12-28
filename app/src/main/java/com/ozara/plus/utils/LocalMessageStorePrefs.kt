package com.ozara.plus.utils

import android.content.Context

/**
 * Preferences for WhatsApp-style phone-first message retention:
 * - Messages live permanently in Room on the user's phone even when offline or relay is cleared.
 * - "Delete for me" hides/removes messages locally without affecting peers or letting cloud listeners re-insert them.
 */
object LocalMessageStorePrefs {

    private const val PREFS_NAME = "ozara_phone_storage_prefs"
    private const val KEY_DELETED_FOR_ME = "deleted_for_me_ids"
    private const val KEY_AUTO_CLEAR_RELAY = "auto_clear_delivered_relay"
    private const val KEY_LAST_BACKUP_MS = "last_local_backup_ms"
    private const val KEY_LAST_BACKUP_COUNT = "last_local_backup_msg_count"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isDeletedForMe(context: Context, msgId: String): Boolean {
        if (msgId.isBlank()) return false
        val set = prefs(context).getStringSet(KEY_DELETED_FOR_ME, emptySet()) ?: emptySet()
        return msgId in set
    }

    fun markDeletedForMe(context: Context, msgId: String) {
        if (msgId.isBlank()) return
        val current = (prefs(context).getStringSet(KEY_DELETED_FOR_ME, emptySet()) ?: emptySet())
            .toMutableList()
        if (msgId !in current) {
            current.add(msgId)
        }
        val trimmed = if (current.size > 1500) current.takeLast(1500) else current
        prefs(context).edit().putStringSet(KEY_DELETED_FOR_ME, trimmed.toSet()).apply()
    }

    fun unmarkDeletedForMe(context: Context, msgId: String) {
        if (msgId.isBlank()) return
        val current = (prefs(context).getStringSet(KEY_DELETED_FOR_ME, emptySet()) ?: emptySet())
            .toMutableSet()
        if (current.remove(msgId)) {
            prefs(context).edit().putStringSet(KEY_DELETED_FOR_ME, current).apply()
        }
    }

    fun isAutoClearDeliveredRelayEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_AUTO_CLEAR_RELAY, false)

    fun setAutoClearDeliveredRelayEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTO_CLEAR_RELAY, enabled).apply()
    }

    fun getLastBackupMs(context: Context): Long =
        prefs(context).getLong(KEY_LAST_BACKUP_MS, 0L)

    fun getLastBackupCount(context: Context): Int =
        prefs(context).getInt(KEY_LAST_BACKUP_COUNT, 0)

    fun recordBackupCompleted(context: Context, messagesCount: Int, timestampMs: Long = System.currentTimeMillis()) {
        prefs(context).edit()
            .putLong(KEY_LAST_BACKUP_MS, timestampMs)
            .putInt(KEY_LAST_BACKUP_COUNT, messagesCount)
            .apply()
    }
}
