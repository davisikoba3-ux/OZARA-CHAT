package com.example.data

import android.content.Context
import android.graphics.BitmapFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

enum class LocalLinkCategory(val label: String) {
    ALL("All"),
    WEB("Web"),
    TV_STREAM("TV Stream"),
    WALLPAPER("Wallpaper"),
    APK_UPDATE("Update APK")
}

data class LocalSavedLink(
    val id: String,
    val title: String,
    val url: String,
    val category: LocalLinkCategory = LocalLinkCategory.WEB,
    val createdAtMs: Long = System.currentTimeMillis()
)

/**
 * Purely local on-device Link Manager + HTTP link utilities (NOT attached to Firestore).
 * Manages pasted browser links, local Watch TV additions, and local image wallpaper downloads.
 */
object LocalLinkBrowserStore {
    private const val PREFS = "ozara_local_link_browser_v1"
    private const val KEY_LINKS = "saved_links_json"
    private const val KEY_LAST_URL = "last_visited_url"
    private const val KEY_LOCAL_TV_ADDED = "local_tv_added_json"
    private const val KEY_LOCAL_TV_REMOVED = "local_tv_removed_json"
    private const val KEY_LOCAL_TV_DISABLED = "local_tv_disabled_json"

    const val DEFAULT_START_URL = "https://www.google.com"

    private val _savedLinks = MutableStateFlow<List<LocalSavedLink>>(emptyList())
    val savedLinks: StateFlow<List<LocalSavedLink>> = _savedLinks.asStateFlow()

    private val _lastVisitedUrl = MutableStateFlow(DEFAULT_START_URL)
    val lastVisitedUrl: StateFlow<String> = _lastVisitedUrl.asStateFlow()

    @Volatile
    private var loaded = false

