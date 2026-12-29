package com.ozara.plus.supabase

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.InetAddress
import java.util.concurrent.TimeUnit

data class SupabasePingResult(
    val configured: Boolean,
    val reachable: Boolean,
    val statusCode: Int,
    val latencyMs: Long,
    val message: String,
    val host: String,
    val slotId: String = "",
    val slotLabel: String = "",
    val switchedFrom: String? = null
)

data class SupabaseSyncSummary(
    val success: Boolean,
    val syncedCount: Int,
    val message: String,
    val slotLabel: String = "",
    val switchedFrom: String? = null
)

/**
 * Multi-slot Supabase PostgREST client with automatic failover switching.
 * Only sends public publishable/anon keys — secret/service_role keys are blocked at all layers.
 */
object OzaraSupabaseClient {

    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .writeTimeout(12, TimeUnit.SECONDS)
            .build()
    }

    fun init(context: Context) {
        OzaraSupabaseServerPool.init(context)
    }

    fun isConfigured(): Boolean = OzaraSupabaseServerPool.getActiveSlot().isConfigured()

    fun displayHost(): String = OzaraSupabaseServerPool.getActiveSlot().displayHost()

    fun activeSlotLabel(): String = OzaraSupabaseServerPool.getActiveSlot().label

    internal fun isValidHttpsEndpoint(url: String): Boolean =
        OzaraSupabaseServerPool.isValidHttpsEndpoint(url)

    private fun ensurePublicHostResolved(host: String): Boolean {
        return runCatching {
            val addrs = InetAddress.getAllByName(host)
            addrs.isNotEmpty() && addrs.none {
                it.isAnyLocalAddress || it.isLoopbackAddress || it.isLinkLocalAddress || it.isSiteLocalAddress
            }
        }.getOrDefault(false)
    }

    private fun applySupabaseHeaders(builder: Request.Builder, publishableKey: String): Request.Builder {
        require(!OzaraSupabaseServerPool.isSecretKey(publishableKey)) {
            "Secret/service_role key blocked in Android client"
        }
        val b = builder
            .header("apikey", publishableKey)
            .header("Accept", "application/json")
        // Legacy JWT anon keys work in Authorization: Bearer; newer sb_publishable_ keys use apikey
        if (publishableKey.count { it == '.' } == 2) {
            b.header("Authorization", "Bearer $publishableKey")
        }
        return b
    }

    private fun orderedCandidates(context: Context?): List<SupabaseServerSlot> {
        val active = OzaraSupabaseServerPool.getActiveSlot(context)
        val enabled = OzaraSupabaseServerPool.getConfiguredEnabledSlots(context)
        if (!OzaraSupabaseServerPool.isAutoSwitchEnabled(context)) {
            return if (active.isConfigured() && active.enabled) listOf(active) else emptyList()
        }
        val rest = enabled.filter { it.id != active.id }
        return if (active.isConfigured() && active.enabled) listOf(active) + rest else enabled
    }

    private fun shouldFailover(statusCode: Int, networkError: Boolean): Boolean {
        if (networkError) return true
        return statusCode == 0 || statusCode == 408 || statusCode == 429 || statusCode in 500..599
    }

    suspend fun pingSlot(
        context: Context? = OzaraSupabaseServerPool.contextOrNull(),
        slot: SupabaseServerSlot
    ): SupabasePingResult = withContext(Dispatchers.IO) {
        if (context != null) init(context)
        if (!slot.isConfigured()) {
            val reason = when {
                OzaraSupabaseServerPool.isSecretKey(slot.publishableKey) ->
                    "Blocked: secret/service_role key cannot be used in app."
                else -> "Add HTTPS Project URL & Publishable Key for ${slot.label}."
            }
            return@withContext SupabasePingResult(
                configured = false,
                reachable = false,
                statusCode = 0,
                latencyMs = 0L,
                message = reason,
                host = slot.displayHost(),
                slotId = slot.id,
                slotLabel = slot.label
            )
        }
        val baseUrl = slot.url.trim().trimEnd('/')
        val healthUrl = "$baseUrl/auth/v1/health".toHttpUrlOrNull()
            ?: return@withContext SupabasePingResult(
                false, false, 0, 0L, "Invalid Project URL", "Invalid", slot.id, slot.label
            )
        val schemaProbeUrl = "$baseUrl/rest/v1/profiles".toHttpUrlOrNull()
            ?.newBuilder()
            ?.addQueryParameter("select", "id")
            ?.addQueryParameter("limit", "1")
            ?.build()
            ?: return@withContext SupabasePingResult(
                false, false, 0, 0L, "Invalid Project URL", "Invalid", slot.id, slot.label
            )
        if (!ensurePublicHostResolved(healthUrl.host)) {
            OzaraSupabaseServerPool.updateSlotHealth(context, slot.id, "ERROR", 0L, "Non-public host blocked")
            return@withContext SupabasePingResult(
                true, false, 0, 0L, "Blocked non-public host", healthUrl.host, slot.id, slot.label
            )
        }

        // Step 1: Real server health & latency probe via Supabase Auth health endpoint
        val start = System.currentTimeMillis()
        var authVersion = ""
        val healthReq = runCatching {
            applySupabaseHeaders(Request.Builder().url(healthUrl).get(), slot.publishableKey).build()
        }.getOrElse { err ->
            return@withContext SupabasePingResult(
                true, false, 0, 0L, err.message ?: "Blocked key", healthUrl.host, slot.id, slot.label
            )
        }
        val healthOutcome = runCatching {
            client.newCall(healthReq).execute().use { resp ->
                val elapsed = System.currentTimeMillis() - start
                val body = resp.body?.string().orEmpty()
                if (resp.isSuccessful) {
                    authVersion = runCatching { JSONObject(body).optString("version", "") }.getOrDefault("")
                }
                Triple(resp.code, elapsed, body)
            }
        }.getOrElse { err ->
            val elapsed = System.currentTimeMillis() - start
            val errMsg = err.localizedMessage ?: "Unreachable"
            OzaraSupabaseServerPool.updateSlotHealth(context, slot.id, "OFFLINE", elapsed, errMsg)
            return@withContext SupabasePingResult(
                configured = true,
                reachable = false,
                statusCode = 0,
                latencyMs = elapsed,
                message = "Offline: $errMsg",
                host = healthUrl.host,
                slotId = slot.id,
                slotLabel = slot.label
            )
        }

        val (healthCode, healthLatency, _) = healthOutcome
        if (healthCode in 500..599) {
            val msg = "Server HTTP $healthCode (${healthLatency} ms)"
            OzaraSupabaseServerPool.updateSlotHealth(context, slot.id, "ERROR", healthLatency, msg)
            return@withContext SupabasePingResult(
                configured = true,
                reachable = false,
                statusCode = healthCode,
                latencyMs = healthLatency,
                message = msg,
                host = healthUrl.host,
                slotId = slot.id,
                slotLabel = slot.label
            )
        }

        // Step 2: Real API key & SQL schema verification against PostgREST
        val restReq = runCatching {
            applySupabaseHeaders(Request.Builder().url(schemaProbeUrl).get(), slot.publishableKey).build()
        }.getOrElse { err ->
            return@withContext SupabasePingResult(
                true, false, 0, healthLatency, err.message ?: "Blocked key", healthUrl.host, slot.id, slot.label
            )
        }
        val restStart = System.currentTimeMillis()
        runCatching {
            client.newCall(restReq).execute().use { resp ->
                val totalLatency = if (healthLatency > 0L) healthLatency else (System.currentTimeMillis() - restStart)
                val body = resp.body?.string().orEmpty()
                val lowerBody = body.lowercase()
                val versionNote = if (authVersion.isNotBlank()) " • Auth v$authVersion" else ""

                val (statusStr, reachable, msg) = when {
                    resp.code in 200..299 ->
                        Triple("LIVE", true, "LIVE & Ready (${totalLatency} ms)$versionNote")
                    resp.code == 404 || lowerBody.contains("pgrst205") || lowerBody.contains("could not find the table") ->
                        Triple("SCHEMA_MISSING", true, "Online (${totalLatency} ms) — run SQL schema$versionNote")
                    resp.code == 401 && (
                        lowerBody.contains("invalid api key") ||
                            lowerBody.contains("no api key") ||
                            lowerBody.contains("unregistered api key") ||
                            lowerBody.contains("invalid apikey")
                        ) ->
                        Triple("KEY_INVALID", false, "Invalid publishable key (HTTP 401)")
                    resp.code == 401 || resp.code == 403 ->
                        Triple("RLS_ACTIVE", true, "Online (${totalLatency} ms) — RLS enforcing auth$versionNote")
                    else ->
                        Triple("ERROR", false, "HTTP ${resp.code} (${totalLatency} ms)")
                }
                OzaraSupabaseServerPool.updateSlotHealth(
                    context,
                    slot.id,
                    statusStr,
                    totalLatency,
                    if (statusStr == "LIVE") "" else msg
                )
                SupabasePingResult(
                    configured = true,
                    reachable = reachable,
                    statusCode = resp.code,
                    latencyMs = totalLatency,
                    message = msg,
                    host = healthUrl.host,
                    slotId = slot.id,
                    slotLabel = slot.label
                )
            }
        }.getOrElse { err ->
            val errMsg = err.localizedMessage ?: "REST check failed"
            OzaraSupabaseServerPool.updateSlotHealth(context, slot.id, "OFFLINE", healthLatency, errMsg)
            SupabasePingResult(
                configured = true,
                reachable = false,
                statusCode = 0,
                latencyMs = healthLatency,
                message = "Offline: $errMsg",
                host = healthUrl.host,
                slotId = slot.id,
                slotLabel = slot.label
            )
        }
    }

    suspend fun ping(context: Context? = OzaraSupabaseServerPool.contextOrNull()): SupabasePingResult =
        withContext(Dispatchers.IO) {
            if (context != null) init(context)
            val candidates = orderedCandidates(context)
            if (candidates.isEmpty()) {
                return@withContext SupabasePingResult(
                    configured = false,
                    reachable = false,
                    statusCode = 0,
                    latencyMs = 0L,
                    message = "No enabled Supabase server slot configured.",
                    host = "Not configured"
                )
            }
            val first = candidates.first()
            var lastRes = pingSlot(context, first)
            if (lastRes.reachable || !OzaraSupabaseServerPool.isAutoSwitchEnabled(context)) {
                return@withContext lastRes
            }
            for (fallback in candidates.drop(1)) {
                val res = pingSlot(context, fallback)
                if (res.reachable && context != null) {
                    OzaraSupabaseServerPool.setActiveSlot(
                        context = context,
                        slotId = fallback.id,
                        reason = "Auto-failover: ${first.label} returned ${lastRes.message}",
                        isAutomatic = true
                    )
                    return@withContext res.copy(
                        switchedFrom = first.label,
                        message = "Auto-switched to ${fallback.label} (${res.latencyMs} ms)"
                    )
                }
                lastRes = res
            }
            lastRes
        }

    suspend fun pingAllAndSelectFastest(context: Context): List<SupabasePingResult> =
        withContext(Dispatchers.IO) {
            init(context)
            val all = OzaraSupabaseServerPool.getAllSlots(context)
            val results = all.map { slot ->
                if (slot.enabled && slot.isConfigured()) {
                    pingSlot(context, slot)
                } else {
                    SupabasePingResult(
                        configured = slot.isConfigured(),
                        reachable = false,
                        statusCode = 0,
                        latencyMs = 0L,
                        message = if (!slot.enabled) "Disabled" else "Not configured",
                        host = slot.displayHost(),
                        slotId = slot.id,
                        slotLabel = slot.label
                    )
                }
            }
            val fastest = results.filter { it.reachable }.minByOrNull { it.latencyMs }
            if (fastest != null) {
                val prev = OzaraSupabaseServerPool.getActiveSlot(context)
                if (prev.id != fastest.slotId) {
                    OzaraSupabaseServerPool.setActiveSlot(
                        context = context,
                        slotId = fastest.slotId,
                        reason = "Fastest healthy server (${fastest.latencyMs} ms)",
                        isAutomatic = true
                    )
                }
            }
            results
        }

    suspend fun fetchTableCount(
        tableName: String,
        context: Context? = OzaraSupabaseServerPool.contextOrNull()
    ): Result<Int> = withContext(Dispatchers.IO) {
        if (context != null) init(context)
        if (!Regex("^[a-z0-9_]+$").matches(tableName)) {
            return@withContext Result.failure(IllegalArgumentException("Invalid table name"))
        }
        val candidates = orderedCandidates(context)
        if (candidates.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("No Supabase server configured"))
        }
        val primary = candidates.first()
        var lastError: Throwable = IllegalStateException("Supabase unreachable")

        for ((idx, slot) in candidates.withIndex()) {
            val url = "${slot.url.trim().trimEnd('/')}/rest/v1/$tableName".toHttpUrlOrNull()
                ?.newBuilder()
                ?.addQueryParameter("select", "*")
                ?.addQueryParameter("limit", "1")
                ?.build()
                ?: continue
            if (!ensurePublicHostResolved(url.host)) {
                lastError = IllegalStateException("Blocked non-public host")
                continue
            }
            val req = runCatching {
                applySupabaseHeaders(Request.Builder().url(url).get(), slot.publishableKey)
                    .header("Prefer", "count=exact")
                    .build()
            }.getOrElse {
                lastError = it
                continue
            }
            val start = System.currentTimeMillis()
            val attempt = runCatching {
                client.newCall(req).execute().use { resp ->
                    val elapsed = System.currentTimeMillis() - start
                    if (resp.isSuccessful) {
                        OzaraSupabaseServerPool.updateSlotHealth(context, slot.id, "ONLINE", elapsed, "")
                        val range = resp.header("Content-Range").orEmpty()
                        val total = range.substringAfter('/', "").toIntOrNull() ?: 0
                        if (idx > 0 && context != null) {
                            OzaraSupabaseServerPool.setActiveSlot(
                                context, slot.id, "Auto-failover reading $tableName", isAutomatic = true
                            )
                        }
                        return@withContext Result.success(total)
                    }
                    val code = resp.code
                    val err = IllegalStateException("HTTP $code")
                    if (shouldFailover(code, networkError = false)) {
                        OzaraSupabaseServerPool.updateSlotHealth(context, slot.id, "ERROR", elapsed, "HTTP $code")
                        lastError = err
                        return@use false
                    } else {
                        lastError = err
                        return@use null
                    }
                }
            }.getOrElse { err ->
                val elapsed = System.currentTimeMillis() - start
                OzaraSupabaseServerPool.updateSlotHealth(
                    context, slot.id, "OFFLINE", elapsed, err.localizedMessage ?: "Network error"
                )
                lastError = err
                false
            }
            if (attempt == null) break // non-failover HTTP error (e.g. 401/403/404)
            if (idx == 0 && primary.id == slot.id && !OzaraSupabaseServerPool.isAutoSwitchEnabled(context)) break
        }
        Result.failure(lastError)
    }

    suspend fun upsertRowsToSlot(
        slot: SupabaseServerSlot,
        tableName: String,
        rows: JSONArray,
        onConflict: String = "id",
        context: Context? = OzaraSupabaseServerPool.contextOrNull()
    ): SupabaseSyncSummary = withContext(Dispatchers.IO) {
        if (!slot.isConfigured()) {
            return@withContext SupabaseSyncSummary(false, 0, "${slot.label}: not configured", slot.label)
        }
        if (!Regex("^[a-z0-9_]+$").matches(tableName) || !Regex("^[a-z0-9_,]+$").matches(onConflict)) {
            return@withContext SupabaseSyncSummary(false, 0, "Invalid table or conflict column", slot.label)
        }
        if (rows.length() == 0) {
            return@withContext SupabaseSyncSummary(true, 0, "[${slot.label}] 0 rows for $tableName", slot.label)
        }
        val url = "${slot.url.trim().trimEnd('/')}/rest/v1/$tableName".toHttpUrlOrNull()
            ?.newBuilder()
            ?.addQueryParameter("on_conflict", onConflict)
            ?.build()
            ?: return@withContext SupabaseSyncSummary(false, 0, "Invalid URL on ${slot.label}", slot.label)
        if (!ensurePublicHostResolved(url.host)) {
            return@withContext SupabaseSyncSummary(false, 0, "Blocked non-public host on ${slot.label}", slot.label)
        }
        val body = rows.toString().toRequestBody(JSON_MEDIA)
        val req = runCatching {
            applySupabaseHeaders(Request.Builder().url(url).post(body), slot.publishableKey)
                .header("Content-Type", "application/json")
                .header("Prefer", "resolution=merge-duplicates,return=minimal")
                .build()
        }.getOrElse {
            return@withContext SupabaseSyncSummary(false, 0, it.message ?: "Blocked key", slot.label)
        }
        val start = System.currentTimeMillis()
        runCatching {
            client.newCall(req).execute().use { resp ->
                val elapsed = System.currentTimeMillis() - start
                if (resp.isSuccessful) {
                    OzaraSupabaseServerPool.updateSlotHealth(context, slot.id, "ONLINE", elapsed, "")
                    SupabaseSyncSummary(
                        true,
                        rows.length(),
                        "[${slot.label}] Synced ${rows.length()} row(s) to $tableName",
                        slot.label
                    )
                } else {
                    val hint = when (resp.code) {
                        401, 403 -> " (check RLS policies)"
                        404 -> " (run SQL schema)"
                        else -> ""
                    }
                    val errText = "HTTP ${resp.code}$hint on $tableName"
                    if (shouldFailover(resp.code, networkError = false)) {
                        OzaraSupabaseServerPool.updateSlotHealth(context, slot.id, "ERROR", elapsed, errText)
                    }
                    SupabaseSyncSummary(false, 0, "[${slot.label}] $errText", slot.label)
                }
            }
        }.getOrElse { err ->
            val elapsed = System.currentTimeMillis() - start
            val msg = err.localizedMessage ?: "Network error"
            OzaraSupabaseServerPool.updateSlotHealth(context, slot.id, "OFFLINE", elapsed, msg)
            SupabaseSyncSummary(false, 0, "[${slot.label}] $msg", slot.label)
        }
    }

    suspend fun upsertRows(
        tableName: String,
        rows: JSONArray,
        onConflict: String = "id",
        context: Context? = OzaraSupabaseServerPool.contextOrNull()
    ): SupabaseSyncSummary = withContext(Dispatchers.IO) {
        if (context != null) init(context)
        val candidates = orderedCandidates(context)
        if (candidates.isEmpty()) {
            return@withContext SupabaseSyncSummary(
                false,
                0,
                "Add a Supabase server slot in Admin Studio (or AI Studio Secrets)."
            )
        }
        val first = candidates.first()
        var lastResult = upsertRowsToSlot(first, tableName, rows, onConflict, context)
        if (lastResult.success || !OzaraSupabaseServerPool.isAutoSwitchEnabled(context)) {
            return@withContext lastResult
        }
        val retryable = lastResult.message.contains("HTTP 5") ||
            lastResult.message.contains("HTTP 429") ||
            lastResult.message.contains("HTTP 408") ||
            !lastResult.message.contains("HTTP ")
        if (!retryable) return@withContext lastResult

        for (fallback in candidates.drop(1)) {
            val res = upsertRowsToSlot(fallback, tableName, rows, onConflict, context)
            if (res.success) {
                if (context != null) {
                    OzaraSupabaseServerPool.setActiveSlot(
                        context = context,
                        slotId = fallback.id,
                        reason = "Auto-failover during $tableName sync (${first.label} failed)",
                        isAutomatic = true
                    )
                }
                return@withContext res.copy(
                    switchedFrom = first.label,
                    message = "${res.message} (auto-switched from ${first.label})"
                )
            }
            lastResult = res
        }
        lastResult
    }

    suspend fun mirrorSingleAuditLog(
        id: String,
        action: String,
        targetType: String,
        targetId: String,
        details: String,
        adminEmail: String
    ) {
        if (!isConfigured()) return
        val arr = JSONArray().put(
            JSONObject().apply {
                put("id", id)
                put("action", action)
                put("target_type", targetType)
                put("target_id", targetId)
                put("details", details.take(400))
                put("admin_email", adminEmail)
            }
        )
        runCatching { upsertRows("ozara_admin_audit_logs", arr, onConflict = "id") }
    }

    suspend fun mirrorBlockedLink(
        id: String,
        pattern: String,
        host: String,
        status: String,
        reason: String,
        hitCount: Int
    ) {
        if (!isConfigured()) return
        val arr = JSONArray().put(
            JSONObject().apply {
                put("id", id)
                put("pattern", pattern)
                put("host", host)
                put("status", status)
                put("reason", reason.take(200))
                put("hit_count", hitCount)
            }
        )
        runCatching { upsertRows("ozara_blocked_links", arr, onConflict = "id") }
    }
}
