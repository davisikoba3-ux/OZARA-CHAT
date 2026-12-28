package com.example.data

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.webkit.CookieManager
import android.webkit.URLUtil
import android.webkit.WebResourceResponse
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.net.URI
import java.util.Locale
import java.util.UUID

data class BrowserTabSession(
    val id: String = UUID.randomUUID().toString(),
    val title: String = "New Tab",
    val url: String = LocalLinkBrowserStore.DEFAULT_START_URL,
    val urlInput: String = LocalLinkBrowserStore.DEFAULT_START_URL,
    val isLoading: Boolean = false,
    val progress: Int = 0,
    val canGoBack: Boolean = false,
    val canGoForward: Boolean = false,
    val isDesktopMode: Boolean = false,
    val adBlockEnabled: Boolean = true,
    val blockedAdsCount: Int = 0,
    val errorMessage: String? = null
)

data class BrowserDownloadRecord(
    val id: String = UUID.randomUUID().toString(),
    val fileName: String,
    val url: String,
    val mimeType: String,
    val timestampMs: Long = System.currentTimeMillis()
)

object OzaraBrowserAdBlocker {
    private val blockedDomains = hashSetOf(
        "doubleclick.net",
        "googlesyndication.com",
        "googleadservices.com",
        "adservice.google.com",
        "pagead2.googlesyndication.com",
        "adnxs.com",
        "taboola.com",
        "outbrain.com",
        "criteo.com",
        "criteo.net",
        "pubmatic.com",
        "rubiconproject.com",
        "openx.net",
        "adsrvr.org",
        "admob.com",
        "popads.net",
        "popcash.net",
        "propellerads.com",
        "mgid.com",
        "revcontent.com",
        "scorecardresearch.com",
        "quantserve.com",
        "unityads.unity3d.com",
        "applovin.com",
        "mopub.com",
        "zedo.com",
        "adcolony.com",
        "chartboost.com",
        "vungle.com",
        "inmobi.com",
        "smaato.net",
        "smartadserver.com",
        "mediavine.com",
        "adthrive.com",
        "exoclick.com",
        "juicyads.com",
        "trafficjunky.net",
        "clickadu.com",
        "hilltopads.net",
        "adsterra.com",
        "adskeeper.co.uk",
        "amazon-adsystem.com",
        "ads.yahoo.com",
        "advertising.com",
        "ads-twitter.com",
        "analytics.tiktok.com",
        "bidswitch.net",
        "casalemedia.com",
        "indexww.com",
        "sharethrough.com",
        "33across.com"
    )

    private val blockedPathFragments = listOf(
        "/pagead/",
        "/aclk?",
        "/pcs/click",
        "/popunder",
        "/bannerad/",
        "doubleclick.net/"
    )

    fun extractHost(url: String): String {
        return runCatching {
            URI(url.trim()).host?.lowercase(Locale.ROOT).orEmpty()
        }.getOrDefault("")
    }

    fun isAdOrTrackerUrl(url: String): Boolean {
        val normalized = url.trim().lowercase(Locale.ROOT)
        if (!normalized.startsWith("http://") && !normalized.startsWith("https://")) return false
        val host = extractHost(normalized)
        if (host.isNotBlank()) {
            for (domain in blockedDomains) {
                if (host == domain || host.endsWith(".$domain")) return true
            }
        }
        return blockedPathFragments.any { normalized.contains(it) }
    }

    fun emptyBlockedResponse(): WebResourceResponse {
        return WebResourceResponse(
            "text/plain",
            "utf-8",
            200,
            "Blocked by OZARA+ Shield",
            mapOf("Access-Control-Allow-Origin" to "*"),
            ByteArrayInputStream(ByteArray(0))
        )
    }

