package com.ozara.plus.utils

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import coil.load
import com.example.R
import com.google.android.material.bottomsheet.BottomSheetDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream

data class ChatWallpaperOption(
    val key: String,
    val label: String,
    val drawableRes: Int? = null,
    val solidColor: Int? = null
)

data class BubbleAccentOption(
    val key: String,
    val label: String,
    val colorInt: Int
)

data class ResolvedChatWallpaper(
    val key: String,
    val dimPercent: Int,
    val bubbleAccentKey: String,
    val isPerChat: Boolean
)

object ChatWallpaperStore {

    private const val PREFS = "ozara_chat_appearance"
    private const val KEY_GLOBAL_WP = "global_wp_key"
    private const val KEY_GLOBAL_DIM = "global_wp_dim"
    private const val KEY_GLOBAL_ACCENT = "global_accent"
    private const val KEY_QUICK_REPLIES = "quick_replies_json"

    const val DEFAULT_WP_KEY = "WA_DOODLE_DARK"

    private val legacyKeys = setOf(
        "wp_dark_doodle",
        "wp_cyber_hoodie",
        "wp_crimson_ninja",
        "wp_emerald_mage",
        "wp_night_squad",
        "wp_street_orange",
        "MIDNIGHT_BLUE"
    )

    val bundledOptions: List<ChatWallpaperOption> = listOf(
        ChatWallpaperOption("WA_DOODLE_DARK", "WhatsApp Dark", drawableRes = R.drawable.wp_wa_doodle_dark),
        ChatWallpaperOption("BLACK", "AMOLED Black", solidColor = Color.parseColor("#000000")),
        ChatWallpaperOption("WA_SLATE", "Dark Slate", solidColor = Color.parseColor("#0B141A")),
        ChatWallpaperOption("WA_OBSIDIAN_TEAL", "Obsidian Teal", drawableRes = R.drawable.wp_wa_obsidian_teal),
        ChatWallpaperOption("WA_MIDNIGHT_NAVY", "Midnight Navy", drawableRes = R.drawable.wp_wa_midnight_navy),
        ChatWallpaperOption("WA_EMERALD_NIGHT", "Emerald Night", drawableRes = R.drawable.wp_wa_emerald_night),
        ChatWallpaperOption("WA_CARBON_BLACK", "Carbon Grid", drawableRes = R.drawable.wp_wa_carbon_black),
        ChatWallpaperOption("WA_DEEP_PLUM", "Deep Plum", drawableRes = R.drawable.wp_wa_deep_plum)
    )

    val bubbleAccents: List<BubbleAccentOption> = listOf(
        BubbleAccentOption("BLUE", "OZARA+ Gradient", Color.parseColor("#2196F3")),
        BubbleAccentOption("WA_TEAL", "WhatsApp Dark", Color.parseColor("#005C4B")),
        BubbleAccentOption("DEEP_BLUE", "Royal Blue", Color.parseColor("#1D4ED8")),
        BubbleAccentOption("PURPLE", "Indigo Glow", Color.parseColor("#6D28D9")),
        BubbleAccentOption("SLATE", "Carbon Slate", Color.parseColor("#24313A"))
    )

    private val defaultQuickReplies = listOf(
        "On my way!",
        "Call you back in a few minutes.",
        "Got it, thanks!",
        "Tuning into OZARA+ TV right now.",
        "Send me the link when you can."
    )

    fun normalizeKey(rawKey: String?): String {
        val k = rawKey?.trim().orEmpty()
        if (k.isBlank()) return DEFAULT_WP_KEY
        if (k.startsWith("file:")) return k
        if (k in legacyKeys) return DEFAULT_WP_KEY
        return if (bundledOptions.any { it.key == k }) k else DEFAULT_WP_KEY
    }

