package com.ozara.plus.status

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.SweepGradient
import android.util.AttributeSet
import android.view.View
import android.view.animation.OvershootInterpolator

/**
 * Custom 60fps Status Ring matching OZARA+ V5 spec:
 * - Unseen segment(s): 3dp stroke with #2A68FF -> #7B2DFF -> #FF3B8A purple gradient + glow
 * - Seen segment(s) / My Own: 2dp #3A3A3E grey
 * - Multiple statuses: segmented arcs with crisp 2dp angular gaps
 * - Supports 300ms color/alpha transition and tap pulse animation
 */
class OzaraStatusRingView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var segmentUnseenFlags: List<Boolean> = listOf(true)
    private var isMyOwnEmpty: Boolean = false
    private var glowAlphaFactor: Float = 1f

    private val dp = resources.displayMetrics.density
    private val rect = RectF()
    private val glowRect = RectF()

    private val unseenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = 3f * dp
    }

    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = 5f * dp
        color = Color.parseColor("#807B2DFF")
        maskFilter = BlurMaskFilter(3.5f * dp, BlurMaskFilter.Blur.NORMAL)
    }

    private val seenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = 2f * dp
        color = Color.parseColor("#3A3A3E")
    }

    private val gradientColors = intArrayOf(
        Color.parseColor("#7B2DFF"),
        Color.parseColor("#9C4DFF"),
        Color.parseColor("#FF3B8A"),
        Color.parseColor("#2A68FF"),
        Color.parseColor("#7B2DFF")
    )

    init {
        setLayerType(LAYER_TYPE_SOFTWARE, null)
    }

    fun setSegments(unseenFlags: List<Boolean>, isMyOwnNoGlow: Boolean = false) {
        val next = if (unseenFlags.isEmpty()) listOf(!isMyOwnNoGlow) else unseenFlags
        val hadUnseen = segmentUnseenFlags.any { it } && !isMyOwnEmpty
        val hasUnseen = next.any { it } && !isMyOwnNoGlow
        segmentUnseenFlags = next
        isMyOwnEmpty = isMyOwnNoGlow

        if (hadUnseen != hasUnseen) {
            ValueAnimator.ofFloat(if (hadUnseen) 1f else 0.3f, if (hasUnseen) 1f else 0f).apply {
                duration = 300L
                addUpdateListener { anim ->
                    glowAlphaFactor = anim.animatedValue as Float
                    invalidate()
                }
                start()
            }
        } else {
            glowAlphaFactor = if (hasUnseen) 1f else 0f
            invalidate()
        }
    }

    fun pulseRing() {
        animate().cancel()
        animate()
            .scaleX(1.15f)
            .scaleY(1.15f)
            .setDuration(120L)
            .withEndAction {
                animate()
                    .scaleX(1.0f)
                    .scaleY(1.0f)
                    .setDuration(180L)
                    .setInterpolator(OvershootInterpolator(1.6f))
                    .start()
            }
            .start()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val cx = w / 2f
        val cy = h / 2f
        unseenPaint.shader = SweepGradient(cx, cy, gradientColors, floatArrayOf(0f, 0.25f, 0.5f, 0.78f, 1f))
        val pad = 3.5f * dp
        rect.set(pad, pad, w - pad, h - pad)
        val gPad = 3.0f * dp
        glowRect.set(gPad, gPad, w - gPad, h - gPad)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0) return

        val count = segmentUnseenFlags.size.coerceAtLeast(1)
        if (count == 1) {
            val isUnseen = segmentUnseenFlags.first() && !isMyOwnEmpty
            if (isUnseen) {
                glowPaint.alpha = (110 * glowAlphaFactor).toInt().coerceIn(0, 255)
                if (glowPaint.alpha > 0) {
                    canvas.drawOval(glowRect, glowPaint)
                }
                canvas.drawOval(rect, unseenPaint)
            } else {
                canvas.drawOval(rect, seenPaint)
            }
            return
        }

        // Segmented multi-status ring with crisp ~2dp angular gap between segments
        val radius = rect.width() / 2f
        val gapDeg = ((3f * dp) / (radius.coerceAtLeast(1f)) * (180.0 / Math.PI)).toFloat().coerceIn(6f, 16f)
        val totalGap = gapDeg * count
        val sweep = ((360f - totalGap) / count).coerceAtLeast(4f)
        var startAngle = -90f + gapDeg / 2f

        for (i in 0 until count) {
            val isUnseen = segmentUnseenFlags[i] && !isMyOwnEmpty
            if (isUnseen) {
                glowPaint.alpha = (95 * glowAlphaFactor).toInt().coerceIn(0, 255)
                if (glowPaint.alpha > 0) {
                    canvas.drawArc(glowRect, startAngle, sweep, false, glowPaint)
                }
                canvas.drawArc(rect, startAngle, sweep, false, unseenPaint)
            } else {
                canvas.drawArc(rect, startAngle, sweep, false, seenPaint)
            }
            startAngle += sweep + gapDeg
        }
    }
}