    fun load(context: Context) {
        if (loaded) return
        val appCtx = context.applicationContext
        val prefs = appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_LINKS, null).orEmpty()
        _savedLinks.value = parseLinks(raw)
        _lastVisitedUrl.value = prefs.getString(KEY_LAST_URL, DEFAULT_START_URL).orEmpty()
            .ifBlank { DEFAULT_START_URL }
        loaded = true
    }

    fun setLastVisitedUrl(context: Context, url: String) {
        load(context)
        val clean = normalizeUrl(url)
        if (clean.isBlank()) return
        _lastVisitedUrl.value = clean
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_LAST_URL, clean).apply()
    }

    fun saveLink(
        context: Context,
        rawUrl: String,
        title: String = "",
        category: LocalLinkCategory? = null
    ): LocalSavedLink? {
        load(context)
        val normalized = normalizeUrl(rawUrl)
        if (normalized.isBlank()) return null
        val resolvedCat = (category ?: detectCategory(normalized)).let {
            if (it == LocalLinkCategory.ALL) LocalLinkCategory.WEB else it
        }
        val cleanTitle = title.trim().ifBlank { deriveTitleFromUrl(normalized) }
        val entry = LocalSavedLink(
            id = "lnk_${System.currentTimeMillis()}_${(100..999).random()}",
            title = cleanTitle,
            url = normalized,
            category = resolvedCat,
            createdAtMs = System.currentTimeMillis()
        )
        val updated = (listOf(entry) + _savedLinks.value.filterNot {
            it.url.equals(normalized, ignoreCase = true)
        }).take(200)
        _savedLinks.value = updated
        persistLinks(context, updated)
        return entry
    }

    fun removeLink(context: Context, linkId: String) {
        load(context)
        val updated = _savedLinks.value.filterNot { it.id == linkId }
        _savedLinks.value = updated
        persistLinks(context, updated)
    }

    fun clearAllLinks(context: Context) {
        load(context)
        _savedLinks.value = emptyList()
        persistLinks(context, emptyList())
    }

    fun normalizeUrl(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return ""
        val lower = trimmed.lowercase(Locale.US)
        if (lower.startsWith("http://") ||
            lower.startsWith("https://") ||
            lower.startsWith("rtsp://") ||
            lower.startsWith("data:image/")
        ) {
            return trimmed
        }
        if (trimmed.contains(" ") || !trimmed.contains(".")) {
            val encoded = runCatching { java.net.URLEncoder.encode(trimmed, "UTF-8") }.getOrDefault(trimmed)
            return "https://www.google.com/search?q=$encoded"
        }
        return "https://$trimmed"
    }

    fun detectCategory(url: String): LocalLinkCategory {
        val lower = url.lowercase(Locale.US)
        return when {
            lower.contains(".m3u8") ||
                lower.contains(".mpd") ||
                lower.contains(".mp4") ||
                lower.contains(".ts") ||
                lower.contains("freetv.studio") ||
                lower.contains("/live/") ||
                lower.contains("/embed/") -> LocalLinkCategory.TV_STREAM
            lower.endsWith(".jpg") ||
                lower.endsWith(".jpeg") ||
                lower.endsWith(".png") ||
                lower.endsWith(".webp") ||
                lower.contains("image") && lower.contains("format=") ||
                lower.startsWith("data:image/") -> LocalLinkCategory.WALLPAPER
            lower.contains(".apk") ||
                lower.contains("drive.google.com/file/") ||
                lower.contains("drive.google.com/uc") -> LocalLinkCategory.APK_UPDATE
            else -> LocalLinkCategory.WEB
        }
    }

    fun deriveTitleFromUrl(url: String): String {
        return runCatching {
            val uri = java.net.URI(url)
            val host = uri.host.orEmpty().removePrefix("www.")
            val lastSeg = uri.path.orEmpty().trimEnd('/').substringAfterLast('/').take(24)
            when {
                host.isNotBlank() && lastSeg.isNotBlank() -> "$host • $lastSeg"
                host.isNotBlank() -> host
                else -> url.take(36)
            }
        }.getOrDefault(url.take(36))
    }

    /**
     * Downloads an image URL using Java HttpURLConnection and caches it locally in filesDir/wallpapers
     * so chat picture wallpapers load reliably even offline (zero Firestore involvement).
     */
    suspend fun downloadImageToLocalWallpaper(context: Context, rawUrl: String): Result<String> =
        withContext(Dispatchers.IO) {
            val cleanUrl = normalizeUrl(rawUrl)
            if (cleanUrl.isBlank()) {
                return@withContext Result.failure(IllegalArgumentException("Enter a valid image link"))
            }
            try {
                val appCtx = context.applicationContext
                val dir = File(appCtx.filesDir, "wallpapers").apply { if (!exists()) mkdirs() }
                val outFile = File(dir, "browser_wp_${System.currentTimeMillis()}.jpg")

                val conn = (URL(cleanUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 10_000
                    readTimeout = 15_000
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", "Mozilla/5.0 (Android 14; Mobile) AppleWebKit/537.36")
                    setRequestProperty("Accept", "image/*,*/*;q=0.8")
                }
                val code = conn.responseCode
                if (code !in 200..299) {
                    conn.disconnect()
                    return@withContext Result.failure(IllegalStateException("HTTP $code while downloading image"))
                }
                val bytes = conn.inputStream.use { it.readBytes() }
                conn.disconnect()
                if (bytes.isEmpty()) {
                    return@withContext Result.failure(IllegalStateException("Empty response from link"))
                }
                val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    ?: return@withContext Result.failure(IllegalStateException("Link does not point to a valid picture (JPG/PNG/WEBP)"))
                FileOutputStream(outFile).use { fos ->
                    decoded.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, fos)
                }
                decoded.recycle()
                Result.success(outFile.absolutePath)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    fun loadLocalTvOverrides(context: Context): Pair<List<TvChannel>, Set<String>> {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val addedRaw = prefs.getString(KEY_LOCAL_TV_ADDED, null).orEmpty()
        val removedRaw = prefs.getString(KEY_LOCAL_TV_REMOVED, null).orEmpty()
        val added = parseTvChannels(addedRaw)
        val removed = parseStringSet(removedRaw)
        return added to removed
    }

    fun loadLocalTvDisabledIds(context: Context): Set<String> {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return parseStringSet(prefs.getString(KEY_LOCAL_TV_DISABLED, null).orEmpty())
    }

    fun saveLocalTvOverrides(
        context: Context,
        added: List<TvChannel>,
        removedIds: Set<String>,
        disabledIds: Set<String> = emptySet()
    ) {
        val arr = JSONArray()
        added.forEach { ch ->
            arr.put(
                JSONObject().apply {
                    put("id", ch.id)
                    put("name", ch.name)
                    put("url", ch.url.orEmpty())
                    put("embedUrl", ch.embedUrl.orEmpty())
                    put("category", ch.category.name)
                    put("country", ch.country)
                    put("description", ch.description)
                    put("logoUrl", ch.logoUrl)
                    put("referer", ch.referer)
                }
            )
        }
        val remArr = JSONArray().apply { removedIds.forEach { put(it) } }
        val disArr = JSONArray().apply { disabledIds.forEach { put(it) } }
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LOCAL_TV_ADDED, arr.toString())
            .putString(KEY_LOCAL_TV_REMOVED, remArr.toString())
            .putString(KEY_LOCAL_TV_DISABLED, disArr.toString())
            .apply()
    }

    fun clearLocalTvOverrides(context: Context) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_LOCAL_TV_ADDED)
            .remove(KEY_LOCAL_TV_REMOVED)
            .remove(KEY_LOCAL_TV_DISABLED)
            .apply()
    }

    private fun persistLinks(context: Context, list: List<LocalSavedLink>) {
        val arr = JSONArray()
        list.forEach { l ->
            arr.put(
                JSONObject().apply {
                    put("id", l.id)
                    put("title", l.title)
                    put("url", l.url)
                    put("category", l.category.name)
                    put("createdAtMs", l.createdAtMs)
                }
            )
        }
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_LINKS, arr.toString()).apply()
    }

    private fun parseLinks(raw: String): List<LocalSavedLink> {
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val cat = runCatching {
                        LocalLinkCategory.valueOf(o.optString("category", "WEB"))
                    }.getOrDefault(LocalLinkCategory.WEB)
                    val url = o.optString("url")
                    if (url.isNotBlank()) {
                        add(
                            LocalSavedLink(
                                id = o.optString("id"),
                                title = o.optString("title", deriveTitleFromUrl(url)),
                                url = url,
                                category = cat,
                                createdAtMs = o.optLong("createdAtMs", 0L)
                            )
                        )
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun parseTvChannels(raw: String): List<TvChannel> {
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optString("id")
                    val name = o.optString("name")
                    val url = o.optString("url").ifBlank { null }
                    val embedUrl = o.optString("embedUrl").ifBlank { null }
                    val cat = runCatching {
                        TvCategory.valueOf(o.optString("category", "ENTERTAINMENT"))
                    }.getOrDefault(TvCategory.ENTERTAINMENT)
                    if (id.isNotBlank() && name.isNotBlank() && (url != null || embedUrl != null)) {
                        add(
                            TvChannel(
                                id = id,
                                name = name,
                                url = url,
                                embedUrl = embedUrl,
                                category = cat,
                                country = o.optString("country", "Global"),
                                description = o.optString("description", ""),
                                logoUrl = o.optString("logoUrl", ""),
                                referer = o.optString("referer", "")
                            )
                        )
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun parseStringSet(raw: String): Set<String> {
        if (raw.isBlank()) return emptySet()
        return runCatching {
            val arr = JSONArray(raw)
            buildSet {
                for (i in 0 until arr.length()) {
                    val v = arr.optString(i).trim()
                    if (v.isNotBlank()) add(v)
                }
            }
        }.getOrDefault(emptySet())
    }
}
