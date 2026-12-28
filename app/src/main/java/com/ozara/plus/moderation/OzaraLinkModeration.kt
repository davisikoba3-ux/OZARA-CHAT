package com.ozara.plus.moderation

import android.content.Context
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.SetOptions
import com.ozara.plus.firebase.OzaraCountryControl
import com.ozara.plus.firebase.OzaraFirebase
import com.ozara.plus.supabase.OzaraSupabaseClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.net.URI
import java.util.Locale
import java.util.UUID

enum class LinkModerationStatus {
    ALLOWED,
    SUSPENDED,
    BLOCKED
}

data class ModeratedLinkRule(
    val id: String,
    val pattern: String,
    val host: String,
    val status: LinkModerationStatus,
    val reason: String,
    val hitCount: Long = 0L,
    val updatedAtMs: Long = 0L
)

data class LinkMonitorEvent(
    val id: String,
    val url: String,
    val host: String,
    val action: String,
    val source: String,
    val reporterUid: String,
    val createdAtMs: Long
)

object OzaraLinkModeration {

    private const val COLL_RULES = "ozara_blocked_links"
    private const val COLL_EVENTS = "ozara_link_events"

    private val _rulesFlow = MutableStateFlow<List<ModeratedLinkRule>>(emptyList())
    val rulesFlow: StateFlow<List<ModeratedLinkRule>> = _rulesFlow.asStateFlow()

