package com.ozara.plus.utils

import android.animation.ObjectAnimator
import android.view.View
import android.view.animation.LinearInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.ImageView
import com.example.R
import java.util.concurrent.ConcurrentHashMap

/**
 * Renders WhatsApp iPhone-style delivery ticks with smooth animated transitions:
 * - SENDING / CLOCK: spinning 12dp grey clock
 * - SENT_SINGLE: single grey tick (#A0A0A0)
 * - DELIVERED: double grey ticks (#A0A0A0) sliding in
 * - READ: double blue ticks (#53BDEB) fading in with spring bounce 0.6 -> 1.2 -> 1.0 + 80ms pop
 * - FAILED: red exclamation icon (#FF3B4E)
 */
object OzaraTickAnimator {

    private val lastStateByMessageId = ConcurrentHashMap<String, String>()
    private val bounceInterp = OvershootInterpolator(2.0f)

    fun bindTick(
        imageView: ImageView,
        messageId: String,
        rawState: String,
        readReceiptsEnabled: Boolean = true,
        playSoundOnUpgrade: Boolean = false
    ) {
        val state = if (!readReceiptsEnabled && rawState == "READ") "DELIVERED" else rawState
        val prevState = lastStateByMessageId.put(messageId, state)

        imageView.visibility = View.VISIBLE
        imageView.clearColorFilter()
        (imageView.getTag(R.id.imgDeliveryTick) as? ObjectAnimator)?.cancel()
        imageView.rotation = 0f

        when (state) {
            "SENDING", "CLOCK" -> {
                imageView.setImageResource(R.drawable.ic_tick_clock_12)
                imageView.contentDescription = "Sending"
                val spin = ObjectAnimator.ofFloat(imageView, View.ROTATION, 0f, 360f).apply {
                    duration = 1200L
                    repeatCount = ObjectAnimator.INFINITE
                    interpolator = LinearInterpolator()
                    start()
                }
                imageView.setTag(R.id.imgDeliveryTick, spin)
            }
            "FAILED" -> {
                imageView.setImageResource(R.drawable.ic_tick_failed_14)
                imageView.contentDescription = "Failed — tap to retry"
            }
            "SENT_SINGLE" -> {
                imageView.setImageResource(R.drawable.ic_tick_single_14)
                imageView.contentDescription = "Sent"
                if (prevState != null && prevState != state) {
                    playAppearBounce(imageView)
                }
            }
            "READ" -> {
                imageView.setImageResource(R.drawable.ic_tick_double_blue_14)
                imageView.contentDescription = "Read"
                if (prevState != null && prevState != "READ") {
                    playBlueReadBounce(imageView)
                    if (playSoundOnUpgrade) {
                        OzaraSoundManager.playTickBlue(imageView.context)
                    }
                }
            }
            else -> {
                imageView.setImageResource(R.drawable.ic_tick_double_14)
                imageView.contentDescription = "Delivered"
                if (prevState == "SENDING" || prevState == "CLOCK" || prevState == "SENT_SINGLE") {
                    playSlideDoubleTick(imageView)
                }
            }
        }
    }

    private fun playAppearBounce(view: View) {
        view.scaleX = 0.6f
        view.scaleY = 0.6f
        view.alpha = 0.4f
        view.animate()
            .scaleX(1f)
            .scaleY(1f)
            .alpha(1f)
            .setDuration(220L)
            .setInterpolator(bounceInterp)
            .start()
    }

    private fun playSlideDoubleTick(view: View) {
        view.translationX = -4f * view.resources.displayMetrics.density
        view.alpha = 0.5f
        view.animate()
            .translationX(0f)
            .alpha(1f)
            .setDuration(150L)
            .start()
    }

    private fun playBlueReadBounce(view: View) {
        view.scaleX = 0.6f
        view.scaleY = 0.6f
        view.alpha = 0.55f
        view.animate()
            .scaleX(1.2f)
            .scaleY(1.2f)
            .alpha(1f)
            .setDuration(140L)
            .withEndAction {
                view.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(110L)
                    .setInterpolator(bounceInterp)
                    .start()
            }
            .start()
    }
}
