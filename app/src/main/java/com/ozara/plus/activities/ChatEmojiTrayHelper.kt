package com.ozara.plus.activities

import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.example.R
import com.example.databinding.ActivityChatBinding
import com.ozara.plus.models.AnimatedEmojiItem
import com.ozara.plus.models.EmojiCatalog
import com.ozara.plus.telegram.StickerMakerActivity
import com.ozara.plus.utils.OzaraEmojiAnimator
import com.ozara.plus.utils.OzaraRepository
import com.ozara.plus.utils.OzaraUiUtils
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * Controls the rich 3-mode chat tray:
 * 1) Emojis (Recent + 10 curated categories with tap-to-insert & long-press-to-send animated)
 * 2) Stickers (Saved custom stickers + Sticker Maker)
 * 3) Animated ✨ (24 continuous-motion expressive animated emojis)
 */
object ChatEmojiTrayHelper {

    fun buildEmojiKeyboard(
        activity: AppCompatActivity,
        binding: ActivityChatBinding,
        selectedTabIndex: Int,
        onInsertEmoji: (String) -> Unit,
        onSendAnimatedEmoji: (emoji: String, title: String, motionName: String, accentHex: String) -> Unit
    ) {
        val density = activity.resources.displayMetrics.density
        val recentEmojis = EmojiCatalog.getRecentEmojis(activity)
        val allTabs = buildList {
            add("Recent 🕒" to recentEmojis)
            EmojiCatalog.categories.forEach { add(it.title to it.emojis) }
        }
        val safeIdx = selectedTabIndex.coerceIn(0, allTabs.lastIndex)

        binding.emojiTabsRow.removeAllViews()
        allTabs.forEachIndexed { idx, (title, _) ->
            val selected = idx == safeIdx
            val tab = TextView(activity).apply {
                text = title
                textSize = 13f
                gravity = Gravity.CENTER
                minHeight = (48 * density).toInt()
                setPadding((14 * density).toInt(), (8 * density).toInt(), (14 * density).toInt(), (8 * density).toInt())
                setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)
                setTextColor(
                    ContextCompat.getColor(
                        context,
                        if (selected) R.color.ozara_white else R.color.ozara_white_60
                    )
                )
                if (selected) {
                    setBackgroundResource(R.drawable.bg_tv_chip_selected)
                } else {
                    setBackgroundResource(android.R.color.transparent)
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    (36 * density).toInt()
                ).apply {
                    marginEnd = (6 * density).toInt()
                }
                setOnClickListener {
                    buildEmojiKeyboard(activity, binding, idx, onInsertEmoji, onSendAnimatedEmoji)
                }
            }
            binding.emojiTabsRow.addView(tab)
        }

