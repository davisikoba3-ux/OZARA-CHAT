package com.ozara.plus.telegram

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.example.R
import com.example.databinding.ActivityStickerMakerBinding
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.ozara.plus.database.OzaraDatabase
import com.ozara.plus.database.StickerEntity
import com.ozara.plus.utils.OzaraRepository
import com.ozara.plus.utils.OzaraUiUtils
import kotlinx.coroutines.launch
import java.io.File

class StickerMakerActivity : AppCompatActivity() {

    private lateinit var binding: ActivityStickerMakerBinding
    private var allStickers: List<StickerEntity> = emptyList()
    private var activeTab: String = "STICKER" // EMOJI, STICKER, REACTIONS
    private var showFavsOnly: Boolean = false
    private var searchQuery: String = ""

    private val favPrefs by lazy { getSharedPreferences("ozara_sticker_favs", Context.MODE_PRIVATE) }

    private val builtInEmojis = listOf(
        "😀", "😂", "🔥", "❤️", "👏", "🙌", "😍", "🥳",
        "😎", "🤝", "💯", "⚡", "🎉", "⚽", "🎬", "🎵",
        "🇺🇬", "🌍", "✨", "💬", "📸", "🎙️", "👍", "🙏"
    )

    private val builtInReactions = listOf(
        "GOAL! ⚽🔥" to "Match Day Pack",
        "LIVE NOW 📡" to "Broadcast Pack",
        "100% REAL 💯" to "Kampala Vibes",
        "WATCH TOGETHER 🎬" to "TV Room Pack",
        "GOOD VIBES ✨" to "Daily Pack",
        "ON MY WAY 🚗" to "Quick Replies"
    )

