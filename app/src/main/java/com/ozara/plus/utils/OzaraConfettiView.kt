package com.ozara.plus.utils

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * Lightweight 60fps Canvas confetti celebration overlay for OZARA+ Number reveal.
 */
class OzaraConfettiView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private data class Particle(
        var x: Float,
        var y: Float,
        var vx: Float,
        var vy: Float,
        var size: Float,
        var angle: Float,
        var spin: Float,
        var color: Int,
        var alpha: Int = 255
    )

    private val palette = intArrayOf(
        Color.parseColor("#2A68FF"),
        Color.parseColor("#7B2DFF"),
        Color.parseColor("#FF3B8A"),
        Color.parseColor("#FFC107"),
        Color.parseColor("#34C759"),
        Color.WHITE
    )

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val particles = mutableListOf<Particle>()
    private var lastFrameMs = 0L
    private var running = false

    fun burst() {
        post {
            val w = width.coerceAtLeast(360)
            val h = height.coerceAtLeast(640)
            val d = resources.displayMetrics.density
            particles.clear()
            repeat(72) { idx ->
                val spreadAngle = Math.toRadians((-135.0 + Random.nextDouble() * 90.0))
                val speed = (380f + Random.nextFloat() * 520f) * d
                particles.add(
                    Particle(
                        x = w * 0.5f + (Random.nextFloat() - 0.5f) * (w * 0.25f),
                        y = h * 0.34f + (Random.nextFloat() - 0.5f) * (40f * d),
                        vx = (cos(spreadAngle) * speed * (if (idx % 2 == 0) 1f else -1f)).toFloat(),
                        vy = (sin(spreadAngle) * speed).toFloat() - 180f * d,
                        size = (5f + Random.nextFloat() * 6f) * d,
                        angle = Random.nextFloat() * 360f,
                        spin = (Random.nextFloat() - 0.5f) * 320f,
                        color = palette[idx % palette.size]
                    )
                )
            }
            lastFrameMs = SystemClock.uptimeMillis()
            running = true
            visibility = VISIBLE
            invalidate()
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!running || particles.isEmpty()) return
        val now = SystemClock.uptimeMillis()
        val dt = ((now - lastFrameMs).coerceIn(8L, 40L)) / 1000f
        lastFrameMs = now
        val gravity = 1150f * resources.displayMetrics.density

        val it = particles.iterator()
        while (it.hasNext()) {
            val p = it.next()
            p.vy += gravity * dt
            p.x += p.vx * dt
            p.y += p.vy * dt
            p.angle += p.spin * dt
            p.alpha = (p.alpha - (110f * dt).toInt()).coerceAtLeast(0)
            if (p.alpha <= 0 || p.y > height + p.size * 2) {
                it.remove()
                continue
            }
            paint.color = p.color
            paint.alpha = p.alpha
            canvas.save()
            canvas.translate(p.x, p.y)
            canvas.rotate(p.angle)
            canvas.drawRect(-p.size * 0.6f, -p.size * 0.35f, p.size * 0.6f, p.size * 0.35f, paint)
            canvas.restore()
        }

        if (particles.isNotEmpty()) {
            postInvalidateOnAnimation()
        } else {
            running = false
        }
    }
}
