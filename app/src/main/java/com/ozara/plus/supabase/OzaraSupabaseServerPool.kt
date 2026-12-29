package com.ozara.plus.supabase

import android.content.Context
import android.util.Base64
import com.example.BuildConfig
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.UUID

data class SupabaseServerSlot(
    val id: String,
    val label: String,
    val url: String,
    val publishableKey: String,
    val enabled: Boolean = true,
    val isBuiltIn: Boolean = false,
    val lastStatus: String = "UNCHECKED", // UNCHECKED, ONLINE, OFFLINE, ERROR
    val lastLatencyMs: Long = 0L,
    val lastCheckedMs: Long = 0L,
    val lastError: String = ""
) {
    fun isConfigured(): Boolean {
        return OzaraSupabaseServerPool.isValidHttpsEndpoint(url) &&
            publishableKey.isNotBlank() &&
            !OzaraSupabaseServerPool.isPlaceholder(publishableKey) &&
            !OzaraSupabaseServerPool.isSecretKey(publishableKey)
    }

    fun displayHost(): String {
        if (!OzaraSupabaseServerPool.isValidHttpsEndpoint(url)) return "Not configured"
        return url.trim().toHttpUrlOrNull()?.host ?: "Not configured"
    }

    fun maskedKey(): String = OzaraSupabaseServerPool.maskKey(publishableKey)
}

data class SupabaseSwitchEvent(
    val timestampMs: Long,
    val fromLabel: String,
    val toLabel: String,
    val reason: String,
    val isAutomatic: Boolean
)

/**
 * Manages multiple Supabase project slots ("plots") with automatic failover switching.
 * Enforces strict client-side key safety: ONLY public publishable/anon keys are accepted;
 * secret/service-role keys (sb_secret_* or service_role JWTs) are always rejected.
 */
object OzaraSupabaseServerPool {

    const val SLOT_PRIMARY_ID = "primary"
    const val SLOT_BACKUP_ID = "backup"
    const val MAX_CUSTOM_SLOTS = 6

    private const val PREFS_NAME = "ozara_supabase_server_pool"
    private const val KEY_CUSTOM_SLOTS = "custom_slots_json"
    private const val KEY_BUILTIN_OVERRIDES = "builtin_overrides_json"
    private const val KEY_ACTIVE_SLOT_ID = "active_slot_id"
    private const val KEY_AUTO_SWITCH = "auto_switch_enabled"
    private const val KEY_HEALTH_MAP = "slot_health_json"
    private const val KEY_SWITCH_LOG = "switch_log_json"
    private const val MAX_SWITCH_LOG = 25

    private val PLACEHOLDER_VALUES = setOf(
        "SUPABASE_URL_DEFAULT_VALUE",
        "SUPABASE_ANON_KEY_DEFAULT_VALUE",
        "SUPABASE_BACKUP_URL_DEFAULT_VALUE",
        "SUPABASE_BACKUP_KEY_DEFAULT_VALUE"
    )

    @Volatile
    private var appContext: Context? = null

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    internal fun contextOrNull(): Context? = appContext

    private fun prefs(context: Context? = appContext) =
        context?.applicationContext?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isPlaceholder(value: String): Boolean {
        val clean = value.trim()
        return clean.isBlank() || clean in PLACEHOLDER_VALUES
    }

