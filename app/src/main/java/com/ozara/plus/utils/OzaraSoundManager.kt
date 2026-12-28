package com.ozara.plus.utils

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.SoundPool
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * Short, crisp WhatsApp-style SoundPool sound pack generated locally as cached WAVs.
 * Respects Silent / Vibrate / DND ringer modes and user notification sound preferences.
 */
object OzaraSoundManager {

    private const val PREFS_NOTIF = "ozara_notif_prefs"
    private const val KEY_SOUND = "sound"
    private const val KEY_UI_CLICK = "ui_click_sound"
    private const val SAMPLE_RATE = 22050

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var soundPool: SoundPool? = null

    @Volatile
    private var initialized = false

    private var idSent = 0
    private var idReceive = 0
    private var idTickBlue = 0
    private var idClick = 0
    private var idUnlock = 0
    private var idError = 0
    private var idCallEnd = 0

    fun preload(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            initialized = true
            val appCtx = context.applicationContext
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            soundPool = runCatching {
                SoundPool.Builder()
                    .setMaxStreams(4)
                    .setAudioAttributes(attrs)
                    .build()
            }.getOrNull()

            scope.launch {
                runCatching {
                    val dir = File(appCtx.cacheDir, "ozara_sounds").apply { mkdirs() }
                    idSent = loadOrGenerate(dir, "sent_pop.wav") { writeSweepTone(it, 120, 420.0, 920.0, 0.35f) }
                    idReceive = loadOrGenerate(dir, "in_app_ding.wav") { writeDualTone(it, 200, 880.0, 1320.0, 0.28f) }
                    idTickBlue = loadOrGenerate(dir, "tick_blue.wav") { writeSweepTone(it, 80, 740.0, 1180.0, 0.22f) }
                    idClick = loadOrGenerate(dir, "ui_click.wav") { writeSweepTone(it, 36, 1000.0, 520.0, 0.14f) }
                    idUnlock = loadOrGenerate(dir, "unlock_chime.wav") { writeDualTone(it, 160, 660.0, 990.0, 0.25f) }
                    idError = loadOrGenerate(dir, "error_buzz.wav") { writeSweepTone(it, 180, 190.0, 135.0, 0.35f) }
                    idCallEnd = loadOrGenerate(dir, "call_end.wav") { writeSweepTone(it, 140, 540.0, 320.0, 0.28f) }
                }
            }
        }
    }

    fun playMessageSent(context: Context) = play(context, idSent, 0.55f, checkChatPref = true)
    fun playMessageReceived(context: Context) = play(context, idReceive, 0.5f, checkChatPref = true)
    fun playTickBlue(context: Context) = play(context, idTickBlue, 0.32f, checkChatPref = true)
    fun playUiClick(context: Context) = play(context, idClick, 0.22f, checkUiClickPref = true)
    fun playUnlock(context: Context) = play(context, idUnlock, 0.45f, checkChatPref = false)
    fun playError(context: Context) = play(context, idError, 0.5f, checkChatPref = false)
    fun playCallEnded(context: Context) = play(context, idCallEnd, 0.5f, checkChatPref = false)

    private fun play(
        context: Context,
        soundId: Int,
        volume: Float,
        checkChatPref: Boolean = false,
        checkUiClickPref: Boolean = false
    ) {
        if (!initialized) preload(context)
        if (soundId == 0) return
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        if (audioManager != null && audioManager.ringerMode != AudioManager.RINGER_MODE_NORMAL) {
            return
        }
        val prefs = context.getSharedPreferences(PREFS_NOTIF, Context.MODE_PRIVATE)
        if (checkChatPref && !prefs.getBoolean(KEY_SOUND, true)) return
        if (checkUiClickPref && !prefs.getBoolean(KEY_UI_CLICK, true)) return
        runCatching {
            soundPool?.play(soundId, volume, volume, 1, 0, 1.0f)
        }
    }

    private fun loadOrGenerate(dir: File, name: String, generator: (File) -> Unit): Int {
        val file = File(dir, name)
        if (!file.exists() || file.length() < 100L) {
            generator(file)
        }
        return soundPool?.load(file.absolutePath, 1) ?: 0
    }

    private fun writeSweepTone(file: File, durationMs: Int, startHz: Double, endHz: Double, gain: Float) {
        val numSamples = (SAMPLE_RATE * durationMs) / 1000
        val pcm = ShortArray(numSamples)
        var phase = 0.0
        for (i in 0 until numSamples) {
            val t = i.toDouble() / numSamples
            val freq = startHz + (endHz - startHz) * t
            phase += 2.0 * PI * freq / SAMPLE_RATE
            val env = exp(-4.5 * t) * (if (i < 60) i / 60.0 else 1.0)
            val s = (sin(phase) * env * gain * Short.MAX_VALUE).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            pcm[i] = s.toShort()
        }
        writeWav(file, pcm)
    }

    private fun writeDualTone(file: File, durationMs: Int, freq1: Double, freq2: Double, gain: Float) {
        val numSamples = (SAMPLE_RATE * durationMs) / 1000
        val split = (numSamples * 0.42).toInt()
        val pcm = ShortArray(numSamples)
        var phase = 0.0
        for (i in 0 until numSamples) {
            val f = if (i < split) freq1 else freq2
            val localT = if (i < split) i.toDouble() / split.coerceAtLeast(1) else (i - split).toDouble() / (numSamples - split).coerceAtLeast(1)
            phase += 2.0 * PI * f / SAMPLE_RATE
            val env = exp(-3.5 * localT)
            val s = (sin(phase) * env * gain * Short.MAX_VALUE).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            pcm[i] = s.toShort()
        }
        writeWav(file, pcm)
    }

    private fun writeWav(file: File, samples: ShortArray) {
        val dataSize = samples.size * 2
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray())
            putInt(36 + dataSize)
            put("WAVE".toByteArray())
            put("fmt ".toByteArray())
            putInt(16)
            putShort(1.toShort()) // PCM
            putShort(1.toShort()) // Mono
            putInt(SAMPLE_RATE)
            putInt(SAMPLE_RATE * 2)
            putShort(2.toShort())
            putShort(16.toShort())
            put("data".toByteArray())
            putInt(dataSize)
        }
        FileOutputStream(file).use { out ->
            out.write(header.array())
            val buf = ByteBuffer.allocate(dataSize).order(ByteOrder.LITTLE_ENDIAN)
            for (s in samples) buf.putShort(s)
            out.write(buf.array())
        }
    }
}
