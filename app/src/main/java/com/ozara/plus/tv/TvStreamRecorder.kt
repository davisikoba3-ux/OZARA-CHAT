package com.ozara.plus.tv

import android.content.Context
import com.example.data.LiveTvPlaybackConfig
import com.ozara.plus.utils.TvChannelItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.net.URI
import java.util.concurrent.TimeUnit

data class TvRecordingState(
    val isRecording: Boolean = false,
    val channelId: String = "",
    val channelName: String = "",
    val elapsedSec: Int = 0,
    val bytesWritten: Long = 0L,
    val filePath: String = "",
    val message: String = ""
)

data class SavedTvRecording(
    val file: File,
    val title: String,
    val sizeBytes: Long,
    val modifiedMs: Long,
    val isAudioOnly: Boolean
)

object TvStreamRecorder {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val httpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    private val _state = MutableStateFlow(TvRecordingState())
    val state: StateFlow<TvRecordingState> = _state.asStateFlow()

    private var recordJob: Job? = null
    private var timerJob: Job? = null
    private var currentFile: File? = null

    fun startRecording(context: Context, channel: TvChannelItem, autoStopSec: Int = 0): Boolean {
        val streamUrl = channel.streamUrl.trim()
        if (streamUrl.isBlank()) {
            _state.value = TvRecordingState(
                isRecording = false,
                message = "${channel.name} is an external web embed; open in Cast/PiP to watch."
            )
            return false
        }

        stopRecordingInternal(silent = true)

        val appCtx = context.applicationContext
        val dir = File(appCtx.filesDir, "tv_recordings").apply { mkdirs() }
        val cleanName = channel.name.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(28).ifBlank { "channel" }
        val ext = if (channel.isRadioAudioOnly) "aac" else "ts"
        val outFile = File(dir, "${cleanName}_${System.currentTimeMillis()}.$ext")
        currentFile = outFile

        _state.value = TvRecordingState(
            isRecording = true,
            channelId = channel.id,
            channelName = channel.name,
            elapsedSec = 0,
            bytesWritten = 0L,
            filePath = outFile.absolutePath,
            message = "Connecting to ${channel.name}..."
        )

        // Start foreground service so recording survives leaving the app or locking the screen
        TvRecordingService.startService(appCtx, channel, autoStopSec)

        timerJob = scope.launch {
            while (isActive && _state.value.isRecording) {
                delay(1000L)
                val cur = _state.value
                if (cur.isRecording) {
                    val nextElapsed = cur.elapsedSec + 1
                    _state.value = cur.copy(elapsedSec = nextElapsed)
                    if (autoStopSec > 0 && nextElapsed >= autoStopSec) {
                        stopRecording(appCtx)
                        break
                    }
                }
            }
        }

        recordJob = scope.launch {
            var totalBytes = 0L
            try {
                if (streamUrl.contains(".m3u8", ignoreCase = true)) {
                    totalBytes = recordHlsLoop(streamUrl, outFile) { written ->
                        totalBytes = written
                        _state.value = _state.value.copy(
                            bytesWritten = totalBytes,
                            message = "Recording live broadcast"
                        )
                    }
                } else {
                    totalBytes = recordDirectStream(streamUrl, outFile) { written ->
                        totalBytes = written
                        _state.value = _state.value.copy(
                            bytesWritten = totalBytes,
                            message = if (channel.isRadioAudioOnly) "Recording live radio audio" else "Recording broadcast"
                        )
                    }
                }
            } catch (t: Throwable) {
                if (_state.value.isRecording) {
                    _state.value = _state.value.copy(
                        isRecording = false,
                        message = "Recording stopped: ${t.message ?: "stream interrupted"}"
                    )
                }
            } finally {
                timerJob?.cancel()
                if (outFile.exists() && outFile.length() == 0L) {
                    outFile.delete()
                }
                if (_state.value.isRecording) {
                    _state.value = _state.value.copy(
                        isRecording = false,
                        bytesWritten = outFile.takeIf { it.exists() }?.length() ?: totalBytes,
                        message = "Saved recording"
                    )
                }
            }
        }
        return true
    }

    fun stopRecording(context: Context? = null, silent: Boolean = false): File? {
        val result = stopRecordingInternal(silent)
        if (context != null) {
            TvRecordingService.stopService(context)
        }
        return result
    }

    internal fun stopRecordingInternal(silent: Boolean = false): File? {
        recordJob?.cancel()
        timerJob?.cancel()
        recordJob = null
        timerJob = null
        val finished = currentFile
        currentFile = null
        if (finished != null && finished.exists() && finished.length() == 0L) {
            finished.delete()
        }
        val finalSize = finished?.takeIf { it.exists() }?.length() ?: 0L
        _state.value = if (silent) {
            TvRecordingState()
        } else {
            TvRecordingState(
                isRecording = false,
                bytesWritten = finalSize,
                filePath = finished?.takeIf { it.exists() }?.absolutePath.orEmpty(),
                message = if (finalSize > 0L) "Recording saved (${formatBytes(finalSize)})" else "Recording cancelled"
            )
        }
        return finished?.takeIf { it.exists() && it.length() > 0L }
    }

    fun renameRecording(file: File, newTitle: String): File? {
        val clean = newTitle.trim().replace(Regex("[^a-zA-Z0-9_-]"), "_").take(36)
        if (clean.isBlank() || !file.exists()) return null
        val target = File(file.parentFile, "${clean}_${System.currentTimeMillis()}.${file.extension}")
        return if (file.renameTo(target)) target else null
    }