    private val pickStickerImage = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            val pack = binding.etPackName.text?.toString().orEmpty().trim()
            lifecycleScope.launch {
                val res = OzaraRepository.saveManualSticker128(this@StickerMakerActivity, uri, pack)
                res.onSuccess {
                    OzaraUiUtils.showToast(this@StickerMakerActivity, "Sticker saved to ${it.packName}")
                }.onFailure {
                    OzaraUiUtils.showToast(this@StickerMakerActivity, "Could not create sticker")
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityStickerMakerBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.btnStickerBack.setOnClickListener { finish() }
        binding.btnAddStickerFromGallery.setOnClickListener {
            pickStickerImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }

        binding.btnToggleFavourites.setOnClickListener {
            showFavsOnly = !showFavsOnly
            binding.btnToggleFavourites.setBackgroundResource(
                if (showFavsOnly) R.drawable.bg_tv_chip_selected else R.drawable.bg_tv_chip_unselected
            )
            refreshGrid()
        }

        val tabs = listOf(
            binding.tabEmoji to "EMOJI",
            binding.tabSticker to "STICKER",
            binding.tabGif to "REACTIONS"
        )
        tabs.forEach { (view, tag) ->
            view.setOnClickListener {
                activeTab = tag
                tabs.forEach { (tv, k) ->
                    if (k == activeTab) {
                        tv.setBackgroundResource(R.drawable.bg_blue_button_28)
                        tv.setTextColor(Color.WHITE)
                    } else {
                        tv.setBackgroundColor(Color.TRANSPARENT)
                        tv.setTextColor(ContextCompat.getColor(this, R.color.ozara_white_60))
                    }
                }
                refreshGrid()
            }
        }

        binding.etSearchStickers.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                searchQuery = s?.toString().orEmpty().trim().lowercase()
                refreshGrid()
            }
        })

        lifecycleScope.launch {
            OzaraRepository.observeStickers(this@StickerMakerActivity).collect { list ->
                allStickers = list
                if (activeTab == "STICKER") refreshGrid()
            }
        }

        refreshGrid()
    }

    private fun refreshGrid() {
        when (activeTab) {
            "EMOJI" -> bindEmojiGrid()
            "REACTIONS" -> bindReactionsGrid()
            else -> bindStickerGrid()
        }
    }

    private fun isFav(id: String): Boolean = favPrefs.getBoolean(id, false)

    private fun toggleFav(id: String) {
        val next = !isFav(id)
        favPrefs.edit().putBoolean(id, next).apply()
        OzaraUiUtils.showToast(this, if (next) "Added to Favourites" else "Removed from Favourites")
        refreshGrid()
    }

    private fun bindEmojiGrid() {
        binding.rvStickers.layoutManager = GridLayoutManager(this, 4)
        val filtered = builtInEmojis.filter { !showFavsOnly || isFav("em_$it") }
        binding.tvStickersSummary.text = "${filtered.size} emojis • Long-press to favourite"
        binding.tvStickersEmpty.visibility = if (filtered.isEmpty()) View.VISIBLE else View.GONE
        binding.rvStickers.adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
                val tv = TextView(parent.context).apply {
                    textSize = 32f
                    gravity = Gravity.CENTER
                    setPadding(16, 28, 16, 28)
                    setBackgroundResource(R.drawable.bg_dark_card_12)
                    layoutParams = ViewGroup.MarginLayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { setMargins(8, 8, 8, 8) }
                }
                return object : RecyclerView.ViewHolder(tv) {}
            }

            override fun getItemCount() = filtered.size

            override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
                val em = filtered[position]
                val tv = holder.itemView as TextView
                tv.text = em
                tv.setOnClickListener {
                    val cb = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cb.setPrimaryClip(ClipData.newPlainText("emoji", em))
                    OzaraUiUtils.showToast(this@StickerMakerActivity, "Copied $em")
                }
                tv.setOnLongClickListener {
                    toggleFav("em_$em")
                    true
                }
            }
        }
    }

    private fun bindReactionsGrid() {
        binding.rvStickers.layoutManager = GridLayoutManager(this, 2)
        val filtered = builtInReactions.filter { (label, pack) ->
            (searchQuery.isBlank() || label.lowercase().contains(searchQuery) || pack.lowercase().contains(searchQuery)) &&
                (!showFavsOnly || isFav("rx_$label"))
        }
        binding.tvStickersSummary.text = "${filtered.size} GIF reaction cards • Tap to copy"
        binding.tvStickersEmpty.visibility = if (filtered.isEmpty()) View.VISIBLE else View.GONE
        binding.rvStickers.adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
                val col = LinearLayout(parent.context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    setPadding(24, 32, 24, 32)
                    setBackgroundResource(R.drawable.bg_dark_card_12)
                    layoutParams = ViewGroup.MarginLayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { setMargins(10, 10, 10, 10) }
                }
                col.addView(TextView(parent.context).apply {
                    textSize = 16f
                    gravity = Gravity.CENTER
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(Color.WHITE)
                })
                col.addView(TextView(parent.context).apply {
                    textSize = 11f
                    setPadding(0, 8, 0, 0)
                    setTextColor(ContextCompat.getColor(context, R.color.ozara_blue_light))
                })
                return object : RecyclerView.ViewHolder(col) {}
            }

            override fun getItemCount() = filtered.size

            override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
                val (label, pack) = filtered[position]
                val col = holder.itemView as LinearLayout
                (col.getChildAt(0) as TextView).text = label
                (col.getChildAt(1) as TextView).text = if (isFav("rx_$label")) "♥ $pack" else pack
                col.setOnClickListener {
                    val cb = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cb.setPrimaryClip(ClipData.newPlainText("reaction", label))
                    OzaraUiUtils.showToast(this@StickerMakerActivity, "Copied \"$label\"")
                }
                col.setOnLongClickListener {
                    toggleFav("rx_$label")
                    true
                }
            }
        }
    }

    private fun bindStickerGrid() {
        val filtered = allStickers.filter { st ->
            (searchQuery.isBlank() || st.packName.lowercase().contains(searchQuery) || st.label.lowercase().contains(searchQuery)) &&
                (!showFavsOnly || isFav(st.id))
        }
        binding.tvStickersSummary.text = "${filtered.size} stickers • ${allStickers.map { it.packName }.distinct().size} packs on device"
        binding.tvStickersEmpty.visibility = if (filtered.isEmpty()) View.VISIBLE else View.GONE
        binding.rvStickers.layoutManager = GridLayoutManager(this, 2)
        binding.rvStickers.adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
                val col = LinearLayout(parent.context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    setPadding(16, 16, 16, 16)
                    setBackgroundResource(R.drawable.bg_dark_card_12)
                    layoutParams = ViewGroup.MarginLayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { setMargins(8, 8, 8, 8) }
                }
                val sizePx = resources.getDimensionPixelSize(R.dimen._128dp)
                col.addView(ImageView(parent.context).apply {
                    layoutParams = LinearLayout.LayoutParams(sizePx, sizePx)
                    scaleType = ImageView.ScaleType.FIT_CENTER
                })
                col.addView(TextView(parent.context).apply {
                    textSize = 13f
                    setTypeface(null, Typeface.BOLD)
                    setPadding(0, 8, 0, 0)
                    setTextColor(ContextCompat.getColor(context, R.color.ozara_white))
                })
                col.addView(TextView(parent.context).apply {
                    textSize = 11f
                    setTextColor(ContextCompat.getColor(context, R.color.ozara_blue_light))
                })
                return object : RecyclerView.ViewHolder(col) {}
            }

            override fun getItemCount() = filtered.size

            override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
                val st = filtered[position]
                val col = holder.itemView as LinearLayout
                val density = col.resources.displayMetrics.density
                col.background = GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    if (isFav(st.id)) {
                        intArrayOf(
                            Color.parseColor("#2A68FF"),
                            Color.parseColor("#7B2DFF"),
                            Color.parseColor("#FF3B8A")
                        )
                    } else {
                        intArrayOf(Color.parseColor("#16161E"), Color.parseColor("#16161E"))
                    }
                ).apply {
                    cornerRadius = 12 * density
                    setStroke((2 * density).toInt(), Color.WHITE)
                }
                (col.getChildAt(0) as ImageView).load(File(st.imagePath))
                (col.getChildAt(1) as TextView).text = st.packName
                (col.getChildAt(2) as TextView).text = if (isFav(st.id)) "♥ Favourited" else "Tap to preview"
                col.setOnClickListener { showStickerPreviewSheet(st) }
                col.setOnLongClickListener {
                    confirmDeleteSticker(st)
                    true
                }
            }
        }
    }

    private fun showStickerPreviewSheet(st: StickerEntity) {
        val sheet = BottomSheetDialog(this, R.style.OzaraBottomSheetDialogTheme)
        val density = resources.displayMetrics.density
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding((20 * density).toInt(), (20 * density).toInt(), (20 * density).toInt(), (28 * density).toInt())
        }
        val preview = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams((180 * density).toInt(), (180 * density).toInt())
            scaleType = ImageView.ScaleType.FIT_CENTER
            load(File(st.imagePath))
        }
        root.addView(preview)
        root.addView(TextView(this).apply {
            text = st.packName
            textSize = 18f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            setPadding(0, (14 * density).toInt(), 0, (16 * density).toInt())
        })
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        row.addView(TextView(this).apply {
            text = if (isFav(st.id)) "♥ Saved" else "♡ Favourite"
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            setBackgroundResource(R.drawable.bg_blue_button_28)
            setPadding((20 * density).toInt(), (12 * density).toInt(), (20 * density).toInt(), (12 * density).toInt())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = (12 * density).toInt() }
            setOnClickListener {
                toggleFav(st.id)
                sheet.dismiss()
            }
        })
        row.addView(TextView(this).apply {
            text = "Delete"
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(context, R.color.ozara_error_red))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 24 * density
                setColor(ContextCompat.getColor(context, R.color.ozara_dark_card))
                setStroke((1 * density).toInt(), ContextCompat.getColor(context, R.color.ozara_error_red))
            }
            setPadding((20 * density).toInt(), (12 * density).toInt(), (20 * density).toInt(), (12 * density).toInt())
            setOnClickListener {
                sheet.dismiss()
                confirmDeleteSticker(st)
            }
        })
        root.addView(row)
        sheet.setContentView(root)
        sheet.show()
    }

    private fun confirmDeleteSticker(st: StickerEntity) {
        AlertDialog.Builder(this, R.style.OzaraAlertDialogTheme)
            .setTitle("Delete sticker?")
            .setPositiveButton("Delete") { _, _ ->
                lifecycleScope.launch {
                    OzaraDatabase.getInstance(this@StickerMakerActivity).stickerDao().deleteById(st.id)
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}
