package com.ozara.plus.utils

import android.animation.Animator
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.OvershootInterpolator
import com.ozara.plus.models.AnimatedEmojiMotion
import com.ozara.plus.models.EmojiCatalog
import java.util.WeakHashMap

/**
 * Lifecycle-safe, RecyclerView-friendly property animators for OZARA+ animated emojis,
 * jumbo emoji bubbles, animated tray cards, and reaction pills.
 */
object OzaraEmojiAnimator {

    private val activeLoops = WeakHashMap<View, Animator>()
    private val smooth = AccelerateDecelerateInterpolator()
    private val overshoot = OvershootInterpolator(2.1f)

    fun stop(view: View) {
        activeLoops.remove(view)?.cancel()
        view.animate().cancel()
        view.scaleX = 1f
        view.scaleY = 1f
        view.rotation = 0f
        view.translationX = 0f
        view.translationY = 0f
        view.alpha = 1f
    }

    fun startLoop(view: View, rawEmoji: String, overrideMotion: AnimatedEmojiMotion? = null) {
        val motion = overrideMotion ?: EmojiCatalog.detectMotionStyle(rawEmoji)
        stop(view)
        val dp = view.resources.displayMetrics.density

        val animator: Animator = when (motion) {
            AnimatedEmojiMotion.HEARTBEAT -> {
                val sx = ObjectAnimator.ofFloat(view, View.SCALE_X, 1f, 1.22f, 0.98f, 1.15f, 1f).apply {
                    repeatCount = ValueAnimator.INFINITE
                    duration = 1350L
                    interpolator = smooth
                }
                val sy = ObjectAnimator.ofFloat(view, View.SCALE_Y, 1f, 1.22f, 0.98f, 1.15f, 1f).apply {
                    repeatCount = ValueAnimator.INFINITE
                    duration = 1350L
                    interpolator = smooth
                }
                AnimatorSet().apply { playTogether(sx, sy) }
            }

            AnimatedEmojiMotion.LAUGH_SHAKE -> {
                val rot = ObjectAnimator.ofFloat(view, View.ROTATION, -10f, 10f, -8f, 8f, 0f).apply {
                    repeatCount = ValueAnimator.INFINITE
                    duration = 950L
                    interpolator = smooth
                }
                val ty = ObjectAnimator.ofFloat(view, View.TRANSLATION_Y, 0f, -4f * dp, 0f, -3f * dp, 0f).apply {
                    repeatCount = ValueAnimator.INFINITE
                    duration = 950L
                }
                AnimatorSet().apply { playTogether(rot, ty) }
            }

            AnimatedEmojiMotion.FIRE_FLICKER -> {
                val sx = ObjectAnimator.ofFloat(view, View.SCALE_X, 0.96f, 1.10f, 0.98f, 1.14f, 0.96f).apply {
                    repeatCount = ValueAnimator.INFINITE
                    duration = 820L
                }
                val sy = ObjectAnimator.ofFloat(view, View.SCALE_Y, 0.98f, 1.18f, 0.95f, 1.14f, 0.98f).apply {
                    repeatCount = ValueAnimator.INFINITE
                    duration = 820L
                }
                val rot = ObjectAnimator.ofFloat(view, View.ROTATION, -4f, 5f, -5f, 4f, -4f).apply {
                    repeatCount = ValueAnimator.INFINITE
                    duration = 820L
                }
                AnimatorSet().apply { playTogether(sx, sy, rot) }
            }

            AnimatedEmojiMotion.PARTY_BOUNCE -> {
                val ty = ObjectAnimator.ofFloat(view, View.TRANSLATION_Y, 0f, -7f * dp, 0f).apply {
                    repeatCount = ValueAnimator.INFINITE
                    repeatMode = ValueAnimator.REVERSE
                    duration = 620L
                    interpolator = smooth
                }
                val sx = ObjectAnimator.ofFloat(view, View.SCALE_X, 0.95f, 1.14f).apply {
                    repeatCount = ValueAnimator.INFINITE
                    repeatMode = ValueAnimator.REVERSE
                    duration = 620L
                }
                val sy = ObjectAnimator.ofFloat(view, View.SCALE_Y, 0.95f, 1.14f).apply {
                    repeatCount = ValueAnimator.INFINITE
                    repeatMode = ValueAnimator.REVERSE
                    duration = 620L
                }
                val rot = ObjectAnimator.ofFloat(view, View.ROTATION, -7f, 7f).apply {
                    repeatCount = ValueAnimator.INFINITE
                    repeatMode = ValueAnimator.REVERSE
                    duration = 620L
                }
                AnimatorSet().apply { playTogether(ty, sx, sy, rot) }
            }

            AnimatedEmojiMotion.SPIN_GLOW -> {
                val rot = ObjectAnimator.ofFloat(view, View.ROTATION, -10f, 10f).apply {
                    repeatCount = ValueAnimator.INFINITE
                    repeatMode = ValueAnimator.REVERSE
                    duration = 1400L
                    interpolator = smooth
                }
                val sx = ObjectAnimator.ofFloat(view, View.SCALE_X, 0.96f, 1.15f).apply {
                    repeatCount = ValueAnimator.INFINITE
                    repeatMode = ValueAnimator.REVERSE
                    duration = 1000L
                }
                val sy = ObjectAnimator.ofFloat(view, View.SCALE_Y, 0.96f, 1.15f).apply {
                    repeatCount = ValueAnimator.INFINITE
                    repeatMode = ValueAnimator.REVERSE
                    duration = 1000L
                }
                AnimatorSet().apply { playTogether(rot, sx, sy) }
            }

            AnimatedEmojiMotion.CLAP_POP -> {
                val sx = ObjectAnimator.ofFloat(view, View.SCALE_X, 0.94f, 1.20f, 0.92f, 1.16f, 0.94f).apply {
                    repeatCount = ValueAnimator.INFINITE
                    duration = 920L
                }
                val sy = ObjectAnimator.ofFloat(view, View.SCALE_Y, 0.94f, 1.20f, 0.92f, 1.16f, 0.94f).apply {
                    repeatCount = ValueAnimator.INFINITE
                    duration = 920L
                }
                val rot = ObjectAnimator.ofFloat(view, View.ROTATION, -5f, 5f, -4f, 4f, -5f).apply {
                    repeatCount = ValueAnimator.INFINITE
                    duration = 920L
                }
                AnimatorSet().apply { playTogether(sx, sy, rot) }
            }

            AnimatedEmojiMotion.ROCKET_LAUNCH -> {
                val tx = ObjectAnimator.ofFloat(view, View.TRANSLATION_X, -2f * dp, 3f * dp).apply {
                    repeatCount = ValueAnimator.INFINITE
                    repeatMode = ValueAnimator.REVERSE
                    duration = 700L
                    interpolator = smooth
                }
                val ty = ObjectAnimator.ofFloat(view, View.TRANSLATION_Y, 2f * dp, -6f * dp).apply {
                    repeatCount = ValueAnimator.INFINITE
                    repeatMode = ValueAnimator.REVERSE
                    duration = 700L
                    interpolator = smooth
                }
                val sx = ObjectAnimator.ofFloat(view, View.SCALE_X, 0.98f, 1.12f).apply {
                    repeatCount = ValueAnimator.INFINITE
                    repeatMode = ValueAnimator.REVERSE
                    duration = 700L
                }
                val sy = ObjectAnimator.ofFloat(view, View.SCALE_Y, 0.98f, 1.12f).apply {
                    repeatCount = ValueAnimator.INFINITE
                    repeatMode = ValueAnimator.REVERSE
                    duration = 700L
                }
                AnimatorSet().apply { playTogether(tx, ty, sx, sy) }
            }

            AnimatedEmojiMotion.MIND_BLOWN -> {
                val sx = ObjectAnimator.ofFloat(view, View.SCALE_X, 0.92f, 1.24f, 0.95f).apply {
                    repeatCount = ValueAnimator.INFINITE
                    duration = 1100L
                    interpolator = smooth
                }
                val sy = ObjectAnimator.ofFloat(view, View.SCALE_Y, 0.92f, 1.24f, 0.95f).apply {
                    repeatCount = ValueAnimator.INFINITE
                    duration = 1100L
                    interpolator = smooth
                }
                val rot = ObjectAnimator.ofFloat(view, View.ROTATION, -6f, 6f, 0f).apply {
                    repeatCount = ValueAnimator.INFINITE
                    duration = 1100L
                }
                AnimatorSet().apply { playTogether(sx, sy, rot) }
            }

            AnimatedEmojiMotion.WAVE_FLOAT -> {
                val ty = ObjectAnimator.ofFloat(view, View.TRANSLATION_Y, -4f * dp, 4f * dp).apply {
                    repeatCount = ValueAnimator.INFINITE
                    repeatMode = ValueAnimator.REVERSE
                    duration = 1150L
                    interpolator = smooth
                }
                val rot = ObjectAnimator.ofFloat(view, View.ROTATION, -5f, 5f).apply {
                    repeatCount = ValueAnimator.INFINITE
                    repeatMode = ValueAnimator.REVERSE
                    duration = 1150L
                    interpolator = smooth
                }
                AnimatorSet().apply { playTogether(ty, rot) }
            }
        }

        activeLoops[view] = animator
        animator.start()
    }

    fun playBurstPop(view: View, resumeLoopEmoji: String? = null) {
        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        activeLoops.remove(view)?.cancel()
        view.animate().cancel()
        view.animate()
            .scaleX(1.38f)
            .scaleY(1.38f)
            .rotationBy(12f)
            .setDuration(130L)
            .setInterpolator(overshoot)
            .withEndAction {
                view.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .rotation(0f)
                    .setDuration(180L)
                    .setInterpolator(overshoot)
                    .withEndAction {
                        if (!resumeLoopEmoji.isNullOrBlank()) {
                            startLoop(view, resumeLoopEmoji)
                        }
                    }
                    .start()
            }
            .start()
    }
}
