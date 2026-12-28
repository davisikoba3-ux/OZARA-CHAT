package com.ozara.plus.audio

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import coil.load
import com.example.R
import com.example.databinding.ViewMiniAudioPlayerBinding
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.imageview.ShapeableImageView
import com.google.android.material.shape.CornerFamily
import com.google.android.material.shape.ShapeAppearanceModel
import com.ozara.plus.models.OzaraFormatters
import kotlinx.coroutines.launch

object OzaraMiniAudioBarController {

    fun attach(activity: ComponentActivity, binding: ViewMiniAudioPlayerBinding) {
        var userScrubbing = false

        binding.btnMiniAudioPlayPause.setOnClickListener {
            OzaraGlobalAudioManager.togglePlayPause()
        }
        binding.btnMiniAudioClose.setOnClickListener {
            OzaraGlobalAudioManager.stopAndHide()
        }
        binding.miniAudioRoot.setOnClickListener {
            showExpandedPlayerSheet(activity)
        }
        binding.seekMiniAudio.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    val dur = OzaraGlobalAudioManager.state.value.durationMs
                    if (dur > 0) {
                        val target = (dur.toLong() * progress / 1000L).toInt()
                        OzaraGlobalAudioManager.seekTo(target)
                    }
                }
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {
                userScrubbing = true
            }

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                userScrubbing = false
            }
        })

        activity.lifecycleScope.launch {
            activity.repeatOnLifecycle(Lifecycle.State.STARTED) {
                OzaraGlobalAudioManager.state.collect { st ->
                    binding.miniAudioRoot.visibility = if (st.isVisible) View.VISIBLE else View.GONE
                    if (!st.isVisible) return@collect

                    binding.tvMiniAudioTitle.text = st.displayLabel
                    binding.btnMiniAudioPlayPause.setImageResource(
                        if (st.isPlaying) R.drawable.ic_pause_24 else R.drawable.ic_play_24
                    )
                    binding.ivMiniAudioBadge.setImageResource(
                        if (st.isVoiceNote) R.drawable.ic_mic_24 else R.drawable.ic_music_24
                    )
                    if (st.artworkUrl.isNotBlank()) {
                        binding.ivMiniAudioCover.load(st.artworkUrl) {
                            crossfade(true)
                            error(R.drawable.emblem_ozara_official)
                        }
                    } else {
                        binding.ivMiniAudioCover.setImageResource(
                            if (st.isVoiceNote) R.drawable.emblem_ozara_official else R.drawable.emblem_tv_music
                        )
                    }

                    if (!userScrubbing && st.durationMs > 0) {
                        val pct = ((st.positionMs.toLong() * 1000L) / st.durationMs).toInt().coerceIn(0, 1000)
                        binding.seekMiniAudio.progress = pct
                    }
                }
            }
        }
    }

    private fun showExpandedPlayerSheet(activity: ComponentActivity) {
        val dp = activity.resources.displayMetrics.density
        val dialog = BottomSheetDialog(activity)
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setBackgroundColor(Color.parseColor("#16161E"))
            setPadding((24 * dp).toInt(), (20 * dp).toInt(), (24 * dp).toInt(), (28 * dp).toInt())
        }

        val cover = ShapeableImageView(activity).apply {
            val sz = (140 * dp).toInt()
            layoutParams = LinearLayout.LayoutParams(sz, sz).apply { bottomMargin = (16 * dp).toInt() }
            scaleType = ImageView.ScaleType.CENTER_CROP
            shapeAppearanceModel = ShapeAppearanceModel.builder()
                .setAllCorners(CornerFamily.ROUNDED, 20f * dp)
                .build()
        }
        val titleTv = TextView(activity).apply {
            textSize = 18f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            maxLines = 1
        }
        val artistTv = TextView(activity).apply {
            textSize = 13f
            setTextColor(Color.parseColor("#9CA3AF"))
            gravity = Gravity.CENTER
            setPadding(0, (4 * dp).toInt(), 0, (16 * dp).toInt())
        }
        val seekBar = SeekBar(activity).apply {
            max = 1000
            progressTintList = ColorStateList.valueOf(Color.WHITE)
            progressBackgroundTintList = ColorStateList.valueOf(Color.parseColor("#3A3A3C"))
            thumbTintList = ColorStateList.valueOf(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        val timeTv = TextView(activity).apply {
            textSize = 12f
            setTextColor(Color.parseColor("#9CA3AF"))
            setPadding(0, (4 * dp).toInt(), 0, (14 * dp).toInt())
        }
        val controls = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val playPauseBtn = ImageButton(activity).apply {
            val sz = (56 * dp).toInt()
            layoutParams = LinearLayout.LayoutParams(sz, sz).apply { marginEnd = (20 * dp).toInt() }
            setBackgroundResource(R.drawable.bg_circle_blue)
            contentDescription = "Play or pause"
            imageTintList = ColorStateList.valueOf(Color.WHITE)
            setOnClickListener { OzaraGlobalAudioManager.togglePlayPause() }
        }
        val closeBtn = ImageButton(activity).apply {
            val sz = (48 * dp).toInt()
            layoutParams = LinearLayout.LayoutParams(sz, sz)
            setBackgroundResource(R.drawable.bg_outline_white_20)
            setImageResource(R.drawable.ic_close_24)
            contentDescription = "Stop playback"
            imageTintList = ColorStateList.valueOf(Color.WHITE)
            setOnClickListener {
                OzaraGlobalAudioManager.stopAndHide()
                dialog.dismiss()
            }
        }
        controls.addView(playPauseBtn)
        controls.addView(closeBtn)

        root.addView(cover)
        root.addView(titleTv)
        root.addView(artistTv)
        root.addView(seekBar)
        root.addView(timeTv)
        root.addView(controls)

        seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    val dur = OzaraGlobalAudioManager.state.value.durationMs
                    if (dur > 0) OzaraGlobalAudioManager.seekTo((dur.toLong() * progress / 1000L).toInt())
                }
            }
            override fun onStartTrackingTouch(sb: SeekBar?) = Unit
            override fun onStopTrackingTouch(sb: SeekBar?) = Unit
        })

        val job = activity.lifecycleScope.launch {
            OzaraGlobalAudioManager.state.collect { st ->
                if (!st.isVisible && dialog.isShowing) {
                    dialog.dismiss()
                    return@collect
                }
                titleTv.text = st.title
                artistTv.text = st.artist
                playPauseBtn.setImageResource(if (st.isPlaying) R.drawable.ic_pause_24 else R.drawable.ic_play_24)
                if (st.artworkUrl.isNotBlank()) {
                    cover.load(st.artworkUrl) {
                        crossfade(true)
                        error(R.drawable.emblem_ozara_official)
                    }
                } else {
                    cover.setImageResource(if (st.isVoiceNote) R.drawable.emblem_ozara_official else R.drawable.emblem_tv_music)
                }
                if (st.durationMs > 0) {
                    seekBar.progress = ((st.positionMs.toLong() * 1000L) / st.durationMs).toInt().coerceIn(0, 1000)
                }
                timeTv.text = "${OzaraFormatters.formatDuration(st.positionMs / 1000)} / ${OzaraFormatters.formatDuration(st.durationMs / 1000)}"
            }
        }
        dialog.setOnDismissListener { job.cancel() }
        dialog.setContentView(root)
        dialog.show()
    }
}
