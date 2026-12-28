package ru.e2tv

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup

/** Show logo, progress and current task until video appears. */
class Splash(ctx: Context) : View(ctx) {
    private val logo: Bitmap? = BitmapFactory.decodeResource(resources, R.drawable.logo, BitmapFactory.Options().apply { inScaled = false })
    private val title: Bitmap? = BitmapFactory.decodeResource(resources, R.drawable.title, BitmapFactory.Options().apply { inScaled = false })
    private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val t = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private var target = 0.05f
    private var pos = 0f
    private var last = 0L
    private var text = tr("Запуск…")
    private var leaving = false

    init { setBackgroundColor(Color.BLACK) }

    fun step(progress: Float, what: String) {
        if (leaving) return
        if (progress > target) target = progress
        text = what
        invalidate()
    }

    fun finish() {
        if (leaving) return
        leaving = true
        target = 1f; pos = 1f; invalidate()
        animate().alpha(0f).setDuration(220).withEndAction { (parent as? ViewGroup)?.removeView(this) }.start()
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat(); val u = h / 1080f
        fun put(b: Bitmap?, bw: Float, cx: Float, cy: Float) { if (b != null) { val bh = bw * b.height / b.width; c.drawBitmap(b, null, RectF(cx - bw / 2, cy - bh / 2, cx + bw / 2, cy + bh / 2), p) } }
        put(logo, 780 * u, w / 2 + 10 * u, 385 * u)
        put(title, (title?.let { it.width * 170f / it.height } ?: 380f) * u, w / 2, 770 * u)

        // Animate toward target
        val now = SystemClock.uptimeMillis()
        val dt = if (last == 0L) 0f else (now - last) / 1000f
        last = now
        pos += (target - pos) * (1 - Math.exp(-dt * 7.0).toFloat())
        val bw = 620 * u; val bh = 12 * u; val x = (w - bw) / 2; val y = 878 * u
        p.color = 0xFF16202E.toInt()
        c.drawRoundRect(RectF(x, y, x + bw, y + bh), bh / 2, bh / 2, p)
        if (pos > .02f) {
            val e = x + bw * pos
            p.shader = LinearGradient(x, 0f, e, 0f, intArrayOf(0xFF3A1FB8.toInt(), 0xFF008CFF.toInt(), 0xFFBFE9FF.toInt()), floatArrayOf(0f, .6f, 1f), Shader.TileMode.CLAMP)
            c.drawRoundRect(RectF(x, y, e, y + bh), bh / 2, bh / 2, p)
            p.shader = null
        }
        p.color = Color.BLACK
        t.color = 0xFFB9C7D8.toInt(); t.textSize = 32 * u
        c.drawText(text, w / 2, 948 * u, t)
        t.color = 0xFF55606E.toInt(); t.textSize = 22 * u
        c.drawText(BuildVersion.NAME, w / 2, 1040 * u, t)
        if (!leaving && target - pos > .002f) postInvalidateOnAnimation()
    }
}