    fun resolve(context: Context, chatId: String): ResolvedChatWallpaper {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val rawPerChat = if (chatId.isNotBlank()) prefs.getString("chat_wp_$chatId", null) else null
        val rawGlobal = prefs.getString(KEY_GLOBAL_WP, DEFAULT_WP_KEY)
        val wpKey = normalizeKey(rawPerChat ?: rawGlobal)
        val defaultDim = when {
            wpKey.startsWith("file:") -> 45
            else -> 0
        }
        val dim = if (chatId.isNotBlank() && prefs.contains("chat_dim_$chatId")) {
            prefs.getInt("chat_dim_$chatId", defaultDim)
        } else {
            prefs.getInt(KEY_GLOBAL_DIM, defaultDim)
        }
        val accent = (if (chatId.isNotBlank()) prefs.getString("chat_acc_$chatId", null) else null)
            ?: prefs.getString(KEY_GLOBAL_ACCENT, "BLUE")
            ?: "BLUE"
        val validAccent = if (bubbleAccents.any { it.key == accent }) accent else "BLUE"
        return ResolvedChatWallpaper(
            key = wpKey,
            dimPercent = dim.coerceIn(0, 90),
            bubbleAccentKey = validAccent,
            isPerChat = rawPerChat != null
        )
    }