    /**
     * Blocks Supabase secret/service-role keys from ever being saved or sent by the mobile app.
     */
    fun isSecretKey(rawKey: String): Boolean {
        val clean = rawKey.trim()
        if (clean.isBlank()) return false
        if (clean.startsWith("sb_secret_", ignoreCase = true)) return true
        // Detect legacy JWT service_role keys by decoding only the payload segment
        val parts = clean.split('.')
        if (parts.size == 3) {
            val payloadJson = runCatching {
                val decoded = Base64.decode(parts[1], Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
                JSONObject(String(decoded, Charsets.UTF_8))
            }.getOrNull()
            val role = payloadJson?.optString("role", "").orEmpty().lowercase(Locale.ROOT)
            if (role == "service_role" || role == "supabase_admin") return true
        }
        return false
    }

    fun maskKey(rawKey: String): String {
        val clean = rawKey.trim()
        if (isPlaceholder(clean)) return "Not set"
        if (isSecretKey(clean)) return "BLOCKED (secret key)"
        return if (clean.length <= 12) {
            "••••"
        } else {
            "${clean.take(10)}…${clean.takeLast(4)}"
        }
    }

    /**
     * Validates that a Supabase endpoint uses HTTPS and points to a public host.
     */
    fun isValidHttpsEndpoint(url: String): Boolean {
        val clean = url.trim().trimEnd('/')
        if (isPlaceholder(clean)) return false
        val parsed = clean.toHttpUrlOrNull() ?: return false
        if (!parsed.scheme.equals("https", ignoreCase = true)) return false
        val host = parsed.host.lowercase(Locale.ROOT)
        if (host.isBlank() || host == "localhost" || host == "127.0.0.1" || host == "::1") return false
        if (host.endsWith(".local") || host.endsWith(".internal")) return false
        if (host.startsWith("10.") || host.startsWith("192.168.") || host.startsWith("169.254.")) return false
        if (Regex("^172\\.(1[6-9]|2\\d|3[0-1])\\.").containsMatchIn(host)) return false
        return true
    }

    fun validateSlotInput(label: String, url: String, publishableKey: String): Result<Unit> {
        val cleanLabel = label.trim()
        val cleanUrl = url.trim().trimEnd('/')
        val cleanKey = publishableKey.trim()
        if (cleanLabel.length < 2) {
            return Result.failure(IllegalArgumentException("Enter a server label (at least 2 characters)."))
        }
        if (!isValidHttpsEndpoint(cleanUrl)) {
            return Result.failure(IllegalArgumentException("Enter a valid public https:// Supabase Project URL."))
        }
        if (cleanKey.isBlank() || isPlaceholder(cleanKey)) {
            return Result.failure(IllegalArgumentException("Enter your Supabase publishable (sb_publishable_...) or anon key."))
        }
        if (isSecretKey(cleanKey)) {
            return Result.failure(
                IllegalArgumentException(
                    "Secret/service_role keys are blocked inside the mobile app for security. Use your sb_publishable_... (anon) key instead."
                )
            )
        }
        return Result.success(Unit)
    }

    private fun readHealthMap(context: Context?): Map<String, JSONObject> {
        val raw = prefs(context)?.getString(KEY_HEALTH_MAP, null).orEmpty()
        if (raw.isBlank()) return emptyMap()
        return runCatching {
            val obj = JSONObject(raw)
            buildMap {
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    obj.optJSONObject(k)?.let { put(k, it) }
                }
            }
        }.getOrDefault(emptyMap())
    }

    private fun readBuiltinOverrides(context: Context?): JSONObject {
        val raw = prefs(context)?.getString(KEY_BUILTIN_OVERRIDES, null).orEmpty()
        if (raw.isBlank()) return JSONObject()
        return runCatching { JSONObject(raw) }.getOrDefault(JSONObject())
    }

    private fun buildBuiltInSlot(
        id: String,
        defaultLabel: String,
        defaultUrl: String,
        defaultKey: String,
        overrides: JSONObject,
        healthMap: Map<String, JSONObject>
    ): SupabaseServerSlot {
        val ov = overrides.optJSONObject(id)
        val url = ov?.optString("url", "")?.takeIf { it.isNotBlank() } ?: defaultUrl.trim().trimEnd('/')
        val key = ov?.optString("publishableKey", "")?.takeIf { it.isNotBlank() } ?: defaultKey.trim()
        val label = ov?.optString("label", "")?.takeIf { it.isNotBlank() } ?: defaultLabel
        val enabled = ov?.optBoolean("enabled", true) ?: true
        val health = healthMap[id]
        return SupabaseServerSlot(
            id = id,
            label = label,
            url = if (isPlaceholder(url)) "" else url,
            publishableKey = if (isPlaceholder(key) || isSecretKey(key)) "" else key,
            enabled = enabled,
            isBuiltIn = true,
            lastStatus = health?.optString("status", "UNCHECKED") ?: "UNCHECKED",
            lastLatencyMs = health?.optLong("latencyMs", 0L) ?: 0L,
            lastCheckedMs = health?.optLong("checkedMs", 0L) ?: 0L,
            lastError = health?.optString("error", "").orEmpty()
        )
    }

