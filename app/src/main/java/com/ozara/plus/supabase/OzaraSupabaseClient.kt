package com.ozara.plus.supabase

import com.example.BuildConfig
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
import java.util.Locale
import java.util.concurrent.TimeUnit

data class SupabasePingResult(
    val configured: Boolean,
    val reachable: Boolean,
    val statusCode: Int,
    val latencyMs: Long,
    val message: String,
    val host: String
)

data class SupabaseSyncSummary(
    val success: Boolean,
    val syncedCount: Int,
    val message: String
)

/**
 * Real Supabase PostgREST client backed exclusively by BuildConfig secrets
 * injected from AI Studio Secrets (.env). Never hardcodes keys or URLs.
 */
object OzaraSupabaseClient {

    private const val PLACEHOLDER_URL = "SUPABASE_URL_DEFAULT_VALUE"
    private const val PLACEHOLDER_KEY = "SUPABASE_ANON_KEY_DEFAULT_VALUE"
    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .writeTimeout(12, TimeUnit.SECONDS)
            .build()
    }

    private fun rawUrl(): String = runCatching { BuildConfig.SUPABASE_URL.trim().trimEnd('/') }.getOrDefault("")
    private fun rawKey(): String = runCatching { BuildConfig.SUPABASE_ANON_KEY.trim() }.getOrDefault("")

    fun isConfigured(): Boolean {
        val url = rawUrl()
        val key = rawKey()
        if (key.isBlank() || key == PLACEHOLDER_KEY) return false
        return isValidHttpsEndpoint(url)
    }

    fun displayHost(): String {
        val url = rawUrl()
        if (!isValidHttpsEndpoint(url)) return "Not configured"
        return url.toHttpUrlOrNull()?.host ?: "Not configured"
    }

    /**
     * Validates that a Supabase server URL uses HTTPS and points to a public host.
     */
    internal fun isValidHttpsEndpoint(url: String): Boolean {
        val clean = url.trim().trimEnd('/')
        if (clean.isBlank() || clean == PLACEHOLDER_URL) return false
        val parsed = clean.toHttpUrlOrNull() ?: return false
        if (!parsed.scheme.equals("https", ignoreCase = true)) return false
        val host = parsed.host.lowercase(Locale.ROOT)
        if (host.isBlank() || host == "localhost" || host == "127.0.0.1" || host == "::1") return false
        if (host.endsWith(".local") || host.endsWith(".internal")) return false
        if (host.startsWith("10.") || host.startsWith("192.168.") || host.startsWith("169.254.")) return false
        if (Regex("^172\\.(1[6-9]|2\\d|3[0-1])\\.").containsMatchIn(host)) return false
        return true
    }

    private fun ensurePublicHostResolved(host: String): Boolean {
        return runCatching {
            val addrs = InetAddress.getAllByName(host)
            addrs.isNotEmpty() && addrs.none {
                it.isAnyLocalAddress || it.isLoopbackAddress || it.isLinkLocalAddress || it.isSiteLocalAddress
            }
        }.getOrDefault(false)
    }

    private fun baseHeaders(builder: Request.Builder, anonKey: String): Request.Builder {
        return builder
            .header("apikey", anonKey)
            .header("Authorization", "Bearer $anonKey")
            .header("Accept", "application/json")
    }

    suspend fun ping(): SupabasePingResult = withContext(Dispatchers.IO) {
        if (!isConfigured()) {
            return@withContext SupabasePingResult(
                configured = false,
                reachable = false,
                statusCode = 0,
                latencyMs = 0L,
                message = "Add SUPABASE_URL and SUPABASE_ANON_KEY in AI Studio Secrets.",
                host = "Not configured"
            )
        }
        val base = rawUrl()
        val key = rawKey()
        val parsed = "$base/rest/v1/".toHttpUrlOrNull()
            ?: return@withContext SupabasePingResult(false, false, 0, 0L, "Invalid SUPABASE_URL", "Invalid")
        if (!ensurePublicHostResolved(parsed.host)) {
            return@withContext SupabasePingResult(true, false, 0, 0L, "Blocked non-public host", parsed.host)
        }
        val start = System.currentTimeMillis()
        val req = baseHeaders(Request.Builder().url(parsed).get(), key).build()
        runCatching {
            client.newCall(req).execute().use { resp ->
                val elapsed = System.currentTimeMillis() - start
                val ok = resp.code in 200..299 || resp.code == 401 || resp.code == 404
                val msg = when (resp.code) {
                    in 200..299 -> "Connected (${elapsed} ms)"
                    401, 403 -> "Reachable (${elapsed} ms) — verify RLS/API key permissions"
                    404 -> "Reachable (${elapsed} ms) — run supabase_schema.sql in SQL Editor"
                    else -> "HTTP ${resp.code} (${elapsed} ms)"
                }
                SupabasePingResult(true, ok, resp.code, elapsed, msg, parsed.host)
            }
        }.getOrElse { err ->
            val elapsed = System.currentTimeMillis() - start
            SupabasePingResult(true, false, 0, elapsed, err.localizedMessage ?: "Connection failed", parsed.host)
        }
    }

    suspend fun fetchTableCount(tableName: String): Result<Int> = withContext(Dispatchers.IO) {
        if (!isConfigured()) {
            return@withContext Result.failure(IllegalStateException("Supabase not configured"))
        }
        if (!Regex("^[a-z0-9_]+$").matches(tableName)) {
            return@withContext Result.failure(IllegalArgumentException("Invalid table name"))
        }
        val url = "${rawUrl()}/rest/v1/$tableName".toHttpUrlOrNull()
            ?.newBuilder()
            ?.addQueryParameter("select", "*")
            ?.addQueryParameter("limit", "1")
            ?.build()
            ?: return@withContext Result.failure(IllegalArgumentException("Invalid endpoint URL"))
        if (!ensurePublicHostResolved(url.host)) {
            return@withContext Result.failure(IllegalStateException("Blocked non-public host"))
        }
        val req = baseHeaders(Request.Builder().url(url).get(), rawKey())
            .header("Prefer", "count=exact")
            .build()
        runCatching {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IllegalStateException("HTTP ${resp.code}")
                }
                val range = resp.header("Content-Range").orEmpty()
                val total = range.substringAfter('/', "").toIntOrNull() ?: 0
                total
            }
        }
    }

    suspend fun upsertRows(
        tableName: String,
        rows: JSONArray,
        onConflict: String = "id"
    ): SupabaseSyncSummary = withContext(Dispatchers.IO) {
        if (!isConfigured()) {
            return@withContext SupabaseSyncSummary(
                false,
                0,
                "Supabase secrets missing — set SUPABASE_URL & SUPABASE_ANON_KEY in AI Studio Secrets."
            )
        }
        if (!Regex("^[a-z0-9_]+$").matches(tableName) || !Regex("^[a-z0-9_,]+$").matches(onConflict)) {
            return@withContext SupabaseSyncSummary(false, 0, "Invalid table or conflict column")
        }
        if (rows.length() == 0) {
            return@withContext SupabaseSyncSummary(true, 0, "Nothing to sync for $tableName")
        }
        val url = "${rawUrl()}/rest/v1/$tableName".toHttpUrlOrNull()
            ?.newBuilder()
            ?.addQueryParameter("on_conflict", onConflict)
            ?.build()
            ?: return@withContext SupabaseSyncSummary(false, 0, "Invalid Supabase URL")
        if (!ensurePublicHostResolved(url.host)) {
            return@withContext SupabaseSyncSummary(false, 0, "Blocked non-public host")
        }
        val body = rows.toString().toRequestBody(JSON_MEDIA)
        val req = baseHeaders(Request.Builder().url(url).post(body), rawKey())
            .header("Content-Type", "application/json")
            .header("Prefer", "resolution=merge-duplicates,return=minimal")
            .build()
        runCatching {
            client.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    SupabaseSyncSummary(true, rows.length(), "Synced ${rows.length()} row(s) to $tableName")
                } else {
                    val hint = when (resp.code) {
                        401, 403 -> " (check RLS policies)"
                        404 -> " (run supabase_schema.sql)"
                        else -> ""
                    }
                    SupabaseSyncSummary(false, 0, "HTTP ${resp.code}$hint on $tableName")
                }
            }
        }.getOrElse { err ->
            SupabaseSyncSummary(false, 0, err.localizedMessage ?: "Network error")
        }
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
