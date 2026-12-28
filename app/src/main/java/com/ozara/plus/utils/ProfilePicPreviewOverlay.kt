package com.ozara.plus.utils

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.example.R
import kotlin.math.abs

/**
 * Full-screen Profile Pic touch animation overlay per UI Spec IMG-20261219-WA1881:
 * - Scale 1.0 -> 1.2 pulse on tap target + 480ms Cubic Out expansion to center
 * - 40% dim scrim fade-in
 * - Follow-finger drag-down to dismiss (>120dp or >800dp/s velocity)
 * - Snap back 280ms Cubic Out if below threshold
 */
object ProfilePicPreviewOverlay {

    private val cubicOut = PathInterpolator(0.05f, 0.7f, 0.1f, 1.0f)

    @SuppressLint("ClickableViewAccessibility")
    fun show(
        activity: Activity,
        sourceView: View?,
        displayName: String,
        subtitle: String,
        urlOrPath: String
    ) {
        sourceView?.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        sourceView?.animate()
            ?.scaleX(1.2f)
            ?.scaleY(1.2f)
            ?.setDuration(120L)
            ?.setInterpolator(cubicOut)
            ?.withEndAction {
                sourceView.animate()?.scaleX(1f)?.scaleY(1f)?.setDuration(160L)?.start()
            }
            ?.start()

        val dialog = Dialog(activity, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setDimAmount(0.4f)
        }

        val density = activity.resources.displayMetrics.density
        val dismissDistPx = 120f * density
        val dismissVelPx = 800f * density

        val root = FrameLayout(activity).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setBackgroundColor(Color.argb(215, 0, 0, 0))
            alpha = 0f
        }

        val previewWrap = FrameLayout(activity).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            ).apply {
                val m = (16 * density).toInt()
                setMargins(m, 0, m, 0)
            }
        }

        val img = ImageView(activity).apply {
            val sqSize = (activity.resources.displayMetrics.widthPixels - (32 * density).toInt())
                .coerceAtLeast((240 * density).toInt())
            layoutParams = FrameLayout.LayoutParams(sqSize, sqSize, Gravity.CENTER)
            scaleType = ImageView.ScaleType.CENTER_CROP
            setBackgroundColor(ContextCompat.getColor(activity, R.color.ozara_dark_card))
            contentDescription = displayName
        }

        val fallback = TextView(activity).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
            text = displayName.trim().take(2).uppercase().ifBlank { "O+" }
            textSize = 56f
            setTypeface(null, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(activity, R.color.ozara_blue_primary))
        }

        previewWrap.addView(fallback)
        previewWrap.addView(img)
        OzaraUiUtils.bindAvatar(img, fallback, displayName, urlOrPath)

        // Top Bar overlay (Close + Name/Sub)
        val topBar = LinearLayout(activity).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (56 * density).toInt(),
                Gravity.TOP
            ).apply {
                topMargin = (24 * density).toInt()
                setPadding((8 * density).toInt(), 0, (16 * density).toInt(), 0)
            }
            gravity = Gravity.CENTER_VERTICAL
            orientation = LinearLayout.HORIZONTAL
        }

        val btnClose = ImageButton(activity).apply {
            layoutParams = LinearLayout.LayoutParams((48 * density).toInt(), (48 * density).toInt())
            setImageResource(R.drawable.ic_close_24)
            setColorFilter(Color.WHITE)
            setBackgroundResource(android.R.color.transparent)
            contentDescription = "Close preview"
            setOnClickListener { dialog.dismiss() }
        }

        val titleCol = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = (8 * density).toInt()
            }
        }
        titleCol.addView(TextView(activity).apply {
            text = displayName
            textSize = 16f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
        })
        titleCol.addView(TextView(activity).apply {
            text = subtitle.ifBlank { "OZARA+ Profile" }
            textSize = 12f
            setTextColor(ContextCompat.getColor(activity, R.color.ozara_blue_light))
        })
        topBar.addView(btnClose)
        topBar.addView(titleCol)

        val hintBottom = TextView(activity).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            ).apply {
                bottomMargin = (36 * density).toInt()
            }
            text = "Drag down or tap anywhere to close"
            textSize = 12f
            setTextColor(ContextCompat.getColor(activity, R.color.ozara_white_60))
        }

        root.addView(previewWrap)
        root.addView(topBar)
        root.addView(hintBottom)
        dialog.setContentView(root)

        // Start animation from scaled-down origin -> 480ms Cubic Out
        previewWrap.scaleX = 0.35f
        previewWrap.scaleY = 0.35f
        previewWrap.alpha = 0f
        root.setOnClickListener { dialog.dismiss() }

        var downY = 0f
        var tracker: VelocityTracker? = null
        previewWrap.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downY = event.rawY
                    tracker = VelocityTracker.obtain()
                    tracker?.addMovement(event)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    tracker?.addMovement(event)
                    val dy = (event.rawY - downY).coerceAtLeast(0f)
                    v.translationY = dy
                    val progress = (dy / (dismissDistPx * 2.5f)).coerceIn(0f, 1f)
                    v.scaleX = 1f - progress * 0.22f
                    v.scaleY = 1f - progress * 0.22f
                    root.alpha = (1f - progress * 0.7f).coerceIn(0.3f, 1f)
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    tracker?.addMovement(event)
                    tracker?.computeCurrentVelocity(1000)
                    val velY = tracker?.yVelocity ?: 0f
                    tracker?.recycle()
                    tracker = null
                    val dy = event.rawY - downY
                    if (dy > dismissDistPx || velY > dismissVelPx) {
                        v.animate()
                            .translationY(root.height.toFloat().coerceAtLeast(800f))
                            .alpha(0f)
                            .setDuration(220L)
                            .setInterpolator(cubicOut)
                            .withEndAction { dialog.dismiss() }
                            .start()
                    } else if (abs(dy) < 12f) {
                        dialog.dismiss()
                    } else {
                        v.animate()
                            .translationY(0f)
                            .scaleX(1f)
                            .scaleY(1f)
                            .setDuration(280L)
                            .setInterpolator(cubicOut)
                            .start()
                        root.animate().alpha(1f).setDuration(280L).start()
                    }
                    true
                }
                else -> false
            }
        }

        dialog.show()
        root.animate().alpha(1f).setDuration(220L).start()
        previewWrap.animate()
            .scaleX(1f)
            .scaleY(1f)
            .alpha(1f)
            .setDuration(480L)
            .setInterpolator(cubicOut)
            .start()
    }
}