        binding.emojiGrid.removeAllViews()
        binding.emojiGrid.columnCount = 7
        val activeEmojis = allTabs[safeIdx].second
        activeEmojis.forEach { emoji ->
            val btn = TextView(activity).apply {
                text = emoji
                textSize = 26f
                gravity = Gravity.CENTER
                minHeight = (48 * density).toInt()
                setPadding((4 * density).toInt(), (8 * density).toInt(), (4 * density).toInt(), (8 * density).toInt())
                setBackgroundResource(R.drawable.bg_ripple_blue)
                layoutParams = GridLayout.LayoutParams().apply {
                    width = 0
                    columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                }
                setOnClickListener { v ->
                    OzaraEmojiAnimator.playBurstPop(v)
                    EmojiCatalog.recordRecentEmoji(activity, emoji)
                    onInsertEmoji(emoji)
                }
                setOnLongClickListener { v ->
                    OzaraEmojiAnimator.playBurstPop(v)
                    EmojiCatalog.recordRecentEmoji(activity, emoji)
                    val motion = EmojiCatalog.detectMotionStyle(emoji)
                    onSendAnimatedEmoji(emoji, "", motion.name, "#7B2DFF")
                    true
                }
            }
            binding.emojiGrid.addView(btn)
        }
    }

    fun buildStickerTray(
        activity: AppCompatActivity,
        binding: ActivityChatBinding,
        onSendSticker: (label: String, path: String) -> Unit
    ) {
        val density = activity.resources.displayMetrics.density
        binding.emojiGrid.removeAllViews()
        binding.emojiGrid.columnCount = 3
        activity.lifecycleScope.launch {
            val stickers = OzaraRepository.observeStickers(activity).first()
            val createCard = TextView(activity).apply {
                text = "+ Create\nSticker"
                textSize = 13f
                setTypeface(null, Typeface.BOLD)
                gravity = Gravity.CENTER
                minHeight = (88 * density).toInt()
                setTextColor(ContextCompat.getColor(context, R.color.ozara_blue_primary))
                setBackgroundResource(R.drawable.bg_black_white_border_12)
                setPadding(8, (18 * density).toInt(), 8, (18 * density).toInt())
                layoutParams = GridLayout.LayoutParams().apply {
                    width = 0
                    columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                    val m = (4 * density).toInt()
                    setMargins(m, m, m, m)
                }
                setOnClickListener {
                    activity.startActivity(Intent(activity, StickerMakerActivity::class.java))
                }
            }
            binding.emojiGrid.addView(createCard)

            stickers.take(23).forEach { st ->
                val tile = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    setBackgroundResource(R.drawable.bg_dark_card_12)
                    setPadding(
                        (8 * density).toInt(),
                        (10 * density).toInt(),
                        (8 * density).toInt(),
                        (10 * density).toInt()
                    )
                    layoutParams = GridLayout.LayoutParams().apply {
                        width = 0
                        columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                        val m = (4 * density).toInt()
                        setMargins(m, m, m, m)
                    }
                    setOnClickListener {
                        binding.emojiKeyboardPanel.visibility = View.GONE
                        onSendSticker(st.label, st.imagePath)
                    }
                }
                val img = ImageView(activity).apply {
                    layoutParams = LinearLayout.LayoutParams((56 * density).toInt(), (56 * density).toInt())
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    contentDescription = st.label
                    OzaraUiUtils.bindMediaImage(this, st.imagePath)
                }
                val lbl = TextView(activity).apply {
                    text = st.label
                    textSize = 11f
                    maxLines = 1
                    setTextColor(Color.WHITE)
                    setPadding(0, (4 * density).toInt(), 0, 0)
                }
                tile.addView(img)
                tile.addView(lbl)
                binding.emojiGrid.addView(tile)
            }
        }
    }

    fun buildAnimatedEmojiTray(
        activity: AppCompatActivity,
        binding: ActivityChatBinding,
        onSendAnimatedEmoji: (AnimatedEmojiItem) -> Unit
    ) {
        val density = activity.resources.displayMetrics.density
        binding.emojiGrid.removeAllViews()
        binding.emojiGrid.columnCount = 3

        EmojiCatalog.animatedPacks.forEach { pack ->
            val accent = runCatching { Color.parseColor(pack.accentHex) }
                .getOrDefault(Color.parseColor("#7B2DFF"))
            val cardBg = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(
                    Color.argb(56, Color.red(accent), Color.green(accent), Color.blue(accent)),
                    Color.parseColor("#16161E")
                )
            ).apply {
                cornerRadius = 14f * density
                setStroke(
                    (1f * density).toInt().coerceAtLeast(1),
                    Color.argb(120, Color.red(accent), Color.green(accent), Color.blue(accent))
                )
            }

            val card = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                background = cardBg
                minimumHeight = (96 * density).toInt()
                setPadding(
                    (8 * density).toInt(),
                    (12 * density).toInt(),
                    (8 * density).toInt(),
                    (10 * density).toInt()
                )
                layoutParams = GridLayout.LayoutParams().apply {
                    width = 0
                    columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                    val m = (4 * density).toInt()
                    setMargins(m, m, m, m)
                }
                setOnClickListener {
                    EmojiCatalog.recordRecentEmoji(activity, pack.emoji)
                    onSendAnimatedEmoji(pack)
                }
            }

            val emojiTv = TextView(activity).apply {
                text = pack.emoji
                textSize = 34f
                gravity = Gravity.CENTER
                includeFontPadding = false
            }
            val titleTv = TextView(activity).apply {
                text = pack.title
                textSize = 11f
                maxLines = 1
                gravity = Gravity.CENTER
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.WHITE)
                setPadding(0, (6 * density).toInt(), 0, 0)
            }
            card.addView(emojiTv)
            card.addView(titleTv)
            binding.emojiGrid.addView(card)

            OzaraEmojiAnimator.startLoop(emojiTv, pack.emoji, pack.motion)
        }
    }

    fun buildAnimatedExtraJson(title: String, motionName: String, accentHex: String): String {
        return JSONObject().apply {
            put("title", title)
            put("motion", motionName)
            put("accentHex", accentHex)
        }.toString()
    }
}
