package com.ozara.plus.tv

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.hardware.display.DisplayManager
import android.net.Uri
import android.provider.Settings
import android.view.Display
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.example.R
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.ozara.plus.utils.OzaraUiUtils
import com.ozara.plus.utils.TvChannelItem

object TvCastHelper {

    fun getExternalDisplayNames(context: Context): List<String> {
        val dm = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager ?: return emptyList()
        return dm.displays
            .filter { it.displayId != Display.DEFAULT_DISPLAY }
            .map { it.name.ifBlank { "External Display #${it.displayId}" } }
    }

    fun showCastSheet(
        activity: Activity,
        channel: TvChannelItem,
        onEnterPip: (() -> Unit)? = null
    ) {
        val sheet = BottomSheetDialog(activity, R.style.OzaraBottomSheetDialogTheme)
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(44, 36, 44, 48)
        }

        val header = TextView(activity).apply {
            text = "Cast \"${channel.name}\""
            textSize = 18f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(ContextCompat.getColor(context, R.color.ozara_white))
            setPadding(0, 0, 0, 8)
        }
        root.addView(header)

        val externalDisplays = getExternalDisplayNames(activity)
        val statusText = if (externalDisplays.isNotEmpty()) {
            "Connected TV / Display: ${externalDisplays.joinToString(", ")}"
        } else {
            "Select a Smart TV, Chromecast / Wireless Display, or external player"
        }
        val subtitle = TextView(activity).apply {
            text = statusText
            textSize = 13f
            setTextColor(ContextCompat.getColor(context, R.color.ozara_blue_light))
            setPadding(0, 0, 0, 24)
        }
        root.addView(subtitle)

        val options = mutableListOf<Pair<String, () -> Unit>>()

        options += "Wireless Display & Cast Settings (Smart TV / Chromecast)" to {
            val castIntent = Intent(Settings.ACTION_CAST_SETTINGS)
            val fallback = Intent(Settings.ACTION_DISPLAY_SETTINGS)
            runCatching {
                activity.startActivity(castIntent)
            }.onFailure {
                runCatching { activity.startActivity(fallback) }
                    .onFailure { OzaraUiUtils.showToast(activity, "Open system Display/Cast settings to connect") }
            }
        }

        val playableUrl = channel.streamUrl.ifBlank { channel.embedUrl }
        if (playableUrl.isNotBlank()) {
            options += "Cast / Play on Smart TV or DLNA App" to {
                val mime = if (channel.isRadioAudioOnly) "audio/*" else "video/*"
                val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(Uri.parse(playableUrl), mime)
                }
                val chooser = Intent.createChooser(viewIntent, "Cast ${channel.name} to...")
                runCatching {
                    activity.startActivity(chooser)
                }.onFailure {
                    // Try generic browser/VIEW without MIME filter
                    runCatching {
                        activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(playableUrl)))
                    }.onFailure {
                        OzaraUiUtils.showToast(activity, "No external TV/Cast player found on device")
                    }
                }
            }
        }

        if (onEnterPip != null) {
            options += "Picture-in-Picture Floating Player" to {
                onEnterPip()
            }
        } else {
            options += "Open in Floating PiP Player" to {
                activity.startActivity(Intent(activity, TvPlayerActivity::class.java).apply {
                    putExtra(TvPlayerActivity.EXTRA_CHANNEL_ID, channel.id)
                    putExtra(TvPlayerActivity.EXTRA_START_PIP, true)
                })
            }
        }

        options += "Share Channel Stream Link" to {
            val shareText = "Watch ${channel.name} (${channel.displayCategory}) on OZARA+ TV:\n${playableUrl}"
            activity.startActivity(
                Intent.createChooser(
                    Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, shareText)
                    },
                    "Share ${channel.name}"
                )
            )
        }

        options.forEach { (label, action) ->
            val card = TextView(activity).apply {
                text = label
                textSize = 15f
                setTextColor(ContextCompat.getColor(context, R.color.ozara_white))
                setBackgroundResource(R.drawable.bg_dark_card_12)
                setPadding(32, 28, 32, 28)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = 16 }
                setOnClickListener {
                    sheet.dismiss()
                    action()
                }
            }
            root.addView(card)
        }

        sheet.setContentView(root)
        sheet.show()
    }
}