    fun applyToAll(context: Context, chatId: String, wpKey: String, dimPercent: Int, accentKey: String) {
        val cleanKey = normalizeKey(wpKey)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_GLOBAL_WP, cleanKey)
            .putInt(KEY_GLOBAL_DIM, dimPercent.coerceIn(0, 90))
            .putString(KEY_GLOBAL_ACCENT, accentKey)
            .apply {
                if (chatId.isNotBlank()) {
                    remove("chat_wp_$chatId")
                    remove("chat_dim_$chatId")
                    remove("chat_acc_$chatId")
                }
            }
            .apply()
    }

    fun applyToChat(context: Context, chatId: String, wpKey: String, dimPercent: Int, accentKey: String) {
        val cleanKey = normalizeKey(wpKey)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("chat_wp_$chatId", cleanKey)
            .putInt("chat_dim_$chatId", dimPercent.coerceIn(0, 90))
            .putString("chat_acc_$chatId", accentKey)
            .apply()
    }

    fun resetToDefault(context: Context, chatId: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_GLOBAL_WP, DEFAULT_WP_KEY)
            .putInt(KEY_GLOBAL_DIM, 0)
            .putString(KEY_GLOBAL_ACCENT, "BLUE")
            .apply {
                if (chatId.isNotBlank()) {
                    remove("chat_wp_$chatId")
                    remove("chat_dim_$chatId")
                    remove("chat_acc_$chatId")
                }
            }
            .apply()
    }

    fun accentColor(key: String): Int {
        return bubbleAccents.firstOrNull { it.key == key }?.colorInt ?: Color.parseColor("#2196F3")
    }

    fun bindWallpaper(imageView: ImageView, dimView: View, resolved: ResolvedChatWallpaper) {
        val cleanKey = normalizeKey(resolved.key)
        val option = bundledOptions.firstOrNull { it.key == cleanKey }
        when {
            option?.drawableRes != null -> {
                imageView.setImageResource(option.drawableRes)
                imageView.setBackgroundColor(Color.parseColor("#0B141A"))
                imageView.scaleType = ImageView.ScaleType.CENTER_CROP
            }
            option?.solidColor != null -> {
                imageView.setImageDrawable(null)
                imageView.setBackgroundColor(option.solidColor)
            }
            cleanKey.startsWith("file:") -> {
                val f = File(cleanKey.removePrefix("file:"))
                if (f.exists()) {
                    // Use Coil downsampling to prevent OutOfMemoryError on Android 7 devices
                    imageView.load(f) {
                        size(1080, 1920)
                        allowHardware(false)
                        error(R.drawable.wp_wa_doodle_dark)
                    }
                    imageView.scaleType = ImageView.ScaleType.CENTER_CROP
                } else {
                    imageView.setImageResource(R.drawable.wp_wa_doodle_dark)
                    imageView.scaleType = ImageView.ScaleType.CENTER_CROP
                }
            }
            else -> {
                imageView.setImageResource(R.drawable.wp_wa_doodle_dark)
                imageView.scaleType = ImageView.ScaleType.CENTER_CROP
            }
        }
        val alpha = ((resolved.dimPercent.coerceIn(0, 90) / 100f) * 255).toInt()
        dimView.setBackgroundColor(Color.argb(alpha, 0, 0, 0))
    }

    private const val MAX_WALLPAPER_W = 1080
    private const val MAX_WALLPAPER_H = 1920
    private const val MAX_WALLPAPER_BYTES = 500 * 1024

    suspend fun saveCustomWallpaper(context: Context, uri: Uri): Result<String> = withContext(Dispatchers.IO) {
        val tempFile = File(context.cacheDir, "wp_src_${System.currentTimeMillis()}.tmp")
        var decodedBitmap: Bitmap? = null
        var scaledBitmap: Bitmap? = null
        try {
            runCatching {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(tempFile).use { fos -> input.copyTo(fos) }
                } ?: error("Cannot read selected image")

                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(tempFile.absolutePath, bounds)
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                    error("Unsupported or corrupted image")
                }

                var sampleSize = 1
                while (
                    (bounds.outWidth / sampleSize) > MAX_WALLPAPER_W * 2 ||
                    (bounds.outHeight / sampleSize) > MAX_WALLPAPER_H * 2
                ) {
                    sampleSize *= 2
                }

                val decodeOpts = BitmapFactory.Options().apply {
                    inSampleSize = sampleSize
                    inPreferredConfig = Bitmap.Config.RGB_565
                }
                decodedBitmap = BitmapFactory.decodeFile(tempFile.absolutePath, decodeOpts)
                    ?: error("Could not decode image")

                val bmp = decodedBitmap!!
                val ratio = minOf(
                    MAX_WALLPAPER_W.toFloat() / bmp.width.coerceAtLeast(1),
                    MAX_WALLPAPER_H.toFloat() / bmp.height.coerceAtLeast(1),
                    1f
                )
                val finalBmp = if (ratio < 1f) {
                    val targetW = (bmp.width * ratio).toInt().coerceAtLeast(1)
                    val targetH = (bmp.height * ratio).toInt().coerceAtLeast(1)
                    Bitmap.createScaledBitmap(bmp, targetW, targetH, true).also {
                        scaledBitmap = it
                    }
                } else {
                    bmp
                }

                val dir = File(context.filesDir, "wallpapers").apply { mkdirs() }
                val out = File(dir, "wp_custom_${System.currentTimeMillis()}.jpg")
                compressBitmapToJpgMax500Kb(finalBmp, out)
                "file:${out.absolutePath}"
            }
        } finally {
            runCatching {
                if (scaledBitmap != null && scaledBitmap !== decodedBitmap) {
                    scaledBitmap?.recycle()
                }
                decodedBitmap?.recycle()
            }
            runCatching { tempFile.delete() }
        }
    }

    fun compressBitmapToJpgMax500Kb(bitmap: Bitmap, outFile: File) {
        val baos = ByteArrayOutputStream()
        val qualities = intArrayOf(90, 80, 70, 55, 45, 35)
        for (q in qualities) {
            baos.reset()
            bitmap.compress(Bitmap.CompressFormat.JPEG, q, baos)
            if (baos.size() <= MAX_WALLPAPER_BYTES || q == qualities.last()) {
                break
            }
        }
        FileOutputStream(outFile).use { fos ->
            fos.write(baos.toByteArray())
            fos.flush()
        }
    }

    /**
     * Reusable WhatsApp-style dark wallpaper picker sheet with live mini-chat preview.
     */
    fun showWallpaperPickerSheet(
        activity: AppCompatActivity,
        chatId: String,
        isGlobalOnly: Boolean = false,
        onLivePreview: ((ResolvedChatWallpaper) -> Unit)? = null,
        onPickCustomPhoto: (((String) -> Unit) -> Unit)? = null,
        onFinished: (() -> Unit)? = null
    ) {
        val dp = activity.resources.displayMetrics.density
        val current = resolve(activity, chatId)
        var draftKey = current.key
        var draftDim = current.dimPercent
        var draftAccent = current.bubbleAccentKey

        val sheet = BottomSheetDialog(activity, R.style.OzaraBottomSheetDialogTheme)
        val scroll = ScrollView(activity)
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((16 * dp).toInt(), (16 * dp).toInt(), (16 * dp).toInt(), (24 * dp).toInt())
        }

        // Drag handle pill
        val handle = View(activity).apply {
            background = GradientDrawable().apply {
                cornerRadius = 4 * dp
                setColor(Color.parseColor("#404854"))
            }
            layoutParams = LinearLayout.LayoutParams((40 * dp).toInt(), (4 * dp).toInt()).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = (14 * dp).toInt()
            }
        }
        root.addView(handle)

        root.addView(TextView(activity).apply {
            text = "Chat Wallpaper & Style"
            textSize = 17f
            setTypeface(null, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(context, R.color.ozara_white))
        })
        root.addView(TextView(activity).apply {
            text = "WhatsApp-style live preview. Tap a theme or pick your own photo."
            textSize = 12f
            setTextColor(ContextCompat.getColor(context, R.color.ozara_text_grey))
            setPadding(0, (2 * dp).toInt(), 0, (12 * dp).toInt())
        })

        // Live WhatsApp-style mini-chat preview box
        val previewFrame = FrameLayout(activity).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (148 * dp).toInt()
            ).apply { bottomMargin = (14 * dp).toInt() }
            clipToOutline = true
            background = GradientDrawable().apply {
                cornerRadius = 18 * dp
                setStroke((1 * dp).toInt(), Color.parseColor("#2A323D"))
                setColor(Color.parseColor("#0B141A"))
            }
        }
        val previewWp = ImageView(activity).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            scaleType = ImageView.ScaleType.CENTER_CROP
        }
        val previewDim = View(activity).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        val previewBubbles = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((14 * dp).toInt(), (12 * dp).toInt(), (14 * dp).toInt(), (12 * dp).toInt())
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        val incomingBubble = TextView(activity).apply {
            text = "Hey! This wallpaper looks so clean 😍"
            textSize = 12f
            setTextColor(Color.WHITE)
            setBackgroundResource(R.drawable.bg_bubble_other)
            setPadding((12 * dp).toInt(), (8 * dp).toInt(), (12 * dp).toInt(), (8 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                gravity = Gravity.START
                bottomMargin = (8 * dp).toInt()
                marginEnd = (40 * dp).toInt()
            }
        }
        val outgoingWrap = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((12 * dp).toInt(), (8 * dp).toInt(), (10 * dp).toInt(), (8 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                gravity = Gravity.END
                marginStart = (40 * dp).toInt()
            }
        }
        val outgoingText = TextView(activity).apply {
            text = "WhatsApp dark mode + OZARA+ ✓✓"
            textSize = 12f
            setTextColor(Color.WHITE)
        }
        outgoingWrap.addView(outgoingText)
        val outgoingTick = ImageView(activity).apply {
            setImageResource(R.drawable.ic_tick_double_blue_14)
            contentDescription = "Read"
            layoutParams = LinearLayout.LayoutParams((14 * dp).toInt(), (14 * dp).toInt()).apply {
                marginStart = (4 * dp).toInt()
            }
        }
        outgoingText.text = "Clean dark mode on OZARA+!"
        outgoingWrap.addView(outgoingTick)
        previewBubbles.addView(incomingBubble)
        previewBubbles.addView(outgoingWrap)
        previewFrame.addView(previewWp)
        previewFrame.addView(previewDim)
        previewFrame.addView(previewBubbles)
        root.addView(previewFrame)

        // 4-column lightweight swatch/vector grid
        val wpGrid = GridLayout(activity).apply {
            columnCount = 4
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        val tileBorders = mutableMapOf<String, View>()

        fun refreshPreview() {
            val preview = ResolvedChatWallpaper(draftKey, draftDim, draftAccent, !isGlobalOnly)
            bindWallpaper(previewWp, previewDim, preview)
            onLivePreview?.invoke(preview)

            val accentInt = accentColor(draftAccent)
            if (draftAccent == "BLUE") {
                outgoingWrap.setBackgroundResource(R.drawable.bg_bubble_mine)
            } else {
                val bg = ContextCompat.getDrawable(activity, R.drawable.bg_bubble_mine)?.mutate()
                if (bg is GradientDrawable) {
                    bg.setColor(accentInt)
                    outgoingWrap.background = bg
                } else {
                    outgoingWrap.background = GradientDrawable().apply {
                        cornerRadius = 12 * dp
                        setColor(accentInt)
                    }
                }
            }

            tileBorders.forEach { (k, v) ->
                val selected = k == draftKey
                v.background = GradientDrawable().apply {
                    cornerRadius = 12 * dp
                    setStroke(
                        if (selected) (2.5f * dp).toInt() else (1 * dp).toInt(),
                        if (selected) Color.parseColor("#53BDEB") else Color.parseColor("#252B34")
                    )
                    setColor(Color.TRANSPARENT)
                }
            }
        }

        bundledOptions.forEach { opt ->
            val card = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding((4 * dp).toInt(), (4 * dp).toInt(), (4 * dp).toInt(), (8 * dp).toInt())
                layoutParams = GridLayout.LayoutParams().apply {
                    width = 0
                    columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                }
                setOnClickListener {
                    draftKey = opt.key
                    refreshPreview()
                }
            }
            val thumbWrap = FrameLayout(activity).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    (78 * dp).toInt()
                )
            }
            val thumb = ImageView(activity).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
                if (opt.drawableRes != null) {
                    setImageResource(opt.drawableRes)
                } else if (opt.solidColor != null) {
                    setBackgroundColor(opt.solidColor)
                }
            }
            val borderOverlay = View(activity).apply {
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            }
            tileBorders[opt.key] = borderOverlay
            thumbWrap.addView(thumb)
            thumbWrap.addView(borderOverlay)

            val caption = TextView(activity).apply {
                text = opt.label
                textSize = 10f
                maxLines = 1
                gravity = Gravity.CENTER
                setTextColor(ContextCompat.getColor(context, R.color.ozara_white))
                setPadding(0, (4 * dp).toInt(), 0, 0)
            }
            card.addView(thumbWrap)
            card.addView(caption)
            wpGrid.addView(card)
        }
        root.addView(wpGrid)

        // Photo Picker + Reset row
        val utilRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = (10 * dp).toInt() }
        }
        if (onPickCustomPhoto != null) {
            utilRow.addView(TextView(activity).apply {
                text = "+ Custom Photo"
                textSize = 13f
                gravity = Gravity.CENTER
                setTypeface(null, Typeface.BOLD)
                minimumHeight = (48 * dp).toInt()
                setTextColor(ContextCompat.getColor(context, R.color.ozara_white))
                setBackgroundResource(R.drawable.bg_dark_card_16)
                setPadding((12 * dp).toInt(), 0, (12 * dp).toInt(), 0)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = (8 * dp).toInt()
                }
                setOnClickListener {
                    onPickCustomPhoto.invoke { savedKey ->
                        draftKey = savedKey
                        draftDim = draftDim.coerceAtLeast(35)
                        refreshPreview()
                    }
                }
            })
        }
        utilRow.addView(TextView(activity).apply {
            text = "Reset Default"
            textSize = 13f
            gravity = Gravity.CENTER
            setTypeface(null, Typeface.BOLD)
            minimumHeight = (48 * dp).toInt()
            setTextColor(ContextCompat.getColor(context, R.color.ozara_cyan_accent))
            setBackgroundResource(R.drawable.bg_black_white_border_12)
            setPadding((12 * dp).toInt(), 0, (12 * dp).toInt(), 0)
            layoutParams = LinearLayout.LayoutParams(
                if (onPickCustomPhoto != null) 0 else LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                if (onPickCustomPhoto != null) 1f else 0f
            )
            setOnClickListener {
                draftKey = DEFAULT_WP_KEY
                draftDim = 0
                draftAccent = "BLUE"
                resetToDefault(activity, chatId)
                refreshPreview()
                OzaraUiUtils.showToast(activity, "Wallpaper reset to WhatsApp Dark")
            }
        })
        root.addView(utilRow)

        // Dimming Slider
        val dimLabel = TextView(activity).apply {
            text = "Wallpaper Dimming: $draftDim%"
            textSize = 12f
            setTextColor(ContextCompat.getColor(context, R.color.ozara_text_grey))
            setPadding(0, (14 * dp).toInt(), 0, (4 * dp).toInt())
        }
        root.addView(dimLabel)

        val seekDim = SeekBar(activity).apply {
            max = 90
            progress = draftDim
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    draftDim = progress
                    dimLabel.text = "Wallpaper Dimming: $draftDim%"
                    refreshPreview()
                }
                override fun onStartTrackingTouch(sb: SeekBar?) = Unit
                override fun onStopTrackingTouch(sb: SeekBar?) = Unit
            })
        }
        root.addView(seekDim)

        // Bubble Accent Pills
        root.addView(TextView(activity).apply {
            text = "Outgoing Bubble Style"
            textSize = 12f
            setTextColor(ContextCompat.getColor(context, R.color.ozara_text_grey))
            setPadding(0, (12 * dp).toInt(), 0, (8 * dp).toInt())
        })
        val accentScroll = HorizontalScrollView(activity).apply { isHorizontalScrollBarEnabled = false }
        val accentRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        val accentViews = mutableMapOf<String, TextView>()
        fun styleAccents() {
            accentViews.forEach { (k, tv) ->
                val colorInt = accentColor(k)
                tv.background = GradientDrawable().apply {
                    cornerRadius = 24 * dp
                    setColor(colorInt)
                    setStroke(if (k == draftAccent) (2 * dp).toInt() else 0, Color.WHITE)
                }
            }
        }
        bubbleAccents.forEach { acc ->
            val chip = TextView(activity).apply {
                text = acc.label
                textSize = 12f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                minimumHeight = (40 * dp).toInt()
                setPadding((14 * dp).toInt(), (8 * dp).toInt(), (14 * dp).toInt(), (8 * dp).toInt())
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = (8 * dp).toInt() }
                setOnClickListener {
                    draftAccent = acc.key
                    styleAccents()
                    refreshPreview()
                }
            }
            accentViews[acc.key] = chip
            accentRow.addView(chip)
        }
        accentScroll.addView(accentRow)
        root.addView(accentScroll)
        styleAccents()

        // Apply Buttons
        val btnRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, (18 * dp).toInt(), 0, 0)
        }
        if (!isGlobalOnly && chatId.isNotBlank()) {
            btnRow.addView(TextView(activity).apply {
                text = "This Chat"
                textSize = 13f
                gravity = Gravity.CENTER
                minimumHeight = (48 * dp).toInt()
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.WHITE)
                setBackgroundResource(R.drawable.bg_blue_button_20)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = (6 * dp).toInt()
                }
                setOnClickListener {
                    applyToChat(activity, chatId, draftKey, draftDim, draftAccent)
                    OzaraUiUtils.showToast(activity, "Wallpaper set for this chat")
                    sheet.dismiss()
                }
            })
        }
        btnRow.addView(TextView(activity).apply {
            text = if (isGlobalOnly) "Apply to All Chats" else "All Chats"
            textSize = 13f
            gravity = Gravity.CENTER
            minimumHeight = (48 * dp).toInt()
            setTypeface(null, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(context, R.color.ozara_white))
            setBackgroundResource(if (isGlobalOnly) R.drawable.bg_blue_button_20 else R.drawable.bg_dark_card_16)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (!isGlobalOnly && chatId.isNotBlank()) marginStart = (6 * dp).toInt()
            }
            setOnClickListener {
                applyToAll(activity, chatId, draftKey, draftDim, draftAccent)
                OzaraUiUtils.showToast(activity, "Wallpaper applied to all chats")
                sheet.dismiss()
            }
        })
        root.addView(btnRow)

        refreshPreview()
        scroll.addView(root)
        sheet.setContentView(scroll)
        sheet.setOnDismissListener { onFinished?.invoke() }
        sheet.show()
    }

    fun getQuickReplies(context: Context): List<String> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_QUICK_REPLIES, null)
        if (raw.isNullOrBlank()) return defaultQuickReplies
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }
                .ifEmpty { defaultQuickReplies }
        }.getOrDefault(defaultQuickReplies)
    }

    fun addQuickReply(context: Context, text: String) {
        val clean = text.trim()
        if (clean.isBlank()) return
        val next = (listOf(clean) + getQuickReplies(context)).distinct().take(12)
        val arr = JSONArray()
        next.forEach { arr.put(it) }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_QUICK_REPLIES, arr.toString())
            .apply()
    }
}
