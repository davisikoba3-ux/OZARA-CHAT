package com.ozara.plus.utils

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.view.animation.OvershootInterpolator
import android.view.animation.PathInterpolator
import android.widget.PopupWindow
import android.widget.TextView
import com.example.R

/**
 * OZARA+ iPhone-smooth micro-interactions, tooltips, and screen transitions:
 * - Icon tap scale 1.0 -> 0.85 -> 1.0 spring + light haptic + optional subtle click
 * - Long-press 12sp tooltip pill above icon
 * - Send fly-up, reaction pop, mic pulse, message bubble entrance
 * - iOS-style slide right->left (300ms) and modal slide up (350ms) transitions
 */
object OzaraMotion {

    private val cubicOut = PathInterpolator(0.05f, 0.7f, 0.1f, 1.0f)
    private val springBack = OvershootInterpolator(1.6f)
    private val mainHandler = Handler(Looper.getMainLooper())

    fun View.applyOzaraTapAnim(
        tooltipLabel: String? = null,
        playClickSound: Boolean = true,
        onClick: (View) -> Unit
    ) {
        setOnClickListener { view ->
            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            if (playClickSound) OzaraSoundManager.playUiClick(view.context)
            view.animate().cancel()
            view.animate()
                .scaleX(0.85f)
                .scaleY(0.85f)
                .setDuration(80L)
                .setInterpolator(cubicOut)
                .withEndAction {
                    view.animate()
                        .scaleX(1.0f)
                        .scaleY(1.0f)
                        .setDuration(150L)
                        .setInterpolator(springBack)
                        .start()
                }
                .start()
            onClick(view)
        }
        if (!tooltipLabel.isNullOrBlank()) {
            contentDescription = tooltipLabel
            setOnLongClickListener { view ->
                view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                showTooltip(view, tooltipLabel)
                true
            }
        }
    }

    fun showTooltip(anchor: View, label: String) {
        val ctx = anchor.context
        val tv = TextView(ctx).apply {
            text = label
            textSize = 12f
            setTextColor(Color.WHITE)
            setBackgroundResource(R.drawable.bg_tooltip_pill)
            val hPad = (12 * resources.displayMetrics.density).toInt()
            val vPad = (6 * resources.displayMetrics.density).toInt()
            setPadding(hPad, vPad, hPad, vPad)
            elevation = 8f
        }
        val popup = PopupWindow(
            tv,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            false
        ).apply {
            isOutsideTouchable = true
            isTouchable = false
        }
        tv.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        val xOff = (anchor.width - tv.measuredWidth) / 2
        val yOff = -(anchor.height + tv.measuredHeight + (8 * ctx.resources.displayMetrics.density).toInt())
        runCatching {
            popup.showAsDropDown(anchor, xOff, yOff, Gravity.NO_GRAVITY)
            mainHandler.postDelayed({ runCatching { popup.dismiss() } }, 1600L)
        }
    }

    fun animateSendFlight(view: View) {
        view.animate().cancel()
        view.animate()
            .scaleX(0.8f)
            .scaleY(0.8f)
            .translationY(-10f)
            .setDuration(100L)
            .withEndAction {
                view.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .translationY(0f)
                    .setDuration(160L)
                    .setInterpolator(springBack)
                    .start()
            }
            .start()
    }

    fun animateBubbleIn(view: View) {
        view.alpha = 0f
        view.translationY = 14f * view.resources.displayMetrics.density
        view.scaleX = 0.96f
        view.scaleY = 0.96f
        view.animate()
            .alpha(1f)
            .translationY(0f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(200L)
            .setInterpolator(cubicOut)
            .start()
    }

    fun animateReactionPop(view: View) {
        view.animate().cancel()
        view.scaleX = 0.6f
        view.scaleY = 0.6f
        view.animate()
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(240L)
            .setInterpolator(springBack)
            .start()
    }

    fun animateShakeError(view: View) {
        val amp = 10f * view.resources.displayMetrics.density
        view.animate().cancel()
        view.translationX = 0f
        view.animate().translationX(-amp).setDuration(45L).withEndAction {
            view.animate().translationX(amp).setDuration(55L).withEndAction {
                view.animate().translationX(-amp * 0.6f).setDuration(50L).withEndAction {
                    view.animate().translationX(amp * 0.4f).setDuration(45L).withEndAction {
                        view.animate().translationX(0f).setDuration(45L).start()
                    }.start()
                }.start()
            }.start()
        }.start()
    }

    fun openActivityIos(activity: Activity, intent: Intent) {
        activity.startActivity(intent)
        @Suppress("DEPRECATION")
        activity.overridePendingTransition(R.anim.slide_in_right_ios, R.anim.slide_out_left_slight)
    }

    fun openModalIos(activity: Activity, intent: Intent) {
        activity.startActivity(intent)
        @Suppress("DEPRECATION")
        activity.overridePendingTransition(R.anim.slide_up_sheet_ios, R.anim.fade_out_fast)
    }

    fun finishActivityIos(activity: Activity) {
        activity.finish()
        @Suppress("DEPRECATION")
        activity.overridePendingTransition(R.anim.slide_in_left_slight, R.anim.slide_out_right_ios)
    }

    fun finishModalIos(activity: Activity) {
        activity.finish()
        @Suppress("DEPRECATION")
        activity.overridePendingTransition(R.anim.fade_in_fast, R.anim.slide_down_sheet_ios)
    }

    fun applyBackTransition(activity: Activity) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            activity.overrideActivityTransition(
                Activity.OVERRIDE_TRANSITION_CLOSE,
                R.anim.slide_in_left_slight,
                R.anim.slide_out_right_ios
            )
        }
    }
}
