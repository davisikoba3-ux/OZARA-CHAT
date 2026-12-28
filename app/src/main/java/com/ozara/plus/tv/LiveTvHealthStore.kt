package com.ozara.plus.tv

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

data class TvProbeResult(
    val isWorking: Boolean,
    val message: String
)

object LiveTvHealthStore {
    private val _offlineChannelIds = MutableStateFlow<Set<String>>(emptySet())
    val offlineChannelIds: StateFlow<Set<String>> = _offlineChannelIds.asStateFlow()

    private val probeClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .callTimeout(5, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    fun isOffline(channelId: String): Boolean = channelId in _offlineChannelIds.value

    fun markOffline(channelId: String) {
        if (channelId.isNotBlank()) {
            _offlineChannelIds.value = _offlineChannelIds.value + channelId
        }
    }

    fun markWorking(channelId: String) {
        if (channelId.isNotBlank()) {
            _offlineChannelIds.value = _offlineChannelIds.value - channelId
        }
    }

    suspend fun testTvLink(url: String, referer: String = ""): TvProbeResult = withContext(Dispatchers.IO) {
        val clean = url.trim()
        if (!clean.startsWith("http://", ignoreCase = true) && !clean.startsWith("https://", ignoreCase = true)) {
            return@withContext TvProbeResult(false, "Not Working ❌ (Invalid HTTP/HTTPS URL)")
        }
        runCatching {
            val builder = Request.Builder()
                .url(clean)
                .header(
                    "User-Agent",
                    "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Mobile Safari/537.36"
                )
                .header("Accept", "*/*")
            if (referer.isNotBlank()) {
                builder.header("Referer", referer.trim())
            }
            probeClient.newCall(builder.get().build()).execute().use { resp ->
                val code = resp.code
                val bodyPreview = resp.body?.string()?.take(512).orEmpty()
                val looksLikeStream = code in 200..399 && (
                    !clean.contains(".m3u8", ignoreCase = true) ||
                        bodyPreview.contains("#EXTM3U", ignoreCase = true) ||
                        resp.header("Content-Type").orEmpty().contains("mpegurl", ignoreCase = true) ||
                        resp.header("Content-Type").orEmpty().contains("video", ignoreCase = true) ||
                        bodyPreview.isNotBlank()
                    )
                if (looksLikeStream) {
                    TvProbeResult(true, "Working ✅ (HTTP $code)")
                } else {
                    TvProbeResult(false, "Not Working ❌ (HTTP $code)")
                }
            }
        }.getOrElse { err ->
            TvProbeResult(false, "Not Working ❌ (${err.javaClass.simpleName})")
        }
    }
}