    fun getAllSlots(context: Context? = appContext): List<SupabaseServerSlot> {
        val overrides = readBuiltinOverrides(context)
        val healthMap = readHealthMap(context)

        val primaryUrl = runCatching { BuildConfig.SUPABASE_URL }.getOrDefault("")
        val primaryKey = runCatching { BuildConfig.SUPABASE_ANON_KEY }.getOrDefault("")
        val backupUrl = runCatching { BuildConfig.SUPABASE_BACKUP_URL }.getOrDefault("")
        val backupKey = runCatching { BuildConfig.SUPABASE_BACKUP_KEY }.getOrDefault("")

        val builtIns = listOf(
            buildBuiltInSlot(SLOT_PRIMARY_ID, "Primary (Slot 1)", primaryUrl, primaryKey, overrides, healthMap),
            buildBuiltInSlot(SLOT_BACKUP_ID, "Backup (Slot 2)", backupUrl, backupKey, overrides, healthMap)
        )

        val customRaw = prefs(context)?.getString(KEY_CUSTOM_SLOTS, null).orEmpty()
        val customSlots = runCatching {
            val arr = JSONArray(if (customRaw.isBlank()) "[]" else customRaw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optString("id").ifBlank { continue }
                    val key = o.optString("publishableKey").trim()
                    if (isSecretKey(key)) continue
                    val health = healthMap[id]
                    add(
                        SupabaseServerSlot(
                            id = id,
                            label = o.optString("label", "Server ${i + 3}").ifBlank { "Server ${i + 3}" },
                            url = o.optString("url").trim().trimEnd('/'),
                            publishableKey = key,
                            enabled = o.optBoolean("enabled", true),
                            isBuiltIn = false,
                            lastStatus = health?.optString("status", "UNCHECKED") ?: "UNCHECKED",
                            lastLatencyMs = health?.optLong("latencyMs", 0L) ?: 0L,
                            lastCheckedMs = health?.optLong("checkedMs", 0L) ?: 0L,
                            lastError = health?.optString("error", "").orEmpty()
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())

        return builtIns + customSlots
    }

    fun getConfiguredEnabledSlots(context: Context? = appContext): List<SupabaseServerSlot> {
        return getAllSlots(context).filter { it.enabled && it.isConfigured() }
    }

    fun getActiveSlotId(context: Context? = appContext): String {
        return prefs(context)?.getString(KEY_ACTIVE_SLOT_ID, SLOT_PRIMARY_ID) ?: SLOT_PRIMARY_ID
    }

    fun getActiveSlot(context: Context? = appContext): SupabaseServerSlot {
        val all = getAllSlots(context)
        val activeId = getActiveSlotId(context)
        val matched = all.firstOrNull { it.id == activeId && it.enabled && it.isConfigured() }
        if (matched != null) return matched
        return all.firstOrNull { it.enabled && it.isConfigured() }
            ?: all.firstOrNull { it.id == activeId }
            ?: all.first()
    }

    fun isAutoSwitchEnabled(context: Context? = appContext): Boolean {
        return prefs(context)?.getBoolean(KEY_AUTO_SWITCH, true) ?: true
    }

    fun setAutoSwitchEnabled(context: Context, enabled: Boolean) {
        init(context)
        prefs(context)?.edit()?.putBoolean(KEY_AUTO_SWITCH, enabled)?.apply()
    }

    fun setActiveSlot(
        context: Context,
        slotId: String,
        reason: String,
        isAutomatic: Boolean
    ): Boolean {
        init(context)
        val all = getAllSlots(context)
        val target = all.firstOrNull { it.id == slotId } ?: return false
        if (!target.enabled || !target.isConfigured()) return false
        val prevId = getActiveSlotId(context)
        val prevLabel = all.firstOrNull { it.id == prevId }?.label ?: prevId
        prefs(context)?.edit()?.putString(KEY_ACTIVE_SLOT_ID, target.id)?.apply()
        if (prevId != target.id) {
            recordSwitchEvent(context, prevLabel, target.label, reason, isAutomatic)
        }
        return true
    }

    fun upsertCustomSlot(
        context: Context,
        existingId: String?,
        label: String,
        url: String,
        publishableKey: String,
        enabled: Boolean
    ): Result<SupabaseServerSlot> {
        init(context)
        val validation = validateSlotInput(label, url, publishableKey)
        if (validation.isFailure) return Result.failure(validation.exceptionOrNull()!!)

        val cleanLabel = label.trim().take(40)
        val cleanUrl = url.trim().trimEnd('/')
        val cleanKey = publishableKey.trim()

        // Built-in slot override (Primary / Backup)
        if (existingId == SLOT_PRIMARY_ID || existingId == SLOT_BACKUP_ID) {
            val overrides = readBuiltinOverrides(context)
            overrides.put(
                existingId,
                JSONObject().apply {
                    put("label", cleanLabel)
                    put("url", cleanUrl)
                    put("publishableKey", cleanKey)
                    put("enabled", enabled)
                }
            )
            prefs(context)?.edit()?.putString(KEY_BUILTIN_OVERRIDES, overrides.toString())?.apply()
            val updated = getAllSlots(context).first { it.id == existingId }
            return Result.success(updated)
        }

        val currentRaw = prefs(context)?.getString(KEY_CUSTOM_SLOTS, null).orEmpty()
        val arr = runCatching { JSONArray(if (currentRaw.isBlank()) "[]" else currentRaw) }.getOrDefault(JSONArray())
        val out = JSONArray()
        var found = false
        val targetId = existingId ?: "slot_${UUID.randomUUID().toString().take(8)}"

        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (o.optString("id") == targetId) {
                found = true
                out.put(
                    JSONObject().apply {
                        put("id", targetId)
                        put("label", cleanLabel)
                        put("url", cleanUrl)
                        put("publishableKey", cleanKey)
                        put("enabled", enabled)
                    }
                )
            } else {
                out.put(o)
            }
        }
        if (!found) {
            if (out.length() >= MAX_CUSTOM_SLOTS) {
                return Result.failure(IllegalStateException("Maximum of $MAX_CUSTOM_SLOTS custom server slots reached."))
            }
            out.put(
                JSONObject().apply {
                    put("id", targetId)
                    put("label", cleanLabel)
                    put("url", cleanUrl)
                    put("publishableKey", cleanKey)
                    put("enabled", enabled)
                }
            )
        }
        prefs(context)?.edit()?.putString(KEY_CUSTOM_SLOTS, out.toString())?.apply()
        val updated = getAllSlots(context).first { it.id == targetId }
        return Result.success(updated)
    }

    fun setSlotEnabled(context: Context, slotId: String, enabled: Boolean): Boolean {
        init(context)
        val slot = getAllSlots(context).firstOrNull { it.id == slotId } ?: return false
        if (slot.isBuiltIn) {
            val overrides = readBuiltinOverrides(context)
            val ov = overrides.optJSONObject(slotId) ?: JSONObject()
            ov.put("enabled", enabled)
            overrides.put(slotId, ov)
            prefs(context)?.edit()?.putString(KEY_BUILTIN_OVERRIDES, overrides.toString())?.apply()
        } else {
            val currentRaw = prefs(context)?.getString(KEY_CUSTOM_SLOTS, null).orEmpty()
            val arr = runCatching { JSONArray(if (currentRaw.isBlank()) "[]" else currentRaw) }.getOrDefault(JSONArray())
            val out = JSONArray()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                if (o.optString("id") == slotId) o.put("enabled", enabled)
                out.put(o)
            }
            prefs(context)?.edit()?.putString(KEY_CUSTOM_SLOTS, out.toString())?.apply()
        }
        if (!enabled && getActiveSlotId(context) == slotId && isAutoSwitchEnabled(context)) {
            val next = getConfiguredEnabledSlots(context).firstOrNull { it.id != slotId }
            if (next != null) {
                setActiveSlot(context, next.id, "${slot.label} disabled", isAutomatic = true)
            }
        }
        return true
    }

    fun resetBuiltInSlot(context: Context, slotId: String) {
        if (slotId != SLOT_PRIMARY_ID && slotId != SLOT_BACKUP_ID) return
        val overrides = readBuiltinOverrides(context)
        overrides.remove(slotId)
        prefs(context)?.edit()?.putString(KEY_BUILTIN_OVERRIDES, overrides.toString())?.apply()
    }

    fun deleteCustomSlot(context: Context, slotId: String): Boolean {
        init(context)
        if (slotId == SLOT_PRIMARY_ID || slotId == SLOT_BACKUP_ID) return false
        val removedLabel = getAllSlots(context).firstOrNull { it.id == slotId }?.label ?: slotId
        val currentRaw = prefs(context)?.getString(KEY_CUSTOM_SLOTS, null).orEmpty()
        val arr = runCatching { JSONArray(if (currentRaw.isBlank()) "[]" else currentRaw) }.getOrDefault(JSONArray())
        val out = JSONArray()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (o.optString("id") != slotId) out.put(o)
        }
        prefs(context)?.edit()?.putString(KEY_CUSTOM_SLOTS, out.toString())?.apply()
        if (getActiveSlotId(context) == slotId) {
            val fallback = getConfiguredEnabledSlots(context).firstOrNull()
            if (fallback != null) {
                prefs(context)?.edit()?.putString(KEY_ACTIVE_SLOT_ID, fallback.id)?.apply()
                recordSwitchEvent(context, removedLabel, fallback.label, "Previous slot removed", isAutomatic = true)
            } else {
                prefs(context)?.edit()?.putString(KEY_ACTIVE_SLOT_ID, SLOT_PRIMARY_ID)?.apply()
            }
        }
        return true
    }

