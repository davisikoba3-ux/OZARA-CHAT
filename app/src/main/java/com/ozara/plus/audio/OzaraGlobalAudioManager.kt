package com.ozara.plus.audio

import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class GlobalAudioState(
    val trackId: String = "",
    val artist: String = "",
    val title: String = "",
    val artworkUrl: String = "",
    val isVoiceNote: Boolean = false,
    val isPlaying: Boolean = false,
    val isVisible: Boolean = false,
    val positionMs: Int = 0,
    val durationMs: Int = 0
) {
    val displayLabel: String
        get() = when {
            artist.isNotBlank() && title.isNotBlank() -> "$artist • $title"
            title.isNotBlank() -> title
            artist.isNotBlank() -> artist
            else -> "Audio"
        }
}

object OzaraGlobalAudioManager {

    private val _state = MutableStateFlow(GlobalAudioState())
    val state: StateFlow<GlobalAudioState> = _state.asStateFlow()

    private var player: MediaPlayer? = null
    private var currentSource: String = ""
    private val mainHandler = Handler(Looper.getMainLooper())

    private val tickerRunnable = object : Runnable {
        override fun run() {
            val mp = player
            val cur = _state.value
            if (mp != null && cur.isPlaying) {
                val pos = runCatching { mp.currentPosition }.getOrDefault(cur.positionMs)
                val dur = runCatching { mp.duration }.getOrDefault(cur.durationMs).coerceAtLeast(1)
                _state.value = cur.copy(positionMs = pos, durationMs = dur)
                mainHandler.postDelayed(this, 250L)
            }
        }
    }

    fun play(
        trackId: String,
        sourcePathOrUrl: String,
        artist: String,
        title: String,
        artworkUrl: String = "",
        isVoiceNote: Boolean = false,
        volume: Float = 1.0f,
        startAtMs: Int = 0
    ) {
        val clean = sourcePathOrUrl.trim()
        if (clean.isBlank()) return

        if (trackId == _state.value.trackId && clean == currentSource && player != null) {
            togglePlayPause()
            return
        }

        releasePlayerOnly()
        currentSource = clean

        _state.value = GlobalAudioState(
            trackId = trackId,
            artist = artist.trim().ifBlank { if (isVoiceNote) "Voice Note" else "OZARA+" },
            title = title.trim().ifBlank { "Audio" },
            artworkUrl = artworkUrl.trim(),
            isVoiceNote = isVoiceNote,
            isPlaying = false,
            isVisible = true,
            positionMs = 0,
            durationMs = 0
        )

        runCatching {
            val mp = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                setDataSource(clean)
                setVolume(volume.coerceIn(0f, 1f), volume.coerceIn(0f, 1f))
                setOnPreparedListener { ready ->
                    if (startAtMs > 0 && ready.duration > startAtMs) {
                        runCatching { ready.seekTo(startAtMs) }
                    }
                    ready.start()
                    _state.value = _state.value.copy(
                        isPlaying = true,
                        isVisible = true,
                        positionMs = runCatching { ready.currentPosition }.getOrDefault(0),
                        durationMs = ready.duration.coerceAtLeast(1)
                    )
                    mainHandler.removeCallbacks(tickerRunnable)
                    mainHandler.post(tickerRunnable)
                }
                setOnCompletionListener {
                    mainHandler.removeCallbacks(tickerRunnable)
                    _state.value = _state.value.copy(
                        isPlaying = false,
                        positionMs = 0
                    )
                }
                setOnErrorListener { _, _, _ ->
                    mainHandler.removeCallbacks(tickerRunnable)
                    _state.value = _state.value.copy(isPlaying = false)
                    true
                }
                prepareAsync()
            }
            player = mp
        }.onFailure {
            _state.value = GlobalAudioState()
        }
    }

    fun togglePlayPause() {
        val mp = player ?: return
        val cur = _state.value
        runCatching {
            if (mp.isPlaying) {
                mp.pause()
                mainHandler.removeCallbacks(tickerRunnable)
                _state.value = cur.copy(isPlaying = false)
            } else {
                mp.start()
                _state.value = cur.copy(isPlaying = true, isVisible = true)
                mainHandler.removeCallbacks(tickerRunnable)
                mainHandler.post(tickerRunnable)
            }
        }
    }

    fun seekTo(positionMs: Int) {
        val mp = player ?: return
        val clamped = positionMs.coerceIn(0, _state.value.durationMs.coerceAtLeast(1))
        runCatching {
            mp.seekTo(clamped)
            _state.value = _state.value.copy(positionMs = clamped)
        }
    }

    fun setVolume(volume: Float) {
        val v = volume.coerceIn(0f, 1f)
        runCatching { player?.setVolume(v, v) }
    }

    fun stopAndHide() {
        releasePlayerOnly()
        currentSource = ""
        _state.value = GlobalAudioState()
    }

    private fun releasePlayerOnly() {
        mainHandler.removeCallbacks(tickerRunnable)
        runCatching {
            player?.stop()
        }
        runCatching {
            player?.release()
        }
        player = null
    }
}
