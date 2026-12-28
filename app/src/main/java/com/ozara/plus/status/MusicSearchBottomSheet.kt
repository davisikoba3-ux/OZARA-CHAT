package com.ozara.plus.status

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import coil.load
import com.example.R
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.imageview.ShapeableImageView
import com.google.android.material.shape.CornerFamily
import com.google.android.material.shape.ShapeAppearanceModel
import com.ozara.plus.models.OzaraFormatters
import com.ozara.plus.utils.OzaraUiUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class StatusSongResult(
    val trackId: String,
    val title: String,
    val artist: String,
    val artworkUrl: String,
    val previewUrl: String,
    val durationMs: Long
)

object MusicSearchBottomSheet {

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .build()
    }

    fun show(
        activity: AppCompatActivity,
        onSelectSong: (StatusSongResult) -> Unit
    ) {
        val dp = activity.resources.displayMetrics.density
        val dialog = BottomSheetDialog(activity)

        var previewPlayer: MediaPlayer? = null
        var previewTrackId = ""
        val stopHandler = Handler(Looper.getMainLooper())
        var searchJob: Job? = null
        var currentSongs: List<StatusSongResult> = emptyList()

        fun stopPreview() {
            stopHandler.removeCallbacksAndMessages(null)
            runCatching { previewPlayer?.stop() }
            runCatching { previewPlayer?.release() }
            previewPlayer = null
            previewTrackId = ""
        }

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#16161E"))
            setPadding((16 * dp).toInt(), (16 * dp).toInt(), (16 * dp).toInt(), (20 * dp).toInt())
        }

        val headerRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, (12 * dp).toInt())
        }
        headerRow.addView(TextView(activity).apply {
            text = "🎵 Search Music"
            textSize = 18f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        headerRow.addView(ImageButton(activity).apply {
            val sz = (48 * dp).toInt()
            layoutParams = LinearLayout.LayoutParams(sz, sz)
            setBackgroundResource(android.R.color.transparent)
            setImageResource(R.drawable.ic_close_24)
            setColorFilter(Color.WHITE)
            contentDescription = "Close music search"
            setOnClickListener { dialog.dismiss() }
        })
        root.addView(headerRow)

        val searchInput = EditText(activity).apply {
            hint = "Search any song, artist, or genre..."
            setHintTextColor(Color.parseColor("#9CA3AF"))
            setTextColor(Color.WHITE)
            textSize = 14f
            isSingleLine = true
            setPadding((14 * dp).toInt(), (12 * dp).toInt(), (14 * dp).toInt(), (12 * dp).toInt())
            background = GradientDrawable().apply {
                cornerRadius = 12 * dp
                setColor(Color.parseColor("#242430"))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (48 * dp).toInt()
            ).apply { bottomMargin = (12 * dp).toInt() }
        }
        root.addView(searchInput)

        val statusTv = TextView(activity).apply {
            text = "Loading trending songs..."
            textSize = 13f
            setTextColor(Color.parseColor("#9CA3AF"))
            setPadding(0, (4 * dp).toInt(), 0, (8 * dp).toInt())
        }
        root.addView(statusTv)

        val loader = ProgressBar(activity).apply {
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { gravity = Gravity.CENTER_HORIZONTAL }
        }
        root.addView(loader)

        val scroll = ScrollView(activity).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (380 * dp).toInt()
            )
        }
        val listContainer = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
        }
        scroll.addView(listContainer)
        root.addView(scroll)

        fun renderSongs() {
            listContainer.removeAllViews()
            if (currentSongs.isEmpty()) return
            currentSongs.forEach { song ->
                val row = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding((6 * dp).toInt(), (8 * dp).toInt(), (4 * dp).toInt(), (8 * dp).toInt())
                }

                val cover = ShapeableImageView(activity).apply {
                    val sz = (48 * dp).toInt()
                    layoutParams = LinearLayout.LayoutParams(sz, sz).apply { marginEnd = (10 * dp).toInt() }
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    shapeAppearanceModel = ShapeAppearanceModel.builder()
                        .setAllCorners(CornerFamily.ROUNDED, 8 * dp)
                        .build()
                    if (song.artworkUrl.isNotBlank()) {
                        load(song.artworkUrl) {
                            crossfade(true)
                            error(R.drawable.emblem_tv_music)
                        }
                    } else {
                        setImageResource(R.drawable.emblem_tv_music)
                    }
                }

                val info = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                }
                info.addView(TextView(activity).apply {
                    text = song.title
                    textSize = 14f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(Color.WHITE)
                    maxLines = 1
                })
                val secStr = OzaraFormatters.formatDuration((song.durationMs / 1000L).toInt().coerceAtLeast(15))
                info.addView(TextView(activity).apply {
                    text = "${song.artist} • $secStr"
                    textSize = 12f
                    setTextColor(Color.parseColor("#9CA3AF"))
                    maxLines = 1
                })

                val playingThis = previewTrackId == song.trackId
                val previewBtn = ImageButton(activity).apply {
                    val sz = (48 * dp).toInt()
                    layoutParams = LinearLayout.LayoutParams(sz, sz)
                    setBackgroundResource(android.R.color.transparent)
                    setImageResource(if (playingThis) R.drawable.ic_pause_24 else R.drawable.ic_play_24)
                    setColorFilter(Color.parseColor(if (playingThis) "#25D366" else "#FFFFFF"))
                    contentDescription = "Preview 15s"
                    setOnClickListener {
                        if (previewTrackId == song.trackId) {
                            stopPreview()
                            renderSongs()
                        } else {
                            stopPreview()
                            previewTrackId = song.trackId
                            renderSongs()
                            runCatching {
                                previewPlayer = MediaPlayer().apply {
                                    setAudioAttributes(
                                        AudioAttributes.Builder()
                                            .setUsage(AudioAttributes.USAGE_MEDIA)
                                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                                            .build()
                                    )
                                    setDataSource(song.previewUrl)
                                    setOnPreparedListener { mp ->
                                        mp.start()
                                        stopHandler.postDelayed({
                                            stopPreview()
                                            renderSongs()
                                        }, 15_000L)
                                    }
                                    setOnCompletionListener {
                                        stopPreview()
                                        renderSongs()
                                    }
                                    prepareAsync()
                                }
                            }.onFailure {
                                stopPreview()
                                OzaraUiUtils.showToast(activity, "Preview failed")
                            }
                        }
                    }
                }

                val useBtn = TextView(activity).apply {
                    text = "Use"
                    textSize = 12f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(Color.WHITE)
                    gravity = Gravity.CENTER
                    minimumHeight = (40 * dp).toInt()
                    setPadding((14 * dp).toInt(), (8 * dp).toInt(), (14 * dp).toInt(), (8 * dp).toInt())
                    background = GradientDrawable().apply {
                        cornerRadius = 18 * dp
                        setColor(Color.parseColor("#25D366"))
                    }
                    setOnClickListener {
                        stopPreview()
                        onSelectSong(song)
                        dialog.dismiss()
                    }
                }

                row.addView(cover)
                row.addView(info)
                row.addView(previewBtn)
                row.addView(useBtn)
                listContainer.addView(row)
            }
        }

        fun runSearch(rawQuery: String) {
            val term = rawQuery.trim().ifBlank { "Afrobeats hits" }
            if (!isNetworkAvailable(activity)) {
                loader.visibility = View.GONE
                statusTv.visibility = View.VISIBLE
                statusTv.text = "No internet - Check connection"
                OzaraUiUtils.showToast(activity, "No internet - Check connection")
                return
            }
            searchJob?.cancel()
            searchJob = activity.lifecycleScope.launch {
                loader.visibility = View.VISIBLE
                statusTv.visibility = View.VISIBLE
                statusTv.text = "Searching \"$term\"..."
                val result = queryItunesSongs(term)
                loader.visibility = View.GONE
                if (result.isFailure) {
                    statusTv.text = "No internet - Check connection"
                    OzaraUiUtils.showToast(activity, "No internet - Check connection")
                } else {
                    currentSongs = result.getOrDefault(emptyList())
                    if (currentSongs.isEmpty()) {
                        statusTv.text = "No songs found for \"$term\""
                    } else {
                        statusTv.text = "${currentSongs.size} songs • Tap ▶ for 15s preview"
                    }
                    renderSongs()
                }
            }
        }

        searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                val q = s?.toString().orEmpty()
                searchJob?.cancel()
                searchJob = activity.lifecycleScope.launch {
                    delay(350L)
                    runSearch(q)
                }
            }
        })

        dialog.setOnDismissListener {
            searchJob?.cancel()
            stopPreview()
        }
        dialog.setContentView(root)
        dialog.show()
        runSearch("Afrobeats hits")
    }

    private suspend fun queryItunesSongs(term: String): Result<List<StatusSongResult>> = withContext(Dispatchers.IO) {
        runCatching {
            val encoded = URLEncoder.encode(term, "UTF-8")
            val req = Request.Builder()
                .url("https://itunes.apple.com/search?term=$encoded&media=music&limit=20")
                .header("Accept", "application/json")
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("HTTP ${resp.code}")
                val body = resp.body?.string().orEmpty()
                val arr = JSONObject(body).optJSONArray("results") ?: return@runCatching emptyList()
                buildList {
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val preview = obj.optString("previewUrl").trim()
                        val title = obj.optString("trackName").trim()
                        val artist = obj.optString("artistName").trim()
                        if (preview.isBlank() || title.isBlank()) continue
                        val artwork = obj.optString("artworkUrl100").trim()
                            .ifBlank { obj.optString("artworkUrl60").trim() }
                        val durMs = obj.optLong("trackTimeMillis", 30_000L)
                        val trackId = obj.optLong("trackId", i.toLong()).toString()
                        add(
                            StatusSongResult(
                                trackId = trackId,
                                title = title,
                                artist = artist.ifBlank { "Artist" },
                                artworkUrl = artwork,
                                previewUrl = preview,
                                durationMs = durMs
                            )
                        )
                    }
                }
            }
        }
    }

    private fun isNetworkAvailable(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }
}