    fun updateSlotHealth(
        context: Context? = appContext,
        slotId: String,
        status: String,
        latencyMs: Long,
        error: String = ""
    ) {
        val raw = prefs(context)?.getString(KEY_HEALTH_MAP, null).orEmpty()
        val obj = runCatching { JSONObject(if (raw.isBlank()) "{}" else raw) }.getOrDefault(JSONObject())
        obj.put(
            slotId,
            JSONObject().apply {
                put("status", status)
                put("latencyMs", latencyMs.coerceAtLeast(0L))
                put("checkedMs", System.currentTimeMillis())
                put("error", error.take(180))
            }
        )
        prefs(context)?.edit()?.putString(KEY_HEALTH_MAP, obj.toString())?.apply()
    }

    fun recordSwitchEvent(
        context: Context? = appContext,
        fromLabel: String,
        toLabel: String,
        reason: String,
        isAutomatic: Boolean
    ) {
        val raw = prefs(context)?.getString(KEY_SWITCH_LOG, null).orEmpty()
        val existing = runCatching { JSONArray(if (raw.isBlank()) "[]" else raw) }.getOrDefault(JSONArray())
        val updated = JSONArray()
        updated.put(
            JSONObject().apply {
                put("timestampMs", System.currentTimeMillis())
                put("fromLabel", fromLabel.take(40))
                put("toLabel", toLabel.take(40))
                put("reason", reason.take(160))
                put("isAutomatic", isAutomatic)
            }
        )
        val limit = existing.length().coerceAtMost(MAX_SWITCH_LOG - 1)
        for (i in 0 until limit) {
            existing.optJSONObject(i)?.let { updated.put(it) }
        }
        prefs(context)?.edit()?.putString(KEY_SWITCH_LOG, updated.toString())?.apply()
    }

    fun getSwitchLog(context: Context? = appContext): List<SupabaseSwitchEvent> {
        val raw = prefs(context)?.getString(KEY_SWITCH_LOG, null).orEmpty()
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    add(
                        SupabaseSwitchEvent(
                            timestampMs = o.optLong("timestampMs", 0L),
                            fromLabel = o.optString("fromLabel", ""),
                            toLabel = o.optString("toLabel", ""),
                            reason = o.optString("reason", ""),
                            isAutomatic = o.optBoolean("isAutomatic", false)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }
}