    fun listRecordings(context: Context): List<SavedTvRecording> {
        val dir = File(context.applicationContext.filesDir, "tv_recordings")
        if (!dir.exists()) return emptyList()
        return dir.listFiles()
            ?.filter { it.isFile && it.length() > 0L }
            ?.sortedByDescending { it.lastModified() }
            ?.map { file ->
                val rawTitle = file.nameWithoutExtension.substringBeforeLast('_').replace('_', ' ').trim()
                SavedTvRecording(
                    file = file,
                    title = rawTitle.ifBlank { file.name },
                    sizeBytes = file.length(),
                    modifiedMs = file.lastModified(),
                    isAudioOnly = file.extension.equals("aac", ignoreCase = true) ||
                        file.extension.equals("mp3", ignoreCase = true)
                )
            }
            .orEmpty()
    }

    fun deleteRecording(file: File): Boolean {
        return runCatching { file.exists() && file.delete() }.getOrDefault(false)
    }

    fun formatElapsed(sec: Int): String {
        val h = sec / 3600
        val m = (sec % 3600) / 60
        val s = sec % 60
        return if (h > 0) String.format("%d:%02d:%02d", h, m, s) else String.format("%02d:%02d", m, s)
    }

    fun formatBytes(bytes: Long): String {
        return when {
            bytes < 1024L -> "$bytes B"
            bytes < 1024L * 1024L -> String.format("%.1f KB", bytes / 1024.0)
            else -> String.format("%.2f MB", bytes / (1024.0 * 1024.0))
        }
    }

    private suspend fun recordHlsLoop(
        playlistUrl: String,
        outFile: File,
        onBytes: (Long) -> Unit
    ): Long {
        val seenSegments = LinkedHashSet<String>()
        var totalWritten = 0L
        FileOutputStream(outFile, true).use { fos ->
            var activeUrl = resolveMediaPlaylistUrl(playlistUrl)
            var emptyPolls = 0
            while (recordJob?.isActive == true && _state.value.isRecording) {
                val lines = fetchTextLines(activeUrl)
                if (lines.isEmpty()) {
                    emptyPolls++
                    if (emptyPolls >= 5 && totalWritten == 0L) {
                        error("Channel stream offline")
                    }
                    delay(1500L)
                    continue
                }
                emptyPolls = 0
                val segments = lines
                    .map { it.trim() }
                    .filter { it.isNotEmpty() && !it.startsWith("#") }
                    .map { resolveRelative(activeUrl, it) }

                // In case the URL redirected into a master playlist, refresh activeUrl once
                if (lines.any { it.startsWith("#EXT-X-STREAM-INF") } && segments.isNotEmpty()) {
                    activeUrl = segments.first()
                    continue
                }

                var downloadedAny = false
                for (segUrl in segments) {
                    if (recordJob?.isActive != true || !_state.value.isRecording) break
                    if (segUrl in seenSegments) continue
                    seenSegments.add(segUrl)
                    if (seenSegments.size > 400) {
                        val first = seenSegments.firstOrNull()
                        if (first != null) seenSegments.remove(first)
                    }
                    val req = Request.Builder()
                        .url(segUrl)
                        .header("User-Agent", LiveTvPlaybackConfig.userAgentForAttempt(0))
                        .build()
                    httpClient.newCall(req).execute().use { resp ->
                        if (resp.isSuccessful) {
                            val bytes = resp.body?.bytes()
                            if (bytes != null && bytes.isNotEmpty()) {
                                fos.write(bytes)
                                fos.flush()
                                totalWritten += bytes.size
                                downloadedAny = true
                                onBytes(totalWritten)
                            }
                        }
                    }
                }
                delay(if (downloadedAny) 1200L else 1800L)
            }
        }
        return totalWritten
    }

    private fun resolveMediaPlaylistUrl(url: String): String {
        val lines = fetchTextLines(url)
        val idx = lines.indexOfFirst { it.trim().startsWith("#EXT-X-STREAM-INF") }
        if (idx >= 0) {
            for (i in (idx + 1) until lines.size) {
                val candidate = lines[i].trim()
                if (candidate.isNotEmpty() && !candidate.startsWith("#")) {
                    return resolveRelative(url, candidate)
                }
            }
        }
        return url
    }

    private fun fetchTextLines(url: String): List<String> {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", LiveTvPlaybackConfig.userAgentForAttempt(0))
            .build()
        return runCatching {
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) emptyList()
                else resp.body?.string()?.lines().orEmpty()
            }
        }.getOrDefault(emptyList())
    }

    private fun resolveRelative(baseUrl: String, target: String): String {
        return runCatching {
            if (target.startsWith("http://") || target.startsWith("https://")) target
            else URI(baseUrl).resolve(target).toString()
        }.getOrDefault(target)
    }

    private fun recordDirectStream(
        streamUrl: String,
        outFile: File,
        onBytes: (Long) -> Unit
    ): Long {
        val req = Request.Builder()
            .url(streamUrl)
            .header("User-Agent", LiveTvPlaybackConfig.userAgentForAttempt(0))
            .build()
        var total = 0L
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
            val body = resp.body ?: error("Empty stream")
            FileOutputStream(outFile).use { fos ->
                body.byteStream().use { input ->
                    val buffer = ByteArray(16 * 1024)
                    while (recordJob?.isActive == true && _state.value.isRecording) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        fos.write(buffer, 0, read)
                        total += read
                        onBytes(total)
                    }
                    fos.flush()
                }
            }
        }
        return total
    }
}