    val cosmeticCleanupJs: String = """
        (function() {
          try {
            var styleId = 'ozara-adblock-style';
            if (!document.getElementById(styleId)) {
              var s = document.createElement('style');
              s.id = styleId;
              s.textContent = 'ins.adsbygoogle, [id^="div-gpt-ad"], [id*="google_ads"], .ad-slot, .ad-banner, .sponsored-ad, [class*="popunder"] { display: none !important; visibility: hidden !important; height: 0 !important; }';
              (document.head || document.documentElement).appendChild(s);
            }
          } catch(e) {}
        })();
    """.trimIndent()
}

object OzaraBrowserDownloadsStore {
    private const val PREFS_NAME = "ozara_browser_downloads_v1"
    private const val KEY_LIST = "downloads_json"

    fun loadDownloads(context: Context): List<BrowserDownloadRecord> {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_LIST, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val fn = obj.optString("fileName").trim()
                    val url = obj.optString("url").trim()
                    if (fn.isNotBlank() && url.isNotBlank()) {
                        add(
                            BrowserDownloadRecord(
                                id = obj.optString("id").ifBlank { UUID.randomUUID().toString() },
                                fileName = fn,
                                url = url,
                                mimeType = obj.optString("mimeType").ifBlank { "*/*" },
                                timestampMs = obj.optLong("timestampMs", System.currentTimeMillis())
                            )
                        )
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun saveDownloads(context: Context, list: List<BrowserDownloadRecord>) {
        val arr = JSONArray()
        list.take(40).forEach { rec ->
            arr.put(
                JSONObject().apply {
                    put("id", rec.id)
                    put("fileName", rec.fileName)
                    put("url", rec.url)
                    put("mimeType", rec.mimeType)
                    put("timestampMs", rec.timestampMs)
                }
            )
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LIST, arr.toString())
            .apply()
    }

    fun clearDownloads(context: Context) {
        saveDownloads(context, emptyList())
    }

    fun sanitizeFileName(rawUrl: String, contentDisposition: String?, mimeType: String?): String {
        val guessed = URLUtil.guessFileName(rawUrl, contentDisposition, mimeType)
            .replace(Regex("[^a-zA-Z0-9._-]"), "_")
            .trim('_')
        return guessed.ifBlank { "ozara_download_${System.currentTimeMillis()}" }
    }

    fun enqueueDownload(
        context: Context,
        url: String,
        userAgent: String,
        contentDisposition: String?,
        mimeType: String?
    ): Result<BrowserDownloadRecord> {
        return runCatching {
            val cleanUrl = url.trim()
            require(cleanUrl.startsWith("http://", true) || cleanUrl.startsWith("https://", true)) {
                "Unsupported link type for direct download. Try Save As."
            }
            val safeMime = mimeType?.takeIf { it.isNotBlank() } ?: "*/*"
            val fileName = sanitizeFileName(cleanUrl, contentDisposition, safeMime)
            val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as? DownloadManager
                ?: throw IllegalStateException("DownloadManager unavailable")

            val req = DownloadManager.Request(Uri.parse(cleanUrl)).apply {
                setTitle(fileName)
                setDescription("Downloaded via OZARA+ Browser")
                if (safeMime != "*/*") setMimeType(safeMime)
                addRequestHeader("User-Agent", userAgent)
                runCatching {
                    val cookies = CookieManager.getInstance().getCookie(cleanUrl)
                    if (!cookies.isNullOrBlank()) addRequestHeader("Cookie", cookies)
                }
                setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
                setAllowedOverMetered(true)
                setAllowedOverRoaming(true)
            }
            dm.enqueue(req)

            val record = BrowserDownloadRecord(
                fileName = fileName,
                url = cleanUrl,
                mimeType = safeMime
            )
            val existing = loadDownloads(context)
            saveDownloads(context, listOf(record) + existing)
            record
        }
    }

    fun openSystemDownloadsFolder(context: Context): Boolean {
        return runCatching {
            val intent = Intent(DownloadManager.ACTION_VIEW_DOWNLOADS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }
}
