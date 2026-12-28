package com.ozara.plus.utils

import android.content.Context
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import coil.load
import com.example.R
import java.io.File

object OzaraUiUtils {

    /**
     * Resolves system/channel emblems without substituting fake stock portraits for real human users.
     */
    fun resolveDefaultAvatarRes(displayName: String): Int {
        val key = displayName.trim().lowercase()
        return when {
            key == "saved messages" -> R.drawable.emblem_saved_messages
            key == "ozara+" || key == "ozara official" -> R.drawable.emblem_ozara_official
            key.contains("kampala") || key.contains("community") -> R.drawable.emblem_community_group
            else -> 0
        }
    }

    /**
     * Resolves a rich TV/Radio station artwork or photographic thumbnail
     * replacing plain letter monogram boxes (KT, TN, RT).
     */
    fun resolveTvArtworkRes(channelName: String, isRadio: Boolean, categoryLabel: String): Int {
        val name = channelName.trim().lowercase()
        val cat = categoryLabel.trim().lowercase()
        return when {
            name.contains("kbs") || name.contains("mutv") || cat.contains("sport") -> R.drawable.img_tv_broadcast_thumb
            name.contains("rest") || name.contains("concert") || name.contains("stage") -> R.drawable.img_live_stage
            isRadio || cat.contains("radio") -> R.drawable.emblem_tv_radio
            cat.contains("music") || cat.contains("faith") || cat.contains("gospel") -> R.drawable.emblem_tv_music
            cat.contains("news") || name.contains("tv net") -> R.drawable.emblem_tv_news
            cat.contains("kid") || cat.contains("anime") || cat.contains("ent") -> R.drawable.emblem_tv_ent
            else -> R.drawable.emblem_tv_broadcast
        }
    }

    fun bindAvatar(
        imageView: ImageView,
        initialView: TextView,
        displayName: String,
        urlOrPath: String?
    ) {
        val initial = displayName.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "O"
        initialView.text = initial
        val clean = urlOrPath?.trim().orEmpty()
        val defaultRes = if (clean.isBlank()) resolveDefaultAvatarRes(displayName) else 0
        if (clean.isBlank() && defaultRes == 0) {
            imageView.visibility = View.GONE
            initialView.visibility = View.VISIBLE
            return
        }
        imageView.visibility = View.VISIBLE
        initialView.visibility = View.GONE
        val model: Any = when {
            clean.isBlank() && defaultRes != 0 -> defaultRes
            clean.startsWith("res:") -> {
                val resId = resolveDrawable(imageView.context, clean.removePrefix("res:"))
                if (resId != 0) resId else R.drawable.emblem_ozara_official
            }
            clean.startsWith("/") -> File(clean)
            else -> clean
        }
        imageView.load(model) {
            crossfade(true)
            error(if (defaultRes != 0) defaultRes else R.drawable.emblem_ozara_official)
        }
    }

    fun bindMediaImage(imageView: ImageView, pathOrRes: String?) {
        val clean = pathOrRes?.trim().orEmpty()
        if (clean.isBlank()) {
            imageView.setImageResource(R.drawable.img_tv_broadcast_thumb)
            return
        }
        val model: Any = when {
            clean.startsWith("res:") -> {
                val resId = resolveDrawable(imageView.context, clean.removePrefix("res:"))
                if (resId != 0) resId else R.drawable.img_tv_broadcast_thumb
            }
            clean.startsWith("/") -> File(clean)
            else -> clean
        }
        imageView.load(model) {
            crossfade(true)
            error(R.drawable.img_tv_broadcast_thumb)
        }
    }

    fun resolveDrawable(context: Context, key: String): Int {
        return when (key) {
            "img_live_stage" -> R.drawable.img_live_stage
            "img_profile_banner" -> R.drawable.img_profile_banner
            "img_tv_broadcast_thumb" -> R.drawable.img_tv_broadcast_thumb
            "avatar_sarah" -> R.drawable.avatar_sarah
            "avatar_aarav" -> R.drawable.avatar_aarav
            "avatar_daniel" -> R.drawable.avatar_daniel
            "avatar_emma" -> R.drawable.avatar_emma
            "avatar_grace" -> R.drawable.avatar_grace
            "emblem_ozara_official" -> R.drawable.emblem_ozara_official
            "emblem_saved_messages" -> R.drawable.emblem_saved_messages
            "emblem_tech_daily" -> R.drawable.emblem_tech_daily
            "emblem_tools_hacks" -> R.drawable.emblem_tools_hacks
            "emblem_dnet_updates" -> R.drawable.emblem_dnet_updates
            "emblem_community_group" -> R.drawable.emblem_community_group
            "ic_ozara_o_plus_logo" -> R.drawable.ic_ozara_o_plus_logo
            else -> context.resources.getIdentifier(key, "drawable", context.packageName)
        }
    }

    fun bindBlueTick(imageView: ImageView?, isVerified: Boolean) {
        if (imageView == null) return
        if (isVerified) {
            imageView.setImageResource(R.drawable.ic_bluetick_verified_16)
            imageView.clearColorFilter()
            imageView.visibility = View.VISIBLE
        } else {
            imageView.visibility = View.GONE
        }
    }

    fun showToast(context: Context, text: String) {
        Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
    }
}
