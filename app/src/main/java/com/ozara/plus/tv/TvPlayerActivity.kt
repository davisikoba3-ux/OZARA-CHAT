package com.ozara.plus.tv

import android.app.PictureInPictureParams
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Rational
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.R
import com.example.databinding.ActivityTvPlayerBinding
import com.example.tv.JavaTvPlayerView
import com.ozara.plus.utils.OzaraRepository
import com.ozara.plus.utils.OzaraUiUtils
import com.ozara.plus.utils.TvChannelItem
import com.ozara.plus.utils.TvFilterCategory
import com.ozara.plus.activities.BrowserActivity
import kotlinx.coroutines.launch

class TvPlayerActivity : AppCompatActivity() {

    private lateinit var binding: ActivityTvPlayerBinding
    private val channels by lazy { OzaraRepository.getAllTvAndRadioChannels() }
    private var currentIndex = 0
    private var isFullscreenLandscape = false
    private var isPlayingState = true
    private var localRecordingPath: String = ""
    private var localRecordingTitle: String = ""

    private val autoHideHandler = Handler(Looper.getMainLooper())
    private val hideControlsRunnable = Runnable {
        binding.playerControlsOverlay.visibility = View.GONE
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityTvPlayerBinding.inflate(layoutInflater)
        setContentView(binding.root)

        localRecordingPath = intent.getStringExtra(EXTRA_LOCAL_RECORDING_PATH).orEmpty()
        localRecordingTitle = intent.getStringExtra(EXTRA_LOCAL_RECORDING_TITLE).orEmpty()
        val initialId = intent.getStringExtra(EXTRA_CHANNEL_ID).orEmpty()
        currentIndex = channels.indexOfFirst { it.id == initialId }.coerceAtLeast(0)

        binding.javaTvPlayerView.setOnTvPlayerListener(object : JavaTvPlayerView.OnTvPlayerListener {
            override fun onLoadingChanged(isLoading: Boolean) {
                binding.tvLoadingSpinner.visibility = if (isLoading) View.VISIBLE else View.GONE
            }

            override fun onPlayingChanged(isPlaying: Boolean) {
                isPlayingState = isPlaying
                binding.btnPlayerPlayPause.setImageResource(if (isPlaying) R.drawable.ic_pause_24 else R.drawable.ic_play_24)
                if (isPlaying) {
                    binding.offlineRetryOverlay.visibility = View.GONE
                    binding.tvRetryStatus.visibility = View.GONE
                    if (localRecordingPath.isBlank()) {
                        LiveTvHealthStore.markWorking(activeChannelItem().id)
                    }
                }
            }

            override fun onRetryStatus(statusText: String) {
                if (statusText.isBlank()) {
                    binding.tvRetryStatus.visibility = View.GONE
                } else {
                    binding.tvRetryStatus.text = statusText
                    binding.tvRetryStatus.visibility = View.VISIBLE
                }
            }

            override fun onSingleError(message: String) {
                binding.tvLoadingSpinner.visibility = View.GONE
                binding.tvRetryStatus.visibility = View.GONE
                binding.tvOfflineTitle.text = message.ifBlank { "Channel Offline - Tap to Retry" }
                binding.offlineRetryOverlay.visibility = View.VISIBLE
                if (localRecordingPath.isBlank()) {
                    LiveTvHealthStore.markOffline(activeChannelItem().id)
                }
                OzaraUiUtils.showToast(this@TvPlayerActivity, message)
            }
        })

        binding.offlineRetryOverlay.setOnClickListener {
            binding.offlineRetryOverlay.visibility = View.GONE
            binding.tvRetryStatus.visibility = View.GONE
            binding.javaTvPlayerView.retryChannel()
        }

        binding.javaTvPlayerView.setOnClickListener { showControlsTemporarily() }
        binding.btnPlayerBack.setOnClickListener { finish() }
        binding.btnPlayerPlayPause.setOnClickListener {
            val playing = binding.javaTvPlayerView.togglePlayPause()
            binding.btnPlayerPlayPause.setImageResource(if (playing) R.drawable.ic_pause_24 else R.drawable.ic_play_24)
            showControlsTemporarily()
        }
        binding.seekVolume.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                binding.javaTvPlayerView.setVolumeLevel(progress / 100f)
                showControlsTemporarily()
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })
        binding.btnPlayerFullscreen.setOnClickListener {
            isFullscreenLandscape = !isFullscreenLandscape
            requestedOrientation = if (isFullscreenLandscape) {
                ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            } else {
                ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
            showControlsTemporarily()
        }
        binding.btnToggleDrawer.setOnClickListener { toggleChannelDrawer() }
        binding.btnPlayerRecord.setOnClickListener { toggleCurrentChannelRecording() }
        binding.btnPlayerCast.setOnClickListener {
            val active = activeChannelItem()
            TvCastHelper.showCastSheet(this, active, onEnterPip = { enterPipIfSupported() })
        }
        binding.btnPlayerPip.setOnClickListener { enterPipIfSupported() }
        binding.btnWatchTogether.setOnClickListener {
            val active = activeChannelItem()
            TvWatchTogetherSheet.show(this, active) { emoji ->
                spawnFloatingReaction(emoji)
            }
        }

        observeRecordingState()
        setupDrawer()

        if (localRecordingPath.isNotBlank()) {
            loadLocalRecording(localRecordingPath, localRecordingTitle)
        } else {
            loadChannelAt(currentIndex)
        }

        if (intent.getBooleanExtra(EXTRA_START_PIP, false)) {
            binding.root.post { enterPipIfSupported() }
        }
    }

    private fun observeRecordingState() {
        lifecycleScope.launch {
            TvStreamRecorder.state.collect { rec ->
                if (rec.isRecording) {
                    binding.llPlayerRecPill.visibility = View.VISIBLE
                    binding.tvPlayerRecTimer.text =
                        "REC ${TvStreamRecorder.formatElapsed(rec.elapsedSec)} • ${TvStreamRecorder.formatBytes(rec.bytesWritten)}"
                    binding.btnPlayerRecord.setImageResource(R.drawable.ic_stop_24)
                    binding.btnPlayerRecord.setColorFilter(ContextCompat.getColor(this@TvPlayerActivity, R.color.ozara_error_red))
                } else {
                    binding.llPlayerRecPill.visibility = View.GONE
                    binding.btnPlayerRecord.setImageResource(R.drawable.ic_record_24)
                    binding.btnPlayerRecord.setColorFilter(ContextCompat.getColor(this@TvPlayerActivity, R.color.ozara_white))
                }
            }
        }
    }

    private fun toggleCurrentChannelRecording() {
        if (localRecordingPath.isNotBlank()) {
            OzaraUiUtils.showToast(this, "Playing saved offline recording")
            return
        }
        val ch = channels[currentIndex]
        val cur = TvStreamRecorder.state.value
        if (cur.isRecording && cur.channelId == ch.id) {
            val saved = TvStreamRecorder.stopRecording(this)
            if (saved != null) {
                OzaraUiUtils.showToast(this, "Saved recording (${TvStreamRecorder.formatBytes(saved.length())})")
            }
        } else if (ch.streamUrl.isBlank()) {
            OzaraUiUtils.showToast(this, "${ch.name} is an embed channel; use Cast or PiP")
        } else {
            val labels = arrayOf("Record Continuously (background)", "15 minutes", "30 minutes", "1 hour", "2 hours")
            val secs = intArrayOf(0, 900, 1800, 3600, 7200)
            AlertDialog.Builder(this, R.style.OzaraAlertDialogTheme)
                .setTitle("Record ${ch.name}")
                .setItems(labels) { _, idx ->
                    val started = TvStreamRecorder.startRecording(this, ch, secs[idx])
                    if (started) {
                        OzaraUiUtils.showToast(this, "Recording in background — safe to exit app")
                    }
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
        showControlsTemporarily()
    }

    private fun enterPipIfSupported() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val params = PictureInPictureParams.Builder()
                .setAspectRatio(Rational(16, 9))
                .build()
            runCatching {
                enterPictureInPictureMode(params)
            }.onFailure {
                OzaraUiUtils.showToast(this, "Picture-in-Picture not available on this device")
            }
        } else {
            OzaraUiUtils.showToast(this, "Picture-in-Picture requires Android 8.0+")
        }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        if (isInPictureInPictureMode) {
            binding.playerControlsOverlay.visibility = View.GONE
            binding.channelListDrawer.visibility = View.GONE
        } else {
            showControlsTemporarily()
        }
    }

    private fun setupDrawer() {
        binding.rvDrawerChannels.layoutManager = LinearLayoutManager(this)
        binding.rvDrawerChannels.adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
                val tv = TextView(parent.context).apply {
                    textSize = 14f
                    setPadding(32, 24, 32, 24)
                    setTextColor(ContextCompat.getColor(context, R.color.ozara_white))
                    setBackgroundResource(R.drawable.bg_ripple_blue)
                }
                return object : RecyclerView.ViewHolder(tv) {}
            }

            override fun getItemCount() = channels.size

            override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
                val ch = channels[position]
                val tv = holder.itemView as TextView
                tv.text = "${ch.name}\n${ch.displayCategory}"
                tv.setTextColor(
                    ContextCompat.getColor(
                        tv.context,
                        if (localRecordingPath.isBlank() && position == currentIndex) {
                            R.color.ozara_blue_primary
                        } else {
                            R.color.ozara_white
                        }
                    )
                )
                tv.setOnClickListener {
                    localRecordingPath = ""
                    localRecordingTitle = ""
                    binding.channelListDrawer.visibility = View.GONE
                    loadChannelAt(position)
                }
            }
        }
    }

    private fun loadLocalRecording(path: String, title: String) {
        val isAudio = path.endsWith(".aac", ignoreCase = true) || path.endsWith(".mp3", ignoreCase = true)
        binding.tvPlayerChannelName.text = title.ifBlank { "Saved Broadcast" }
        binding.tvPlayerEpg.text = "Offline DVR Recording"
        binding.radioAudioOverlay.visibility = if (isAudio) View.VISIBLE else View.GONE
        binding.tvRadioTitle.text = title.ifBlank { "Saved Radio Recording" }
        binding.javaTvPlayerView.loadChannel(path, "", false)
        binding.btnChannelPayment.visibility = View.GONE
        showControlsTemporarily()
    }

    private fun loadChannelAt(index: Int) {
        val safeIdx = (index + channels.size) % channels.size
        currentIndex = safeIdx
        val ch: TvChannelItem = channels[safeIdx]
        binding.offlineRetryOverlay.visibility = View.GONE
        binding.tvRetryStatus.visibility = View.GONE
        binding.tvPlayerChannelName.text = ch.name
        binding.tvPlayerEpg.text = "${ch.epgNow} • ${ch.epgNext}"
        binding.radioAudioOverlay.visibility = if (ch.isRadioAudioOnly) View.VISIBLE else View.GONE
        binding.tvRadioTitle.text = ch.name
        binding.javaTvPlayerView.loadChannel(ch.streamUrl, ch.embedUrl, ch.isEmbed, ch.referer)
        
        if (ch.paymentLink.isNotBlank()) {
            binding.btnChannelPayment.visibility = View.VISIBLE
            binding.btnChannelPayment.text = "🔒 OBPay"
            binding.btnChannelPayment.setOnClickListener {
                val intent = android.content.Intent(this, BrowserActivity::class.java).apply {
                    putExtra(BrowserActivity.EXTRA_OPEN_URL, ch.paymentLink)
                }
                startActivity(intent)
            }
        } else {
            binding.btnChannelPayment.visibility = View.GONE
        }

        binding.rvDrawerChannels.adapter?.notifyDataSetChanged()
        showControlsTemporarily()
    }

    private fun activeChannelItem(): TvChannelItem {
        return if (localRecordingPath.isNotBlank()) {
            TvChannelItem(
                id = "local_rec",
                name = localRecordingTitle.ifBlank { "Saved Broadcast" },
                categoryTag = TvFilterCategory.LIVE,
                displayCategory = "Offline DVR Recording",
                streamUrl = localRecordingPath,
                embedUrl = "",
                isRadioAudioOnly = localRecordingPath.endsWith(".aac", ignoreCase = true)
            )
        } else {
            channels[currentIndex]
        }
    }

    private fun toggleChannelDrawer() {
        val visible = binding.channelListDrawer.visibility == View.VISIBLE
        binding.channelListDrawer.visibility = if (visible) View.GONE else View.VISIBLE
    }

    private fun showControlsTemporarily() {
        binding.playerControlsOverlay.visibility = View.VISIBLE
        autoHideHandler.removeCallbacks(hideControlsRunnable)
        autoHideHandler.postDelayed(hideControlsRunnable, 3_500L)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        return when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> {
                localRecordingPath = ""
                loadChannelAt(currentIndex + 1)
                true
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> {
                localRecordingPath = ""
                loadChannelAt(currentIndex - 1)
                true
            }
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                toggleChannelDrawer()
                true
            }
            else -> super.onKeyDown(keyCode, event)
        }
    }

    private fun spawnFloatingReaction(emoji: String) {
        val layer = binding.floatingReactionsLayer
        val density = resources.displayMetrics.density
        val tv = TextView(this).apply {
            text = emoji
            textSize = 30f
        }
        val lp = android.widget.FrameLayout.LayoutParams(
            android.widget.FrameLayout.LayoutParams.WRAP_CONTENT,
            android.widget.FrameLayout.LayoutParams.WRAP_CONTENT,
            android.view.Gravity.BOTTOM or android.view.Gravity.END
        ).apply {
            bottomMargin = (76 * density).toInt()
            marginEnd = ((24 + kotlin.random.Random.nextInt(100)) * density).toInt()
        }
        layer.addView(tv, lp)
        tv.alpha = 0f
        tv.scaleX = 0.6f
        tv.scaleY = 0.6f
        tv.animate()
            .translationY(-260f * density)
            .alpha(1f)
            .scaleX(1.15f)
            .scaleY(1.15f)
            .setDuration(420L)
            .withEndAction {
                tv.animate()
                    .translationY(-480f * density)
                    .alpha(0f)
                    .setDuration(900L)
                    .withEndAction { layer.removeView(tv) }
                    .start()
            }
            .start()
    }

    override fun onDestroy() {
        super.onDestroy()
        autoHideHandler.removeCallbacks(hideControlsRunnable)
        binding.javaTvPlayerView.releasePlayer()
    }

    companion object {
        const val EXTRA_CHANNEL_ID = "extra_channel_id"
        const val EXTRA_LOCAL_RECORDING_PATH = "extra_local_recording_path"
        const val EXTRA_LOCAL_RECORDING_TITLE = "extra_local_recording_title"
        const val EXTRA_START_PIP = "extra_start_pip"
    }
}
