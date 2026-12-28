package com.ozara.plus.utils

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import coil.load
import com.example.R
import com.google.android.material.bottomsheet.BottomSheetDialog
import java.io.File

/**
 * Multi-Select Upload Gallery Bottom Sheet with HD Quality toggle (up to 10 items)
 * per UI Spec IMG-20261219-WA3114. Uses zero-permission Photo Picker launch hook
 * alongside app-private recent vault images for Google Play Policy compliance.
 */
object GalleryUploadBottomSheet {

    fun show(
        context: Context,
        onLaunchSystemPicker: (isHd: Boolean) -> Unit,
        onSendSelectedPaths: (paths: List<String>, caption: String, isHd: Boolean) -> Unit
    ) {
        val sheet = BottomSheetDialog(context, R.style.OzaraBottomSheetDialogTheme)
        val density = context.resources.displayMetrics.density
        val selected = linkedSetOf<String>()
        var isHd = true

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(ContextCompat.getColor(context, R.color.ozara_dark_card))
            setPadding((16 * density).toInt(), (12 * density).toInt(), (16 * density).toInt(), (20 * density).toInt())
        }

        // Drag handle 36x4dp
        root.addView(View(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 4 * density
                setColor(ContextCompat.getColor(context, R.color.ozara_border))
            }
            layoutParams = LinearLayout.LayoutParams((36 * density).toInt(), (4 * density).toInt()).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = (12 * density).toInt()
            }
        })

        // Header row: Upload Gallery + HD toggle
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (10 * density).toInt() }
        }
        val titleCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleCol.addView(TextView(context).apply {
            text = "Upload Gallery"
            textSize = 17f
            setTypeface(null, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(context, R.color.ozara_white))
        })
        titleCol.addView(TextView(context).apply {
            text = "Select up to 10 photos or videos"
            textSize = 12f
            setTextColor(ContextCompat.getColor(context, R.color.ozara_blue_light))
        })
        header.addView(titleCol)

        val hdBadge = TextView(context).apply {
            text = "HD"
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            setPadding((8 * density).toInt(), (3 * density).toInt(), (8 * density).toInt(), (3 * density).toInt())
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 8 * density
                setColor(ContextCompat.getColor(context, R.color.ozara_blue_primary))
            }
        }
        val hdSwitch = SwitchCompat(context).apply {
            isChecked = true
            setOnCheckedChangeListener { _, checked ->
                isHd = checked
                hdBadge.alpha = if (checked) 1f else 0.45f
            }
        }
        header.addView(hdBadge)
        header.addView(hdSwitch)
        root.addView(header)

        // Button to open zero-permission Android Photo Picker (Multi-Select up to 10)
        val btnPicker = TextView(context).apply {
            text = "Browse Device Gallery (Up to 10)"
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setBackgroundResource(R.drawable.bg_blue_button_28)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (48 * density).toInt()
            ).apply { bottomMargin = (12 * density).toInt() }
            setOnClickListener {
                sheet.dismiss()
                onLaunchSystemPicker(isHd)
            }
        }
        root.addView(btnPicker)

        // Recent app-private media vault 3-col grid
        val mediaDir = File(context.filesDir, "ozara_media")
        val recents = mediaDir.listFiles()
            ?.filter { f ->
                f.isFile && f.length() > 0L && (
                    f.name.endsWith(".jpg", true) ||
                        f.name.endsWith(".jpeg", true) ||
                        f.name.endsWith(".png", true) ||
                        f.name.endsWith(".webp", true)
                    )
            }
            ?.sortedByDescending { it.lastModified() }
            ?.take(12)
            .orEmpty()

        val selectedCountTv = TextView(context).apply {
            text = "0 selected"
            textSize = 12f
            setTextColor(ContextCompat.getColor(context, R.color.ozara_blue_light))
        }
        val sendBtn = TextView(context).apply {
            text = "Send"
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            alpha = 0.5f
            setBackgroundResource(R.drawable.bg_blue_button_28)
            setPadding((22 * density).toInt(), (10 * density).toInt(), (22 * density).toInt(), (10 * density).toInt())
        }

        if (recents.isEmpty()) {
            root.addView(TextView(context).apply {
                text = "Tap the button above to pick up to 10 photos from your device gallery with HD quality control."
                textSize = 13f
                gravity = Gravity.CENTER
                setTextColor(ContextCompat.getColor(context, R.color.ozara_white_60))
                setPadding(16, 40, 16, 40)
            })
        } else {
            root.addView(TextView(context).apply {
                text = "RECENT IN VAULT"
                textSize = 11f
                setTypeface(null, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(context, R.color.ozara_blue_light))
                setPadding(4, 0, 0, (8 * density).toInt())
            })
            val scroll = ScrollView(context).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    (220 * density).toInt()
                )
            }
            val grid = GridLayout(context).apply { columnCount = 3 }
            val cellSize = ((context.resources.displayMetrics.widthPixels - (52 * density).toInt()) / 3)
                .coerceAtLeast((84 * density).toInt())

            recents.forEach { file ->
                val path = file.absolutePath
                val tile = FrameLayout(context).apply {
                    layoutParams = GridLayout.LayoutParams().apply {
                        width = cellSize
                        height = cellSize
                        val g = (4 * density).toInt()
                        setMargins(g, g, g, g)
                    }
                    setBackgroundColor(ContextCompat.getColor(context, R.color.ozara_black))
                }
                val thumb = ImageView(context).apply {
                    layoutParams = FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    load(file)
                }
                val check = TextView(context).apply {
                    layoutParams = FrameLayout.LayoutParams(
                        (24 * density).toInt(),
                        (24 * density).toInt(),
                        Gravity.TOP or Gravity.END
                    ).apply {
                        val m = (6 * density).toInt()
                        setMargins(m, m, m, m)
                    }
                    gravity = Gravity.CENTER
                    textSize = 12f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(Color.WHITE)
                    visibility = View.GONE
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(ContextCompat.getColor(context, R.color.ozara_blue_primary))
                    }
                    text = "✓"
                }
                tile.addView(thumb)
                tile.addView(check)
                tile.setOnClickListener {
                    if (selected.contains(path)) {
                        selected.remove(path)
                        check.visibility = View.GONE
                        thumb.alpha = 1f
                    } else if (selected.size < 10) {
                        selected.add(path)
                        check.visibility = View.VISIBLE
                        thumb.alpha = 0.7f
                    } else {
                        OzaraUiUtils.showToast(context, "Max 10 photos per send")
                    }
                    selectedCountTv.text = "${selected.size} selected"
                    sendBtn.text = if (selected.isEmpty()) "Send" else "Send (${selected.size})"
                    sendBtn.alpha = if (selected.isEmpty()) 0.5f else 1f
                }
                grid.addView(tile)
            }
            scroll.addView(grid)
            root.addView(scroll)
        }

        val etCaption = EditText(context).apply {
            hint = "Add a caption..."
            setTextColor(Color.WHITE)
            setHintTextColor(ContextCompat.getColor(context, R.color.ozara_white_60))
            setBackgroundResource(R.drawable.bg_input_bar_28)
            setPadding((16 * density).toInt(), (10 * density).toInt(), (16 * density).toInt(), (10 * density).toInt())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (48 * density).toInt()
            ).apply {
                topMargin = (12 * density).toInt()
                bottomMargin = (10 * density).toInt()
            }
            isSingleLine = true
        }
        root.addView(etCaption)

        val footer = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        footer.addView(selectedCountTv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        footer.addView(sendBtn)
        sendBtn.setOnClickListener {
            if (selected.isEmpty()) {
                sheet.dismiss()
                onLaunchSystemPicker(isHd)
            } else {
                val caption = etCaption.text?.toString().orEmpty().trim()
                val hdSuffix = if (isHd) " • HD" else ""
                val finalCap = if (caption.isBlank()) "" else "$caption$hdSuffix"
                sheet.dismiss()
                onSendSelectedPaths(selected.toList(), finalCap, isHd)
            }
        }
        root.addView(footer)

        sheet.setContentView(root)
        sheet.show()
    }
}