    /**
     * Normalizes a user- or admin-supplied URL or domain pattern.
     * Rejects unsafe schemes like javascript:, data:, file:, intent:.
     */
    fun normalizeHostOrPattern(raw: String): Pair<String, String>? {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return null
        val lower = trimmed.lowercase(Locale.ROOT)
        if (lower.startsWith("javascript:") ||
            lower.startsWith("data:") ||
            lower.startsWith("file:") ||
            lower.startsWith("content:") ||
            lower.startsWith("intent:")
        ) {
            return null
        }
        val candidate = if (lower.startsWith("http://") || lower.startsWith("https://")) {
            trimmed
        } else {
            "https://$trimmed"
        }
        val uri = runCatching { URI(candidate) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase(Locale.ROOT).orEmpty()
        if (scheme != "http" && scheme != "https") return null
        val host = uri.host?.lowercase(Locale.ROOT)?.removePrefix("www.").orEmpty()
        if (host.isBlank() || !host.contains(".") || host.contains(" ")) return null
        val path = uri.rawPath.orEmpty().trimEnd('/')
        val pattern = if (path.isNotBlank() && path != "/") "$host$path" else host
        return pattern to host
    }

    /**
     * Checks if an arbitrary URL matches a moderation rule by exact path prefix or domain/subdomain.
     */
    fun matchesRule(url: String, rule: ModeratedLinkRule): Boolean {
        val (normUrl, urlHost) = normalizeHostOrPattern(url) ?: return false
        val rulePattern = rule.pattern.trim().lowercase(Locale.ROOT).removePrefix("www.")
        val ruleHost = rule.host.trim().lowercase(Locale.ROOT).removePrefix("www.")
        if (ruleHost.isBlank()) return false

        val hostMatches = urlHost == ruleHost || urlHost.endsWith(".$ruleHost")
        if (!hostMatches) return false

        // If rule specifies a path beyond the bare host, enforce prefix match
        return if (rulePattern.contains("/")) {
            normUrl.startsWith(rulePattern, ignoreCase = true)
        } else {
            true
        }
    }

    fun checkUrl(url: String): ModeratedLinkRule? {
        val rules = _rulesFlow.value
        if (rules.isEmpty()) return null
        // Precedence: BLOCKED > SUSPENDED
        return rules
            .filter { it.status == LinkModerationStatus.BLOCKED && matchesRule(url, it) }
            .firstOrNull()
            ?: rules
                .filter { it.status == LinkModerationStatus.SUSPENDED && matchesRule(url, it) }
                .firstOrNull()
    }

    fun findRestrictedRuleInText(text: String): Pair<String, ModeratedLinkRule>? {
        val urls = com.ozara.plus.models.LinkDetection.extractUrls(text)
        for (url in urls) {
            val matched = checkUrl(url)
            if (matched != null) return url to matched
        }
        return null
    }

    suspend fun refreshRules(context: Context): List<ModeratedLinkRule> = withContext(Dispatchers.IO) {
        val user = runCatching { Firebase.auth.currentUser }.getOrNull() ?: return@withContext _rulesFlow.value
        if (user.uid.isBlank()) return@withContext _rulesFlow.value
        val list = runCatching {
            OzaraFirebase.firestore(context)
                .collection(COLL_RULES)
                .limit(250)
                .get()
                .await()
                .documents
                .map { doc ->
                    val statusStr = doc.getString("status").orEmpty().uppercase(Locale.ROOT)
                    val status = when (statusStr) {
                        "BLOCKED" -> LinkModerationStatus.BLOCKED
                        "SUSPENDED" -> LinkModerationStatus.SUSPENDED
                        else -> LinkModerationStatus.ALLOWED
                    }
                    ModeratedLinkRule(
                        id = doc.id,
                        pattern = doc.getString("pattern").orEmpty(),
                        host = doc.getString("host").orEmpty(),
                        status = status,
                        reason = doc.getString("reason").orEmpty(),
                        hitCount = doc.getLong("hitCount") ?: 0L,
                        updatedAtMs = doc.getTimestamp("updatedAt")?.toDate()?.time ?: 0L
                    )
                }
                .filter { it.pattern.isNotBlank() }
        }.getOrDefault(_rulesFlow.value)
        _rulesFlow.value = list
        list
    }

    suspend fun fetchRecentEvents(context: Context): List<LinkMonitorEvent> = withContext(Dispatchers.IO) {
        runCatching {
            OzaraFirebase.firestore(context)
                .collection(COLL_EVENTS)
                .limit(80)
                .get()
                .await()
                .documents
                .map { doc ->
                    LinkMonitorEvent(
                        id = doc.id,
                        url = doc.getString("url").orEmpty(),
                        host = doc.getString("host").orEmpty(),
                        action = doc.getString("action").orEmpty(),
                        source = doc.getString("source").orEmpty(),
                        reporterUid = doc.getString("reporterUid").orEmpty(),
                        createdAtMs = doc.getTimestamp("createdAt")?.toDate()?.time ?: 0L
                    )
                }
                .sortedByDescending { it.createdAtMs }
        }.getOrDefault(emptyList())
    }

    suspend fun saveRule(
        context: Context,
        rawPattern: String,
        status: LinkModerationStatus,
        reason: String
    ): Result<ModeratedLinkRule> = withContext(Dispatchers.IO) {
        val normalized = normalizeHostOrPattern(rawPattern)
            ?: return@withContext Result.failure(IllegalArgumentException("Enter a valid http/https URL or domain name"))
        val (pattern, host) = normalized
        val id = "lnk_" + pattern.replace(Regex("[^a-z0-9]"), "_").take(64)
        val cleanReason = reason.trim().ifBlank {
            when (status) {
                LinkModerationStatus.BLOCKED -> "Blocked by OZARA+ administrator"
                LinkModerationStatus.SUSPENDED -> "Temporarily suspended pending review"
                LinkModerationStatus.ALLOWED -> "Approved by administrator"
            }
        }
        val uid = runCatching { Firebase.auth.currentUser?.uid }.getOrNull().orEmpty()
        runCatching {
            OzaraFirebase.firestore(context)
                .collection(COLL_RULES)
                .document(id)
                .set(
                    mapOf(
                        "pattern" to pattern,
                        "host" to host,
                        "status" to status.name,
                        "reason" to cleanReason,
                        "updatedBy" to uid,
                        "hitCount" to FieldValue.increment(0),
                        "updatedAt" to FieldValue.serverTimestamp(),
                        "createdAt" to FieldValue.serverTimestamp()
                    ),
                    SetOptions.merge()
                ).await()

            val rule = ModeratedLinkRule(id, pattern, host, status, cleanReason, 0L, System.currentTimeMillis())
            OzaraSupabaseClient.mirrorBlockedLink(id, pattern, host, status.name, cleanReason, 0)
            refreshRules(context)
            rule
        }
    }

    suspend fun deleteRule(context: Context, ruleId: String): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            OzaraFirebase.firestore(context).collection(COLL_RULES).document(ruleId).delete().await()
            refreshRules(context)
            true
        }.getOrDefault(false)
    }

    suspend fun recordBlockedHit(context: Context, url: String, source: String, rule: ModeratedLinkRule) =
        withContext(Dispatchers.IO) {
            val uid = runCatching { Firebase.auth.currentUser?.uid }.getOrNull().orEmpty()
            if (uid.isBlank()) return@withContext
            val (_, host) = normalizeHostOrPattern(url) ?: return@withContext
            val eventId = "lev_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(6)}"
            runCatching {
                OzaraFirebase.firestore(context)
                    .collection(COLL_EVENTS)
                    .document(eventId)
                    .set(
                        mapOf(
                            "url" to url.take(400),
                            "host" to host,
                            "ruleId" to rule.id,
                            "action" to rule.status.name,
                            "source" to source.take(32),
                            "reporterUid" to uid,
                            "createdAt" to FieldValue.serverTimestamp()
                        )
                    ).await()
            }
            if (OzaraCountryControl.isBossAdminEmail(runCatching { Firebase.auth.currentUser?.email }.getOrNull())) {
                runCatching {
                    OzaraFirebase.firestore(context)
                        .collection(COLL_RULES)
                        .document(rule.id)
                        .update("hitCount", FieldValue.increment(1))
                        .await()
                }
            }
        }
}
